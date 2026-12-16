package com.sibaqalmaalumat.app.domain.usecase

import com.sibaqalmaalumat.app.domain.model.Achievement
import com.sibaqalmaalumat.app.domain.model.Bot
import com.sibaqalmaalumat.app.domain.model.Power
import com.sibaqalmaalumat.app.domain.model.Profile
import com.sibaqalmaalumat.app.domain.selection.Mulberry32

/**
 * Tournament rules (SPEC §4.7): 3 knockout rounds vs سراج ← حافظ ← قارئ.
 * Losing a round ends the tournament; winning all 3 = champion + 100 XP.
 */
object TournamentRules {

    const val ROUND_COUNT = 3
    const val championBonusXp = 100

    fun roundOpponents(): List<Bot> = listOf(Bot.SIRAJ, Bot.HAFIZ, Bot.QARI)

    /**
     * A fresh tournament at the round length the player picked
     * (5/10/15/20, default the historical 10). The length is locked
     * for all 3 rounds — [afterRound] carries it — so the champion
     * bonus always matches the tournament actually played.
     */
    fun start(questionCount: Int = MatchLength.DEFAULT): TournamentState =
        TournamentState(
            round = 1,
            opponent = Bot.SIRAJ,
            questionCount = MatchLength.sanitize(questionCount),
        )

    /** State after a round: advance, or end (champion only after round 3). */
    fun afterRound(state: TournamentState, won: Boolean): TournamentState {
        if (state.over) return state
        if (!won) return state.copy(over = true, champion = false)
        if (state.round >= ROUND_COUNT) return state.copy(over = true, champion = true)
        val nextRound = state.round + 1
        return state.copy(round = nextRound, opponent = roundOpponents()[nextRound - 1])
    }

    /**
     * Champion reward (Konan 2026-12-16): the XP is granted on EVERY
     * tournament win — the UI promises «كسبت X نقطة خبرة» each time —
     * while the CHAMPION achievement itself is a one-time grant.
     * [championXp] is Scoring.tournamentChampionXp(questionCount),
     * computed by the caller.
     */
    fun applyChampionWin(profile: Profile, championXp: Int): Profile =
        profile.copy(
            xp = profile.xp + championXp.coerceAtLeast(0),
            achievements = profile.achievements + Achievement.CHAMPION.id,
        )

    data class TournamentState(
        val round: Int,
        val opponent: Bot,
        val over: Boolean = false,
        val champion: Boolean = false,
        /** Questions per round, picked before round 1 and locked. */
        val questionCount: Int = MatchLength.DEFAULT,
        /** True once round 1 has been started at [questionCount]. */
        val started: Boolean = false,
    )
}

/**
 * Daily quests (SPEC §3.14 / MAP §3.14): 3 fixed quests.
 * play-race: play 1 race (+30 XP); correct-10: 10 correct answers (+50 XP);
 * daily: complete the daily challenge (+60 XP).
 * Streak bonus: 15 x min(7, streakDays) XP, claimable once a day.
 */
object QuestRules {

    data class Quest(val id: String, val labelAr: String, val target: Int, val rewardXp: Int)

    fun quests(): List<Quest> = listOf(
        Quest("play-race", "العب سباقاً واحداً", 1, 30),
        Quest("correct-10", "أجب عن 10 إجابات صحيحة", 10, 50),
        Quest("daily", "أكمل التحدي اليومي", 1, 60),
    )

    /** Which quests are complete today, from today's counters. */
    fun progressForDay(racesPlayed: Int, correctAnswers: Int, dailyDone: Boolean): Map<String, Boolean> =
        mapOf(
            "play-race" to (racesPlayed >= 1),
            "correct-10" to (correctAnswers >= 10),
            "daily" to dailyDone,
        )

    /** Streak bonus XP: 15 x min(7, streakDays). */
    fun streakBonusXp(streakDays: Int): Int = 15 * minOf(7, streakDays.coerceAtLeast(0))
}

/**
 * Wheel of fortune (SPEC §3.14 / MAP §3.14): once a day, 6 segments —
 * +25/+50/+100 XP, +1 skip, +1 remove-two, +1 extra-time.
 */
object WheelRules {

    data class Segment(val labelAr: String, val xp: Int = 0, val power: Power? = null)

    fun segments(): List<Segment> = listOf(
        Segment("25 نقطة خبرة", xp = 25),
        Segment("50 نقطة خبرة", xp = 50),
        Segment("100 نقطة خبرة", xp = 100),
        Segment("قدرة تخطٍّ", power = Power.SKIP),
        Segment("قدرة حذف خيارين", power = Power.REMOVE_TWO),
        Segment("قدرة وقت إضافي", power = Power.EXTRA_TIME),
    )

    /** Deterministic spin from a seed (date-seeded in the UI). */
    fun spin(seed: Int): Segment {
        val rng = Mulberry32(seed)
        return segments()[rng.nextInt(segments().size)]
    }

    /**
     * XP paid instead of a power segment when that power is already at
     * the inventory cap — the middle XP segment, so a full inventory
     * never turns the day's spin into a prize of nothing.
     */
    const val FULL_POWER_FALLBACK_XP = 50

    /** What a spin actually grants, given how many of its power are held. */
    data class Outcome(
        val segment: Segment,
        val xpGranted: Int,
        val powerGranted: Boolean,
        /** Honest result line: what the player really received. */
        val messageAr: String,
    )

    /**
     * Resolve [segment] against the held count of its power. A power
     * segment at the cap converts to [FULL_POWER_FALLBACK_XP] XP and
     * says so; every other segment grants exactly what it shows.
     */
    fun resolve(segment: Segment, heldCount: Int): Outcome {
        val power = segment.power
            ?: return Outcome(segment, xpGranted = segment.xp, powerGranted = false, messageAr = segment.labelAr)
        if (heldCount >= PowerInventory.MAX_PER_KIND) {
            val cap = PowerInventory.MAX_PER_KIND
            return Outcome(
                segment,
                xpGranted = FULL_POWER_FALLBACK_XP,
                powerGranted = false,
                messageAr = "${segment.labelAr} ممتلئة ($cap/$cap) — أخذت $FULL_POWER_FALLBACK_XP نقطة خبرة بدلاً منها",
            )
        }
        return Outcome(segment, xpGranted = 0, powerGranted = true, messageAr = segment.labelAr)
    }
}
