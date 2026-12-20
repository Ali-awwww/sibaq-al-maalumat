package com.sibaqalmaalumat.app

import com.sibaqalmaalumat.app.data.remote.HttpResponse
import com.sibaqalmaalumat.app.data.remote.HttpTransport
import com.sibaqalmaalumat.app.data.remote.UpdateChecker
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Konan defect at 728df7a: firstLineShort truncated the update notes
 * with take(120) in UTF-16 units, so a first line of 119 chars plus an
 * emoji (a surrogate pair) kept only the high surrogate — an orphan
 * half-emoji that renders as a box in the update banner.
 *
 * Fix: truncate on grapheme-cluster boundaries (BreakIterator), so an
 * emoji at the boundary is kept whole or dropped whole, never halved.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KonanUpdateNotesEmoji20261220Test {

    private val trophy = "\uD83C\uDFC6" // 🏆, one grapheme, two UTF-16 units

    private fun notesFor(body: String): String {
        val item = JSONObject()
            .put("repo", "sibaq-al-maalumat")
            .put("tag", "v1.0.27")
            .put("body", body)
            .put(
                "apkUrl",
                "https://github.com/Ali-awwww/sibaq-al-maalumat/releases/download/" +
                    "v1.0.27/sibaq-al-maalumat-v1.0.27.apk",
            )
        val json = JSONObject().put("apps", JSONArray().put(item)).toString()
        val checker = UpdateChecker(object : HttpTransport {
            override fun request(
                method: String,
                url: String,
                headers: Map<String, String>,
                body: String?,
            ): HttpResponse = HttpResponse(200, "{}")
        })
        val info = checker.parseLatest(json)
        assertNotNull(info)
        return info!!.notes
    }

    private fun assertNoOrphanSurrogate(text: String) {
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c.isHighSurrogate()) {
                assertFalse("orphan high surrogate at $i", i + 1 >= text.length)
                assertFalse("high surrogate not paired at $i", !text[i + 1].isLowSurrogate())
                i += 2
            } else {
                assertFalse("orphan low surrogate at $i", c.isLowSurrogate())
                i += 1
            }
        }
    }

    @Test fun `119 chars plus emoji plus more keeps the emoji whole`() {
        val notes = notesFor("a".repeat(119) + trophy + " بقية الملاحظة الطويلة")
        assertEquals("a".repeat(119) + trophy + "…", notes)
        assertNoOrphanSurrogate(notes)
    }

    @Test fun `119 chars plus emoji at end of line stays intact without ellipsis`() {
        val line = "a".repeat(119) + trophy
        val notes = notesFor(line)
        assertEquals(line, notes)
        assertNoOrphanSurrogate(notes)
    }

    @Test fun `emoji past the limit is dropped whole not halved`() {
        val notes = notesFor("a".repeat(120) + trophy + " بقية")
        assertEquals("a".repeat(120) + "…", notes)
        assertNoOrphanSurrogate(notes)
    }

    @Test fun `combining mark at the boundary is not split from its base`() {
        val accented = "e\u0301" // e + combining acute, one grapheme
        val notes = notesFor("a".repeat(119) + accented + " بقية")
        assertEquals("a".repeat(119) + accented + "…", notes)
    }

    @Test fun `plain long line still truncates at 120 with ellipsis`() {
        assertEquals("a".repeat(120) + "…", notesFor("a".repeat(200)))
        assertEquals("قصيرة", notesFor("قصيرة\nسطر ثانٍ"))
    }
}
