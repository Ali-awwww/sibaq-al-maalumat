package com.sibaqalmaalumat.app.data.remote

import com.sibaqalmaalumat.app.domain.usecase.UpdateCheck
import java.text.BreakIterator
import org.json.JSONArray
import org.json.JSONObject

/** The latest published info for this app, or null when unknown. */
data class LatestInfo(
    val version: String,
    val apkUrl: String,
    val notes: String,
)

/**
 * Daily update check (SPEC §4.14, ported from repo-web/update-check.js):
 * GET the showcase /api/latest (30 s timeout), find the item whose
 * `repo` is this app, return its tag + apkUrl + first body line.
 * Any failure returns null and never stops the game — the check fails
 * silently, exactly like the web version.
 */
class UpdateChecker(private val transport: HttpTransport) {

    suspend fun fetchLatest(): LatestInfo? {
        return try {
            val response = transport.requestAsync("GET", UpdateCheck.API_URL, emptyMap(), null)
            if (response.status !in 200..299) return null
            parseLatest(response.body)
        } catch (_: Exception) {
            null
        }
    }

    /** Lenient parse: the API has returned `latest` as an array, an object, or `apps`. */
    fun parseLatest(body: String): LatestInfo? {
        return try {
            val root = JSONObject(body)
            val items = collectItems(root) ?: return null
            val item = items.firstOrNull { it.optString("repo") == UpdateCheck.REPO } ?: return null
            val tag = item.optString("tag", "").trim()
            val apkUrl = item.optString("apkUrl", "").trim()
            // Untrusted input: only this repo's own GitHub release APKs
            // may ever be offered as an update (v1.0.5, Konan review),
            // and the APK URL's tag segment must be exactly this tag —
            // a forged response pairing a new label with another
            // release's APK is rejected (Konan 2026-12-16).
            if (tag.isEmpty() || !UpdateCheck.apkUrlTagMatches(apkUrl, tag)) return null
            LatestInfo(
                version = tag.removePrefix("v").removePrefix("V"),
                apkUrl = apkUrl,
                notes = firstLineShort(item.optString("body", "")),
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun collectItems(root: JSONObject): List<JSONObject>? {
        // Live shape (verified 2026-12-14): `latest` is a SINGLE object —
        // the most recently released app overall — and `apps` is the full
        // list. The old first-match-wins collection returned [latest] and
        // never looked at `apps`, so this app was found only when it
        // happened to be the newest release of all apps. Collect every
        // candidate from every known shape and let the repo match decide.
        val items = mutableListOf<JSONObject>()
        root.optJSONArray("latest")?.let { items += jsonArrayToList(it) }
        root.optJSONObject("latest")?.let { items += it }
        root.optJSONArray("apps")?.let { items += jsonArrayToList(it) }
        return items.ifEmpty { null }
    }

    private fun jsonArrayToList(array: JSONArray): List<JSONObject> =
        List(array.length()) { i -> array.optJSONObject(i) }.filterNotNull()

    private fun firstLineShort(body: String): String {
        // Release bodies open with a Markdown heading ("## ما الجديد في
        // vX"). Showing it verbatim under "يوجد تحديث جديد X" leaked the
        // "##" markers and repeated the version instead of the first
        // actual news (Konan defect at efd4fb3). Skip heading lines and
        // show the first content line, with any list bullet stripped;
        // if the body is only a heading, show its text without markers.
        var headingFallback = ""
        var line = ""
        for (raw in body.lineSequence()) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) continue
            if (trimmed.startsWith("#")) {
                if (headingFallback.isEmpty()) {
                    headingFallback = trimmed.trimStart('#').trim()
                }
                continue
            }
            line = trimmed.removePrefix("- ").removePrefix("* ")
                .removePrefix("+ ").trim()
            break
        }
        if (line.isEmpty()) line = headingFallback
        // Truncate on grapheme-cluster boundaries, never by UTF-16 unit:
        // take(120) on a line of 119 chars + an emoji kept only the
        // emoji's high surrogate, which rendered as a box in the update
        // banner (Konan defect at 728df7a). 120 graphemes max, then "…".
        val boundaries = BreakIterator.getCharacterInstance()
        boundaries.setText(line)
        var end = 0
        repeat(120) {
            val next = boundaries.next()
            if (next == BreakIterator.DONE) return line
            end = next
        }
        return if (boundaries.next() == BreakIterator.DONE) line
        else line.substring(0, end) + "…"
    }
}
