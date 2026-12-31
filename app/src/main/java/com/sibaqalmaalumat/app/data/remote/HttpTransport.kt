package com.sibaqalmaalumat.app.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/** One HTTP round-trip result. */
data class HttpResponse(val status: Int, val body: String)

/** Minimal HTTP transport so the Supabase client stays unit-testable. */
interface HttpTransport {
    /** Blocking round-trip. Callers must use [requestAsync], never this directly. */
    fun request(method: String, url: String, headers: Map<String, String>, body: String?): HttpResponse

    /**
     * The only entry point data-layer code may use: the blocking socket
     * work runs on [Dispatchers.IO]. Repository/ViewModel callers live on
     * the main dispatcher, where a direct socket call throws
     * NetworkOnMainThreadException on a real device (and would freeze the
     * UI for up to the 30 s timeout where it did not throw) — so every
     * online feature and the update check silently failed from the UI.
     */
    suspend fun requestAsync(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: String?,
    ): HttpResponse = withContext(Dispatchers.IO) { request(method, url, headers, body) }
}

/**
 * HttpURLConnection transport (stdlib only — no Ktor/supabase-kt dependency).
 *
 * [totalTimeoutMs] is a deadline for the WHOLE request, not per read:
 * readTimeout alone only bounds the gap between bytes, so a broken or
 * hostile endpoint dripping one byte just inside readTimeout would keep
 * the IO thread (and the waiting UI) hanging practically forever. The
 * deadline is checked inside the read loop and aborts the request.
 */
class UrlConnectionTransport(
    private val totalTimeoutMs: Long = DEFAULT_TOTAL_TIMEOUT_MS,
) : HttpTransport {
    override fun request(method: String, url: String, headers: Map<String, String>, body: String?): HttpResponse {
        val deadlineNanos = System.nanoTime() + totalTimeoutMs * 1_000_000L
        fun remainingMs(): Long = (deadlineNanos - System.nanoTime()) / 1_000_000L
        fun checkDeadline() {
            if (remainingMs() <= 0) {
                throw java.net.SocketTimeoutException(
                    "total request timeout after ${totalTimeoutMs}ms",
                )
            }
        }
        val conn = URL(url).openConnection() as HttpURLConnection
        return try {
            conn.requestMethod = method
            conn.connectTimeout = minOf(30_000L, totalTimeoutMs).toInt()
            conn.readTimeout = minOf(30_000L, totalTimeoutMs).toInt()
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            if (body != null) {
                conn.doOutput = true
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            checkDeadline()
            val status = conn.responseCode
            checkDeadline()
            val stream = if (status < HttpURLConnection.HTTP_BAD_REQUEST) conn.inputStream else conn.errorStream
            // Bounded read: a hostile/broken endpoint must not OOM the app
            // with an unbounded body, and the total deadline above bounds
            // how long it may take. Every real payload here is far
            // below the cap (rooms/matches/leaderboard/update list).
            val bytes = stream?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (total <= MAX_BODY_BYTES) {
                    checkDeadline()
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    out.write(buffer, 0, read)
                }
                checkDeadline()
                out.toByteArray()
            } ?: ByteArray(0)
            if (bytes.size > MAX_BODY_BYTES) {
                HttpResponse(0, "response too large")
            } else {
                HttpResponse(status, String(bytes, Charsets.UTF_8))
            }
        } catch (e: Exception) {
            // IOException (offline/timeout/TLS) and any runtime failure of
            // the socket layer alike: the data layer's contract is a
            // failure value (status 0), never a throw into the UI.
            HttpResponse(0, e.message ?: "network error")
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        const val MAX_BODY_BYTES = 4 * 1024 * 1024
        const val DEFAULT_TOTAL_TIMEOUT_MS = 60_000L
    }
}

/**
 * Supabase project (SPEC §5.2, SCHEMA.md). The URL and the publishable
 * (anon) key are PUBLIC values taken verbatim from `repo-web/config.js`
 * (the file itself says the key is safe in client code); RLS protects the
 * data. No `service_role` key exists anywhere in this app.
 */
object SupabaseConfig {
    const val URL = "https://jobugefmtkuoboyfhmjq.supabase.co"
    const val ANON_KEY = "sb_publishable_fCm0hrbTChfCF62fve3JNw_n2EhY0DE"

    /**
     * Google sign-in enabled by Ali's decision (2026-12-31). The OAuth
     * flow was already built behind this flag; the profile screen now
     * shows the button and guest/anonymous play remains available.
     */
    const val GOOGLE_SIGN_IN_ENABLED = true

    /**
     * Deep-link callback for Supabase OAuth (SPEC §5.3). Must match the
     * redirect URL registered in the Supabase dashboard exactly:
     * sibaqalmaalumat://auth/callback (verified live 2026-12-31).
     */
    const val AUTH_CALLBACK = "sibaqalmaalumat://auth/callback"
}
