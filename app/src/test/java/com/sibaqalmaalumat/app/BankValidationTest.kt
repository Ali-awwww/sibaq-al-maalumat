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
 * Bank validation: the bundled Room seed must hold 1,030 regular + 20 hifz
 * questions (the local bank is the sole source of truth; the live Supabase
 * mirror held 1,110 rows / 1,097 unique texts on 2026-12-14 and is never
 * merged over the local bank), with no duplicate ids, every question
 * sourced, and valid correct indices / orders. Update the count when the
 * bank grows (tools/bank_add.py, see BANK.md).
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

    @Test
    fun `order questions have no correct index`() {
        // The bank historically stored a dummy "correct": 0 on ORDER
        // questions; the domain contract is correctIndex == null (graded
        // by correctOrder only). BotEngine.wrongOptionIndex relies on it.
        val all = BankLoader.parseAsset(context.assets.open("questions.json").bufferedReader().readText()) +
            BankLoader.parseAsset(context.assets.open("hifz_questions.json").bufferedReader().readText())
        val orders = all.filter { it.type == "ORDER" }
        assertTrue(orders.isNotEmpty())
        assertTrue("order entities with a correct index: ${orders.filter { it.correctIndex != null }.map { it.id }}",
            orders.all { it.correctIndex == null })
        assertTrue(orders.map { BankLoader.toDomain(it) }.all { it.correctIndex == null })
    }

    @Test
    fun `legacy order row with dummy correct index maps to null`() {
        val legacy = BankLoader.parseAsset(
            """[{"id":61,"category":"السيرة","difficulty":"سهل","type":"order",
               "question":"رتّب","options":["أ","ب","ج"],"correct":0,
               "correctOrder":[0,1,2],"source":"سيرة ابن هشام","explanation":"شرح"}]""",
        ).single().copy(correctIndex = 0) // as seeded by pre-v2 builds
        assertEquals(null, BankLoader.toDomain(legacy).correctIndex)
    }

    @Test
    fun `parse rejects malformed questions instead of defaulting`() {
        val base = """{"id":1,"category":"القرآن","difficulty":"سهل","type":"mcq",
            "question":"س؟","options":["أ","ب","ج","د"],"correct":0,
            "source":"سورة الفاتحة، الآية 1","explanation":"شرح"}"""
        fun rejects(json: String, why: String) {
            try {
                BankLoader.parseAsset(json)
                throw AssertionError("expected rejection: $why")
            } catch (expected: IllegalArgumentException) {
                // expected
            }
        }
        rejects("[$base,$base]", "duplicate id")
        rejects("[${base.replace("\"source\":\"سورة الفاتحة، الآية 1\",", "")}]", "missing source")
        rejects("[${base.replace("\"correct\":0", "\"correct\":4")}]", "correct out of range")
        rejects("[${base.replace("\"د\"", "\"أ\"")}]", "duplicate option texts")
        rejects("[${base.replace("سهل", "صعب جداً")}]", "unknown difficulty")
        rejects("[${base.replace("mcq", "essay")}]", "unknown type")
        rejects(
            """[{"id":2,"category":"السيرة","difficulty":"سهل","type":"order",
               "question":"رتّب","options":["أ","ب","ج"],"correctOrder":[0,1,1],
               "source":"سيرة ابن هشام","explanation":"شرح"}]""",
            "correctOrder not a permutation",
        )
    }

    @Test
    fun `seedOrUpdate replaces stale rows atomically`() = kotlinx.coroutines.runBlocking {
        val db = com.sibaqalmaalumat.app.data.local.SibaqDatabase.inMemory(context)
        try {
            val (regular, hifz) = BankLoader.seedOrUpdate(context, db)
            assertEquals(1030, regular)
            assertEquals(20, hifz)
            assertEquals(1050, db.questionDao().count())
            // Simulate a stale/foreign row from an older bank, then re-seed:
            // the row must disappear and the count must stay exact.
            db.questionDao().insertAll(
                listOf(
                    BankLoader.parseAsset(
                        """[{"id":999999,"category":"القرآن","difficulty":"سهل","type":"mcq",
                           "question":"قديم؟","options":["أ","ب","ج","د"],"correct":0,
                           "source":"سورة الفاتحة، الآية 1","explanation":"شرح"}]""",
                    ).single(),
                ),
            )
            assertEquals(1051, db.questionDao().count())
            BankLoader.seedOrUpdate(context, db)
            assertEquals(1050, db.questionDao().count())
            assertEquals(null, db.questionDao().byId(999999))
        } finally {
            db.close()
        }
    }

    private fun optionCount(optionsJson: String): Int {
        val array = org.json.JSONArray(optionsJson)
        return array.length()
    }
}
