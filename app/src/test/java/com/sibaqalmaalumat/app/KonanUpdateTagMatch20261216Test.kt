package com.sibaqalmaalumat.app

import com.sibaqalmaalumat.app.data.remote.HttpResponse
import com.sibaqalmaalumat.app.data.remote.HttpTransport
import com.sibaqalmaalumat.app.data.remote.UpdateChecker
import com.sibaqalmaalumat.app.domain.usecase.UpdateCheck
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Konan defect 2026-12-16 (at 42a96f6f52, still present in v1.0.9
 * 5a6dc33): the update card trusted any APK URL under this repo's
 * release-download prefix, even when the URL's tag segment differed
 * from the advertised tag — a forged /api/latest response could label
 * an old (or attacker-chosen) release APK as the newest version.
 *
 * Fix: parseLatest rejects unless the URL tag segment equals the tag
 * exactly (UpdateCheck.apkUrlTagMatches).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KonanUpdateTagMatch20261216Test {

    private val prefix =
        "https://github.com/Ali-awwww/sibaq-al-maalumat/releases/download/"

    private fun body(tag: String, apkUrl: String): String = """
        {"ok": true, "apps": [
          {"repo": "sibaq-al-maalumat", "tag": "$tag", "body": "جديد",
           "apkUrl": "$apkUrl"}
        ]}
    """.trimIndent()

    private fun checker(): UpdateChecker =
        UpdateChecker(object : HttpTransport {
            override fun request(
                method: String,
                url: String,
                headers: Map<String, String>,
                body: String?,
            ): HttpResponse = HttpResponse(200, "{}")
        })

    @Test fun `matching tag segment is accepted`() {
        val url = prefix + "v1.0.10/sibaq-al-maalumat-v1.0.10.apk"
        assertTrue(UpdateCheck.apkUrlTagMatches(url, "v1.0.10"))
        val info = checker().parseLatest(body("v1.0.10", url))
        assertNotNull(info)
        assertEquals("1.0.10", info!!.version)
        assertEquals(url, info.apkUrl)
    }

    @Test fun `mismatched tag segment is rejected`() {
        // New label, old release APK.
        val url = prefix + "v1.0.7/sibaq-al-maalumat-v1.0.7.apk"
        assertFalse(UpdateCheck.apkUrlTagMatches(url, "v1.0.10"))
        assertNull(checker().parseLatest(body("v1.0.10", url)))
    }

    @Test fun `v prefix difference is a mismatch`() {
        val url = prefix + "v1.0.10/app.apk"
        assertFalse(UpdateCheck.apkUrlTagMatches(url, "1.0.10"))
        assertNull(checker().parseLatest(body("1.0.10", url)))
        val bare = prefix + "1.0.10/app.apk"
        assertFalse(UpdateCheck.apkUrlTagMatches(bare, "v1.0.10"))
        assertNull(checker().parseLatest(body("v1.0.10", bare)))
    }

    @Test fun `untrusted url never matches even with equal tag text`() {
        val evil = "https://github.com/evil/sibaq-al-maalumat/releases/download/v1.0.10/app.apk"
        assertFalse(UpdateCheck.apkUrlTagMatches(evil, "v1.0.10"))
        assertNull(checker().parseLatest(body("v1.0.10", evil)))
        assertFalse(UpdateCheck.apkUrlTagMatches(null, "v1.0.10"))
        assertFalse(UpdateCheck.apkUrlTagMatches(prefix + "v1.0.10/app.apk", null))
        assertFalse(UpdateCheck.apkUrlTagMatches(prefix + "v1.0.10/app.apk", ""))
    }
}
