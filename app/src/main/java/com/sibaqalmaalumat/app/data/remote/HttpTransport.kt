package com.sibaqalmaalumat.app.data.remote

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** One HTTP round-trip result. */
data class HttpResponse(val status: Int, val body: String)

/** Minimal HTTP transport so the Supabase client stays unit-testable. */
interface HttpTransport {
    fun request(method: String, url: String, headers: Map<String, String>, body: String?): HttpResponse
}

/** HttpURLConnection transport (stdlib only — no Ktor/supabase-kt dependency). */
class UrlConnectionTransport : HttpTransport {
    override fun request(method: String, url: String, headers: Map<String, String>, body: String?): HttpResponse {
        val conn = URL(url).openConnection() as HttpURLConnection
        return try {
            conn.requestMethod = method
            conn.connectTimeout = 30_000
            conn.readTimeout = 30_000
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            if (body != null) {
                conn.doOutput = true
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val status = conn.responseCode
            val stream = if (status < HttpURLConnection.HTTP_BAD_REQUEST) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.readText() ?: ""
            HttpResponse(status, text)
        } catch (e: IOException) {
            HttpResponse(0, e.message ?: "network error")
        } finally {
            conn.disconnect()
        }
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
     * Google sign-in stays HIDDEN until Ali decides the OAuth-publish
     * question (SPEC §2.3/D3, §10-1). The OAuth code exists behind this
     * flag; v1 ships guest/anonymous only. Never ship a broken Google
     * button.
     */
    const val GOOGLE_SIGN_IN_ENABLED = false

    /** Deep-link callback for Supabase OAuth (SPEC §5.3). */
    const val AUTH_CALLBACK = "sibaqalmaalumat://auth-callback"
}
