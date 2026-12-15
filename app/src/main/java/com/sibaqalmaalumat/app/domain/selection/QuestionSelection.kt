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
     *
     * The kids constraint is never dropped while kids questions exist:
     * when the chosen category cannot fill the race with kids questions,
     * the rest come from other categories' kids questions — a child must
     * never be handed a hard, long question because one category ran
     * short. (The old fallback replaced an empty pool with the whole
     * bank, kids filter included.)
     */
    fun trainingQuestions(
        bank: List<Question>,
        count: Int,
        seed: Int,
        category: String? = null,
        kidsMode: Boolean = false,
        avoidIds: Set<Int> = emptySet(),
    ): List<Question> {
        if (count <= 0 || bank.isEmpty()) return emptyList()
        var exact = bank
        // Blank means «الكل» (the navigation default), never a filter
        // that matches nothing and silently falls back to the bank.
        val wanted = category?.takeIf { it.isNotBlank() }
        if (wanted != null) exact = exact.filter { it.category == wanted }
        if (kidsMode) exact = exact.filter { kidsFilter(it) }
        val fillers = when {
            exact.size >= count -> emptyList()
            kidsMode -> bank.filter { kidsFilter(it) && it !in exact }
            exact.isEmpty() -> bank
            else -> emptyList()
        }
        if (exact.isEmpty() && fillers.isEmpty()) return emptyList()
        // Near-repeat prevention: recently played questions go last, and are
        // picked only when the fresh pool cannot fill the race. Exact-pool
        // questions always come before fillers.
        val rng = Mulberry32(seed)
        fun ordered(pool: List<Question>): List<Question> {
            val shuffled = seededShuffle(pool, rng)
            return shuffled.filter { it.id !in avoidIds } +
                shuffled.filter { it.id in avoidIds }
        }
        return (ordered(exact) + ordered(fillers)).take(count)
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
     * Time-trial / survival stream: the bank shuffled with [seed], no
     * repeats, unbounded (SPEC §4.4). A chosen [category] restricts the
     * stream to that category (round 2); blank/unknown-pool falls back
     * to the whole bank so the stream is never empty.
     */
    fun shuffledStream(
        bank: List<Question>,
        seed: Int,
        avoidIds: Set<Int> = emptySet(),
        category: String? = null,
    ): List<Question> {
        val wanted = category?.takeIf { it.isNotBlank() }
        val pool = if (wanted == null) {
            bank
        } else {
            bank.filter { it.category == wanted }.ifEmpty { bank }
        }
        val shuffled = seededShuffle(pool, Mulberry32(seed))
        // Recently played questions wait at the end of the stream.
        return shuffled.filter { it.id !in avoidIds } +
            shuffled.filter { it.id in avoidIds }
    }

    /**
     * Online race questions (SPEC §4.9 step 5): the same seeded set for
     * both sides, seeded from the room code, plus 3 spare tiebreak
     * questions (SPEC §4.1) appended at the end.
     */
    fun onlineQuestions(bank: List<Question>, count: Int, roomCode: String): List<Question> {
        if (count <= 0 || bank.isEmpty()) return emptyList()
        val seed = roomCode.fold(0) { acc, c -> acc * 31 + c.code }
        return seededShuffle(bank, Mulberry32(seed)).take(count + 3)
    }
}
