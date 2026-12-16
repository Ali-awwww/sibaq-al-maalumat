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
            gap < 0 -> currentStreak.coerceAtLeast(0) // clock moved back: unchanged
            gap == 0L -> currentStreak.coerceAtLeast(1) // same day: at least day 1
            gap == 1L -> currentStreak.coerceAtLeast(0) + 1
            else -> 1 // a day was missed: reset, today counts as day 1
        }
    }

    /**
     * The lastOpened date to store after opening on [today]: normally
     * [today], but never moved backward — if the stored date is in the
     * future (device clock moved back: travel/clock fix), it is kept
     * as-is so the streak chain survives until real time catches up.
     */
    fun lastOpenedAfterOpen(lastOpened: LocalDate?, today: LocalDate): LocalDate =
        if (lastOpened != null && lastOpened.isAfter(today)) lastOpened else today

    /** True when the daily entry gift has not been claimed yet today. */
    fun giftAvailable(lastGiftDate: LocalDate?, today: LocalDate): Boolean =
        lastGiftDate == null || lastGiftDate < today

    /** True when the daily challenge can still be played today. */
    fun dailyAvailable(lastDailyDate: LocalDate?, today: LocalDate): Boolean =
        lastDailyDate == null || lastDailyDate < today
}
