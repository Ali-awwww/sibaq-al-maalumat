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
import com.sibaqalmaalumat.app.data.repository.ProfileRepository
import com.sibaqalmaalumat.app.data.repository.QuestionRepository
import com.sibaqalmaalumat.app.ui.online.OnlineViewModel
import com.sibaqalmaalumat.app.ui.race.RaceViewModel
import com.sibaqalmaalumat.app.util.Haptics
import com.sibaqalmaalumat.app.util.Sounds
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Conan defect (2026-12-17): the live-rooms sheet faked its loading
 * state with a fixed 1500ms timer — a slower request falsely showed
 * «لا توجد غرف حية الآن», and the refresh button set loading=true with
 * no path back to false, hanging on «جارٍ تحميل الغرف الحية…» forever
 * when the list stayed empty. Loading is now real ViewModel state,
 * set before the request and cleared in finally.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KonanLiveRoomsLoading20261217Test {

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

    /** Transport that holds each live-rooms request until released. */
    private class GatedLiveRoomsTransport : HttpTransport {
        val requests = AtomicInteger(0)
        @Volatile var gate = CountDownLatch(1)
        @Volatile var failNext = false

        override fun request(
            method: String, url: String, headers: Map<String, String>, body: String?,
        ): HttpResponse {
            if (method == "GET" && url.contains("/rooms?status=in.")) {
                requests.incrementAndGet()
                gate.await(15, TimeUnit.SECONDS)
                if (failNext) throw RuntimeException("network down")
                return HttpResponse(200, "[]")
            }
            return HttpResponse(200, "[]")
        }
    }

    private fun viewModel(transport: HttpTransport): OnlineViewModel {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = SibaqDatabase.inMemory(context)
        val settings = isolated.create(FakeCipher())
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
        return OnlineViewModel(online, QuestionRepository(db), raceVm)
    }

    @Test
    fun `loading tracks the real request on first load refresh and failure`() {
        val transport = GatedLiveRoomsTransport()
        val vm = viewModel(transport)

        // First load: loading stays true while the request is held open,
        // however long that takes (no fixed timer).
        vm.loadLiveRooms()
        awaitTrue("first request reached transport") { transport.requests.get() >= 1 }
        pumpMain()
        assertTrue("loading while request in flight", vm.liveRoomsLoading.value)
        Thread.sleep(300)
        pumpMain()
        assertTrue("still loading past any fixed delay", vm.liveRoomsLoading.value)

        transport.gate.countDown()
        awaitTrue("loading cleared after empty result") { !vm.liveRoomsLoading.value }
        assertTrue(vm.liveRooms.value.isEmpty())

        // Refresh with a still-empty list: loading must clear again
        // instead of hanging on «جارٍ تحميل الغرف الحية…».
        transport.gate = CountDownLatch(1)
        vm.loadLiveRooms()
        awaitTrue("refresh reached transport") { transport.requests.get() >= 2 }
        pumpMain()
        assertTrue("loading during refresh", vm.liveRoomsLoading.value)
        transport.gate.countDown()
        awaitTrue("loading cleared after refresh") { !vm.liveRoomsLoading.value }

        // A failing request also clears loading (finally), keeping the list.
        transport.gate = CountDownLatch(0)
        transport.failNext = true
        vm.loadLiveRooms()
        awaitTrue("loading cleared after failure") {
            transport.requests.get() >= 3 && !vm.liveRoomsLoading.value
        }
        assertFalse(vm.liveRoomsLoading.value)
    }
}
