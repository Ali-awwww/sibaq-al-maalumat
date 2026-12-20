package com.sibaqalmaalumat.app

import android.content.Context
import android.os.Looper
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.test.core.app.ApplicationProvider
import com.sibaqalmaalumat.app.data.local.SettingsStore
import com.sibaqalmaalumat.app.data.local.SibaqDatabase
import com.sibaqalmaalumat.app.data.local.TokenCipher
import com.sibaqalmaalumat.app.data.repository.PowerRepository
import com.sibaqalmaalumat.app.data.repository.ProfileRepository
import com.sibaqalmaalumat.app.domain.usecase.WheelRules
import com.sibaqalmaalumat.app.ui.home.WheelViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.IOException
import java.time.LocalDate

/**
 * Konan defect 2026-12-20 (at f5aea5ec9a): the wheel granted its
 * prize BEFORE writing the spin date, and its catch rethrew inside
 * viewModelScope — a failed date write crashed the app and left the
 * day unclaimed, so a restart re-granted the same date-seeded prize.
 * The day is now claimed atomically before any grant, and failures
 * surface as an error message instead of a crash or a second grant.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KonanWheelClaimAtomic20261220Test {

    private class FakeCipher : TokenCipher {
        override fun encrypt(plaintext: String): String = TokenCipher.PREFIX + plaintext
        override fun decrypt(stored: String): String? =
            stored.removePrefix(TokenCipher.PREFIX).takeIf { isEncrypted(stored) }
    }

    /** A settings DataStore whose every write fails, reads stay empty. */
    private class FailingWriteDataStore : DataStore<Preferences> {
        override val data: Flow<Preferences> = flowOf(emptyPreferences())
        override suspend fun updateData(
            transform: suspend (t: Preferences) -> Preferences,
        ): Preferences = throw IOException("simulated date-write failure")
    }

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val isolated = IsolatedSettingsStore(context)

    @After fun tearDown() = isolated.close()

    private fun settleUntil(condition: () -> Boolean) {
        var waited = 0
        while (!condition() && waited < 100) {
            Thread.sleep(100)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            waited++
        }
        // Let any stray coroutine settle before counting grants.
        repeat(5) {
            Thread.sleep(100)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private fun todaySegment(): WheelRules.Segment {
        val today = LocalDate.now()
        return WheelRules.spin(today.year * 10000 + today.monthValue * 100 + today.dayOfMonth)
    }

    @Test fun `date write failure grants nothing, shows error, allows retry, never crashes`() {
        val db = SibaqDatabase.inMemory(context)
        val profiles = ProfileRepository(db)
        val powers = PowerRepository(db)
        val failing = FailingWriteDataStore()
        val settings = SettingsStore(context, FakeCipher(), failing, failing)
        val vm = WheelViewModel(settings, powers, profiles)
        val segment = todaySegment()

        // If the old rethrow were still there, this spin would crash the
        // test process instead of completing with an error message.
        vm.spin()
        settleUntil { vm.errorText.value != null && vm.canSpin.value }

        assertNull("no prize may be shown when the claim write failed", vm.spun.value)
        assertNotNull("failure must be reported, not thrown", vm.errorText.value)
        assertTrue("unclaimed day stays retryable", vm.canSpin.value)
        runBlocking {
            assertEquals("no XP granted", 0, profiles.get().xp)
            val powerCount = segment.power?.let { powers.inventory()[it] ?: 0 } ?: 0
            assertEquals("no power granted", 0, powerCount)
        }

        // A retry hits the same failing write: still no grant, no crash.
        vm.spin()
        settleUntil { vm.errorText.value != null && vm.canSpin.value }
        assertNull(vm.spun.value)
        runBlocking {
            assertEquals("retry grants no XP either", 0, profiles.get().xp)
            val powerCount = segment.power?.let { powers.inventory()[it] ?: 0 } ?: 0
            assertEquals("retry grants no power either", 0, powerCount)
        }
        db.close()
    }

    @Test fun `wheel date claim is atomic - only the first caller wins`() {
        val settings = isolated.create(FakeCipher())
        val today = LocalDate.now().toString()
        runBlocking {
            assertTrue(settings.claimWheelDate(today))
            assertFalse("second claim of the same day must lose", settings.claimWheelDate(today))
            assertEquals(today, settings.getLastWheelDate())
        }
    }

    @Test fun `restart after a successful spin does not grant the prize again`() {
        val db = SibaqDatabase.inMemory(context)
        val profiles = ProfileRepository(db)
        val powers = PowerRepository(db)
        val settings = isolated.create(FakeCipher())
        val segment = todaySegment()

        val first = WheelViewModel(settings, powers, profiles)
        first.spin()
        settleUntil { first.spun.value != null }
        assertEquals(segment, first.spun.value)

        // A fresh ViewModel over the same store stands in for a restart:
        // the claimed date must block a second grant of the same seed.
        val restarted = WheelViewModel(settings, powers, profiles)
        settleUntil { !restarted.canSpin.value }
        restarted.spin()
        // Give a buggy second grant time to land before asserting none did.
        repeat(15) {
            Thread.sleep(100)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        }
        assertNull("restarted wheel must not spin again today", restarted.spun.value)
        assertFalse(restarted.canSpin.value)

        runBlocking {
            assertEquals("XP granted exactly once across restart", segment.xp, profiles.get().xp)
            val powerCount = segment.power?.let { powers.inventory()[it] ?: 0 } ?: 0
            assertEquals(
                "power granted exactly once across restart",
                if (segment.power != null) 1 else 0,
                powerCount,
            )
        }
        db.close()
    }
}
