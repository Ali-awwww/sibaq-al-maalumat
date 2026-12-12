package com.sibaqalmaalumat.app.domain.selection

import com.sibaqalmaalumat.app.domain.model.Difficulty
import com.sibaqalmaalumat.app.domain.model.Question

/**
 * Question selection (SPEC §4.2, §4.5, §4.8) — pure logic, no Android.
 */
object QuestionSelection {

    /** Kids mode: short (<=78 chars), easy questions only (SPEC §4.2). */
    fun kidsFilter(q: Question): Boolean =
        q.difficulty == Difficulty.EASY && q.questionText.length <= 78

    /**
     * Training race questions: [count] questions from the bank, optionally
     * restricted to one category and/or kids mode, shuffled with [seed].
     */
    fun trainingQuestions(
        bank: List<Question>,
        count: Int,
        seed: Int,
        category: String? = null,
        kidsMode: Boolean = false,
    ): List<Question> {
        var pool = bank
        if (category != null) pool = pool.filter { it.category == category }
        if (kidsMode) pool = pool.filter { kidsFilter(it) }
        if (pool.isEmpty()) pool = bank
        return seededShuffle(pool, Mulberry32(seed)).take(count)
    }

    /**
     * Daily challenge questions (SPEC §4.8): 5 questions seeded by the date,
     * so every player sees the same 5 that day.
     */
    fun dailyQuestions(bank: List<Question>, dateSeed: Int, english: Boolean = false): List<Question> {
        val pool = if (english) bank.filter { it.hasEnglish } else bank
        val source = if (pool.size >= 5) pool else bank
        return seededShuffle(source, Mulberry32(dateSeed)).take(5)
    }

    /**
     * Time-trial / survival stream: the whole bank shuffled with [seed],
     * no repeats, unbounded (SPEC §4.4).
     */
    fun shuffledStream(bank: List<Question>, seed: Int): List<Question> =
        seededShuffle(bank, Mulberry32(seed))

    /**
     * Online race questions (SPEC §4.9 step 5): the same seeded set for
     * both sides, seeded from the room code, plus 3 spare tiebreak
     * questions (SPEC §4.1) appended at the end.
     */
    fun onlineQuestions(bank: List<Question>, count: Int, roomCode: String): List<Question> {
        val seed = roomCode.fold(0) { acc, c -> acc * 31 + c.code }
        return seededShuffle(bank, Mulberry32(seed)).take(count + 3)
    }
}
