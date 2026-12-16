package com.sibaqalmaalumat.app

import android.content.Context
import android.os.Looper
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.sibaqalmaalumat.app.data.local.SibaqDatabase
import com.sibaqalmaalumat.app.data.local.TokenCipher
import com.sibaqalmaalumat.app.data.remote.HttpResponse
import com.sibaqalmaalumat.app.data.remote.HttpTransport
import com.sibaqalmaalumat.app.data.remote.SupabaseAuth
import com.sibaqalmaalumat.app.data.remote.SupabaseClient
import com.sibaqalmaalumat.app.data.repository.OnlineRepository
import com.sibaqalmaalumat.app.data.repository.PowerRepository
import com.sibaqalmaalumat.app.data.repository.ProfileRepository
import com.sibaqalmaalumat.app.data.repository.QuestionRepository
import com.sibaqalmaalumat.app.domain.scoring.Scoring
import com.sibaqalmaalumat.app.domain.usecase.WheelRules
import com.sibaqalmaalumat.app.ui.home.HomeViewModel
import com.sibaqalmaalumat.app.ui.home.WheelViewModel
import com.sibaqalmaalumat.app.ui.online.OnlineViewModel
import com.sibaqalmaalumat.app.ui.online.RandomState
import com.sibaqalmaalumat.app.ui.race.RaceViewModel
import com.sibaqalmaalumat.app.util.Haptics
import com.sibaqalmaalumat.app.util.Sounds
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
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Conan defects at 5a6dc33 (2026-12-16):
 * 1. Cancelling random search while «جارٍ البحث» did not stop the
 *    matchmaking coroutine — a Joined outcome landing after cancel
 *    started a race the user had abandoned.
 * 2. The daily gift could be granted twice: claimDailyGift had no
 *    busy guard, so a second claim (after rotation / leaving home
 *    reset the UI's remember flag) passed the same date check before
 *    the first claim wrote the date.
 * 3. Same shape in the daily spin wheel (Conan defect at 42a96f6):
 *    spin() had no busy guard and _canSpin flipped false only after
 *    the grant, so a double-tap granted the wheel prize twice.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CancelAndGiftGuardTest {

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

    private val isolated =
        IsolatedSettingsStore(ApplicationProvider.getApplicationContext())

    @After fun tearDown() = isolated.close()

    private fun pumpMain() {
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    private fun awaitTrue(what: String, timeoutMs: Long = 10_000, cond: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            pumpMain()
            if (cond()) return
            Thread.sleep(25)
        }
        throw AssertionError("timed out waiting for: $what")
    }

    /** Transport whose room search blocks until the test releases it. */
    private class GatedTransport : HttpTransport {
        val searchStarted = CountDownLatch(1)
        val releaseSearch = CountDownLatch(1)
        val claimAttempted = AtomicBoolean(false)
        val matchCreated = AtomicBoolean(false)

        override fun request(
            method: String, url: String, headers: Map<String, String>, body: String?,
        ): HttpResponse {
            val roomJson = """
                {"id":"room-1","code":"ABC123","host_id":"host-1","status":"waiting",
                 "mode":"random","max_players":2,"question_count":10,"question_seconds":15,
                 "match_seconds":null,"question_lang":"ar","created_at":"${Instant.now()}",
                 "claimed_by":null,"daily_challenge_date":null}
            """.trimIndent()
            return when {
                url.contains("/auth/v1/signup") -> HttpResponse(
                    200,
                    """{"access_token":"tok-1","refresh_token":"ref-1","user":{"id":"user-1"},"expires_in":3600}""",
                )
                method == "GET" && url.contains("/rooms?mode=eq.random") -> {
                    searchStarted.countDown()
                    // Hold the search open so the test can cancel mid-flight,
                    // then answer with a joinable room: without the fix this
                    // Joined outcome starts the cancelled race.
                    releaseSearch.await(15, TimeUnit.SECONDS)
                    HttpResponse(200, "[$roomJson]")
                }
                method == "PATCH" && url.contains("/rooms?id=eq.") -> {
                    claimAttempted.set(true)
                    HttpResponse(200, "[$roomJson]")
                }
                method == "POST" && url.endsWith("/matches") -> {
                    matchCreated.set(true)
                    HttpResponse(
                        201,
                        """[{"id":"match-1","room_id":"room-1","player1_id":"host-1","player2_id":"user-1",
                            "player1_score":0,"player2_score":0,"player1_question_index":0,
                            "player2_question_index":0,"status":"playing","winner_id":null,
                            "match_type":"random","question_ids":[1,2,3],"expires_at":null,
                            "challenge_date":null,"created_at":"${Instant.now()}"}]""",
                    )
                }
                else -> HttpResponse(200, "[]")
            }
        }
    }

    @Test
    fun `cancelling random search mid-flight never starts the race`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = SibaqDatabase.inMemory(context)
        val settings = isolated.create(FakeCipher())
        val transport = GatedTransport()
        val auth = SupabaseAuth(transport, settings)
        val online = OnlineRepository(
            auth, SupabaseClient(transport, auth), db, settings, ProfileRepository(db),
        )
        val raceVm = RaceViewModel(
            QuestionRepository(db), ProfileRepository(db),
            Sounds(context).also { it.enabled = false },
            Haptics(context).also { it.enabled = false },
            timersEnabled = false,
        )
        val vm = OnlineViewModel(online, QuestionRepository(db), raceVm)
        val raceReady = AtomicBoolean(false)

        vm.startRandomMatch { raceReady.set(true) }
        // Pump the paused main looper while waiting: viewModelScope runs
        // there, so a plain latch await would starve the search launch.
        awaitTrue("search reached the transport") {
            transport.searchStarted.count == 0L
        }
        pumpMain()
        assertTrue(vm.randomState.value is RandomState.Searching)

        vm.cancelWait()
        pumpMain()
        assertTrue(vm.randomState.value is RandomState.Idle)

        // The search now returns a joinable room — after the cancel.
        transport.releaseSearch.countDown()

        // Give any (buggy) continuation ample time to claim/start.
        val deadline = System.currentTimeMillis() + 2_000
        while (System.currentTimeMillis() < deadline) {
            pumpMain()
            Thread.sleep(25)
        }
        assertFalse("race must not start after cancel", raceReady.get())
        assertFalse("room must not be claimed after cancel", transport.claimAttempted.get())
        assertFalse("match must not be created after cancel", transport.matchCreated.get())
        assertTrue(vm.randomState.value is RandomState.Idle)
    }

    @Test
    fun `two concurrent daily gift claims grant exactly once`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = SibaqDatabase.inMemory(context)
        val settings = isolated.create(FakeCipher())
        val profiles = ProfileRepository(db)
        val powers = PowerRepository(db)
        val vm = HomeViewModel(
            profiles = profiles,
            settings = settings,
            powers = powers,
        )
        awaitTrue("home loaded with gift available") {
            !vm.ui.value.loading && vm.ui.value.giftAvailable
        }
        val xpBefore = runBlocking { profiles.get().xp }
        val powersBefore = runBlocking { powers.inventory().values.sum() }

        // Double-tap / rotation re-entry: two claims back to back while
        // the first is still in flight.
        vm.claimDailyGift()
        vm.claimDailyGift()

        awaitTrue("gift claimed") { vm.ui.value.giftResult != null }
        // Let any second (buggy) claim land before counting.
        val deadline = System.currentTimeMillis() + 1_500
        while (System.currentTimeMillis() < deadline) {
            pumpMain()
            Thread.sleep(25)
        }

        val xpAfter = runBlocking { profiles.get().xp }
        val powersAfter = runBlocking { powers.inventory().values.sum() }
        val xpGrants = (xpAfter - xpBefore) / Scoring.DAILY_ENTRY_GIFT_XP
        val powerGrants = powersAfter - powersBefore
        assertEquals(
            "exactly one grant (xp=$xpGrants, powers=$powerGrants)",
            1, xpGrants + powerGrants,
        )
        assertFalse(vm.ui.value.giftAvailable)
    }

    @Test
    fun `double tap on the daily wheel grants exactly once`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = SibaqDatabase.inMemory(context)
        val settings = isolated.create(FakeCipher())
        val profiles = ProfileRepository(db)
        val powers = PowerRepository(db)
        val vm = WheelViewModel(settings, powers, profiles)
        // Let the init refresh settle before spinning.
        val settle = System.currentTimeMillis() + 1_000
        while (System.currentTimeMillis() < settle) {
            pumpMain()
            Thread.sleep(25)
        }
        assertTrue(vm.canSpin.value)
        val xpBefore = runBlocking { profiles.get().xp }
        val powersBefore = runBlocking { powers.inventory().values.sum() }

        // Double-tap: two spins back to back while the first grant is
        // still in flight. canSpin must drop synchronously on the
        // first tap so the button disables at once.
        vm.spin()
        assertFalse("canSpin drops immediately", vm.canSpin.value)
        vm.spin()

        awaitTrue("wheel spun") { vm.spun.value != null }
        // Let any second (buggy) grant land before counting.
        val deadline = System.currentTimeMillis() + 1_500
        while (System.currentTimeMillis() < deadline) {
            pumpMain()
            Thread.sleep(25)
        }

        val today = LocalDate.now()
        val seed = today.year * 10000 + today.monthValue * 100 + today.dayOfMonth
        val outcome = WheelRules.resolve(WheelRules.spin(seed), heldCount = 0)
        val xpAfter = runBlocking { profiles.get().xp }
        val powersAfter = runBlocking { powers.inventory().values.sum() }
        assertEquals("exactly one XP grant", outcome.xpGranted, xpAfter - xpBefore)
        assertEquals(
            "exactly one power grant",
            if (outcome.powerGranted) 1 else 0, powersAfter - powersBefore,
        )
        assertFalse(vm.canSpin.value)
        assertEquals(today.toString(), runBlocking { settings.getLastWheelDate() })
    }
}
