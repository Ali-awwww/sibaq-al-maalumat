package com.sibaqalmaalumat.app

import com.sibaqalmaalumat.app.domain.usecase.UpdateCheck
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v1.0.5 (Konan review): the update apkUrl from /api/latest is untrusted
 * input. Only this repo's own GitHub release downloads may be offered or
 * opened as an update.
 */
class Cycle105Test {

    private val good =
        "https://github.com/Ali-awwww/sibaq-al-maalumat/releases/download/v1.0.5/sibaq-al-maalumat-v1.0.5.apk"

    @Test fun `own release apk url is trusted`() {
        assertTrue(UpdateCheck.isTrustedApkUrl(good))
    }

    @Test fun `foreign and look-alike urls are rejected`() {
        assertFalse(UpdateCheck.isTrustedApkUrl(null))
        assertFalse(UpdateCheck.isTrustedApkUrl(""))
        // Plain http.
        assertFalse(UpdateCheck.isTrustedApkUrl(good.replace("https://", "http://")))
        // Look-alike host.
        assertFalse(
            UpdateCheck.isTrustedApkUrl(
                "https://github.com.evil.com/Ali-awwww/sibaq-al-maalumat/releases/download/v1.0.5/x.apk"
            )
        )
        // Userinfo trick: real host is evil.com.
        assertFalse(
            UpdateCheck.isTrustedApkUrl(
                "https://github.com@evil.com/Ali-awwww/sibaq-al-maalumat/releases/download/v1.0.5/x.apk"
            )
        )
        // Another repo / another owner on the real host.
        assertFalse(
            UpdateCheck.isTrustedApkUrl(
                "https://github.com/Ali-awwww/other-app/releases/download/v1.0.5/x.apk"
            )
        )
        assertFalse(
            UpdateCheck.isTrustedApkUrl(
                "https://github.com/someone-else/sibaq-al-maalumat/releases/download/v1.0.5/x.apk"
            )
        )
        // Not a release download.
        assertFalse(
            UpdateCheck.isTrustedApkUrl(
                "https://github.com/Ali-awwww/sibaq-al-maalumat/releases/tag/v1.0.5"
            )
        )
        // Not an apk, query/fragment smuggling, dot segments, whitespace.
        assertFalse(UpdateCheck.isTrustedApkUrl(good.replace(".apk", ".zip")))
        assertFalse(UpdateCheck.isTrustedApkUrl("$good?x=1"))
        assertFalse(UpdateCheck.isTrustedApkUrl("$good#x"))
        assertFalse(
            UpdateCheck.isTrustedApkUrl(
                "https://github.com/Ali-awwww/sibaq-al-maalumat/releases/download/../x.apk"
            )
        )
        assertFalse(UpdateCheck.isTrustedApkUrl(" $good extra"))
        assertFalse(
            UpdateCheck.isTrustedApkUrl(
                "https://github.com/Ali-awwww/sibaq-al-maalumat/releases/download/x.apk"
            )
        )
    }
}
