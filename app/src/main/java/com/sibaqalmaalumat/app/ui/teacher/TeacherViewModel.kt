package com.sibaqalmaalumat.app.ui.teacher

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sibaqalmaalumat.app.data.local.TeacherSessionEntity
import com.sibaqalmaalumat.app.data.remote.TeacherSession
import com.sibaqalmaalumat.app.data.repository.QuestionRepository
import com.sibaqalmaalumat.app.data.repository.TeacherRepository
import com.sibaqalmaalumat.app.domain.model.Question
import com.sibaqalmaalumat.app.domain.usecase.TeacherRules
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.json.JSONArray

/**
 * Teacher mode (SPEC §3.6, §4.13): host creates a session and sends
 * questions one by one; a student joins by code + name and answers.
 * Polling every 2 s (same fallback as live races).
 */
class TeacherViewModel(
    private val teacher: TeacherRepository,
    private val questions: QuestionRepository,
) : ViewModel() {

    data class StudentAnswer(
        val name: String,
        val questionId: Int,
        val chosen: Int,
        val correct: Boolean,
        val studentId: String? = null,
    )

    private val _code = MutableStateFlow<String?>(null)
    val code: StateFlow<String?> = _code.asStateFlow()

    private val _isHost = MutableStateFlow(false)
    val isHost: StateFlow<Boolean> = _isHost.asStateFlow()

    private val _session = MutableStateFlow<TeacherSession?>(null)
    val session: StateFlow<TeacherSession?> = _session.asStateFlow()

    /** Every answer collected in the session, across all questions sent.
     *  This feeds the final report, so it is never cleared per question. */
    private val _answers = MutableStateFlow<List<StudentAnswer>>(emptyList())
    val answers: StateFlow<List<StudentAnswer>> = _answers.asStateFlow()

    private val _currentQuestion = MutableStateFlow<Question?>(null)
    val currentQuestion: StateFlow<Question?> = _currentQuestion.asStateFlow()

    /** Live panel: only the current question's answers. Earlier questions'
     *  answers stay in [answers] for the report; the panel filters, it
     *  does not delete. */
    val liveAnswers: StateFlow<List<StudentAnswer>> =
        combine(_answers, _currentQuestion) { all, question ->
            if (question == null) emptyList()
            else all.filter { it.questionId == question.id }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _status = MutableStateFlow("بانتظار سؤال المعلم…")
    val status: StateFlow<String> = _status.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _localOnly = MutableStateFlow(false)
    val localOnly: StateFlow<Boolean> = _localOnly.asStateFlow()

    private val _mySessions = MutableStateFlow<List<TeacherSessionEntity>>(emptyList())
    val mySessions: StateFlow<List<TeacherSessionEntity>> = _mySessions.asStateFlow()

    private val _finished = MutableStateFlow(false)
    val finished: StateFlow<Boolean> = _finished.asStateFlow()

    /**
     * Student answer state: SENDING while the remote write is in flight,
     * SENT only after it returns true, FAILED (buttons re-enabled, retry
     * offered) when it returns false. Never claim success on tap.
     */
    private val _answerSubmission =
        MutableStateFlow(TeacherRules.AnswerSubmission())
    val answerSubmission: StateFlow<TeacherRules.AnswerSubmission> =
        _answerSubmission.asStateFlow()

    /** Session report (v1.0.3), rebuilt whenever answers change. */
    val report: StateFlow<com.sibaqalmaalumat.app.domain.usecase.TeacherReportRules.Report> =
        kotlinx.coroutines.flow.MutableStateFlow(
            com.sibaqalmaalumat.app.domain.usecase.TeacherReportRules.Report(emptyList(), emptyList())
        ).also { flow ->
            viewModelScope.launch {
                _answers.collect { list ->
                    flow.value = com.sibaqalmaalumat.app.domain.usecase.TeacherReportRules.build(
                        list.map {
                            com.sibaqalmaalumat.app.domain.usecase.TeacherReportRules.Answer(
                                it.name, it.questionId, it.correct, studentId = it.studentId,
                            )
                        }
                    )
                }
            }
        }

    private var pollJob: Job? = null
    private var studentName: String = ""

    fun loadMySessions() {
        viewModelScope.launch { _mySessions.value = teacher.mySessions() }
    }

    fun createSession() {
        viewModelScope.launch {
            val newCode = teacher.createSession()
            if (newCode == null) {
                _error.value = "تعذر إنشاء الجلسة"
                return@launch
            }
            _code.value = newCode
            _isHost.value = true
            _status.value = "الجلسة $newCode جاهزة — اختر سؤالاً وأرسله"
            startPolling(newCode)
        }
    }

    fun joinSession(code: String, name: String) {
        viewModelScope.launch {
            if (name.isBlank()) {
                _error.value = "اكتب اسمك أولاً"
                return@launch
            }
            val ok = teacher.joinSession(code.trim(), name.trim())
            if (!ok) {
                _error.value = "لا توجد جلسة بهذا الرمز"
                return@launch
            }
            studentName = name.trim()
            _code.value = code.trim()
            _isHost.value = false
            _status.value = "انضممت إلى الجلسة — بانتظار سؤال المعلم…"
            startPolling(code.trim())
        }
    }

    /** Host sends one question from the bank. */
    fun sendQuestion(question: Question) {
        val code = _code.value ?: return
        viewModelScope.launch {
            val remoteOk = teacher.sendQuestion(code, question)
            _localOnly.value = !remoteOk
            _currentQuestion.value = question
            _status.value = "أُرسل السؤال — بانتظار إجابات الطلاب"
        }
    }

    /**
     * Student submits an answer to the current question. Success is only
     * announced after the remote write returns true; on false the student
     * sees an honest failure and can answer again or retry the same choice.
     */
    fun submitAnswer(chosenIndex: Int) {
        val code = _code.value ?: return
        val q = _currentQuestion.value ?: return
        val sending = TeacherRules.beginAnswer(
            _answerSubmission.value, q.id, chosenIndex,
        ) ?: return
        _answerSubmission.value = sending
        _status.value = "جارٍ إرسال إجابتك…"
        viewModelScope.launch {
            val correct = chosenIndex == q.correctIndex
            val remoteOk = try {
                teacher.submitAnswer(code, studentName, q.id, chosenIndex, correct)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
            _answerSubmission.value = TeacherRules.completeAnswer(
                _answerSubmission.value, q.id, remoteOk,
            )
            if (_currentQuestion.value?.id == q.id) {
                _status.value = if (remoteOk) {
                    "أُرسلت إجابتك ✓"
                } else {
                    "لم تُرسل إجابتك — تحقق من الاتصال وحاول مرة أخرى"
                }
            }
        }
    }

    /** Re-send the same choice after a failed submission. */
    fun retryAnswer() {
        val failed = _answerSubmission.value
        if (failed.phase != TeacherRules.AnswerPhase.FAILED) return
        val chosen = failed.chosenIndex ?: return
        if (_currentQuestion.value?.id != failed.questionId) return
        submitAnswer(chosen)
    }

    fun finishSession() {
        val code = _code.value ?: return
        viewModelScope.launch {
            teacher.finishSession(code)
            pollJob?.cancel()
            _finished.value = true
            _status.value = "انتهت الجلسة — هذا تقريرها"
            loadMySessions()
        }
    }

    private fun startPolling(code: String) {
        pollJob?.cancel()
        pollJob = viewModelScope.launch {
            while (true) {
                val s = teacher.pollSession(code)
                if (s == null) {
                    _error.value = "لا توجد جلسة بهذا الرمز"
                    break
                }
                _session.value = s
                if (s.status != "active") {
                    _answers.value = parseAnswers(s.answersJson)
                    _finished.value = true
                    _status.value = "انتهت الجلسة — هذا تقريرها"
                    break
                }
                _answers.value = parseAnswers(s.answersJson)
                val qid = s.currentQuestionId
                if (qid != null && _currentQuestion.value?.id != qid) {
                    val bank = questions.regularBank()
                    _currentQuestion.value = bank.firstOrNull { it.id == qid }
                    if (!_isHost.value) _status.value = "وصل سؤال جديد — أجب الآن"
                }
                delay(2000)
            }
        }
    }

    private fun parseAnswers(json: String): List<StudentAnswer> = runCatching {
        val arr = JSONArray(json)
        List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            StudentAnswer(
                name = o.optString("name", "?"),
                questionId = o.optInt("question_id", -1),
                chosen = o.optInt("chosen", -1),
                correct = o.optBoolean("correct", false),
                studentId = o.optString("student_id", "").trim().takeIf { it.isNotEmpty() },
            )
        }
    }.getOrDefault(emptyList())

    /** Leave the finished session so a new one can be created/joined. */
    fun resetSession() {
        pollJob?.cancel()
        _code.value = null
        _finished.value = false
        _currentQuestion.value = null
        _answerSubmission.value = TeacherRules.AnswerSubmission()
        _answers.value = emptyList()
        _status.value = ""
        _error.value = null
        loadMySessions()
    }

    fun clearError() {
        _error.value = null
    }

    override fun onCleared() {
        pollJob?.cancel()
        super.onCleared()
    }
}
