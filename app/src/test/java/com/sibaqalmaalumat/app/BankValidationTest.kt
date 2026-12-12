package com.sibaqalmaalumat.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.sibaqalmaalumat.app.data.local.BankLoader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Bank validation (slice 0 acceptance): the bundled Room seed must hold
 * 1,030 regular questions + 20 hifz questions, with no duplicate ids,
 * every question sourced, and valid correct indices / orders.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class BankValidationTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun `regular bank has 1030 questions`() {
        val json = context.assets.open("questions.json").bufferedReader().readText()
        val questions = BankLoader.parseAsset(json)
        assertEquals(1030, questions.size)
    }

    @Test
    fun `hifz bank has 20 questions`() {
        val json = context.assets.open("hifz_questions.json").bufferedReader().readText()
        val questions = BankLoader.parseAsset(json)
        assertEquals(20, questions.size)
    }

    @Test
    fun `no duplicate ids across the whole bank`() {
        val regular = BankLoader.parseAsset(context.assets.open("questions.json").bufferedReader().readText())
        val hifz = BankLoader.parseAsset(context.assets.open("hifz_questions.json").bufferedReader().readText())
        val ids = (regular + hifz).map { it.id }
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test
    fun `every question has a source and an explanation`() {
        val all = BankLoader.parseAsset(context.assets.open("questions.json").bufferedReader().readText()) +
            BankLoader.parseAsset(context.assets.open("hifz_questions.json").bufferedReader().readText())
        val missing = all.filter { it.source.isBlank() || it.explanation.isBlank() }
        assertTrue("questions missing source/explanation: ${missing.take(3).map { it.id }}", missing.isEmpty())
    }

    @Test
    fun `every mcq boolean complete question has a valid correct index`() {
        val all = BankLoader.parseAsset(context.assets.open("questions.json").bufferedReader().readText()) +
            BankLoader.parseAsset(context.assets.open("hifz_questions.json").bufferedReader().readText())
        val bad = all.filter { q ->
            q.type != "ORDER" && (q.correctIndex == null || q.correctIndex !in 0 until optionCount(q.optionsJson))
        }
        assertTrue("bad correct indices: ${bad.take(3).map { it.id }}", bad.isEmpty())
    }

    @Test
    fun `every order question has a valid correct order`() {
        val all = BankLoader.parseAsset(context.assets.open("questions.json").bufferedReader().readText()) +
            BankLoader.parseAsset(context.assets.open("hifz_questions.json").bufferedReader().readText())
        val orders = all.filter { it.type == "ORDER" }
        assertTrue("expected order questions in the bank", orders.isNotEmpty())
        val bad = orders.filter { it.correctOrderJson.isNullOrBlank() }
        assertTrue("order questions without correctOrder: ${bad.map { it.id }}", bad.isEmpty())
    }

    @Test
    fun `order questions resolve correctOrder indices to option texts`() {
        // The bank stores correctOrder as indices into `options` ([0,1,2,3]);
        // the domain model promises option texts. A raw index leaking through
        // renders as a bare number ("0", "1"...) instead of the answer text.
        val all = BankLoader.parseAsset(context.assets.open("questions.json").bufferedReader().readText()) +
            BankLoader.parseAsset(context.assets.open("hifz_questions.json").bufferedReader().readText())
        val orders = all.filter { it.type == "ORDER" }.map { BankLoader.toDomain(it) }
        assertTrue("expected order questions in the bank", orders.isNotEmpty())
        val bad = orders.filter { q ->
            q.correctOrder == null || q.correctOrder.size != q.options.size ||
                q.correctOrder.any { it !in q.options }
        }
        assertTrue(
            "order questions whose correctOrder is not option texts: ${bad.take(3).map { it.id }}",
            bad.isEmpty(),
        )
    }

    @Test
    fun `order questions resolve an english correct order from english options`() {
        // v1.0.2: ORDER in English showed Arabic options. Every ORDER
        // question in the bank has parallel English options, so each must
        // resolve an English correct-order sequence made of those options.
        val all = BankLoader.parseAsset(context.assets.open("questions.json").bufferedReader().readText()) +
            BankLoader.parseAsset(context.assets.open("hifz_questions.json").bufferedReader().readText())
        val orders = all.filter { it.type == "ORDER" }.map { BankLoader.toDomain(it) }
        assertTrue("expected order questions in the bank", orders.isNotEmpty())
        val bad = orders.filter { q ->
            q.enOptions == null || q.enCorrectOrder == null ||
                q.enCorrectOrder.size != q.enOptions.size ||
                q.enCorrectOrder.any { it !in q.enOptions }
        }
        assertTrue(
            "order questions without an English correct order: ${bad.map { it.id }}",
            bad.isEmpty(),
        )
    }

    @Test
    fun `hifz bank covers all four types with five each`() {
        val hifz = BankLoader.parseAsset(context.assets.open("hifz_questions.json").bufferedReader().readText())
        val counts = hifz.groupingBy { it.hifzType }.eachCount()
        assertEquals(5, counts["complete-ayah"])
        assertEquals(5, counts["order-ayat"])
        assertEquals(5, counts["mutashabihat"])
        assertEquals(5, counts["identify-surah"])
    }

    private fun optionCount(optionsJson: String): Int {
        val array = org.json.JSONArray(optionsJson)
        return array.length()
    }
}
