package com.sibaqalmaalumat.app

import com.sibaqalmaalumat.app.data.local.BankLoader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/**
 * Bank-update guard (حزمة E, PUBLISHING.md § تحديث بنك الأسئلة):
 * installed apps receive a new bundled bank ONLY when BANK_VERSION
 * rises. If either JSON asset changed, this test fails and prints the
 * hashes to paste into BankLoader together with the version bump —
 * so a bank edit can never ship silently to fresh installs only.
 */
class BankVersionTest {

    private fun sha256_16(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(file.readBytes())
        return digest.joinToString("") { "%02x".format(it) }.take(16)
    }

    private fun asset(name: String): File {
        // Unit-test working directory is the app module dir.
        val candidates = listOf(
            File("src/main/assets/$name"),
            File("app/src/main/assets/$name"),
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("asset $name not found from ${File(".").absolutePath}")
    }

    @Test
    fun `bundled bank hashes match BankLoader constants`() {
        val questions = sha256_16(asset("questions.json"))
        val hifz = sha256_16(asset("hifz_questions.json"))
        assertEquals(
            "questions.json changed: bump BANK_VERSION in BankLoader and set " +
                "QUESTIONS_SHA256_16 = \"$questions\" (see PUBLISHING.md)",
            BankLoader.QUESTIONS_SHA256_16,
            questions,
        )
        assertEquals(
            "hifz_questions.json changed: bump BANK_VERSION in BankLoader and set " +
                "HIFZ_SHA256_16 = \"$hifz\" (see PUBLISHING.md)",
            BankLoader.HIFZ_SHA256_16,
            hifz,
        )
        assertTrue("BANK_VERSION must be positive", BankLoader.BANK_VERSION >= 1)
    }
}
