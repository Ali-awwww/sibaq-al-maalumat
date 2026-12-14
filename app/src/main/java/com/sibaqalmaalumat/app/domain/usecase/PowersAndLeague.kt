package com.sibaqalmaalumat.app.domain.usecase

import com.sibaqalmaalumat.app.domain.model.Power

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
