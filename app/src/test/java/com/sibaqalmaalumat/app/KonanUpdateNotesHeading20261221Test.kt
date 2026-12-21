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
 * Konan defect at efd4fb3 (v1.0.27): firstLineShort took the first
 * non-blank line of the release body verbatim, and real release bodies
 * (v1.0.25-v1.0.27) open with the Markdown heading "## ما الجديد في vX",
 * so the update card showed that heading with literal "##" markers,
 * repeating the version instead of the first actual news.
 *
 * Fix: skip Markdown heading lines and show the first content line
 * (list bullet stripped); a heading-only body shows the heading text
 * without markers.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KonanUpdateNotesHeading20261221Test {

    private fun notesFor(body: String): String {
        val item = JSONObject()
            .put("repo", "sibaq-al-maalumat")
            .put("tag", "v1.0.28")
            .put("body", body)
            .put(
                "apkUrl",
                "https://github.com/Ali-awwww/sibaq-al-maalumat/releases/download/" +
                    "v1.0.28/sibaq-al-maalumat-v1.0.28.apk",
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

    @Test fun `markdown heading is skipped for first news line`() {
        val notes = notesFor(
            "## ما الجديد في v1.0.28\n\n- سطر الخبر الأول الفعلي.\n- سطر ثانٍ.",
        )
        assertEquals("سطر الخبر الأول الفعلي.", notes)
        assertFalse(notes.contains("#"))
    }

    @Test fun `heading levels and blank lines before heading are handled`() {
        assertEquals("خبر", notesFor("\n\n# عنوان\n\nخبر"))
        assertEquals("خبر", notesFor("### عنوان فرعي\nخبر"))
        assertEquals("خبر", notesFor("##ما الجديد\nخبر"))
    }

    @Test fun `heading only body shows heading text without markers`() {
        val notes = notesFor("## ما الجديد في v1.0.28")
        assertEquals("ما الجديد في v1.0.28", notes)
        assertFalse(notes.contains("#"))
    }

    @Test fun `plain first line is unchanged`() {
        assertEquals("قصيرة", notesFor("قصيرة\nسطر ثانٍ"))
        assertEquals("", notesFor(""))
        assertEquals("", notesFor("\n\n"))
    }
}
