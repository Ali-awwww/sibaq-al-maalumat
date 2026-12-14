package com.sibaqalmaalumat.app.domain.usecase

/**
 * Seen-question bookkeeping (v1.0.2, benchmark item: near-repeat
 * prevention). Two id lists are kept locally: every question ever answered
 * (for the «أسئلة جديدة لك» counter) and the most recent ones (avoided when
 * picking the next race while fresh questions remain).
 */
object SeenQuestionsRules {

    /** How many recently answered questions a new race avoids. */
    const val RECENT_CAP = 60

    fun encode(ids: Collection<Int>): String =
        ids.filter { it > 0 }.distinct().joinToString(",")

    fun decode(text: String?): List<Int> =
        text?.split(",")?.mapNotNull { it.trim().toIntOrNull() }
            ?.filter { it > 0 }?.distinct() ?: emptyList()

    /** All-time seen set after answering [answeredIds]. */
    fun mergeSeen(seen: Collection<Int>, answeredIds: Collection<Int>): Set<Int> =
        seen.toSet() + answeredIds

    /** Recent list after answering [answeredIds], oldest dropped past [cap]. */
    fun mergeRecent(
        recent: List<Int>,
        answeredIds: Collection<Int>,
        cap: Int = RECENT_CAP,
    ): List<Int> =
        if (cap <= 0) emptyList()
        else (recent + answeredIds).filter { it > 0 }
            .reversed().distinct().reversed().takeLast(cap)

    /** Questions in the bank the player has never answered. */
    fun newQuestionsCount(bankIds: Collection<Int>, seenIds: Collection<Int>): Int =
        bankIds.distinct().count { it !in seenIds.toSet() }
}
