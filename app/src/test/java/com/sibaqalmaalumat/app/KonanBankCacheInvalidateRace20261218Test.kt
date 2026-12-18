package com.sibaqalmaalumat.app

import com.sibaqalmaalumat.app.data.repository.QuestionBankCache
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * Konan defect at fd64e10: invalidateCache() cleared the bank cache
 * outside cacheLock while regularBank()/hifzBank() loaded and converted
 * rows inside it. A load that started before a re-seed and was still
 * converting the old rows when SibaqApp invalidated wrote the old bank
 * back into the cache for the whole process, so added/corrected
 * questions never appeared until a restart. Invalidation now takes the
 * same lock, so it runs after any in-flight load and clears its result.
 */
class KonanBankCacheInvalidateRace20261218Test {

    @Test
    fun `load started before invalidation cannot pin the old bank`() = runBlocking {
        val cache = QuestionBankCache<String>()
        val gate = CompletableDeferred<Unit>()
        var loads = 0

        // A load begins before the re-seed and is still converting old rows.
        val inFlight = async {
            cache.regular {
                loads++
                gate.await()
                listOf("old")
            }
        }
        yield() // let the load enter the lock and block on the gate

        // The re-seed finishes and invalidates while the load is in flight.
        val invalidation = async { cache.invalidate() }
        yield()
        // Invalidation must wait for the in-flight load, not slip past it.
        assertFalse(invalidation.isCompleted)

        gate.complete(Unit)
        assertEquals(listOf("old"), inFlight.await()) // that caller keeps its result
        invalidation.await()

        // The next read must reload the re-seeded bank, not serve the old one.
        val fresh = cache.regular {
            loads++
            listOf("new")
        }
        assertEquals(listOf("new"), fresh)
        assertEquals(2, loads)
    }

    @Test
    fun `invalidation clears both banks and empty results are not cached`() = runBlocking {
        val cache = QuestionBankCache<String>()
        var regularLoads = 0
        var hifzLoads = 0

        // Empty (seeding not finished) is never pinned.
        assertEquals(emptyList<String>(), cache.regular { regularLoads++; emptyList() })
        assertEquals(listOf("r1"), cache.regular { regularLoads++; listOf("r1") })
        assertEquals(listOf("r1"), cache.regular { regularLoads++; listOf("r2") })
        assertEquals(2, regularLoads)

        assertEquals(listOf("h1"), cache.hifz { hifzLoads++; listOf("h1") })

        cache.invalidate()

        assertEquals(listOf("r2"), cache.regular { regularLoads++; listOf("r2") })
        assertEquals(listOf("h2"), cache.hifz { hifzLoads++; listOf("h2") })
        assertEquals(3, regularLoads)
        assertEquals(2, hifzLoads)
    }
}
