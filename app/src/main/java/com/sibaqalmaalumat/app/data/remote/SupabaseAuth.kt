package com.sibaqalmaalumat.app.data.remote

import com.sibaqalmaalumat.app.data.local.SettingsStore
import org.json.JSONObject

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
 * The session is persisted in DataStore (same tier as the web app's
 * localStorage); no password or service key is ever stored.
 */
class SupabaseAuth(
    private val transport: HttpTransport,
    private val settings: SettingsStore,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {

    private var cached: AuthSession? = null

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

    suspend fun ensureAnonymous(): String? {
        loadSession()?.let { session ->
            if (!session.isExpired) return session.userId
            if (refresh()) return cached?.userId
        }
        val response = transport.request(
            method = "POST",
            url = "${SupabaseConfig.URL}/auth/v1/signup",
            headers = mapOf(
                "apikey" to SupabaseConfig.ANON_KEY,
                "Content-Type" to "application/json",
            ),
            body = "{}",
        )
        if (response.status !in 200..299) {
            lastError = parseError(response.body)
            return null
        }
        val session = parseSession(response.body) ?: run {
            lastError = "unparsable auth response"
            return null
        }
        saveSession(session)
        return session.userId
    }

    /** Refresh the stored session's access token. */
    suspend fun refresh(): Boolean {
        val session = cached ?: loadSession() ?: return false
        val response = transport.request(
            method = "POST",
            url = "${SupabaseConfig.URL}/auth/v1/token?grant_type=refresh_token",
            headers = mapOf(
                "apikey" to SupabaseConfig.ANON_KEY,
                "Content-Type" to "application/json",
            ),
            body = JSONObject().put("refresh_token", session.refreshToken).toString(),
        )
        if (response.status !in 200..299) return false
        val next = parseSession(response.body) ?: return false
        saveSession(next)
        return true
    }

    /** Handle an OAuth redirect (sibaqalmaalumat://auth-callback#access_token=…). */
    suspend fun handleAuthCallback(uri: String): Boolean {
        val session = parseAuthCallback(uri) ?: return false
        saveSession(session)
        return true
    }

    suspend fun signOut() {
        cached = null
        settings.clearSupabaseSession()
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
        val expiresIn = json.optLong("expires_in", 3600L)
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

    private fun parseError(body: String): String = try {
        val json = JSONObject(body)
        json.optString("msg", json.optString("message", body))
    } catch (_: Exception) {
        body
    }

    companion object {
        /** Google OAuth authorize URL (SPEC §5.3). */
        fun authorizeUrl(provider: String = "google"): String =
            "${SupabaseConfig.URL}/auth/v1/authorize?provider=$provider" +
                "&redirect_to=${SupabaseConfig.AUTH_CALLBACK}"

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
