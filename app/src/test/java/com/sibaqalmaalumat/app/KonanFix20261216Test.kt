package com.sibaqalmaalumat.app

import android.content.Context
import android.content.Intent
import android.os.Looper
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.sibaqalmaalumat.app.data.local.SibaqDatabase
import com.sibaqalmaalumat.app.data.local.TokenCipher
import com.sibaqalmaalumat.app.data.repository.PowerRepository
import com.sibaqalmaalumat.app.data.repository.ProfileRepository
import com.sibaqalmaalumat.app.domain.usecase.WheelRules
import com.sibaqalmaalumat.app.ui.home.WheelViewModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.time.LocalDate

/**
 * Konan defects 2026-12-16 (at 42a96f6f52):
 * 1. Invite deep link ignored while the app is already running
 *    (singleTask + no onNewIntent).
 * 2. Daily wheel grants twice on a double tap (no busy guard).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KonanFix20261216Test {

    private class FakeCipher : TokenCipher {
        override fun encrypt(plaintext: String): String =
            TokenCipher.PREFIX + Base64.encodeToString(
                plaintext.reversed().toByteArray(Charsets.UTF_8), Base64.NO_WRAP,
            )

        override fun decrypt(stored: String): String? =
            if (!isEncrypted(stored)) null else String(
                Base64.decode(stored.removePrefix(TokenCipher.PREFIX), Base64.NO_WRAP),
                Charsets.UTF_8,
            ).reversed()
    }

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val isolated = IsolatedSettingsStore(context)

    @After fun tearDown() = isolated.close()

    @Test fun `main activity re-handles deep links while running`() {
        // singleTask delivers a warm deep link via onNewIntent, never a
        // second onCreate: MainActivity must override it.
        val declared = MainActivity::class.java.declaredMethods.any {
            it.name == "onNewIntent" &&
                it.parameterTypes.contentEquals(arrayOf(Intent::class.java))
        }
        assertTrue("MainActivity must override onNewIntent(Intent)", declared)
    }

    @Test fun `warm invite link publishes a join request`() {
        val inbox = DeepLinkInbox()
        // Cold start link.
        assertEquals(null, inbox.handle(android.net.Uri.parse("sibaqalmaalumat://room?code=ABC123")))
        assertEquals("ABC123", inbox.request?.joinCode)
        val firstNonce = inbox.request!!.nonce
        // Warm link while running, even the same code again: a new
        // request the NavGraph must handle, not a silently equal value.
        inbox.handle(android.net.Uri.parse("sibaqalmaalumat://room?code=ABC123"))
        assertEquals("ABC123", inbox.request?.joinCode)
        assertTrue(inbox.request!!.nonce > firstNonce)
        // A different room replaces the request.
        inbox.handle(android.net.Uri.parse("sibaqalmaalumat://room?code=XYZ789"))
        assertEquals("XYZ789", inbox.request?.joinCode)
    }

    @Test fun `warm ghost and auth links are handled too`() {
        val inbox = DeepLinkInbox()
        inbox.handle(android.net.Uri.parse("sibaqalmaalumat://ghost?d=payload"))
        assertEquals("payload", inbox.request?.ghostData)
        // Auth callback is returned for sign-in, warm or cold, and does
        // not clobber the pending UI request.
        val callback = "sibaqalmaalumat://auth-callback?state=s1"
        assertEquals(callback, inbox.handle(android.net.Uri.parse(callback)))
        // The redirect registered in the Supabase dashboard is
        // sibaqalmaalumat://auth/callback; it must finish sign-in too,
        // while a bare auth host without the callback path must not.
        val registered = "sibaqalmaalumat://auth/callback?state=s2"
        assertEquals(registered, inbox.handle(android.net.Uri.parse(registered)))
        assertEquals(null, inbox.handle(android.net.Uri.parse("sibaqalmaalumat://auth/other")))
        assertEquals("payload", inbox.request?.ghostData)
        // Unknown / null links change nothing.
        assertEquals(null, inbox.handle(null))
        assertEquals(null, inbox.handle(android.net.Uri.parse("sibaqalmaalumat://other")))
        assertEquals("payload", inbox.request?.ghostData)
    }

    @Test fun `wheel double tap grants once and disables immediately`() {
        val db = SibaqDatabase.inMemory(context)
        val profiles = ProfileRepository(db)
        val powers = PowerRepository(db)
        val vm = WheelViewModel(isolated.create(FakeCipher()), powers, profiles)

        val today = LocalDate.now()
        val segment = WheelRules.spin(
            today.year * 10000 + today.monthValue * 100 + today.dayOfMonth,
        )

        vm.spin()
        // The guard must close synchronously, before any suspension:
        // a second tap in the same frame must find the button disabled.
        assertFalse("canSpin must drop immediately on first tap", vm.canSpin.value)
        vm.spin()

        var waited = 0
        while (vm.spun.value == null && waited < 100) {
            Thread.sleep(100)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            waited++
        }
        // Let any second (buggy) coroutine settle before counting grants.
        repeat(10) {
            Thread.sleep(100)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        }

        assertEquals(segment, vm.spun.value)
        assertFalse(vm.canSpin.value)
        runBlocking {
            assertEquals("XP granted exactly once", segment.xp, profiles.get().xp)
            val powerCount = segment.power?.let { powers.inventory()[it] ?: 0 } ?: 0
            assertEquals(
                "power granted exactly once",
                if (segment.power != null) 1 else 0,
                powerCount,
            )
        }
        db.close()
    }
}
