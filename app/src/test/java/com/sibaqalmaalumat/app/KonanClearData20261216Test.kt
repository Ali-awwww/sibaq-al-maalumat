package com.sibaqalmaalumat.app

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.sibaqalmaalumat.app.data.local.RaceHistoryEntity
import com.sibaqalmaalumat.app.data.local.SibaqDatabase
import com.sibaqalmaalumat.app.data.local.TokenCipher
import com.sibaqalmaalumat.app.data.repository.ProfileRepository
import com.sibaqalmaalumat.app.domain.model.Profile
import com.sibaqalmaalumat.app.ui.settings.SettingsViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/**
 * Konan defect 2026-12-16 (at ab8d12f7e3): «مسح بيانات اللعب
 * المحلية» saved a fresh Profile(), wiping language/theme/sound/
 * haptics/kids mode/name/avatar/companion despite the dialog
 * promising settings stay, left the SettingsStore mirror
 * inconsistent, and never deleted race_history.
 *
 * Fix: clearPlayData zeroes play fields only, deletes race_history,
 * and the settings view-model re-mirrors the preserved settings.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KonanClearData20261216Test {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val isolated = IsolatedSettingsStore(context)

    private class FakeCipher : TokenCipher {
        override fun encrypt(plaintext: String): String =
            TokenCipher.PREFIX + Base64.encodeToString(
                plaintext.reversed().toByteArray(), Base64.NO_WRAP,
            )
        override fun decrypt(stored: String): String? =
            if (!isEncrypted(stored)) null else String(
                Base64.decode(stored.removePrefix(TokenCipher.PREFIX), Base64.NO_WRAP),
            ).reversed()
    }

    @After fun tearDown() = isolated.close()

    @Test fun `clear zeroes play fields, keeps settings and identity, empties history`() =
        runBlocking {
            val db = SibaqDatabase.inMemory(context)
            val profiles = ProfileRepository(db)
            val settings = isolated.create(FakeCipher())
            profiles.save(
                Profile(
                    name = "علي", isGuest = false,
                    wins = 9, games = 20, totalAnswered = 200, totalCorrect = 150,
                    bestStreak = 12, bestSurvivalStreak = 8,
                    bestTimeTrial60 = 15, bestTimeTrial120 = 25,
                    xp = 4321, achievements = setOf("first_win", "streak_10"),
                    googleEmail = "player@example.com", googleName = "Ali",
                    avatarId = "falcon", companionId = "noor",
                    soundFx = false, music = true, haptics = false,
                    kidsMode = true, language = "en", theme = "light",
                    rating = 1500,
                ),
            )
            repeat(3) { i ->
                db.raceHistoryDao().insert(
                    RaceHistoryEntity(
                        date = 1_700_000_000_000L + i, mode = "training",
                        score = 80, correct = 8, total = 10, won = true,
                        opponentName = "",
                    ),
                )
            }
            assertEquals(3, db.raceHistoryDao().count())

            val vm = SettingsViewModel(settings, profiles)
            var done = false
            vm.clearLocalData { done = true }
            withTimeout(10_000) {
                while (!done) {
                    ShadowLooper.idleMainLooper()
                    delay(10)
                }
            }

            val p = profiles.get()
            // Play fields zeroed.
            assertEquals(0, p.wins)
            assertEquals(0, p.games)
            assertEquals(0, p.totalAnswered)
            assertEquals(0, p.totalCorrect)
            assertEquals(0, p.bestStreak)
            assertEquals(0, p.bestSurvivalStreak)
            assertEquals(0, p.bestTimeTrial60)
            assertEquals(0, p.bestTimeTrial120)
            assertEquals(0, p.xp)
            assertTrue(p.achievements.isEmpty())
            assertEquals(1200, p.rating)
            // Identity preserved.
            assertEquals("علي", p.name)
            assertFalse(p.isGuest)
            assertEquals("player@example.com", p.googleEmail)
            assertEquals("Ali", p.googleName)
            assertEquals("falcon", p.avatarId)
            assertEquals("noor", p.companionId)
            // Settings preserved in the profile...
            assertEquals("en", p.language)
            assertEquals("light", p.theme)
            assertFalse(p.soundFx)
            assertTrue(p.music)
            assertFalse(p.haptics)
            assertTrue(p.kidsMode)
            // ...and consistent in the SettingsStore mirror.
            assertEquals("en", settings.language.first())
            assertEquals("light", settings.theme.first())
            assertEquals("en", vm.ui.value.language)
            assertEquals("light", vm.ui.value.theme)
            // History actually deleted.
            assertEquals(0, db.raceHistoryDao().count())
            assertTrue(db.raceHistoryDao().recent().isEmpty())
        }
}
