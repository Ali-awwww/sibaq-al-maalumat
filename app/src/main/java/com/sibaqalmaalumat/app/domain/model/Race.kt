package com.sibaqalmaalumat.app.domain.model

/** Race modes (SPEC §4). Online modes exist in the model but are gated offline in BUILD-1. */
enum class RaceMode(val id: String, val labelAr: String, val needsInternet: Boolean = false) {
    TRAINING("training", "تدريب"),
    SURVIVAL("survival", "البقاء"),
    TIME_TRIAL_60("time-trial-60", "سباق الزمن 60"),
    TIME_TRIAL_120("time-trial-120", "سباق الزمن 120"),
    CAMPAIGN("campaign", "الحملة"),
    HIFZ("hifz", "الحفظ"),
    TOURNAMENT("tournament", "البطولة"),
    DAILY("daily", "التحدي اليومي"),
    RANDOM_ONLINE("random-online", "سباق سريع أونلاين", needsInternet = true),
    FRIEND_ROOM("friend-room", "غرفة أصدقاء", needsInternet = true),
    ASYNC("async", "غير متزامن", needsInternet = true),
    TEAM_BATTLE("team-battle", "معركة فريق", needsInternet = true),
    TEACHER("teacher", "المعلم", needsInternet = true),
    GHOST("ghost", "سباق شبح", needsInternet = true),
}

/**
 * One-time powers — once per race. Ali's final set (round 2): skip,
 * remove-two, extra-time. Freeze/double were retired and replaced;
 * stored inventory of the retired kinds is converted 1:1 by the
 * 2 -> 3 database migration (freeze -> remove-two, double -> extra-time).
 */
enum class Power(val id: String, val labelAr: String, val emoji: String) {
    SKIP("skip", "تخطّ", "⏭️"),
    REMOVE_TWO("remove-two", "احذف خيارين", "✂️"),
    EXTRA_TIME("extra-time", "وقت إضافي", "⏳");
}

/**
 * The bot opponents (SPEC §4.1) — also the player-chosen difficulty
 * levels: سراج easy, حافظ medium, قارئ hard. The level is real, not a
 * name only: [com.sibaqalmaalumat.app.domain.usecase.BotEngine] gives
 * each bot its own accuracy and answer-delay range, and the tournament
 * rounds escalate سراج ← حافظ ← قارئ.
 */
enum class Bot(val nameAr: String, val levelLabelAr: String) {
    SIRAJ("سراج", "سهل"),
    HAFIZ("حافظ", "متوسط"),
    QARI("قارئ", "صعب");
}

/** One answered question, kept for the result screen + answer review. */
data class AnswerRecord(
    val question: Question,
    /** Index chosen by the player into display options (or -1 for timeout), null for ORDER until confirmed. */
    val chosenIndex: Int?,
    /** The player's submitted order for ORDER questions. */
    val chosenOrder: List<String>?,
    val correct: Boolean,
    val points: Int,
    /** Milliseconds the player took on this question. */
    val answerTimeMs: Long,
    /** True when the player answered before the bot. */
    val beforeBot: Boolean,
    /** Online anti-cheat: correct but faster than readable (v1.0.3). */
    val tooFast: Boolean = false,
)

/** Final result of a finished race (SPEC §3.3). */
data class RaceResult(
    val mode: RaceMode,
    val playerScore: Int,
    val opponentScore: Int,
    val opponentName: String,
    val correct: Int,
    val total: Int,
    val won: Boolean,
    val xpEarned: Int,
    val answers: List<AnswerRecord>,
    val stars: Int = 0,
    val level: Int = 0,
    val newAchievements: List<Achievement> = emptyList(),
    /** Campaign level played (mode == CAMPAIGN). */
    val campaignLevel: Int = 0,
    /** Team-battle ally points: +3 per correct answer (SPEC §4.12). */
    val allyPoints: Int = 0,
    /** Questions in the match as dealt (picked length, pool-capped). */
    val questionCount: Int = 0,
    /** Plain-language note when the result needs one (e.g. opponent wait expired). */
    val note: String? = null,
) {
    val accuracy: Double get() =
        if (total <= 0) 0.0 else (correct.toDouble() / total).coerceIn(0.0, 1.0)
    /** A draw in a live race (equal scores after tiebreaks, SPEC §4.1). */
    val draw: Boolean get() =
        (mode == RaceMode.RANDOM_ONLINE || mode == RaceMode.FRIEND_ROOM) && playerScore == opponentScore
    val averageAnswerTimeMs: Long get() =
        if (answers.isEmpty()) 0 else answers.sumOf { it.answerTimeMs.coerceAtLeast(0) } / answers.size
}

/**
 * Mutable state of a live race, held by the RaceViewModel (SPEC §6.2).
 * The timer is measured from a start timestamp, never from tick counts (§4.1).
 */
data class RaceState(
    val mode: RaceMode,
    val questions: List<Question>,
    val questionIndex: Int = 0,
    val playerScore: Int = 0,
    val opponentScore: Int = 0,
    val opponentName: String = Bot.SIRAJ.nameAr,
    val streak: Int = 0,
    val bestStreakInRace: Int = 0,
    /** Points the bot has "banked" so far (drives the opponent runner). */
    val botAnsweredCurrent: Boolean = false,
    val botCorrectCurrent: Boolean = false,
    /** Powers still unused in this race. */
    val powersLeft: Set<Power> = Power.entries.toSet(),
    /** Option indices removed by remove-two on the current question. */
    val removedOptionIndices: Set<Int> = emptySet(),
    /** Extra seconds granted by extra-time on the current question. */
    val questionBonusSeconds: Int = 0,
    val answers: List<AnswerRecord> = emptyList(),
    val feedbackUntilMs: Long = 0L,
    val finished: Boolean = false,
    /** Epoch ms when the current question started (timer anchor). */
    val questionStartedAtMs: Long = 0L,
    /** Epoch ms when the whole race started (async tiebreak / mode clock). */
    val raceStartedAtMs: Long = 0L,
    /** Epoch ms when the mode clock ends (time trial / timed rooms), 0 = none. */
    val modeEndsAtMs: Long = 0L,
    /** Campaign level being played (mode == CAMPAIGN). */
    val campaignLevel: Int = 0,
    /** Hifz type being trained (mode == HIFZ), null = mixed. */
    val hifzType: HifzType? = null,
    /**
     * Seconds allowed for the CURRENT question: offline it follows the
     * question's difficulty (easy 15 / medium 10 / hard 5, set by the
     * ViewModel at each question); online/async it is the room's agreed
     * timer for the whole race.
     */
    val questionSeconds: Int = 15,
    /** Opponent's last polled question index (live races). */
    val opponentQuestionIndex: Int = 0,
    /** Sudden-death tiebreak rounds used so far (live races, max 3). */
    val tiebreakRound: Int = 0,
    /** True while a tiebreak question is showing. */
    val tiebreakActive: Boolean = false,
    /** Regular question count (online races append 3 spare tiebreak questions). */
    val regularQuestionCount: Int = 0,
    /** Live race: I finished, waiting for the opponent's last answer. */
    val waitingForOpponent: Boolean = false,
) {
    val currentQuestion: Question? get() = questions.getOrNull(questionIndex)
    /** This question's full window: base seconds + extra-time bonus. */
    val effectiveQuestionSeconds: Int get() = questionSeconds + questionBonusSeconds
    /** Regular questions (excluding spare tiebreak questions). */
    val totalQuestions: Int get() = if (regularQuestionCount > 0) regularQuestionCount else questions.size
    val isLastQuestion: Boolean get() =
        if (tiebreakActive) questionIndex >= questions.size - 1
        else questionIndex >= totalQuestions - 1
    /** Runner progress 0..10 steps (SPEC §4.1: correct/total x 10). */
    val playerSteps: Int get() =
        if (totalQuestions <= 0) 0
        else (answers.count { it.correct } * 10 / totalQuestions).coerceIn(0, 10)
}
