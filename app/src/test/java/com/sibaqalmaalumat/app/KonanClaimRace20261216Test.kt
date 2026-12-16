package com.sibaqalmaalumat.app

import android.content.Context
import android.os.Looper
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.sibaqalmaalumat.app.data.local.QuestStateEntity
import com.sibaqalmaalumat.app.data.local.SibaqDatabase
import com.sibaqalmaalumat.app.data.local.TokenCipher
import com.sibaqalmaalumat.app.data.repository.ProfileRepository
import com.sibaqalmaalumat.app.data.repository.QuestRepository
import com.sibaqalmaalumat.app.ui.home.QuestsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.time.LocalDate

/**
 * Konan defect 2026-12-16: daily quest claim and streak bonus grant XP
 * twice on a double tap. QuestRepository.claim / claimStreakBonus were
 * read-then-write with no atomicity, and QuestsViewModel had no busy
 * guard, so two fast taps both read claimed=false and both granted.
 * Concurrent claims must grant exactly once.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KonanClaimRace20261216Test {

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

    @Test fun `concurrent quest claims grant XP exactly once`() = runBlocking {
        val db = SibaqDatabase.inMemory(context)
        val quests = QuestRepository(db)
        val date = "2026-12-16"
        // play-race complete (target 1, reward 30), not yet claimed.
        db.questDao().upsert(QuestStateEntity(date, "play-race", progress = 1, claimed = false))

        val grants = (1..32).map {
            async(Dispatchers.Default) { quests.claim(date, "play-race") }
        }.awaitAll()

        assertEquals("exactly one claim may grant", 1, grants.count { it != null })
        assertEquals("XP granted exactly once", 30, grants.filterNotNull().sum())
        // A later sequential claim still grants nothing.
        assertEquals(null, quests.claim(date, "play-race"))
        db.close()
    }

    @Test fun `concurrent streak bonus claims grant XP exactly once`() = runBlocking {
        val db = SibaqDatabase.inMemory(context)
        val quests = QuestRepository(db)
        val date = "2026-12-16"

        // streakDays = 3 -> bonus 45. No streak-bonus row exists yet:
        // the insert path must be race-safe too, not only the update.
        val grants = (1..32).map {
            async(Dispatchers.Default) { quests.claimStreakBonus(date, streakDays = 3) }
        }.awaitAll()

        assertEquals("exactly one claim may grant", 1, grants.count { it != null })
        assertEquals("XP granted exactly once", 45, grants.filterNotNull().sum())
        assertEquals(null, quests.claimStreakBonus(date, streakDays = 3))
        db.close()
    }

    @Test fun `incomplete quest claim grants nothing`() = runBlocking {
        val db = SibaqDatabase.inMemory(context)
        val quests = QuestRepository(db)
        val date = "2026-12-16"
        db.questDao().upsert(QuestStateEntity(date, "correct-10", progress = 4, claimed = false))
        assertEquals(null, quests.claim(date, "correct-10"))
        assertEquals(null, quests.claim(date, "daily")) // no row at all
        assertEquals(null, quests.claimStreakBonus(date, streakDays = 0))
        db.close()
    }

    @Test fun `quest double tap in view model grants XP once`() {
        val db = SibaqDatabase.inMemory(context)
        val quests = QuestRepository(db)
        val profiles = ProfileRepository(db)
        val today = LocalDate.now().toString()
        runBlocking {
            db.questDao().upsert(QuestStateEntity(today, "play-race", progress = 1, claimed = false))
        }
        val vm = QuestsViewModel(quests, profiles, isolated.create(FakeCipher()))

        vm.claim("play-race")
        vm.claim("play-race") // second tap in the same frame

        repeat(30) {
            Thread.sleep(100)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        }
        runBlocking {
            assertEquals("XP granted exactly once", 30, profiles.get().xp)
        }
        db.close()
    }
}
