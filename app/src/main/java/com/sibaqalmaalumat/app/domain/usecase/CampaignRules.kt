package com.sibaqalmaalumat.app.domain.usecase

import com.sibaqalmaalumat.app.domain.model.Difficulty
import com.sibaqalmaalumat.app.domain.scoring.Scoring
import kotlin.math.ceil

/**
 * Campaign rules (SPEC §4.5) — 5 chapters x 10 levels.
 *
 * Chapter: levels, difficulty mix, question count, pass threshold.
 */
object CampaignRules {

    data class Chapter(
        val number: Int,
        val levels: IntRange,
        val questionCount: Int,
        val passThreshold: Double,
        /** Difficulty mix for a level: (easy, medium, hard) counts. */
        val mix: (level: Int) -> Triple<Int, Int, Int>,
    )

    val CHAPTERS: List<Chapter> = listOf(
        Chapter(1, 1..10, 5, 0.60) { Triple(5, 0, 0) },
        Chapter(2, 11..20, 6, 0.65) { level ->
            // easy -> medium as the chapter progresses
            val medium = ((level.coerceIn(11, 20) - 11) * 6 / 9).coerceIn(0, 6)
            Triple(6 - medium, medium, 0)
        },
        Chapter(3, 21..30, 7, 0.70) { Triple(0, 7, 0) },
        Chapter(4, 31..40, 8, 0.75) { level ->
            // upper-medium: mostly medium, a few hard near the end
            val hard = if (level >= 38) 2 else if (level >= 35) 1 else 0
            Triple(0, 8 - hard, hard)
        },
        Chapter(5, 41..50, 10, 0.80) { Triple(0, 8, 2) },
    )

    /** Levels clamp to 1..50 (as the web config does) instead of throwing. */
    fun chapterForLevel(level: Int): Chapter {
        val clamped = level.coerceIn(1, 50)
        return CHAPTERS.first { clamped in it.levels }
    }

    fun questionCountForLevel(level: Int): Int = chapterForLevel(level).questionCount

    fun passThresholdForLevel(level: Int): Double = chapterForLevel(level).passThreshold

    /** Seeded question pick for a level (SPEC §4.5). */
    fun levelSeed(level: Int): Int = level.coerceIn(1, 50) * 977 + 131

    fun passed(correct: Int, level: Int): Boolean =
        Scoring.campaignPassed(correct, questionCountForLevel(level), passThresholdForLevel(level))

    fun stars(correct: Int, level: Int): Int =
        Scoring.campaignStars(correct, questionCountForLevel(level), passThresholdForLevel(level))

    /** Correct answers needed to pass a level. */
    fun neededToPass(level: Int): Int =
        ceil(questionCountForLevel(level) * passThresholdForLevel(level)).toInt()

    /** The next level unlocked after passing [level] (50 stays 50). */
    fun nextLevel(level: Int): Int = (level.coerceIn(1, 50) + 1).coerceAtMost(50)
}
