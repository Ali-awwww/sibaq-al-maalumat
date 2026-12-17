package com.sibaqalmaalumat.app.data.remote

import com.sibaqalmaalumat.app.data.local.SettingsStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom

/** A Supabase Auth session (GoTrue). */
data class AuthSession(
    val accessToken: String,
    val refreshToken: String,
    val userId: String,
    val isAnonymous: Boolean,
    val expiresAtMs: Long,
) {
    val isExpired: Boolean get() = System.currentTimeMillis() >= expiresAtMs
}

/**
 * Supabase Auth over plain GoTrue REST (SPEC §5.3):
 * - anonymous sign-in: `POST /auth/v1/signup` with an empty body `{}` —
 *   returns a full session when the provider is enabled (422
 *   `anonymous_provider_disabled` when it is off).
 * - refresh: `POST /auth/v1/token?grant_type=refresh_token`.
 * - Google OAuth: authorize URL + callback parsing (hidden behind
 *   [SupabaseConfig.GOOGLE_SIGN_IN_ENABLED] until Ali decides).
 * The session is persisted encrypted (Keystore AES-GCM, separate
 * backup-excluded store since v1.0.4); no password or service key stored.
 */
class SupabaseAuth(
    private val transport: HttpTransport,
    private val settings: SettingsStore,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {

    @Volatile
    private var cached: AuthSession? = null

    /**
     * Serializes session mutation. Refresh tokens rotate: two parallel
     * refreshes with the same token (poll + push + startup queues all
     * call in) make one of them fail against GoTrue, and two parallel
     * anonymous sign-ups create two identities, orphaning the first.
     */
    private val sessionMutex = Mutex()

    /** Load the stored session, if any. */
    suspend fun loadSession(): AuthSession? {
        cached?.let { return it }
        val access = settings.getSupabaseAccessToken() ?: return null
        val refresh = settings.getSupabaseRefreshToken() ?: return null
        val userId = settings.getSupabaseUserId() ?: return null
        val expires = settings.getSupabaseTokenExpiresAt()
        val session = AuthSession(
            accessToken = access,
            refreshToken = refresh,
            userId = userId,
            isAnonymous = settings.getSupabaseIsAnonymous(),
            expiresAtMs = expires,
        )
        cached = session
        return session
    }

    /** The current user id, refreshing the token first when it expired. */
    suspend fun currentUserId(): String? {
        val session = loadSession() ?: return null
        if (!session.isExpired) return session.userId
        return if (refresh()) cached?.userId else null
    }

    /** A valid access token, refreshing first when expired. */
    suspend fun accessToken(): String? {
        val session = loadSession() ?: return null
        if (!session.isExpired) return session.accessToken
        return if (refresh()) cached?.accessToken else null
    }

    /**
     * Ensure an anonymous session exists (SPEC §5.3: automatic when an
     * online mode needs a user id). Returns the user id, or null with the
     * failure reason in [lastError].
     */
    var lastError: String? = null
        private set

    suspend fun ensureAnonymous(): String? = sessionMutex.withLock {
        loadSession()?.let { session ->
            if (!session.isExpired) return session.userId
            when (refreshLocked()) {
                RefreshOutcome.OK -> return cached?.userId
                // Transient failure (offline / 5xx): the stored identity
                // is probably still valid. Creating a NEW anonymous user
                // here would orphan the old profile/matches/Elo, so fail
                // honestly as "offline" and keep the session for retry.
                RefreshOutcome.TRANSIENT -> {
                    lastError = "network"
                    return null
                }
                // Definitive rejection (revoked/rotated-away token): the
                // session is dead; refreshLocked already cleared it.
                RefreshOutcome.DEAD -> Unit
            }
        }
        val response = transport.requestAsync(
            method = "POST",
            url = "${SupabaseConfig.URL}/auth/v1/signup",
            headers = mapOf(
                "apikey" to SupabaseConfig.ANON_KEY,
                "Content-Type" to "application/json",
            ),
            body = "{}",
        )
        if (response.status !in 200..299) {
            // Verified live 2026-12-14: this project currently has
            // anonymous sign-ins DISABLED (422 anonymous_provider_disabled),
            // so every guest-online flow fails here despite a working
            // connection. Surface a distinct code so the UI can say
            // "service unavailable" instead of the dishonest
            // «تحتاج إنترنت». Enabling the provider is a dashboard toggle
            // for Ali; no client code can substitute for it.
            lastError = if (response.body.contains("anonymous_provider_disabled")) {
                "anonymous_disabled"
            } else {
                parseError(response.status, response.body)
            }
            return null
        }
        val session = parseSession(response.body) ?: run {
            lastError = "unparsable auth response"
            return null
        }
        lastError = null
        saveSession(session)
        session.userId
    }

    /** Refresh the stored session's access token. */
    suspend fun refresh(): Boolean = sessionMutex.withLock { refreshLocked() == RefreshOutcome.OK }

    private enum class RefreshOutcome { OK, TRANSIENT, DEAD }

    /** Caller must hold [sessionMutex]. */
    private suspend fun refreshLocked(): RefreshOutcome {
        val session = cached ?: loadSession() ?: return RefreshOutcome.DEAD
        val response = transport.requestAsync(
            method = "POST",
            url = "${SupabaseConfig.URL}/auth/v1/token?grant_type=refresh_token",
            headers = mapOf(
                "apikey" to SupabaseConfig.ANON_KEY,
                "Content-Type" to "application/json",
            ),
            body = JSONObject().put("refresh_token", session.refreshToken).toString(),
        )
        if (response.status !in 200..299) {
            // 0 = transport failure, 408/429/5xx = server-side trouble:
            // keep the session, it may work on the next attempt.
            // 400/401/403/422 = the refresh token itself is rejected:
            // keeping it would loop forever, so clear it.
            return if (response.status == 0 || response.status == 408 ||
                response.status == 429 || response.status >= 500
            ) {
                RefreshOutcome.TRANSIENT
            } else {
                cached = null
                settings.clearSupabaseSession()
                RefreshOutcome.DEAD
            }
        }
        val next = parseSession(response.body) ?: return RefreshOutcome.TRANSIENT
        saveSession(next)
        return RefreshOutcome.OK
    }

        /**
     * Begin an app-initiated OAuth flow (v1.0.4): generate a one-time
     * nonce, store only its SHA-256 with the start time, and return the
     * authorize URL carrying the nonce as `state` in the callback. A
     * callback that does not answer a pending, fresh flow is rejected,
     * so a forged sibaqalmaalumat://auth-callback link cannot inject a
     * session.
     */
    suspend fun beginOAuthFlow(provider: String = "google"): String {
        val nonceBytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val nonce = nonceBytes.joinToString("") { "%02x".format(it) }
        settings.setPendingOAuth(sha256Hex(nonce), nowMs())
        return authorizeUrl(provider, nonce)
    }

    /**
     * Handle an OAuth redirect. Accepted ONLY when all hold:
     * 1. a pending flow started by [beginOAuthFlow] exists and is fresh
     *    (<= [PENDING_OAUTH_TTL_MS]);
     * 2. the callback `state` matches the stored nonce hash — the pending
     *    flow is consumed only after this match (still one-time), so a
     *    forged callback with a wrong/missing state cannot cancel a
     *    genuine sign-in already in progress;
     * 3. `GET /auth/v1/user` with the access token succeeds and returns
     *    the user the session belongs to (id stored from the server,
     *    never trusted from the link; JWT `sub` must match when present).
     */
    suspend fun handleAuthCallback(uri: String): Boolean = sessionMutex.withLock { handleAuthCallbackLocked(uri) }

    private suspend fun handleAuthCallbackLocked(uri: String): Boolean {
        val pending = settings.getPendingOAuth() ?: return false
        val (nonceHash, startedAt) = pending
        val state = callbackState(uri) ?: return false
        if (!MessageDigest.isEqual(
                sha256Hex(state).toByteArray(Charsets.UTF_8),
                nonceHash.toByteArray(Charsets.UTF_8),
            )
        ) return false
        // One-time, but only once the callback proves it answers this
        // flow: a forged link must not consume the pending sign-in.
        settings.clearPendingOAuth()
        if (nowMs() - startedAt !in 0..PENDING_OAUTH_TTL_MS) return false
        val parsed = parseAuthCallback(uri) ?: return false
        if (parsed.accessToken.isBlank() || parsed.refreshToken.isBlank()) return false
        val user = fetchUser(parsed.accessToken) ?: return false
        val (userId, isAnonymous) = user
        val subject = jwtSubject(parsed.accessToken)
        if (subject != null && subject != userId) return false
        saveSession(parsed.copy(userId = userId, isAnonymous = isAnonymous))
        return true
    }

    /** Validate an access token against GoTrue; returns (id, isAnonymous). */
    private suspend fun fetchUser(accessToken: String): Pair<String, Boolean>? {
        val response = transport.requestAsync(
            method = "GET",
            url = "${SupabaseConfig.URL}/auth/v1/user",
            headers = mapOf(
                "apikey" to SupabaseConfig.ANON_KEY,
                "Authorization" to "Bearer $accessToken",
            ),
            body = null,
        )
        if (response.status !in 200..299) return null
        return try {
            val json = JSONObject(response.body)
            val id = json.getString("id")
            if (id.isBlank()) null else id to json.optBoolean("is_anonymous", false)
        } catch (_: Exception) {
            null
        }
    }

    suspend fun signOut() {
        sessionMutex.withLock {
            cached = null
            settings.clearPendingOAuth()
            settings.clearSupabaseSession()
        }
    }

    private suspend fun saveSession(session: AuthSession) {
        cached = session
        settings.setSupabaseSession(
            accessToken = session.accessToken,
            refreshToken = session.refreshToken,
            userId = session.userId,
            expiresAtMs = session.expiresAtMs,
            isAnonymous = session.isAnonymous,
        )
    }

    private fun parseSession(body: String): AuthSession? = try {
        val json = JSONObject(body)
        val access = json.getString("access_token")
        val refresh = json.getString("refresh_token")
        val user = json.getJSONObject("user")
        val userId = user.getString("id")
        val isAnonymous = user.optBoolean("is_anonymous", false)
        require(access.isNotBlank() && refresh.isNotBlank() && userId.isNotBlank())
        // Clamp: a missing/zero expires_in must not make the session born
        // expired (refresh loop), nor a huge value overflow the expiry.
        val expiresIn = json.optLong("expires_in", 3600L).coerceIn(60L, 7L * 24 * 3600)
        AuthSession(
            accessToken = access,
            refreshToken = refresh,
            userId = userId,
            isAnonymous = isAnonymous,
            expiresAtMs = nowMs() + expiresIn * 1000L - 60_000L, // 60 s margin
        )
    } catch (_: Exception) {
        null
    }

    /**
     * Short, safe failure label. The raw server body is never stored or
     * shown: it is untrusted text and can be arbitrarily long.
     */
    private fun parseError(status: Int, body: String): String {
        val msg = try {
            val json = JSONObject(body)
            json.optString("msg", json.optString("message", ""))
        } catch (_: Exception) {
            ""
        }.trim()
        return if (msg.isEmpty()) "auth failed (HTTP $status)" else msg.take(200)
    }

    companion object {
        /** Pending OAuth flow lifetime: 10 minutes. */
        const val PENDING_OAUTH_TTL_MS = 10 * 60 * 1000L

        /** Google OAuth authorize URL (SPEC 5.3), bound to [state]. */
        fun authorizeUrl(provider: String = "google", state: String? = null): String {
            val callback = if (state.isNullOrBlank()) {
                SupabaseConfig.AUTH_CALLBACK
            } else {
                "${SupabaseConfig.AUTH_CALLBACK}?state=$state"
            }
            return "${SupabaseConfig.URL}/auth/v1/authorize?provider=$provider" +
                "&redirect_to=${URLEncoder.encode(callback, "UTF-8")}"
        }

        /** The `state` carried by a callback (query or fragment), if any. */
        fun callbackState(uri: String): String? {
            val query = uri.substringAfter("?", "").substringBefore("#")
            val fragment = uri.substringAfter("#", "")
            for (part in listOf(query, fragment)) {
                for (pair in part.split("&")) {
                    val kv = pair.split("=", limit = 2)
                    if (kv.size == 2 && kv[0] == "state" && kv[1].isNotBlank()) return kv[1]
                }
            }
            return null
        }

        fun sha256Hex(value: String): String =
            MessageDigest.getInstance("SHA-256")
                .digest(value.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }

        /** JWT `sub` claim without trusting it (cross-check only). */
        fun jwtSubject(accessToken: String): String? = try {
            val payload = accessToken.split(".").getOrNull(1) ?: return null
            val padded = payload + "=".repeat((4 - payload.length % 4) % 4)
            val json = String(
                android.util.Base64.decode(padded, android.util.Base64.URL_SAFE),
                Charsets.UTF_8,
            )
            JSONObject(json).optString("sub").ifBlank { null }
        } catch (_: Exception) {
            null
        }

/**
         * Parse the OAuth callback (`sibaqalmaalumat://auth-callback#access_token=…`).
         * Tokens arrive in the URL fragment (implicit flow). Returns null
         * when no access token is present.
         */
        fun parseAuthCallback(uri: String): AuthSession? {
            val fragment = uri.substringAfter("#", "")
            if (fragment.isEmpty()) return null
            val params = fragment.split("&").mapNotNull {
                val parts = it.split("=", limit = 2)
                if (parts.size == 2) parts[0] to parts[1] else null
            }.toMap()
            val access = params["access_token"] ?: return null
            val refresh = params["refresh_token"] ?: ""
            val expiresIn = params["expires_in"]?.toLongOrNull() ?: 3600L
            // The user id is inside the JWT; the caller resolves it with getUser().
            return AuthSession(
                accessToken = access,
                refreshToken = refresh,
                userId = "",
                isAnonymous = false,
                expiresAtMs = System.currentTimeMillis() + expiresIn * 1000L - 60_000L,
            )
        }
    }
}
