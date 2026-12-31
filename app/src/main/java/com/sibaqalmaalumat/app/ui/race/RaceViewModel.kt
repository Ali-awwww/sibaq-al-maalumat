package com.sibaqalmaalumat.app.ui.race

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sibaqalmaalumat.app.data.repository.DailyRepository
import com.sibaqalmaalumat.app.data.repository.OnlineRepository
import com.sibaqalmaalumat.app.data.repository.ProfileRepository
import com.sibaqalmaalumat.app.data.repository.QuestRepository
import com.sibaqalmaalumat.app.data.repository.QuestionRepository
import com.sibaqalmaalumat.app.data.repository.WeeklyLeagueRepository
import com.sibaqalmaalumat.app.domain.model.Achievement
import com.sibaqalmaalumat.app.domain.model.LiveFinishData
import com.sibaqalmaalumat.app.domain.model.LiveRaceLink
import com.sibaqalmaalumat.app.domain.model.LiveSession
import com.sibaqalmaalumat.app.domain.model.AnswerRecord
import com.sibaqalmaalumat.app.domain.model.Bot
import com.sibaqalmaalumat.app.domain.model.HifzType
import com.sibaqalmaalumat.app.domain.model.Power
import com.sibaqalmaalumat.app.domain.model.Question
import com.sibaqalmaalumat.app.domain.model.RaceMode
import com.sibaqalmaalumat.app.domain.model.RaceResult
import com.sibaqalmaalumat.app.domain.model.RaceState
import com.sibaqalmaalumat.app.domain.scoring.Scoring
import com.sibaqalmaalumat.app.domain.selection.Mulberry32
import com.sibaqalmaalumat.app.domain.selection.QuestionSelection
import com.sibaqalmaalumat.app.domain.selection.seededShuffle
import com.sibaqalmaalumat.app.domain.usecase.BotEngine
import com.sibaqalmaalumat.app.domain.usecase.CampaignRules
import com.sibaqalmaalumat.app.domain.usecase.MatchLength
import com.sibaqalmaalumat.app.domain.usecase.PowerRules
import com.sibaqalmaalumat.app.domain.usecase.QuestionTimer
import com.sibaqalmaalumat.app.util.Haptics
import com.sibaqalmaalumat.app.util.Sounds
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Default per-question timer (SPEC §4.1): the easy/room value. Offline
 *  questions are timed by difficulty via [QuestionTimer] (15/10/5 s). */
const val QUESTION_SECONDS = QuestionTimer.DEFAULT_SECONDS

/** Feedback pause after answering: exactly 3 s (SPEC §4.1). */
const val FEEDBACK_MS = 3000L

/**
 * The race engine (slices 1, 2, 4): one ViewModel drives every race mode.
 * Timers are measured from start timestamps, never from tick counts (§4.1),
 * so pause/resume cannot grant extra time.
 */
class RaceViewModel(
    private val questionsRepo: QuestionRepository,
    private val profilesRepo: ProfileRepository,
    private val sounds: Sounds,
    private val haptics: Haptics,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    /** Test/screenshot seam: when false, no timer or bot jobs run. */
    private val timersEnabled: Boolean = true,
    /** Slice 5-8 progress repositories (null in unit tests that do not need them). */
    private val dailyRepository: DailyRepository? = null,
    private val questRepository: QuestRepository? = null,
    private val weeklyLeagueRepository: WeeklyLeagueRepository? = null,
    /** Store a question report locally (no account needed); true = saved. */
    private val reportQuestion: (suspend (questionId: Int, reason: String) -> Boolean)? = null,
    /** Recently answered question ids, avoided when picking a new race. */
    private val loadRecentQuestionIds: (suspend () -> List<Int>)? = null,
    /** Record answered question ids (seen counter + recent list). */
    private val recordSeenQuestions: (suspend (List<Int>) -> Unit)? = null,
    /** When false, feedback card stays open until the player taps Next. */
    private val isAutoAdvanceEnabled: suspend () -> Boolean = { true },
) : ViewModel() {

    private val _state = MutableStateFlow<RaceState?>(null)
    val state: StateFlow<RaceState?> = _state.asStateFlow()

    private val _result = MutableStateFlow<RaceResult?>(null)
    val result: StateFlow<RaceResult?> = _result.asStateFlow()

    private val _secondsLeft = MutableStateFlow(QUESTION_SECONDS)
    val secondsLeft: StateFlow<Int> = _secondsLeft.asStateFlow()

    private val _modeSecondsLeft = MutableStateFlow<Int?>(null)
    val modeSecondsLeft: StateFlow<Int?> = _modeSecondsLeft.asStateFlow()

    /** The player's current picked order for ORDER questions. */
    private val _pickedOrder = MutableStateFlow<List<String>>(emptyList())
    val pickedOrder: StateFlow<List<String>> = _pickedOrder.asStateFlow()

    /** Questions the player reported in this race (button shows «تم الإبلاغ ✓»). */
    private val _reportedQuestionIds = MutableStateFlow<Set<Int>>(emptySet())
    val reportedQuestionIds: StateFlow<Set<Int>> = _reportedQuestionIds.asStateFlow()

    private var timerJob: Job? = null
    private var botJob: Job? = null
    private var feedbackJob: Job? = null
    private var pollJob: Job? = null
    private var waitJob: Job? = null
    private var liveLink: LiveRaceLink? = null
    private var liveSession: LiveSession? = null
    /** Ghost race: final ghost score (v2 links carry nothing else). */
    private var ghostScore: Int = 0
    /** Legacy v1 ghost links only: recorded per-question correctness. */
    private var ghostCorrect: List<Boolean>? = null
    private var recentQuestionIds: Set<Int> = emptySet()
    private var waitExpired = false
    private var rng = Mulberry32(1)
    private var answeredCurrent = false
    private var botCorrectCount = 0
    private var modeClockMs: Long = 0L
    /** Chosen bot difficulty level for this race (سراج/حافظ/قارئ). */
    private var botOpponent: Bot = Bot.SIRAJ

    /** Player-chosen category for this race (round 2); null = «الكل». */
    private var raceCategory: String? = null

    /** Clear the current race (rematch / leaving the screen). */
    fun reset() {
        timerJob?.cancel()
        botJob?.cancel()
        feedbackJob?.cancel()
        pollJob?.cancel()
        waitJob?.cancel()
        liveLink = null
        liveSession = null
        ghostScore = 0
        ghostCorrect = null
        waitExpired = false
        _reportedQuestionIds.value = emptySet()
        answeredCurrent = false
        botCorrectCount = 0
        modeClockMs = 0L
        botOpponent = Bot.SIRAJ
        raceCategory = null
        _state.value = null
        _result.value = null
        _secondsLeft.value = QUESTION_SECONDS
        _modeSecondsLeft.value = null
        _pickedOrder.value = emptyList()
    }

    /** Start a race. Call once per race screen. */
    fun start(
        mode: RaceMode,
        level: Int = 0,
        hifzType: HifzType? = null,
        category: String? = null,
        kidsMode: Boolean = false,
        opponent: Bot = Bot.SIRAJ,
        /** Picked match length (5/10/15/20); honoured only where choosable. */
        questionCount: Int = MatchLength.DEFAULT,
    ) {
        if (_state.value != null) return
        botOpponent = opponent
        // Only a known bank category filters; ""/unknown = «الكل».
        raceCategory = com.sibaqalmaalumat.app.domain.model
            .QuestionCategories.normalize(category)
        viewModelScope.launch {
            val seed = (nowMs() % Int.MAX_VALUE).toInt()
            rng = Mulberry32(seed)
            val bank = questionsRepo.regularBank()
            val hifzBank = questionsRepo.hifzBank()
            // Near-repeat prevention: avoid recently answered questions in
            // free-pick modes. Daily/campaign/hifz are fixed by design and
            // online sets must stay identical on both devices.
            recentQuestionIds = runCatching { loadRecentQuestionIds?.invoke() }
                .getOrNull()?.toSet() ?: emptySet()
            // Match length (round 2 package B): training, tournament
            // rounds and hifz deal the player's pick; daily stays at
            // its fixed 5, survival/time trial stay unbounded streams,
            // campaign keeps its level design. Hifz is capped by the
            // bank it has (20 mixed, 5 per type) — never padded with
            // repeats to reach the pick.
            val pickedCount = MatchLength.effectiveCount(mode, questionCount)
            val picked: List<Question> = when (mode) {
                RaceMode.TRAINING, RaceMode.TOURNAMENT -> QuestionSelection.trainingQuestions(
                    bank, pickedCount ?: MatchLength.DEFAULT, seed, raceCategory, kidsMode,
                    avoidIds = recentQuestionIds,
                )
                RaceMode.SURVIVAL -> QuestionSelection.shuffledStream(bank, seed, recentQuestionIds, raceCategory)
                RaceMode.TIME_TRIAL_60 -> QuestionSelection.shuffledStream(bank, seed, recentQuestionIds, raceCategory)
                RaceMode.TIME_TRIAL_120 -> QuestionSelection.shuffledStream(bank, seed, recentQuestionIds, raceCategory)
                RaceMode.CAMPAIGN -> campaignQuestions(bank, level)
                RaceMode.HIFZ -> hifzQuestions(
                    hifzBank, hifzType, seed, pickedCount ?: MatchLength.DEFAULT,
                )
                RaceMode.DAILY -> dailyQuestions(bank)
                else -> QuestionSelection.trainingQuestions(
                    bank, MatchLength.DEFAULT, seed, raceCategory, kidsMode,
                    avoidIds = recentQuestionIds,
                )
            }
            modeClockMs = when (mode) {
                RaceMode.TIME_TRIAL_60 -> 60_000L
                RaceMode.TIME_TRIAL_120 -> 120_000L
                else -> 0L
            }
            val now = nowMs()
            _state.value = RaceState(
                mode = mode,
                questions = picked,
                opponentName = if (mode == RaceMode.CAMPAIGN) "🎯" else opponent.nameAr,
                questionStartedAtMs = now,
                raceStartedAtMs = now,
                modeEndsAtMs = if (modeClockMs > 0) now + modeClockMs else 0L,
                campaignLevel = level,
                hifzType = hifzType,
                questionSeconds = QuestionTimer.effectiveSeconds(
                    mode, picked.firstOrNull(), QUESTION_SECONDS,
                ),
            )
            _modeSecondsLeft.value = if (modeClockMs > 0) (modeClockMs / 1000).toInt() else null
            beginQuestion()
        }
    }

    /**
     * Start a live online race (slice 6): the questions are the room-seeded
     * set (regular count + 3 spare tiebreak questions), the timer comes
     * from the room settings, and the opponent feed is the live link.
     * [startIndex]/[startingScore] resume a cached race (SPEC §2.2-أ).
     */
    fun startOnline(
        session: LiveSession,
        questions: List<Question>,
        link: LiveRaceLink,
        startIndex: Int = 0,
        startingScore: Int = 0,
    ) {
        if (_state.value != null) return
        liveLink = link
        liveSession = session
        val now = nowMs()
        _state.value = RaceState(
            mode = session.mode,
            questions = questions,
            questionIndex = startIndex.coerceIn(0, questions.size - 1),
            playerScore = startingScore,
            opponentName = session.opponentName,
            questionStartedAtMs = now,
            raceStartedAtMs = now,
            modeEndsAtMs = if ((session.matchSeconds ?: 0) > 0) now + (session.matchSeconds!! * 1000L) else 0L,
            questionSeconds = session.questionSeconds,
            regularQuestionCount = session.questionCount,
        )
        _secondsLeft.value = session.questionSeconds
        _modeSecondsLeft.value = session.matchSeconds
        beginQuestion()
        startOpponentPoll()
    }

    /** Perform one best-effort opponent poll and re-evaluate waiting completion. */
    private suspend fun pollOpponentOnce() {
        val s = _state.value ?: return
        if (s.finished) return
        val link = liveLink ?: return
        try {
            val (score, index) = link.pollOpponent() ?: return
            _state.update {
                it?.copy(opponentScore = score, opponentQuestionIndex = index)
            }
            // Waiting for the opponent's last answer: re-decide now
            // that their answer may have arrived.
            if (_state.value?.waitingForOpponent == true) finishRace()
        } catch (_: Exception) {
            // Polling is best-effort; the next round retries.
        }
    }

    /** Poll the opponent's score every 2 s (SPEC §5.2 polling fallback). */
    private fun startOpponentPoll(pollImmediately: Boolean = false) {
        if (!timersEnabled) return
        pollJob?.cancel()
        pollJob = viewModelScope.launch {
            if (pollImmediately) pollOpponentOnce()
            while (true) {
                delay(2000)
                val s = _state.value ?: return@launch
                if (s.finished) return@launch
                pollOpponentOnce()
            }
        }
    }

    /**
     * Start an async turn (slice 7, SPEC §4.11): I play the room-seeded
     * set alone, in my own time; scores are compared after I submit.
     * No bot, no live link — the opponent lane stays empty until the
     * compare screen.
     */
    fun startAsync(questions: List<Question>, questionSeconds: Int = 15) {
        if (_state.value != null) return
        val now = nowMs()
        _state.value = RaceState(
            mode = RaceMode.ASYNC,
            questions = questions,
            opponentName = "—",
            questionStartedAtMs = now,
            raceStartedAtMs = now,
            questionSeconds = questionSeconds,
            regularQuestionCount = questions.size,
        )
        _secondsLeft.value = questionSeconds
        beginQuestion()
    }

    /**
     * Start a ghost race (slice 7, SPEC §4.11): the opponent replays a
     * recorded round. A v2 link carries only the final score, which climbs
     * evenly halfway through each question; a legacy v1 link replays its
     * recorded per-question correctness exactly.
     */
    fun startGhost(
        questions: List<Question>,
        ghostScore: Int,
        ghostName: String,
        legacyCorrect: List<Boolean>? = null,
    ) {
        if (_state.value != null) return
        this.ghostScore = ghostScore
        this.ghostCorrect = legacyCorrect
        val now = nowMs()
        _state.value = RaceState(
            mode = RaceMode.GHOST,
            questions = questions,
            opponentName = ghostName,
            questionStartedAtMs = now,
            raceStartedAtMs = now,
            questionSeconds = QuestionTimer.effectiveSeconds(
                RaceMode.GHOST, questions.firstOrNull(), QUESTION_SECONDS,
            ),
            regularQuestionCount = questions.size,
        )
        _secondsLeft.value = _state.value!!.questionSeconds
        beginQuestion()
    }

    /**
     * Start a team battle (slice 7, SPEC §4.12): my team vs one of the
     * three fixed rival teams — a simulation, labelled so in the UI.
     * The bot plays the rival; a correct answer adds +3 ally points.
     */
    fun startTeamBattle(rivalName: String, questions: List<Question>) {
        if (_state.value != null) return
        val now = nowMs()
        _state.value = RaceState(
            mode = RaceMode.TEAM_BATTLE,
            questions = questions,
            opponentName = rivalName,
            questionStartedAtMs = now,
            raceStartedAtMs = now,
            questionSeconds = QuestionTimer.effectiveSeconds(
                RaceMode.TEAM_BATTLE, questions.firstOrNull(), QUESTION_SECONDS,
            ),
            regularQuestionCount = questions.size,
        )
        _secondsLeft.value = _state.value!!.questionSeconds
        beginQuestion()
    }

    private fun campaignQuestions(bank: List<Question>, level: Int): List<Question> {
        val chapter = CampaignRules.chapterForLevel(level)
        val (easy, medium, hard) = chapter.mix(level)
        val seedRng = Mulberry32(CampaignRules.levelSeed(level))
        fun pick(difficulty: com.sibaqalmaalumat.app.domain.model.Difficulty, n: Int): List<Question> {
            val pool = bank.filter { it.difficulty == difficulty }
            return seededShuffle(pool, seedRng).take(n)
        }
        return seededShuffle(
            pick(com.sibaqalmaalumat.app.domain.model.Difficulty.EASY, easy) +
                pick(com.sibaqalmaalumat.app.domain.model.Difficulty.MEDIUM, medium) +
                pick(com.sibaqalmaalumat.app.domain.model.Difficulty.HARD, hard),
            seedRng,
        )
    }

    private fun hifzQuestions(
        bank: List<Question>,
        type: HifzType?,
        seed: Int,
        count: Int,
    ): List<Question> {
        val pool = if (type == null) bank else bank.filter { it.hifzType == type }
        // take() caps at the pool: one type holds 5, mixed holds 20.
        return seededShuffle(pool, Mulberry32(seed)).take(count)
    }

    private fun dailyQuestions(bank: List<Question>): List<Question> {
        val today = java.time.LocalDate.now()
        val dateSeed = today.year * 10000 + today.monthValue * 100 + today.dayOfMonth
        return QuestionSelection.dailyQuestions(bank, dateSeed)
    }

    private fun beginQuestion() {
        val s = _state.value ?: return
        answeredCurrent = false
        _pickedOrder.value = emptyList()
        // Offline: this question's difficulty sets its timer (15/10/5 s).
        // Online/async: s.questionSeconds is the room's agreed timer and
        // effectiveSeconds returns it unchanged. The extra-time bonus and
        // removed options are per-question and reset here; the bonus is
        // granted on top of this window (questionBonusSeconds), so
        // questionSeconds always stays the original window.
        val seconds = QuestionTimer.effectiveSeconds(s.mode, s.currentQuestion, s.questionSeconds)
        _state.update {
            it?.copy(
                questionStartedAtMs = nowMs(),
                botAnsweredCurrent = false,
                botCorrectCurrent = false,
                questionSeconds = seconds,
                removedOptionIndices = emptySet(),
                questionBonusSeconds = 0,
            )
        }
        _secondsLeft.value = seconds
        startTimer()
        scheduleBot()
    }

    private fun startTimer() {
        if (!timersEnabled) return
        timerJob?.cancel()
        timerJob = viewModelScope.launch {
            while (true) {
                val s = _state.value ?: return@launch
                if (s.finished) return@launch
                val now = nowMs()
                val elapsed = now - s.questionStartedAtMs
                val left = s.effectiveQuestionSeconds - (elapsed / 1000).toInt()
                _secondsLeft.value = left.coerceAtLeast(0)
                if (s.modeEndsAtMs > 0) {
                    val modeLeft = ((s.modeEndsAtMs - now) / 1000).toInt()
                    _modeSecondsLeft.value = modeLeft.coerceAtLeast(0)
                    if (modeLeft <= 0) {
                        finishRace()
                        return@launch
                    }
                }
                if (left <= 0 && !answeredCurrent) {
                    onTimeout()
                    return@launch
                }
                delay(100)
            }
        }
    }

    /** Modes with a bot/ghost opponent answering alongside the player. */
    private fun hasBotOpponent(mode: RaceMode): Boolean = when (mode) {
        RaceMode.TIME_TRIAL_60, RaceMode.TIME_TRIAL_120, RaceMode.HIFZ,
        RaceMode.CAMPAIGN, RaceMode.DAILY, RaceMode.RANDOM_ONLINE,
        RaceMode.FRIEND_ROOM, RaceMode.ASYNC -> false
        else -> true
    }

    /**
     * Resolve the bot's pending answer when the player answers (or skips)
     * first. The bot still gets its answer — 5 points when the player was
     * already correct, 10 when it is the first correct answer, exactly as
     * the web race scores it. Before this, answering before the bot's
     * delay cancelled its answer entirely, so a fast player shut the bot
     * out of every question and the score comparison was meaningless.
     * Returns (opponentScore, botAnsweredCurrent, botCorrectCurrent).
     */
    private fun pendingBotResult(
        s: RaceState,
        playerCorrect: Boolean,
    ): Triple<Int, Boolean, Boolean> {
        if (!timersEnabled || s.botAnsweredCurrent || !hasBotOpponent(s.mode)) {
            return Triple(s.opponentScore, s.botAnsweredCurrent, s.botCorrectCurrent)
        }
        val q = s.currentQuestion
            ?: return Triple(s.opponentScore, s.botAnsweredCurrent, s.botCorrectCurrent)
        val legacy = ghostCorrect
        val botCorrect: Boolean
        val newOpponentScore: Int
        if (s.mode == RaceMode.GHOST && legacy != null) {
            botCorrect = legacy.getOrNull(s.questionIndex) ?: false
            newOpponentScore = s.opponentScore + if (botCorrect) 10 else 0
        } else if (s.mode == RaceMode.GHOST) {
            newOpponentScore = com.sibaqalmaalumat.app.domain.usecase.GhostLink
                .scoreAfterQuestion(ghostScore, s.questionIndex, s.totalQuestions)
            botCorrect = newOpponentScore > s.opponentScore
        } else {
            botCorrect = BotEngine.answersCorrectly(q, rng, botOpponent)
            newOpponentScore = s.opponentScore +
                if (botCorrect) (if (playerCorrect) 5 else 10) else 0
        }
        if (botCorrect) botCorrectCount++
        return Triple(newOpponentScore, true, botCorrect)
    }

    /** The bot answers after a random delay for its level (SPEC §4.1). */
    private fun scheduleBot() {
        if (!timersEnabled) return
        botJob?.cancel()
        val s = _state.value ?: return
        if (!hasBotOpponent(s.mode)) return // No bot in these modes (SPEC §4.1); live races use the link.
        botJob = viewModelScope.launch {
            // A ghost replays the recorded round: it answers halfway
            // through the question, correctly exactly when the original
            // player did (slice 7, SPEC §4.11).
            val isGhost = s.mode == RaceMode.GHOST
            // Bot/ghost delays scale with this question's difficulty
            // window (15/10/5 s).
            val delayMs = if (isGhost) {
                QuestionTimer.ghostDelayMs(s.questionSeconds)
            } else {
                BotEngine.answerDelayMs(rng, botOpponent, s.questionSeconds)
            }
            delay(delayMs)
            val current = _state.value ?: return@launch
            if (answeredCurrent || current.finished) return@launch
            val q = current.currentQuestion ?: return@launch
            val legacy = ghostCorrect
            val botCorrect: Boolean
            val newOpponentScore: Int
            if (isGhost && legacy != null) {
                botCorrect = legacy.getOrNull(current.questionIndex) ?: false
                newOpponentScore = current.opponentScore + if (botCorrect) 10 else 0
            } else if (isGhost) {
                // v2 ghost: even climb to the recorded total, ending exact.
                newOpponentScore = com.sibaqalmaalumat.app.domain.usecase.GhostLink
                    .scoreAfterQuestion(ghostScore, current.questionIndex, current.totalQuestions)
                botCorrect = newOpponentScore > current.opponentScore
            } else {
                botCorrect = BotEngine.answersCorrectly(q, rng, botOpponent)
                newOpponentScore = current.opponentScore + if (botCorrect) 10 else 0
            }
            if (botCorrect) botCorrectCount++
            _state.update {
                it?.copy(
                    botAnsweredCurrent = true,
                    botCorrectCurrent = botCorrect,
                    opponentScore = newOpponentScore,
                )
            }
        }
    }

    /** Player taps an answer option (MCQ / BOOLEAN / COMPLETE). */
    fun answer(optionIndex: Int) {
        val s = _state.value ?: return
        if (answeredCurrent || s.finished) return
        val q = s.currentQuestion ?: return
        if (optionIndex in s.removedOptionIndices) return
        val correct = optionIndex == q.correctIndex
        recordAnswer(chosenIndex = optionIndex, chosenOrder = null, correct = correct)
    }

    /** Player taps an option while building an ORDER answer. */
    fun toggleOrderOption(option: String) {
        val picked = _pickedOrder.value.toMutableList()
        if (picked.contains(option)) picked.remove(option) else picked.add(option)
        _pickedOrder.value = picked
    }

    /** Player confirms an ORDER answer. */
    fun confirmOrder() {
        val s = _state.value ?: return
        if (answeredCurrent || s.finished) return
        val q = s.currentQuestion ?: return
        val correct = q.isCorrectOrder(_pickedOrder.value)
        recordAnswer(chosenIndex = null, chosenOrder = _pickedOrder.value.toList(), correct = correct)
    }

    /**
     * Report the current question (خطأ/غموض/تكرار). Stored locally at once,
     * no account needed; uploaded later when online. The button then shows
     * «تم الإبلاغ ✓» for this question.
     */
    fun reportCurrentQuestion(reason: String) {
        val q = _state.value?.currentQuestion ?: return
        if (q.id in _reportedQuestionIds.value) return
        val reporter = reportQuestion ?: return
        viewModelScope.launch {
            val saved = runCatching { reporter(q.id, reason) }.getOrDefault(false)
            if (saved) _reportedQuestionIds.value = _reportedQuestionIds.value + q.id
        }
    }

    private fun recordAnswer(chosenIndex: Int?, chosenOrder: List<String>?, correct: Boolean) {
        val s = _state.value ?: return
        val q = s.currentQuestion ?: return
        answeredCurrent = true
        timerJob?.cancel()
        botJob?.cancel()
        val beforeBot = !s.botAnsweredCurrent
        val answerTime = nowMs() - s.questionStartedAtMs
        // Anti-cheat (v1.0.3): online correct answers faster than readable
        // lose only the speed bonus; offline is never flagged.
        val tooFast = com.sibaqalmaalumat.app.domain.usecase.AntiCheatRules
            .isTooFast(s.mode, correct, answerTime)
        // Async scoring (SPEC §4.11): 10 in the first half of the question
        // time, 5 in the second — pointsForAsyncAnswer existed but was
        // never wired, so every correct async answer scored 10.
        val points = if (s.mode == RaceMode.ASYNC) {
            // First half of the ORIGINAL window (questionSeconds, never
            // the extra-time-extended deadline): extra-time extends the
            // deadline but must not move this boundary, or it would buy
            // the 10-point half the opponent never had.
            val firstHalf = QuestionTimer.asyncFirstHalf(answerTime, s.questionSeconds)
            Scoring.pointsForAsyncAnswer(correct, firstHalf)
        } else {
            Scoring.pointsForAnswer(correct, beforeBot && !tooFast)
        }
        val (opponentScore, botAnswered, botCorrect) = pendingBotResult(s, correct)
        val record = AnswerRecord(q, chosenIndex, chosenOrder, correct, points, answerTime, beforeBot, tooFast)
        val newStreak = if (correct) s.streak + 1 else 0
        if (correct) sounds.correct() else sounds.wrong()
        if (correct) haptics.correct() else haptics.wrong()
        _state.update {
            it?.copy(
                playerScore = it.playerScore + points,
                opponentScore = opponentScore,
                botAnsweredCurrent = botAnswered,
                botCorrectCurrent = botCorrect,
                streak = newStreak,
                bestStreakInRace = maxOf(it.bestStreakInRace, newStreak),
                answers = it.answers + record,
                feedbackUntilMs = nowMs() + FEEDBACK_MS,
            )
        }
        // Live race: push my score + index to the server after each answer.
        val link = liveLink
        if (link != null) {
            val score = s.playerScore + points
            val index = s.questionIndex
            viewModelScope.launch {
                try { link.pushScore(score, index) } catch (_: Exception) { /* best effort */ }
            }
        }
        // Survival ends on the first wrong answer (after feedback, SPEC §4.3).
        // With timers off (screenshots/tests) or auto-advance disabled, the
        // feedback card stays until the player taps "next".
        if (!timersEnabled) return
        feedbackJob?.cancel()
        feedbackJob = viewModelScope.launch {
            if (!isAutoAdvanceEnabled()) return@launch
            delay(FEEDBACK_MS)
            val cur = _state.value ?: return@launch
            if (cur.mode == RaceMode.SURVIVAL && !correct) {
                finishRace()
            } else if ((cur.isLastQuestion || cur.tiebreakActive) &&
                cur.mode != RaceMode.SURVIVAL &&
                cur.mode != RaceMode.TIME_TRIAL_60 && cur.mode != RaceMode.TIME_TRIAL_120
            ) {
                // Last regular question or a sudden-death round: the fair
                // live decision (wait / next round / finish) lives in
                // finishRace, never a blind advance to the next spare.
                finishRace()
            } else {
                advance()
            }
        }
    }

    /** Timeout counts as a wrong answer (SPEC §4.1). */
    private fun onTimeout() {
        val s = _state.value ?: return
        if (answeredCurrent || s.finished) return
        recordAnswer(chosenIndex = -1, chosenOrder = null, correct = false)
    }

    /** "Next question" button: advance early from feedback (SPEC §4.1). */
    fun nextEarly() {
        val s = _state.value ?: return
        if (!answeredCurrent || s.finished) return
        feedbackJob?.cancel()
        val lastAnswerCorrect = s.answers.lastOrNull()?.correct ?: false
        if (s.mode == RaceMode.SURVIVAL && !lastAnswerCorrect) {
            finishRace()
            return
        }
        if ((s.isLastQuestion || s.tiebreakActive) && s.mode != RaceMode.SURVIVAL &&
            s.mode != RaceMode.TIME_TRIAL_60 && s.mode != RaceMode.TIME_TRIAL_120
        ) {
            finishRace()
            return
        }
        advance()
    }

    private fun advance() {
        val s = _state.value ?: return
        if (s.mode == RaceMode.SURVIVAL || s.mode == RaceMode.TIME_TRIAL_60 || s.mode == RaceMode.TIME_TRIAL_120) {
            // Endless stream: move to the next question in the shuffled list.
            val nextIndex = s.questionIndex + 1
            if (nextIndex >= s.questions.size) {
                // Re-shuffle the bank for a fresh stream (no repeats within a stream).
                viewModelScope.launch {
                    val bank = questionsRepo.regularBank()
                    val played = s.answers.map { it.question.id }.toSet()
                    val more = QuestionSelection.shuffledStream(
                        bank, (nowMs() % Int.MAX_VALUE).toInt(),
                        avoidIds = recentQuestionIds + played,
                        category = raceCategory,
                    )
                    _state.update { it?.copy(questions = it.questions + more, questionIndex = nextIndex) }
                    beginQuestion()
                }
                return
            }
            _state.update { it?.copy(questionIndex = nextIndex) }
            beginQuestion()
            return
        }
        _state.update { it?.copy(questionIndex = it.questionIndex + 1) }
        beginQuestion()
    }

    /** Use a power (once per race, SPEC §4.1). */
    fun usePower(power: Power) {
        val s = _state.value ?: return
        if (s.finished || answeredCurrent) return
        if (power !in s.powersLeft) return
        when (power) {
            Power.SKIP -> {
                sounds.click()
                // Skipping does not erase the bot's pending answer either.
                val (opponentScore, botAnswered, botCorrect) =
                    pendingBotResult(s, playerCorrect = false)
                _state.update {
                    it?.copy(
                        powersLeft = it.powersLeft - power,
                        opponentScore = opponentScore,
                        botAnsweredCurrent = botAnswered,
                        botCorrectCurrent = botCorrect,
                    )
                }
                timerJob?.cancel()
                botJob?.cancel()
                // Live race: publish my index even on a skip, or the opponent
                // would wait for an answer that is never coming.
                val link = liveLink
                if (link != null) {
                    viewModelScope.launch {
                        try { link.pushScore(s.playerScore, s.questionIndex) }
                        catch (_: Exception) { /* best effort */ }
                    }
                }
                if ((s.isLastQuestion || s.tiebreakActive) && s.mode != RaceMode.SURVIVAL) {
                    finishRace()
                } else {
                    advance()
                }
            }
            Power.REMOVE_TWO -> {
                // Not applicable (ORDER / صح-خطأ): never consumed. The UI
                // disables the button there; this is the engine guard.
                val q = s.currentQuestion ?: return
                if (!PowerRules.canRemoveTwo(q)) return
                sounds.click()
                _state.update {
                    it?.copy(
                        powersLeft = it.powersLeft - power,
                        removedOptionIndices = PowerRules.removedOptionIndices(q, rng),
                    )
                }
            }
            Power.EXTRA_TIME -> {
                // Already past the deadline: too late, never consumed.
                val elapsedMs = nowMs() - s.questionStartedAtMs
                if (elapsedMs >= s.effectiveQuestionSeconds * 1000L) return
                sounds.click()
                val bonus = PowerRules.extraTimeSeconds(s.questionSeconds)
                _state.update {
                    it?.copy(
                        powersLeft = it.powersLeft - power,
                        questionBonusSeconds = it.questionBonusSeconds + bonus,
                    )
                }
                _secondsLeft.value = _secondsLeft.value + bonus
            }
        }
    }

    /** Quit the race early (from the top bar). */
    fun quit() {
        timerJob?.cancel()
        botJob?.cancel()
        feedbackJob?.cancel()
        pollJob?.cancel()
        waitJob?.cancel()
        recordSeen(_state.value?.answers?.map { it.question.id } ?: emptyList())
        _state.update { it?.copy(finished = true, waitingForOpponent = false) }
    }

    private fun recordSeen(ids: List<Int>) {
        if (ids.isEmpty()) return
        val recorder = recordSeenQuestions ?: return
        viewModelScope.launch { runCatching { recorder(ids) } }
    }

    private fun finishRace() {
        val s = _state.value ?: return
        if (s.finished) return
        val correct = s.answers.count { it.correct }
        val total = s.answers.size
        val isLive = s.mode == RaceMode.RANDOM_ONLINE || s.mode == RaceMode.FRIEND_ROOM
        // Fair live decision (v1.0.2): never decide from a stale polled
        // score. While the opponent still owes an answer to the same last
        // question, wait (polling continues, banner explains); tied after
        // both answered -> sudden death, up to 3 rounds, each round also
        // decided only after both answered it. The wait is bounded: the
        // opponent may need their remaining question time + feedback +
        // one poll, then the race finishes with the last known score and
        // the result says so plainly.
        if (isLive) {
            val matchClockEnded = s.modeEndsAtMs > 0 && nowMs() >= s.modeEndsAtMs
            val regularCount = s.totalQuestions
            val nextSpare = regularCount + s.tiebreakRound
            val decision = com.sibaqalmaalumat.app.domain.usecase.LiveResultRules.decide(
                playerScore = s.playerScore,
                opponentScore = s.opponentScore,
                myAnsweredIndex = s.questionIndex,
                opponentAnsweredIndex = s.opponentQuestionIndex,
                tiebreakRound = s.tiebreakRound,
                spareAvailable = nextSpare < s.questions.size && !matchClockEnded,
                waitExpired = waitExpired || matchClockEnded,
            )
            when (decision) {
                com.sibaqalmaalumat.app.domain.usecase.LiveResultRules.Decision.WAIT_FOR_OPPONENT -> {
                    if (!s.waitingForOpponent) {
                        _state.update { it?.copy(waitingForOpponent = true) }
                        startOpponentPoll(pollImmediately = true)
                        waitJob?.cancel()
                        waitJob = viewModelScope.launch {
                            // Opponent may spend extra-time on this last
                            // question: their deadline is the window plus
                            // the grant, then feedback + one poll.
                            delay(
                                (s.questionSeconds +
                                    PowerRules.extraTimeSeconds(s.questionSeconds) + 15) * 1000L,
                            )
                            waitExpired = true
                            finishRace()
                        }
                    }
                    return
                }
                com.sibaqalmaalumat.app.domain.usecase.LiveResultRules.Decision.NEXT_TIEBREAK -> {
                    waitJob?.cancel()
                    waitExpired = false
                    _state.update {
                        it?.copy(
                            questionIndex = nextSpare,
                            tiebreakRound = it.tiebreakRound + 1,
                            tiebreakActive = true,
                            waitingForOpponent = false,
                        )
                    }
                    beginQuestion()
                    startOpponentPoll()
                    return
                }
                com.sibaqalmaalumat.app.domain.usecase.LiveResultRules.Decision.FINISH -> Unit
            }
        }
        timerJob?.cancel()
        botJob?.cancel()
        feedbackJob?.cancel()
        pollJob?.cancel()
        waitJob?.cancel()
        val opponentBehind = isLive && s.opponentQuestionIndex < s.questionIndex
        val resultNote = when {
            opponentBehind ->
                "انتهت مهلة انتظار الخصم — حُسم السباق بالنتيجة المعروفة وقتها."
            isLive && s.tiebreakActive && s.playerScore == s.opponentScore ->
                "تعادل بعد الأسئلة الفاصلة — لا فائز في هذا السباق."
            isLive && s.tiebreakActive ->
                "حُسم السباق في السؤال الفاصل."
            else -> null
        }
        recordSeen(s.answers.map { it.question.id })
        val won = when (s.mode) {
            RaceMode.CAMPAIGN -> CampaignRules.passed(correct, s.campaignLevel)
            RaceMode.HIFZ -> com.sibaqalmaalumat.app.domain.scoring.Scoring.hifzPassed(correct, total)
            RaceMode.SURVIVAL, RaceMode.TIME_TRIAL_60, RaceMode.TIME_TRIAL_120 -> correct > 0
            else -> s.playerScore > s.opponentScore
        }
        val stars = if (s.mode == RaceMode.CAMPAIGN) CampaignRules.stars(correct, s.campaignLevel) else 0
        val passed = won
        // XP bonus scales to the questions actually dealt; weekly
        // league points are this same XP, so they scale with it.
        val xp = Scoring.xpForRace(
            s.mode, s.playerScore, won, stars, passed,
            questionCount = s.totalQuestions,
        )
        // Team battle: +3 ally points per correct answer (SPEC §4.12).
        val allyPoints = if (s.mode == RaceMode.TEAM_BATTLE) correct * 3 else 0
        val finalState = s.copy(finished = true, waitingForOpponent = false)
        _state.value = finalState
        _result.value = RaceResult(
            mode = s.mode,
            playerScore = s.playerScore,
            opponentScore = s.opponentScore,
            opponentName = s.opponentName,
            correct = correct,
            total = total,
            won = won,
            xpEarned = xp,
            answers = s.answers,
            stars = stars,
            campaignLevel = s.campaignLevel,
            allyPoints = allyPoints,
            questionCount = s.totalQuestions,
            note = resultNote,
        )
        viewModelScope.launch {
            try {
                val today = java.time.LocalDate.now().toString()
                // Daily challenge: first completion today adds +50 XP and the
                // daily achievement (dual enforcement, SPEC §4.8).
                var finalXp = xp
                val extraAchievements = mutableListOf<Achievement>()
                if (s.mode == RaceMode.DAILY) {
                    val first = dailyRepository?.completeIfFirst(
                        today,
                        score = s.playerScore,
                        correct = correct,
                        durationSeconds = (nowMs() - s.raceStartedAtMs) / 1000,
                    ) ?: false
                    if (first) {
                        finalXp += Scoring.DAILY_BONUS_XP
                        extraAchievements += Achievement.DAILY
                        questRepository?.recordDailyDone(today)
                    }
                }
                questRepository?.recordRace(today, correct)
                weeklyLeagueRepository?.addPoints(
                    com.sibaqalmaalumat.app.domain.usecase.WeeklyLeague.weekIdFor(java.time.LocalDate.now()),
                    finalXp,
                )
                val profile = profilesRepo.get()
                val updated = profilesRepo.recordRace(
                    profile = profile,
                    won = won,
                    correct = correct,
                    answered = total,
                    xpEarned = finalXp,
                    bestStreakInRace = s.bestStreakInRace,
                    survivalBest = if (s.mode == RaceMode.SURVIVAL) correct else null,
                    timeTrialBest = when (s.mode) {
                        RaceMode.TIME_TRIAL_60 -> "60" to correct
                        RaceMode.TIME_TRIAL_120 -> "120" to correct
                        else -> null
                    },
                    entry = com.sibaqalmaalumat.app.domain.model.RaceHistoryEntry(
                        date = nowMs(),
                        mode = s.mode.id,
                        score = s.playerScore,
                        correct = correct,
                        total = total,
                        won = won,
                        opponentName = s.opponentName,
                    ),
                )
                // Perfect-race denominator is the match length, not
                // the answered count (skips must not manufacture it);
                // endless modes have no match length, so theirs is
                // what was answered, with the 5-question floor inside.
                val raceQuestions = when (s.mode) {
                    RaceMode.SURVIVAL, RaceMode.TIME_TRIAL_60, RaceMode.TIME_TRIAL_120 -> total
                    else -> maxOf(total, s.totalQuestions)
                }
                val unlocked = profilesRepo.newlyUnlocked(
                    updated, correct, total, won, raceQuestions = raceQuestions,
                ) + extraAchievements
                if (unlocked.isNotEmpty()) {
                    profilesRepo.grantAchievements(updated, unlocked)
                    _result.update {
                        it?.copy(
                            xpEarned = finalXp,
                            newAchievements = unlocked,
                        )
                    }
                } else if (finalXp != xp) {
                    _result.update { it?.copy(xpEarned = finalXp) }
                }
                if (won) {
                    sounds.win()
                    haptics.win()
                }
                // Live race: finish on the server (result row, Elo, room close).
                val link = liveLink
                if (link != null && isLive) {
                    try {
                        link.finish(
                            LiveFinishData(
                                playerScore = s.playerScore,
                                opponentScore = s.opponentScore,
                                correct = correct,
                                total = total,
                                bestStreak = s.bestStreakInRace,
                                durationSeconds = (nowMs() - s.raceStartedAtMs) / 1000,
                                answersJson = OnlineRepository.answersToJson(s.answers),
                            ),
                        )
                    } catch (_: Exception) {
                        // Server finish is best-effort; the local result stands.
                    }
                }
            } catch (_: Exception) {
                // Progress saving is best-effort; the result screen still shows.
            }
        }
    }

    override fun onCleared() {
        timerJob?.cancel()
        botJob?.cancel()
        feedbackJob?.cancel()
        pollJob?.cancel()
        waitJob?.cancel()
        super.onCleared()
    }
}
