package com.sibaqalmaalumat.app.domain.usecase

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Daily-streak rules (SPEC §2.7-هـ, §5.4): the streak counts consecutive
 * days the player opened the app; missing one day resets it to 0.
 * Pure date logic, testable with plain LocalDate.
 */
object StreakRules {

    /** Streak after opening the app on [today], given the last opened date. */
    fun streakAfterOpen(lastOpened: LocalDate?, today: LocalDate, currentStreak: Int): Int {
        if (lastOpened == null) return 1
        val gap = ChronoUnit.DAYS.between(lastOpened, today)
        return when {
            gap <= 0 -> currentStreak // same day (or clock moved back): unchanged
            gap == 1L -> currentStreak + 1
            else -> 1 // a day was missed: reset, today counts as day 1
        }
    }

    /** True when the daily entry gift has not been claimed yet today. */
    fun giftAvailable(lastGiftDate: LocalDate?, today: LocalDate): Boolean =
        lastGiftDate != today

    /** True when the daily challenge can still be played today. */
    fun dailyAvailable(lastDailyDate: LocalDate?, today: LocalDate): Boolean =
        lastDailyDate != today
}
