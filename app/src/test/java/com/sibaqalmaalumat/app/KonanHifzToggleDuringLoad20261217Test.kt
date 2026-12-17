package com.sibaqalmaalumat.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.sibaqalmaalumat.app.data.local.HifzProgressEntity
import com.sibaqalmaalumat.app.data.local.SibaqDatabase
import com.sibaqalmaalumat.app.ui.hifz.HifzViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/**
 * Konan defect 2026-12-17: toggling «محفوظ» before the first load
 * finished vanished from the screen — refresh replaced the whole
 * state with the rows it had read, overwriting the tap although the
 * upsert had saved it. Refresh now merges toggles made while it is
 * in flight over the rows.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KonanHifzToggleDuringLoad20261217Test {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test fun `toggle during the first load survives the refresh`() = runBlocking {
        val db = SibaqDatabase.inMemory(context)
        db.hifzDao().upsert(HifzProgressEntity(surahId = 3, memorized = true))

        val vm = HifzViewModel(db)
        // Tap before the main looper runs the refresh to completion.
        assertTrue(vm.ui.value.loading)
        vm.toggleSurah(1)
        assertEquals(setOf(1), vm.ui.value.memorized)

        withTimeout(10_000) {
            while (vm.ui.value.loading) {
                ShadowLooper.idleMainLooper()
                delay(10)
            }
        }
        // The tap made during loading stays, alongside the stored row.
        assertEquals(setOf(1, 3), vm.ui.value.memorized)

        withTimeout(10_000) {
            while (true) {
                ShadowLooper.idleMainLooper()
                val row = db.hifzDao().all().firstOrNull { it.surahId == 1 }
                if (row != null && row.memorized) break
                delay(10)
            }
        }
        assertEquals(setOf(1, 3), vm.ui.value.memorized)
    }
}
