package com.sibaqalmaalumat.app.domain.usecase

import java.util.Base64
import kotlin.random.Random

/**
 * Async match rules (SPEC §4.11): 2/4/6/8 players, 48-hour window, winner
 * by score then lowest total duration, creator-only cancel before anyone
 * joins, wrong-question rematch, "دورك" turn detection.
 */
object AsyncRules {

    val VALID_PLAYER_COUNTS = setOf(2, 4, 6, 8)

    /** 48 hours in milliseconds. */
    const val WINDOW_MS = 48L * 60 * 60 * 1000

    fun isValidPlayerCount(n: Int): Boolean = n in VALID_PLAYER_COUNTS

    fun isExpired(createdAtMs: Long, nowMs: Long): Boolean = nowMs - createdAtMs > WINDOW_MS

    data class PlayerScore(val playerId: String, val score: Int, val totalDurationMs: Long)

    /** Highest score wins; a tie goes to the lowest total duration. */
    fun winner(scores: List<PlayerScore>): PlayerScore? =
        scores.sortedWith(
            compareByDescending<PlayerScore> { it.score }
                .thenBy { it.totalDurationMs.coerceAtLeast(0) },
        ).firstOrNull()

    /**
     * My turn: I have not submitted, the match is still open, not expired.
     * Only waiting/playing are open — a cancelled (or unknown) match must
     * never raise the «دورك» badge.
     */
    fun isMyTurn(mySubmitted: Boolean, status: String, expired: Boolean): Boolean =
        !mySubmitted && (status == "waiting" || status == "playing") && !expired

    /**
     * The one expiry judgment for an async match row: prefer the row's own
     * expires_at, fall back to created+48h, and never call a row expired
     * when neither timestamp is readable. The turn counter, the match card
     * and the play-turn guard all share this so they can never disagree
     * (Konan defect at a835cc6: the card ignored expiry entirely).
     */
    fun isExpiredBy(expiresAtMs: Long?, createdAtMs: Long?, nowMs: Long): Boolean =
        if (expiresAtMs != null) {
            nowMs > expiresAtMs
        } else {
            createdAtMs?.let { isExpired(it, nowMs) } ?: false
        }

    /**
     * Status as the player should read it: a waiting/playing match past
     * its 48-hour window is «منتهية» even before the server flips the row
     * to expired; finished/cancelled keep their own honest label.
     */
    fun effectiveStatus(status: String, expired: Boolean): String =
        if (expired && (status == "waiting" || status == "playing")) "expired" else status

    /** Cancel: the creator only, and only before any opponent joined. */
    fun canCancel(isCreator: Boolean, joinedCount: Int): Boolean =
        isCreator && joinedCount in 0..1

    data class Answer(val questionId: Int, val correct: Boolean)

    /** Wrong-question rematch keeps only the questions I got wrong (or timed out on). */
    fun wrongQuestionIds(answers: List<Answer>): List<Int> =
        answers.filter { !it.correct }.map { it.questionId }.distinct()

    /**
     * Index of MY result row among the room's results (by player id), or -1.
     * The rematch must replay my wrong questions — never the first row,
     * which may be the opponent's.
     */
    fun ownResultIndex(resultPlayerIds: List<String>, myId: String): Int =
        resultPlayerIds.indexOf(myId)

    /**
     * Index of the opponent's match row among the room's match rows (by
     * player1 id): the first row that is not mine, or -1 when nobody else
     * joined yet. Never my own row, even when it comes first.
     */
    fun opponentMatchIndex(matchPlayerIds: List<String>, myId: String): Int =
        matchPlayerIds.indexOfFirst { it != myId }
}

/**
 * Ghost link (SPEC §4.11): a base64 payload for a finished round — opening
 * it starts a ghost race against the recorded score.
 *
 * Format v2 (v1.0.2): `v2|matchId|playerName|qid,qid|ghostScore`.
 * The link carries ONLY the total ghost score — no chosen options and no
 * per-question correct list — so decoding a shared link cannot reveal any
 * answer. The ghost's score climbs evenly toward the total during the race
 * ([scoreAfterQuestion]); which questions the original player got right is
 * not in the link and is not shown.
 *
 * Old v1 links (`v1|matchId|playerName|qid,qid|chosen,chosen|correct,correct`)
 * still decode: their recorded correctness rides in [Payload.legacyCorrect]
 * for an exact replay, and the total is derived from it. New links are
 * never written in v1 form.
 */
object GhostLink {

    data class Payload(
        val matchId: String,
        val playerName: String,
        val questionIds: List<Int>,
        /** The ghost's final score; the only result data a v2 link carries. */
        val ghostScore: Int,
        /** Per-question correctness, only from a decoded legacy v1 link. */
        val legacyCorrect: List<Boolean>? = null,
    )

    fun encode(payload: Payload): String {
        val raw = buildString {
            append("v2|")
            append(payload.matchId.replace("|", ""))
            append("|")
            append(payload.playerName.replace("|", ""))
            append("|")
            append(payload.questionIds.joinToString(","))
            append("|")
            append(payload.ghostScore.coerceAtLeast(0))
        }
        val encoded = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(raw.toByteArray(Charsets.UTF_8))
        return "sibaqalmaalumat://ghost?d=$encoded"
    }

    fun decode(encoded: String?): Payload? {
        if (encoded.isNullOrBlank()) return null
        return try {
            val raw = String(Base64.getUrlDecoder().decode(encoded), Charsets.UTF_8)
            val parts = raw.split("|")
            when {
                parts.size == 5 && parts[0] == "v2" -> {
                    if (parts[1].isBlank()) return null
                    val qids = parseIds(parts[3]) ?: return null
                    // A ghost score above twice the maximum is not a
                    // recorded round (twice, not once, so honest links
                    // recorded before double was retired still open);
                    // reject the link
                    // instead of starting an unwinnable race.
                    val score = parts[4].toIntOrNull()
                        ?.takeIf { it in 0..qids.size * 20 } ?: return null
                    Payload(parts[1], parts[2], qids, score)
                }
                parts.size in 5..6 && parts[0] == "v1" -> {
                    val qids = parseIds(parts[3]) ?: return null
                    val chosen = parts[4].split(",").filter { it.isNotEmpty() }
                        .map { it.toIntOrNull() }
                    if (qids.size != chosen.size || chosen.any { it == null }) return null
                    val correct = if (parts.size == 6) {
                        val flags = parts[5].split(",").filter { it.isNotEmpty() }
                        if (flags.any { it != "0" && it != "1" }) return null
                        flags.map { it == "1" }
                    } else {
                        chosen.map { it != null && it != -1 }
                    }
                    if (correct.size != qids.size) return null
                    Payload(
                        matchId = parts[1],
                        playerName = parts[2],
                        questionIds = qids,
                        ghostScore = correct.count { it } * 10,
                        legacyCorrect = correct,
                    )
                }
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun parseIds(text: String): List<Int>? {
        val ids = text.split(",").filter { it.isNotEmpty() }.map { it.toIntOrNull() }
        // Positive, distinct, and bounded: a crafted link must not repeat
        // a question, point at a non-existent id, or start a huge race.
        if (ids.isEmpty() || ids.size > 100 || ids.any { it == null || it <= 0 }) return null
        val distinct = ids.filterNotNull()
        return if (distinct.size == distinct.toSet().size) distinct else null
    }

    /**
     * The ghost's cumulative score after question [index] (0-based) of
     * [totalQuestions]: an even climb that ends exactly at [ghostScore].
     * Monotonic, and reveals nothing about individual answers.
     */
    fun scoreAfterQuestion(ghostScore: Int, index: Int, totalQuestions: Int): Int {
        if (totalQuestions <= 0 || ghostScore <= 0) return 0
        val done = (index + 1).coerceIn(0, totalQuestions)
        return (ghostScore.toLong() * done / totalQuestions).toInt()
            .coerceIn(0, ghostScore)
    }
}

/**
 * Teams (SPEC §2.2-ج, §4.12): real teams + chat are LATER; v1 battles the
 * three FIXED rival teams as a simulation, and the UI must say so.
 * A correct answer adds +3 ally points to the team total.
 */
object TeamRules {

    data class RivalTeam(val name: String, val emoji: String)

    val RIVAL_TEAMS = listOf(
        RivalTeam("فرسان الفجر", "⚔️"),
        RivalTeam("نخبة السيرة", "📜"),
        RivalTeam("حماة المعرفة", "🛡️"),
    )

    fun teamTotal(memberScores: List<Int>): Int = memberScores.sum()

    fun allyPointsForAnswer(correct: Boolean): Int = if (correct) 3 else 0

    fun allyPointsForCorrectCount(correctCount: Int): Int = correctCount.coerceAtLeast(0) * 3
}

/**
 * Teacher sessions (SPEC §4.13, §3.6): a 5-digit code, 24-hour lifetime,
 * no auth required. Sessions are recorded locally and in Supabase
 * (`teacher_sessions`) so they survive the app closing.
 */
object TeacherRules {

    /** 24 hours in milliseconds. */
    const val WINDOW_MS = 24L * 60 * 60 * 1000

    fun isValidCode(code: String): Boolean =
        code.length == 5 && code.all { it in '0'..'9' }

    fun genCode(random: Random = Random.Default): String =
        (10000 + random.nextInt(90000)).toString()

    fun isExpired(createdAtMs: Long, nowMs: Long): Boolean = nowMs - createdAtMs > WINDOW_MS

    /**
     * Student answer submission (Konan defect at 88b6016): «أُرسلت إجابتك ✓»
     * and the final button lock may only follow a confirmed remote `true`.
     * While the request is in flight the phase is [AnswerPhase.SENDING]
     * (buttons held, no success claim); a remote `false` lands in
     * [AnswerPhase.FAILED], which re-enables answering and offers a retry
     * of the same choice instead of stranding the student.
     */
    enum class AnswerPhase { IDLE, SENDING, SENT, FAILED }

    data class AnswerSubmission(
        val questionId: Int? = null,
        val chosenIndex: Int? = null,
        val phase: AnswerPhase = AnswerPhase.IDLE,
    ) {
        /** True only when this state describes [qid] and the server said yes. */
        fun showsSent(qid: Int): Boolean =
            questionId == qid && phase == AnswerPhase.SENT

        fun isSending(qid: Int): Boolean =
            questionId == qid && phase == AnswerPhase.SENDING

        fun hasFailed(qid: Int): Boolean =
            questionId == qid && phase == AnswerPhase.FAILED

        /**
         * Answer buttons stay usable except while this question's answer
         * is in flight or already confirmed sent. A failed submission
         * re-enables them so the student can retry.
         */
        fun canAnswer(qid: Int): Boolean =
            !(questionId == qid &&
                (phase == AnswerPhase.SENDING || phase == AnswerPhase.SENT))
    }

    /**
     * Start sending [chosenIndex] for [questionId], or null when that
     * question is already sending/confirmed (double-tap guard). A failed
     * or different question may start again.
     */
    fun beginAnswer(
        current: AnswerSubmission,
        questionId: Int,
        chosenIndex: Int,
    ): AnswerSubmission? =
        if (!current.canAnswer(questionId)) null
        else AnswerSubmission(questionId, chosenIndex, AnswerPhase.SENDING)

    /**
     * Settle an in-flight submission with the remote result. A stale
     * result for another question (or a duplicate completion) leaves the
     * current state untouched.
     */
    fun completeAnswer(
        current: AnswerSubmission,
        questionId: Int,
        remoteOk: Boolean,
    ): AnswerSubmission =
        if (current.questionId != questionId || current.phase != AnswerPhase.SENDING) current
        else current.copy(
            phase = if (remoteOk) AnswerPhase.SENT else AnswerPhase.FAILED,
        )

    /**
     * Arabic search normalization (Konan defect at 4c89e9c): the teacher
     * question search matched literally, so «القران» / «الاسلام» / «مكه»
     * found nothing against «القرآن» / «الإسلام» / «مكة». Both sides are
     * normalized before matching: diacritics and tatweel are stripped,
     * أ/إ/آ/ٱ unify to ا, ة to ه, and ى to ي.
     */
    fun normalizeArabicSearch(text: String): String {
        val out = StringBuilder(text.length)
        for (c in text) {
            when {
                c in 'ً'..'ٟ' || c == 'ٰ' || c == 'ـ' -> Unit // diacritics/tatweel
                c == 'أ' || c == 'إ' || c == 'آ' || c == 'ٱ' -> out.append('ا')
                c == 'ة' -> out.append('ه')
                c == 'ى' -> out.append('ي')
                else -> out.append(c.lowercaseChar())
            }
        }
        return out.toString().trim()
    }

    /** True when [search] matches [questionText] after Arabic normalization. */
    fun matchesQuestionSearch(questionText: String, search: String): Boolean {
        val needle = normalizeArabicSearch(search)
        return needle.isEmpty() || normalizeArabicSearch(questionText).contains(needle)
    }
}
