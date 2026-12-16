package com.sibaqalmaalumat.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.sibaqalmaalumat.app.data.local.SibaqDatabase
import com.sibaqalmaalumat.app.ui.hifz.HifzViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/**
 * Konan defect 2026-12-16: two rapid taps on a hifz surah lost the
 * second tap — toggleSurah read the stale set inside its coroutine,
 * so both taps upserted the same value. The state now flips
 * atomically and synchronously, and the captured value persists.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KonanHifzToggle20261216Test {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private suspend fun awaitLoaded(vm: HifzViewModel) {
        withTimeout(10_000) {
            while (vm.ui.value.loading) {
                ShadowLooper.idleMainLooper()
                delay(10)
            }
        }
    }

    private suspend fun awaitPersisted(
        db: SibaqDatabase,
        surahId: Int,
        memorized: Boolean,
    ) {
        withTimeout(10_000) {
            while (true) {
                ShadowLooper.idleMainLooper()
                val row = db.hifzDao().all().firstOrNull { it.surahId == surahId }
                if (row != null && row.memorized == memorized) return@withTimeout
                delay(10)
            }
        }
    }

    @Test fun `two rapid taps toggle twice and persist the final value`() = runBlocking {
        val db = SibaqDatabase.inMemory(context)
        val vm = HifzViewModel(db)
        awaitLoaded(vm)
        assertTrue(vm.ui.value.memorized.isEmpty())

        // Back-to-back taps, no suspension between them.
        vm.toggleSurah(1)
        vm.toggleSurah(1)

        assertEquals(
            "second tap must not be lost",
            emptySet<Int>(),
            vm.ui.value.memorized,
        )
        awaitPersisted(db, surahId = 1, memorized = false)

        // A single tap still marks, and a third rapid pair unmarks.
        vm.toggleSurah(2)
        assertEquals(setOf(2), vm.ui.value.memorized)
        awaitPersisted(db, surahId = 2, memorized = true)

        vm.toggleSurah(2)
        vm.toggleSurah(2)
        assertEquals(setOf(2), vm.ui.value.memorized)
        awaitPersisted(db, surahId = 2, memorized = true)
        assertFalse(db.hifzDao().all().first { it.surahId == 1 }.memorized)
    }
}
