package com.sibaqalmaalumat.app.ui.online

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sibaqalmaalumat.app.data.local.MatchCacheEntity
import com.sibaqalmaalumat.app.data.remote.Room
import com.sibaqalmaalumat.app.data.repository.JoinRoomOutcome
import com.sibaqalmaalumat.app.data.repository.OnlineRepository
import com.sibaqalmaalumat.app.data.repository.QuestionRepository
import com.sibaqalmaalumat.app.data.repository.RandomMatchOutcome
import com.sibaqalmaalumat.app.domain.model.LiveSession
import com.sibaqalmaalumat.app.domain.model.RaceMode
import com.sibaqalmaalumat.app.domain.selection.QuestionSelection
import com.sibaqalmaalumat.app.ui.race.RaceViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Random-match flow state (SPEC §4.9). */
sealed class RandomState {
    data object Idle : RandomState()
    data object Searching : RandomState()
    data class Waiting(val room: Room, val secondsLeft: Int = 60, val startedAtMs: Long = System.currentTimeMillis()) : RandomState()
    data object TimedOut : RandomState()
    data class Error(val message: String) : RandomState()
}

/** Friend-room flow state (SPEC §4.10). */
sealed class FriendState {
    data object Idle : FriendState()
    data object Joining : FriendState()
    data class Waiting(val room: Room, val secondsLeft: Int = 120, val startedAtMs: Long = System.currentTimeMillis()) : FriendState()
    data class Error(val message: String) : FriendState()
}

/**
 * Online orchestration ViewModel (slice 6): random matchmaking, friend
 * rooms, live-room browser, spectating, and mid-race rejoin. The race
 * itself runs in the shared [RaceViewModel]; this VM only prepares the
 * session and calls `onRaceReady` when the race can start.
 */
class OnlineViewModel(
    private val online: OnlineRepository,
    private val questions: QuestionRepository,
    private val raceVm: RaceViewModel,
) : ViewModel() {

    private val _randomState = MutableStateFlow<RandomState>(RandomState.Idle)
    val randomState: StateFlow<RandomState> = _randomState.asStateFlow()

    private val _friendState = MutableStateFlow<FriendState>(FriendState.Idle)
    val friendState: StateFlow<FriendState> = _friendState.asStateFlow()

    private val _liveRooms = MutableStateFlow<List<Room>>(emptyList())
    val liveRooms: StateFlow<List<Room>> = _liveRooms.asStateFlow()

    // True until the first load lands, so the sheet never flashes the
    // empty state before its LaunchedEffect starts the request.
    private val _liveRoomsLoading = MutableStateFlow(true)
    val liveRoomsLoading: StateFlow<Boolean> = _liveRoomsLoading.asStateFlow()

    // Generation of the newest live-rooms load: an older load finishing
    // after a refresh must not clear the newer load's loading flag.
    private var liveRoomsLoadGen = 0

    private val _rejoinable = MutableStateFlow<MatchCacheEntity?>(null)
    val rejoinable: StateFlow<MatchCacheEntity?> = _rejoinable.asStateFlow()

    private var waitJob: Job? = null

    /**
     * In-flight search/join jobs. Cancelling the wait must also cancel
     * these: otherwise a Joined/Waiting outcome landing after the user
     * pressed cancel would start a race they already abandoned (or
     * resurrect the waiting state).
     */
    private var randomJob: Job? = null
    private var friendJob: Job? = null

    fun resetRandom() {
        randomJob?.cancel()
        randomJob = null
        waitJob?.cancel()
        _randomState.value = RandomState.Idle
    }

    fun resetFriend() {
        friendJob?.cancel()
        friendJob = null
        waitJob?.cancel()
        _friendState.value = FriendState.Idle
    }

    /** Start a random match (SPEC §4.9): join a room or host one and wait 60 s. */
    fun startRandomMatch(onRaceReady: (LiveSession) -> Unit) {
        if (_randomState.value is RandomState.Searching) return
        _randomState.value = RandomState.Searching
        randomJob = viewModelScope.launch {
            when (val outcome = online.findRandomMatch()) {
                is RandomMatchOutcome.Joined -> {
                    if (_randomState.value is RandomState.Searching) {
                        startRace(outcome.session, onRaceReady)
                    }
                }
                is RandomMatchOutcome.Waiting -> {
                    if (_randomState.value !is RandomState.Searching) return@launch
                    _randomState.value = RandomState.Waiting(outcome.room)
                    waitJob = launch {
                        val match = online.waitForJoin(outcome.room.id, timeoutMs = 60_000L) {
                            _randomState.value !is RandomState.Waiting
                        }
                        if (match == null) {
                            if (_randomState.value is RandomState.Waiting) {
                                online.closeRoom(outcome.room.id)
                                _randomState.value = RandomState.TimedOut
                            }
                            return@launch
                        }
                        if (_randomState.value !is RandomState.Waiting) return@launch
                        val myId = online.ensureUser() ?: return@launch
                        val session = online.hostSession(outcome.room, match, myId)
                        if (_randomState.value is RandomState.Waiting) {
                            startRace(session, onRaceReady)
                        }
                    }
                }
                RandomMatchOutcome.Offline -> if (_randomState.value is RandomState.Searching) {
                    _randomState.value = RandomState.Error("تحتاج إنترنت لهذا النمط")
                }
                RandomMatchOutcome.Throttled -> if (_randomState.value is RandomState.Searching) {
                    _randomState.value = RandomState.Error("أنشأت غرفة قبل قليل — انتظر دقيقتين")
                }
            }
        }
    }

    /** Join a friend room by its 6-character code (SPEC §4.10 step 2b). */
    fun joinFriendRoom(code: String, onRaceReady: (LiveSession) -> Unit) {
        if (_friendState.value is FriendState.Joining) return
        _friendState.value = FriendState.Joining
        friendJob = viewModelScope.launch {
            when (val outcome = online.joinRoomByCode(code.trim().uppercase())) {
                is JoinRoomOutcome.Joined -> {
                    if (_friendState.value is FriendState.Joining) {
                        startRace(outcome.session, onRaceReady)
                    }
                }
                JoinRoomOutcome.NotFound -> if (_friendState.value is FriendState.Joining) {
                    _friendState.value = FriendState.Error("لا توجد غرفة بهذا الرمز")
                }
                JoinRoomOutcome.Expired -> if (_friendState.value is FriendState.Joining) {
                    _friendState.value = FriendState.Error("انتهت هذه الغرفة (أقدم من 10 دقائق)")
                }
                JoinRoomOutcome.Offline -> if (_friendState.value is FriendState.Joining) {
                    _friendState.value = FriendState.Error("تحتاج إنترنت لهذا النمط")
                }
            }
        }
    }

    /** Create a friend room and wait up to 2 minutes for a friend (SPEC §4.10 step 2a). */
    fun createFriendRoom(
        questionCount: Int = 10,
        questionSeconds: Int = 15,
        onRaceReady: (LiveSession) -> Unit,
    ) {
        _friendState.value = FriendState.Joining
        friendJob = viewModelScope.launch {
            val myId = online.ensureUser()
            if (myId == null) {
                if (_friendState.value is FriendState.Joining) {
                    _friendState.value = FriendState.Error("تحتاج إنترنت لهذا النمط")
                }
                return@launch
            }
            val room = online.createFriendRoom(myId, questionCount, questionSeconds)
            if (_friendState.value !is FriendState.Joining) return@launch
            if (room == null) {
                _friendState.value = FriendState.Error("تعذر إنشاء الغرفة — تحقق من الاتصال أو انتظر دقيقتين")
                return@launch
            }
            _friendState.value = FriendState.Waiting(room)
            waitJob = launch {
                val match = online.waitForJoin(room.id, timeoutMs = 120_000L) {
                    _friendState.value !is FriendState.Waiting
                }
                if (match == null) {
                    if (_friendState.value is FriendState.Waiting) {
                        online.closeRoom(room.id)
                        _friendState.value = FriendState.Error("لم ينضم أحد خلال دقيقتين")
                    }
                    return@launch
                }
                if (_friendState.value !is FriendState.Waiting) return@launch
                val session = online.hostSession(room, match, myId)
                if (_friendState.value is FriendState.Waiting) {
                    startRace(session, onRaceReady)
                }
            }
        }
    }

    /**
     * Cancel searching/joining/waiting (closes the room when I am the
     * host). The in-flight jobs are cancelled synchronously via
     * resetRandom/resetFriend, and every continuation re-checks its
     * state before starting a race, so a late outcome cannot undo
     * the cancel.
     */
    fun cancelWait() {
        viewModelScope.launch {
            val waitingRoom = when (val s = _randomState.value) {
                is RandomState.Waiting -> s.room
                else -> null
            } ?: when (val s = _friendState.value) {
                is FriendState.Waiting -> s.room
                else -> null
            }
            if (waitingRoom != null) online.closeRoom(waitingRoom.id)
        }
        resetRandom()
        resetFriend()
    }

    /** Live-room browser (SPEC §2.4-7). */
    fun loadLiveRooms() {
        val gen = ++liveRoomsLoadGen
        _liveRoomsLoading.value = true
        viewModelScope.launch {
            try {
                _liveRooms.value = online.listLiveRooms()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // Keep the previous list; the sheet shows the empty state
                // once loading clears instead of hanging on «جارٍ التحميل».
            } finally {
                if (gen == liveRoomsLoadGen) _liveRoomsLoading.value = false
            }
        }
    }

    /** A cached live match inside the 10-minute rejoin window (SPEC §2.2-أ). */
    fun checkRejoin() {
        viewModelScope.launch {
            _rejoinable.value = online.rejoinableMatch()
        }
    }

    /** Resume a cached live match from the next unanswered question. */
    fun rejoinMatch(onRaceReady: (LiveSession) -> Unit) {
        viewModelScope.launch {
            val cache = _rejoinable.value ?: return@launch
            val myId = online.ensureUser() ?: return@launch
            val match = online.getMatch(cache.matchId) ?: return@launch
            val room = online.getRoom(match.roomId) ?: return@launch
            val session = com.sibaqalmaalumat.app.domain.model.LiveSession(
                matchId = match.id,
                roomId = room.id,
                roomCode = room.code,
                mode = if (room.mode == "random") RaceMode.RANDOM_ONLINE else RaceMode.FRIEND_ROOM,
                isPlayer1 = match.player1Id == myId,
                myUserId = myId,
                opponentUserId = if (match.player1Id == myId) match.player2Id else match.player1Id,
                opponentName = "خصم",
                questionIds = match.questionIds,
                questionCount = room.questionCount,
                questionSeconds = room.questionSeconds,
                matchSeconds = room.matchSeconds,
            )
            startRace(session, onRaceReady, resumeFromIndex = cache.currentQuestionIndex + 1, startingScore = cache.playerScore)
        }
    }

    /**
     * Start the live race engine using the server-stored [LiveSession.questionIds]
     * so both devices always see the exact same questions in order. Falls back
     * to the room-code-seeded local selection only when the match row has no
     * stored IDs (older rooms / clients) or lacks enough matching local rows.
     */
    private suspend fun startRace(
        session: LiveSession,
        onRaceReady: (LiveSession) -> Unit,
        resumeFromIndex: Int = 0,
        startingScore: Int = 0,
    ) {
        val bank = questions.regularBank()
        val picked = if (session.questionIds.isNotEmpty()) {
            val byId = bank.associateBy { it.id }
            val fromServer = session.questionIds.mapNotNull { byId[it] }
            if (fromServer.size >= session.questionCount) {
                fromServer
            } else {
                QuestionSelection.onlineQuestions(bank, session.questionCount, session.roomCode)
            }
        } else {
            QuestionSelection.onlineQuestions(bank, session.questionCount, session.roomCode)
        }
        raceVm.reset()
        raceVm.startOnline(session, picked, online.linkFor(session), startIndex = resumeFromIndex, startingScore = startingScore)
        onRaceReady(session)
    }
}
