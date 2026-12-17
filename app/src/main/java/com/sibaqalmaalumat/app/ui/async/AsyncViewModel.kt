package com.sibaqalmaalumat.app.ui.async

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sibaqalmaalumat.app.data.remote.Match
import com.sibaqalmaalumat.app.data.remote.ResultRow
import com.sibaqalmaalumat.app.data.remote.Room
import com.sibaqalmaalumat.app.data.repository.AsyncRepository
import com.sibaqalmaalumat.app.data.repository.OnlineRepository
import com.sibaqalmaalumat.app.data.repository.QuestionRepository
import com.sibaqalmaalumat.app.domain.model.Question
import com.sibaqalmaalumat.app.domain.model.RaceResult
import com.sibaqalmaalumat.app.domain.usecase.AsyncRules
import com.sibaqalmaalumat.app.ui.race.RaceViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Async matches (SPEC §4.11): create/join, play my turn, submit, compare,
 * ghost link, series, wrong-question rematch, remind, cancel. The ViewModel
 * holds the match being played so the Result screen can submit the turn.
 */
class AsyncViewModel(
    private val async: AsyncRepository,
    private val questions: QuestionRepository,
    private val raceVm: RaceViewModel,
) : ViewModel() {

    private val _matches = MutableStateFlow<List<Match>>(emptyList())
    val matches: StateFlow<List<Match>> = _matches.asStateFlow()

    private val _myTurnCount = MutableStateFlow(0)
    val myTurnCount: StateFlow<Int> = _myTurnCount.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    /** The match whose turn I am playing (submitted by the Result screen). */
    var pendingSubmit: PendingAsyncSubmit? = null
        private set

    data class PendingAsyncSubmit(val matchId: String, val room: Room)

    /** Compare data for one room: every player's match row + result row. */
    data class CompareData(
        val room: Room,
        val matches: List<Match>,
        val results: List<ResultRow>,
        val winnerId: String?,
    )

    private val _compare = MutableStateFlow<CompareData?>(null)
    val compare: StateFlow<CompareData?> = _compare.asStateFlow()

    fun loadMatches() {
        viewModelScope.launch {
            _matches.value = async.myMatches()
            _myTurnCount.value = async.myTurnMatches().size
        }
    }

    fun createAsync(playerCount: Int, questionCount: Int, onRaceReady: () -> Unit) {
        viewModelScope.launch {
            val bank = questions.regularBank()
            val created = async.createMatch(bank, playerCount, questionCount)
            if (created == null) {
                _error.value = "تعذر إنشاء المباراة — تحقق من الاتصال"
                return@launch
            }
            val (room, match) = created
            playTurn(room, match?.id ?: room.id, onRaceReady)
        }
    }

    fun joinAsync(code: String, onRaceReady: () -> Unit) {
        viewModelScope.launch {
            val joined = async.joinMatch(code.trim().uppercase())
            if (joined == null) {
                _error.value = "لا توجد غرفة بهذا الرمز أو انتهت مدتها"
                return@launch
            }
            val (room, match) = joined
            playTurn(room, match?.id ?: room.id, onRaceReady)
        }
    }

    /** Start my turn on a room's seeded set; the Result screen submits it. */
    fun playTurn(room: Room, matchId: String, onRaceReady: () -> Unit) {
        viewModelScope.launch {
            val bank = questions.regularBank()
            val picked = async.questionsForRoom(bank, room)
            pendingSubmit = PendingAsyncSubmit(matchId, room)
            raceVm.reset()
            raceVm.startAsync(picked, room.questionSeconds)
            onRaceReady()
        }
    }

    /** Start my turn on an existing match row (from «مبارياتي»). The stored
     *  question_ids are the shared set — never re-derived from a code. */
    fun playTurnByMatch(match: Match, onRaceReady: () -> Unit) {
        // Guard with the same isMyTurn judgment as the card and the turn
        // counter, expiry included: an expired (or finished/cancelled)
        // match never starts a round, even from a stale card tap
        // (Konan defect at a835cc6).
        if (!AsyncRepository.isMyTurn(match)) {
            _error.value = if (AsyncRepository.isExpired(match)) {
                "انتهت مدة هذه المباراة — مرّت 48 ساعة"
            } else {
                "لا يمكن لعب هذه المباراة الآن"
            }
            loadMatches()
            return
        }
        viewModelScope.launch {
            val bank = questions.regularBank()
            val byId = bank.associateBy { it.id }
            val room = async.getRoom(match.roomId)
            val picked = if (match.questionIds.isNotEmpty()) {
                match.questionIds.mapNotNull { byId[it] }
            } else if (room != null) {
                async.questionsForRoom(bank, room)
            } else {
                emptyList()
            }
            if (picked.isEmpty()) {
                _error.value = "تعذر تحميل أسئلة المباراة"
                return@launch
            }
            val roomForSubmit = room ?: Room(
                id = match.roomId, code = "", hostId = match.player1Id, status = match.status,
                mode = "async", maxPlayers = 2, questionCount = picked.size,
                questionSeconds = 15, matchSeconds = null, questionLang = "ar",
                createdAt = match.createdAt, claimedBy = null, dailyChallengeDate = null,
            )
            pendingSubmit = PendingAsyncSubmit(match.id, roomForSubmit)
            raceVm.reset()
            raceVm.startAsync(picked, roomForSubmit.questionSeconds)
            onRaceReady()
        }
    }

    /** Called by the Result screen after an async race finishes. */
    fun submitTurn(result: RaceResult, onDone: (Boolean) -> Unit) {
        val pending = pendingSubmit ?: return onDone(false)
        viewModelScope.launch {
            val answersJson = OnlineRepository.answersToJson(result.answers)
            val ok = async.submitTurn(
                matchId = pending.matchId,
                score = result.playerScore,
                correct = result.correct,
                wrong = result.total - result.correct,
                bestStreak = 0,
                durationSeconds = (result.answers.sumOf { it.answerTimeMs } / 1000),
                answersJson = answersJson,
            )
            pendingSubmit = null
            loadMatches()
            onDone(ok)
        }
    }

    fun loadCompare(room: Room) {
        viewModelScope.launch {
            val matches = async.roomMatches(room.id)
            val results = matches.flatMap { async.resultsForMatch(it.id) }
            val winner = async.winnerOfRoom(room.id)?.playerId
            _compare.value = CompareData(room, matches, results, winner)
        }
    }

    fun clearCompare() {
        _compare.value = null
    }

    /** Ghost link for my finished round (SPEC §4.11). */
    fun ghostLink(result: RaceResult, playerName: String): String {
        val pending = pendingSubmit
        return async.ghostLink(
            matchId = pending?.matchId ?: "local",
            playerName = playerName,
            questionIds = result.answers.map { it.question.id },
            ghostScore = result.playerScore,
        )
    }

    /** Start a ghost race from a link payload. */
    fun playGhost(
        payload: com.sibaqalmaalumat.app.domain.usecase.GhostLink.Payload,
        onRaceReady: () -> Unit,
    ) {
        viewModelScope.launch {
            val bank = questions.regularBank()
            val byId = bank.associateBy { it.id }
            val picked = payload.questionIds.mapNotNull { byId[it] }
            if (picked.isEmpty()) {
                _error.value = "تعذر تحميل أسئلة الشبح"
                return@launch
            }
            // Legacy v1 links replay their recorded round exactly; align it
            // with the questions that still exist in the bank.
            val legacy = payload.legacyCorrect?.let { correct ->
                payload.questionIds.zip(correct)
                    .filter { (id, _) -> byId.containsKey(id) }
                    .map { (_, wasCorrect) -> wasCorrect }
            }
            raceVm.reset()
            raceVm.startGhost(picked, payload.ghostScore, payload.playerName, legacy)
            onRaceReady()
        }
    }

    /** Wrong-question rematch vs the same opponent (SPEC §4.11). */
    fun wrongQuestionRematch(room: Room, onRaceReady: () -> Unit) {
        viewModelScope.launch {
            val bank = questions.regularBank()
            // Results are stored per match row, not per room: fetch every
            // row's results (as loadCompare does) and pick MY row by player
            // id — querying by room.id always came back empty, and the
            // first row may be the opponent's.
            val matches = async.roomMatches(room.id)
            val results = matches.flatMap { async.resultsForMatch(it.id) }
            val myId = async.currentUserId() ?: run {
                _error.value = "تعذر تحديد حسابك — تحقق من الاتصال"
                return@launch
            }
            val myResult = results.getOrNull(
                AsyncRules.ownResultIndex(results.map { it.playerId }, myId),
            ) ?: run {
                _error.value = "لا توجد نتيجة لك في هذه المباراة بعد"
                return@launch
            }
            val wrongIds = AsyncRules.wrongQuestionIds(
                myResult.answersJson.let { json ->
                    runCatching {
                        val arr = org.json.JSONArray(json)
                        List(arr.length()) { i ->
                            val o = arr.getJSONObject(i)
                            AsyncRules.Answer(o.optInt("q", -1), o.optBoolean("correct", false))
                        }
                    }.getOrDefault(emptyList())
                },
            )
            if (wrongIds.isEmpty()) {
                _error.value = "لا توجد أسئلة خاطئة لإعادة لعبها"
                return@launch
            }
            // The opponent is the first match row that is not mine — the
            // first row overall is often my own.
            val opponent = matches.getOrNull(
                AsyncRules.opponentMatchIndex(matches.map { it.player1Id }, myId),
            ) ?: run {
                _error.value = "لا يوجد خصم في هذه المباراة بعد لإعادة اللعب معه"
                return@launch
            }
            val rematch = async.wrongQuestionRematch(opponent, wrongIds, bank) ?: run {
                _error.value = "تعذر إنشاء مباراة الإعادة"
                return@launch
            }
            val (newRoom, newMatch) = rematch
            playTurn(newRoom, newMatch?.id ?: newRoom.id, onRaceReady)
        }
    }

    /** Reminder text for a match (throttled to one per match, SPEC §4.11). */
    fun reminderText(roomCode: String, opponentName: String, onText: (String?) -> Unit) {
        viewModelScope.launch {
            onText(async.reminderText(roomCode, opponentName))
        }
    }

    fun cancelMatch(room: Room, onDone: (Boolean) -> Unit) {
        viewModelScope.launch {
            val match = async.roomMatches(room.id).firstOrNull()
            onDone(async.cancelMatch(room, match?.id))
            loadMatches()
        }
    }

    fun seriesVs(opponentId: String, onResult: (Pair<Int, Int>) -> Unit) {
        viewModelScope.launch {
            onResult(async.seriesVs(opponentId))
        }
    }

    fun clearError() {
        _error.value = null
    }
}
