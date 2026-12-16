package com.sibaqalmaalumat.app.domain.usecase

import com.sibaqalmaalumat.app.domain.model.Power
import com.sibaqalmaalumat.app.domain.model.Question
import com.sibaqalmaalumat.app.domain.model.QuestionType
import com.sibaqalmaalumat.app.domain.selection.Mulberry32
import com.sibaqalmaalumat.app.domain.selection.seededShuffle

/**
 * Power inventory (SPEC §2.8): daily entry gift + wheel grant powers as a
 * permanent inventory, capped at 5 of each kind. No purchase in v1.
 */
object PowerInventory {

    const val MAX_PER_KIND = 5

    /** Add [amount] of a power, capped at 5. */
    fun add(current: Map<Power, Int>, power: Power, amount: Int = 1): Map<Power, Int> {
        val next = (current[power] ?: 0) + amount
        return current + (power to next.coerceIn(0, MAX_PER_KIND))
    }

    /**
     * How many of [amount] an [add] would actually grant: 0 when the
     * inventory is already at the cap. Callers granting a prize must
     * check this — a capped grant that reports success eats the prize
     * (wheel spin / daily gift consumed, nothing received).
     */
    fun granted(current: Map<Power, Int>, power: Power, amount: Int = 1): Int =
        (count(add(current, power, amount), power) - count(current, power)).coerceAtLeast(0)

    /** Consume one of a power; returns null when none is held. */
    fun use(current: Map<Power, Int>, power: Power): Map<Power, Int>? {
        val held = current[power] ?: 0
        if (held <= 0) return null
        return current + (power to held - 1)
    }

    fun count(current: Map<Power, Int>, power: Power): Int =
        (current[power] ?: 0).coerceIn(0, MAX_PER_KIND)
}

/**
 * Weekly league (SPEC §2.8): one weekly league, Monday-Sunday, weekly XP
 * points map to three grades. Thresholds are the builder's choice — the
 * SPEC fixes the three grades but not the numbers (see BUILD-1.md).
 */
object WeeklyLeague {

    enum class Tier(val labelAr: String) { NONE("بلا درجة"), BRONZE("برونزي"), SILVER("فضي"), GOLD("ذهبي") }

    const val BRONZE_AT = 100
    const val SILVER_AT = 250
    const val GOLD_AT = 500

    fun tierForWeeklyPoints(points: Int): Tier = when {
        points >= GOLD_AT -> Tier.GOLD
        points >= SILVER_AT -> Tier.SILVER
        points >= BRONZE_AT -> Tier.BRONZE
        else -> Tier.NONE
    }

    /** ISO week id `yyyy-Www` (Monday-Sunday week, SPEC §2.8). */
    fun weekIdFor(date: java.time.LocalDate): String {
        val fields = java.time.temporal.WeekFields.ISO
        val week = date.get(fields.weekOfWeekBasedYear())
        val year = date.get(fields.weekBasedYear())
        // Locale.ROOT: the week id is a storage key, so its digits must
        // not change when the phone language changes.
        return "%04d-W%02d".format(java.util.Locale.ROOT, year, week)
    }
}

/**
 * The three final powers (Ali, round 2): skip / remove-two / extra-time,
 * each once per race. Freeze and double are retired.
 */
object PowerRules {

    /**
     * Extra-time grant: half the question window, rounded up — easy
     * 15 s -> +8, medium 10 s -> +5, hard 5 s -> +3, room 30 s -> +15.
     * Proportional so the help is worth the same fraction of thinking
     * time at every difficulty instead of trivialising hard questions
     * (a fixed +5 would double them) or vanishing on easy ones.
     * It extends only the current question's deadline: never the mode
     * clock (time-trial / match clock), never the bot's delay, and the
     * async first-half boundary stays at half the ORIGINAL window, so
     * extra time can rescue an answer but cannot buy the 10-point half.
     */
    fun extraTimeSeconds(questionSeconds: Int): Int =
        if (questionSeconds <= 0) 0 else (questionSeconds + 1) / 2

    /**
     * Remove-two applies only where two wrong options can go and at
     * least two options remain: MCQ / COMPLETE with 4+ options.
     * BOOLEAN (2 options) and ORDER (a sequence, not a pick) are
     * excluded — the button is disabled there and never consumed.
     */
    fun canRemoveTwo(question: Question?): Boolean =
        question != null &&
            (question.type == QuestionType.MCQ || question.type == QuestionType.COMPLETE) &&
            question.options.size >= 4 &&
            question.correctIndex != null &&
            question.correctIndex in question.options.indices

    /** Two wrong option indices, chosen at random; empty when not applicable. */
    fun removedOptionIndices(question: Question, rng: Mulberry32): Set<Int> {
        if (!canRemoveTwo(question)) return emptySet()
        val wrong = question.options.indices.filter { it != question.correctIndex }
        return seededShuffle(wrong, rng).take(2).toSet()
    }

    /** Whether [power] can be used on [question] right now (UI + engine). */
    fun isApplicable(power: Power, question: Question?): Boolean = when (power) {
        Power.REMOVE_TWO -> canRemoveTwo(question)
        Power.SKIP, Power.EXTRA_TIME -> question != null
    }

    /** Retired inventory kinds and what each converts into, 1:1. */
    val LEGACY_CONVERSION: Map<String, Power> = mapOf(
        "freeze" to Power.REMOVE_TWO,
        "double" to Power.EXTRA_TIME,
    )

    /**
     * Convert stored inventory rows (kind id -> count) to the final
     * power set: freeze -> remove-two and double -> extra-time, one for
     * one, merged with any count already held under the new kind and
     * capped at [PowerInventory.MAX_PER_KIND]. Pre-update installs hold
     * at most 5 of a retired kind and none of its replacement, so the
     * cap cannot eat a converted power in practice; it only guards a
     * partially-migrated row set. Unknown kinds are ignored (they can
     * only be corruption), negatives clamp to 0. Idempotent: converting
     * an already-converted map returns it unchanged.
     */
    fun convertLegacyInventory(rows: Map<String, Int>): Map<Power, Int> {
        val out = Power.entries.associateWith { 0 }.toMutableMap()
        for ((kind, count) in rows) {
            val power = Power.entries.firstOrNull { it.id == kind } ?: LEGACY_CONVERSION[kind] ?: continue
            out[power] = ((out[power] ?: 0) + count.coerceAtLeast(0))
                .coerceAtMost(PowerInventory.MAX_PER_KIND)
        }
        return out
    }
}
