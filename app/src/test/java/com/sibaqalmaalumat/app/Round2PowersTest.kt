package com.sibaqalmaalumat.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.sibaqalmaalumat.app.data.local.PowerInventoryEntity
import com.sibaqalmaalumat.app.data.local.SibaqDatabase
import com.sibaqalmaalumat.app.data.repository.PowerRepository
import com.sibaqalmaalumat.app.data.repository.ProfileRepository
import com.sibaqalmaalumat.app.data.repository.QuestionRepository
import com.sibaqalmaalumat.app.domain.model.Difficulty
import com.sibaqalmaalumat.app.domain.model.Power
import com.sibaqalmaalumat.app.domain.model.Question
import com.sibaqalmaalumat.app.domain.model.QuestionType
import com.sibaqalmaalumat.app.domain.selection.Mulberry32
import com.sibaqalmaalumat.app.domain.usecase.PowerRules
import com.sibaqalmaalumat.app.domain.usecase.WheelRules
import com.sibaqalmaalumat.app.ui.race.RaceViewModel
import com.sibaqalmaalumat.app.util.Haptics
import com.sibaqalmaalumat.app.util.Sounds
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Round 2, batch D: the final three powers (skip / remove-two /
 * extra-time). Freeze and double are retired; stored inventory
 * converts 1:1.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class Round2PowersTest {

    private fun question(
        type: QuestionType = QuestionType.MCQ,
        options: List<String> = listOf("أ", "ب", "ج", "د"),
        correctIndex: Int? = 1,
    ) = Question(
        id = 1,
        category = "القرآن",
        difficulty = Difficulty.MEDIUM,
        type = type,
        questionText = "سؤال؟",
        options = options,
        correctIndex = correctIndex,
        correctOrder = if (type == QuestionType.ORDER) options else null,
        explanation = "شرح",
        source = "مصدر",
        enQuestion = null,
        enOptions = null,
        enExplanation = null,
        hifzType = null,
    )

    // ---- extra-time amount ----

    @Test fun `extra time is half the window rounded up`() {
        assertEquals(8, PowerRules.extraTimeSeconds(15)) // easy
        assertEquals(5, PowerRules.extraTimeSeconds(10)) // medium
        assertEquals(3, PowerRules.extraTimeSeconds(5)) // hard
        assertEquals(10, PowerRules.extraTimeSeconds(20)) // room
        assertEquals(15, PowerRules.extraTimeSeconds(30)) // room
        assertEquals(0, PowerRules.extraTimeSeconds(0))
        assertEquals(0, PowerRules.extraTimeSeconds(-5))
    }

    // ---- remove-two applicability ----

    @Test fun `remove two applies to mcq and complete only`() {
        assertTrue(PowerRules.canRemoveTwo(question(QuestionType.MCQ)))
        assertTrue(PowerRules.canRemoveTwo(question(QuestionType.COMPLETE)))
        assertFalse(
            PowerRules.canRemoveTwo(
                question(QuestionType.BOOLEAN, options = listOf("صح", "خطأ"), correctIndex = 0),
            ),
        )
        assertFalse(PowerRules.canRemoveTwo(question(QuestionType.ORDER, correctIndex = null)))
        assertFalse(PowerRules.canRemoveTwo(null))
        // Fewer than 4 options: removing two would leave no real choice.
        assertFalse(
            PowerRules.canRemoveTwo(question(options = listOf("أ", "ب", "ج"), correctIndex = 0)),
        )
    }

    @Test fun `remove two removes exactly two wrong options, never the correct one`() {
        val q = question(correctIndex = 2)
        repeat(50) { seed ->
            val removed = PowerRules.removedOptionIndices(q, Mulberry32(seed))
            assertEquals(2, removed.size)
            assertFalse(2 in removed)
            assertTrue(removed.all { it in q.options.indices })
        }
        // Not applicable -> empty, so the caller must not consume the power.
        val bool = question(QuestionType.BOOLEAN, options = listOf("صح", "خطأ"), correctIndex = 0)
        assertTrue(PowerRules.removedOptionIndices(bool, Mulberry32(1)).isEmpty())
    }

    // ---- legacy conversion ----

    @Test fun `legacy inventory converts one for one`() {
        val converted = PowerRules.convertLegacyInventory(
            mapOf("skip" to 2, "freeze" to 3, "double" to 5),
        )
        assertEquals(2, converted[Power.SKIP])
        assertEquals(3, converted[Power.REMOVE_TWO])
        assertEquals(5, converted[Power.EXTRA_TIME])
    }

    @Test fun `conversion merges, caps at five, clamps negatives, is idempotent`() {
        val merged = PowerRules.convertLegacyInventory(
            mapOf("freeze" to 4, "remove-two" to 3, "double" to -2, "bogus" to 9),
        )
        assertEquals(5, merged[Power.REMOVE_TWO]) // 4 + 3 capped
        assertEquals(0, merged[Power.EXTRA_TIME]) // negative clamped
        assertEquals(0, merged[Power.SKIP])
        val again = PowerRules.convertLegacyInventory(
            merged.entries.associate { it.key.id to it.value },
        )
        assertEquals(merged, again)
        assertEquals(
            Power.entries.associateWith { 0 },
            PowerRules.convertLegacyInventory(emptyMap()),
        )
    }

    @Test fun `repository converts stray legacy rows and persists them`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = SibaqDatabase.inMemory(context)
        db.powerDao().upsert(PowerInventoryEntity(kind = "freeze", count = 3))
        db.powerDao().upsert(PowerInventoryEntity(kind = "double", count = 1))
        val repo = PowerRepository(db)
        val inventory = repo.inventory()
        assertEquals(3, inventory[Power.REMOVE_TWO])
        assertEquals(1, inventory[Power.EXTRA_TIME])
        // Persisted: retired rows gone, new rows stored.
        val kinds = db.powerDao().all().map { it.kind }.toSet()
        assertFalse("freeze" in kinds)
        assertFalse("double" in kinds)
        assertTrue("remove-two" in kinds)
        assertTrue("extra-time" in kinds)
        db.close()
    }

    @Test fun `wheel and gift pool hold only the final three powers`() {
        val wheelPowers = WheelRules.segments().mapNotNull { it.power }.toSet()
        assertEquals(Power.entries.toSet(), wheelPowers)
        assertEquals(
            setOf("skip", "remove-two", "extra-time"),
            Power.entries.map { it.id }.toSet(),
        )
    }

    // ---- engine behaviour (async race, fake clock, timers off) ----

    private fun makeVm(nowMs: () -> Long): RaceViewModel {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = SibaqDatabase.inMemory(context)
        val sounds = Sounds(context).also { it.enabled = false }
        val haptics = Haptics(context).also { it.enabled = false }
        return RaceViewModel(
            QuestionRepository(db), ProfileRepository(db), sounds, haptics,
            nowMs = nowMs, timersEnabled = false,
        )
    }

    @Test fun `remove two on boolean is not consumed, on mcq removes and blocks taps`() {
        var now = 1_000_000L
        val vm = makeVm { now }
        val bool = question(QuestionType.BOOLEAN, options = listOf("صح", "خطأ"), correctIndex = 0)
        val mcq = question(correctIndex = 1).copy(id = 2)
        vm.startAsync(listOf(bool, mcq), questionSeconds = 10)

        vm.usePower(Power.REMOVE_TWO)
        assertTrue(Power.REMOVE_TWO in vm.state.value!!.powersLeft)
        assertTrue(vm.state.value!!.removedOptionIndices.isEmpty())

        vm.answer(0) // correct; feedback stays (timers off)
        vm.nextEarly()
        assertEquals(1, vm.state.value!!.questionIndex)

        vm.usePower(Power.REMOVE_TWO)
        val s = vm.state.value!!
        assertFalse(Power.REMOVE_TWO in s.powersLeft)
        assertEquals(2, s.removedOptionIndices.size)
        assertFalse(1 in s.removedOptionIndices)

        // Tapping a removed option does nothing.
        vm.answer(s.removedOptionIndices.first())
        assertEquals(1, vm.state.value!!.answers.size)
        // The correct option still answers.
        now += 1000
        vm.answer(1)
        assertEquals(2, vm.state.value!!.answers.size)
        assertTrue(vm.state.value!!.answers.last().correct)
    }

    @Test fun `extra time extends the deadline but not the async first half`() {
        var now = 2_000_000L
        val vm = makeVm { now }
        vm.startAsync(listOf(question(correctIndex = 1)), questionSeconds = 10)
        assertEquals(10, vm.secondsLeft.value)

        vm.usePower(Power.EXTRA_TIME)
        val s = vm.state.value!!
        assertFalse(Power.EXTRA_TIME in s.powersLeft)
        assertEquals(5, s.questionBonusSeconds)
        assertEquals(15, s.effectiveQuestionSeconds)
        assertEquals(15, vm.secondsLeft.value)

        // Answer at 12 s: inside the extended deadline, but past the
        // original first half (5 s), so it scores 5, never 10.
        now += 12_000
        vm.answer(1)
        val record = vm.state.value!!.answers.single()
        assertTrue(record.correct)
        assertEquals(5, record.points)
    }

    @Test fun `extra time after the deadline is not consumed`() {
        var now = 3_000_000L
        val vm = makeVm { now }
        vm.startAsync(listOf(question(correctIndex = 1)), questionSeconds = 10)
        now += 10_000 // deadline reached
        vm.usePower(Power.EXTRA_TIME)
        assertTrue(Power.EXTRA_TIME in vm.state.value!!.powersLeft)
        assertEquals(0, vm.state.value!!.questionBonusSeconds)
    }

    @Test fun `bonus and removed options reset on the next question`() {
        var now = 4_000_000L
        val vm = makeVm { now }
        val q1 = question(correctIndex = 1)
        val q2 = question(correctIndex = 0).copy(id = 2)
        vm.startAsync(listOf(q1, q2), questionSeconds = 10)
        vm.usePower(Power.REMOVE_TWO)
        vm.usePower(Power.EXTRA_TIME)
        now += 1000
        vm.answer(1)
        vm.nextEarly()
        val s = vm.state.value!!
        assertEquals(1, s.questionIndex)
        assertTrue(s.removedOptionIndices.isEmpty())
        assertEquals(0, s.questionBonusSeconds)
        assertEquals(10, vm.secondsLeft.value)
    }
}
