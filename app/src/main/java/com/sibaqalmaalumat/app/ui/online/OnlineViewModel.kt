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

    private val _rejoinable = MutableStateFlow<MatchCacheEntity?>(null)
    val rejoinable: StateFlow<MatchCacheEntity?> = _rejoinable.asStateFlow()

    private var waitJob: Job? = null

    fun resetRandom() {
        waitJob?.cancel()
        _randomState.value = RandomState.Idle
    }

    fun resetFriend() {
        waitJob?.cancel()
        _friendState.value = FriendState.Idle
    }

    /** Start a random match (SPEC §4.9): join a room or host one and wait 60 s. */
    fun startRandomMatch(onRaceReady: (LiveSession) -> Unit) {
        if (_randomState.value is RandomState.Searching) return
        _randomState.value = RandomState.Searching
        viewModelScope.launch {
            when (val outcome = online.findRandomMatch()) {
                is RandomMatchOutcome.Joined -> startRace(outcome.session, onRaceReady)
                is RandomMatchOutcome.Waiting -> {
                    _randomState.value = RandomState.Waiting(outcome.room)
                    waitJob = launch {
                        val match = online.waitForJoin(outcome.room.id, timeoutMs = 60_000L) {
                            _randomState.value !is RandomState.Waiting
                        }
                        if (match == null) {
                            online.closeRoom(outcome.room.id)
                            _randomState.value = RandomState.TimedOut
                            return@launch
                        }
                        val myId = online.ensureUser() ?: return@launch
                        val session = online.hostSession(outcome.room, match, myId)
                        startRace(session, onRaceReady)
                    }
                }
                RandomMatchOutcome.Offline -> _randomState.value =
                    RandomState.Error("تحتاج إنترنت لهذا النمط")
                RandomMatchOutcome.Throttled -> _randomState.value =
                    RandomState.Error("أنشأت غرفة قبل قليل — انتظر دقيقتين")
            }
        }
    }

    /** Join a friend room by its 6-character code (SPEC §4.10 step 2b). */
    fun joinFriendRoom(code: String, onRaceReady: (LiveSession) -> Unit) {
        if (_friendState.value is FriendState.Joining) return
        _friendState.value = FriendState.Joining
        viewModelScope.launch {
            when (val outcome = online.joinRoomByCode(code.trim().uppercase())) {
                is JoinRoomOutcome.Joined -> startRace(outcome.session, onRaceReady)
                JoinRoomOutcome.NotFound -> _friendState.value =
                    FriendState.Error("لا توجد غرفة بهذا الرمز")
                JoinRoomOutcome.Expired -> _friendState.value =
                    FriendState.Error("انتهت هذه الغرفة (أقدم من 10 دقائق)")
                JoinRoomOutcome.Offline -> _friendState.value =
                    FriendState.Error("تحتاج إنترنت لهذا النمط")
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
        viewModelScope.launch {
            val myId = online.ensureUser()
            if (myId == null) {
                _friendState.value = FriendState.Error("تحتاج إنترنت لهذا النمط")
                return@launch
            }
            val room = online.createFriendRoom(myId, questionCount, questionSeconds)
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
                    online.closeRoom(room.id)
                    _friendState.value = FriendState.Error("لم ينضم أحد خلال دقيقتين")
                    return@launch
                }
                val session = online.hostSession(room, match, myId)
                startRace(session, onRaceReady)
            }
        }
    }

    /** Cancel a wait (closes the room when I am the host). */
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
        viewModelScope.launch {
            _liveRooms.value = online.listLiveRooms()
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
     * Build the room-seeded question set and start the race engine.
     * The same room code seeds the same questions on both devices.
     */
    private suspend fun startRace(
        session: LiveSession,
        onRaceReady: (LiveSession) -> Unit,
        resumeFromIndex: Int = 0,
        startingScore: Int = 0,
    ) {
        val bank = questions.regularBank()
        val picked = QuestionSelection.onlineQuestions(bank, session.questionCount, session.roomCode)
        raceVm.reset()
        raceVm.startOnline(session, picked, online.linkFor(session), startIndex = resumeFromIndex, startingScore = startingScore)
        onRaceReady(session)
    }
}
