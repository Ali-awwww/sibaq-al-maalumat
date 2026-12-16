package com.sibaqalmaalumat.app.domain.usecase

/**
 * Anti-cheat guards (SPEC §2.2-ب): two cheap server-side checks before Elo
 * is applied. A result is implausible when its duration is below one second
 * per question, above the longest a real race can take, or its score
 * exceeds twice the maximum (legacy cap: races recorded by pre-round-2
 * clients could legitimately double one answer, and a mixed-version
 * opponent must not silently lose Elo; new clients cannot exceed
 * 10/question, so the cap only ever binds forged results).
 *
 * The measured duration is wall-clock from race start to finish, so the
 * longest legit race is not `questionCount * questionSeconds`: every
 * answer is followed by 3 s of feedback, up to 3 sudden-death tiebreak
 * questions can be played, and the bounded opponent wait adds
 * `questionSeconds + 15` s. The old budget rejected slow-but-honest
 * players (e.g. answering at 14 s of 15 on 10 questions = 170 s with
 * feedback, over the old 150 s cap) and silently skipped their Elo.
 */
object EloGuard {

    /** Feedback shown after each answer (mirrors RaceViewModel.FEEDBACK_MS). */
    const val FEEDBACK_SECONDS = 3L

    /**
     * Longest legit wall-clock duration for a live race, in seconds.
     * Includes ONE extra-time grant (the power is once per race):
     * without it, an honest player who spends extra-time on the last
     * question and answers at the extended deadline would cross the
     * cap and silently lose Elo — the same failure the feedback and
     * opponent-wait terms below already guard against.
     */
    fun maxDurationSeconds(questionCount: Int, questionSeconds: Int): Long {
        val questions = questionCount + RoomRules.MAX_TIEBREAK_ROUNDS
        return questions * (questionSeconds + FEEDBACK_SECONDS) +
            PowerRules.extraTimeSeconds(questionSeconds) +
            (questionSeconds + 15L)
    }

    fun isPlausibleResult(
        questionCount: Int,
        questionSeconds: Int,
        score: Int,
        durationSeconds: Long,
    ): Boolean {
        if (questionCount <= 0 || questionSeconds <= 0) return false
        if (durationSeconds < questionCount * 1L) return false
        if (durationSeconds > maxDurationSeconds(questionCount, questionSeconds)) return false
        // Twice the regular maximum, and never below what a tiebreak
        // finish can legitimately reach on a short race.
        val maxScore = maxOf(
            questionCount * 10 * 2,
            (questionCount + RoomRules.MAX_TIEBREAK_ROUNDS) * 10 + 10,
        )
        if (score > maxScore) return false
        if (score < 0) return false
        return true
    }
}

/**
 * Elo RPC retry queue (SPEC §5.2): at most 5 tries, at most 7 days old.
 * Stored as JSON in DataStore (`elo_retry_queue`). Hand-rolled JSON here
 * on purpose: org.json is an Android stub under plain JVM unit tests, so
 * this queue stays testable without Robolectric.
 */
object EloQueue {

    const val MAX_TRIES = 5
    const val MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000

    data class Entry(
        val matchId: String,
        val winnerId: String,
        val tries: Int = 0,
        val firstAttemptAtMs: Long = 0L,
    )

    fun shouldRetry(entry: Entry, nowMs: Long): Boolean =
        entry.tries < MAX_TRIES && (nowMs - entry.firstAttemptAtMs) <= MAX_AGE_MS

    fun toJson(entries: List<Entry>): String {
        val sb = StringBuilder("[")
        entries.forEachIndexed { i, e ->
            if (i > 0) sb.append(",")
            sb.append(
                "{\"matchId\":${quote(e.matchId)}," +
                    "\"winnerId\":${quote(e.winnerId)}," +
                    "\"tries\":${e.tries}," +
                    "\"firstAttemptAtMs\":${e.firstAttemptAtMs}}",
            )
        }
        sb.append("]")
        return sb.toString()
    }

    fun fromJson(json: String): List<Entry> {
        val trimmed = json.trim()
        if (trimmed.isEmpty() || !trimmed.startsWith("[") || !trimmed.endsWith("]")) return emptyList()
        val inner = trimmed.substring(1, trimmed.length - 1).trim()
        if (inner.isEmpty()) return emptyList()
        return try {
            // One entry per match, and never a blank id: duplicates would
            // apply Elo twice, blanks would burn retries on nothing.
            splitObjects(inner).mapNotNull { parseEntry(it) }
                .filter { it.matchId.isNotBlank() && it.winnerId.isNotBlank() }
                .distinctBy { it.matchId }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun quote(s: String): String =
        "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    private fun unquote(s: String): String =
        s.replace("\\\"", "\"").replace("\\\\", "\\")

    /** Split `{...},{...}` into its top-level objects (brace-depth scan). */
    private fun splitObjects(inner: String): List<String> {
        val out = mutableListOf<String>()
        var depth = 0
        var start = 0
        var inString = false
        var escaped = false
        for (i in inner.indices) {
            val c = inner[i]
            if (inString) {
                if (escaped) escaped = false else if (c == '\\') escaped = true else if (c == '"') inString = false
            } else {
                when (c) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) {
                            out.add(inner.substring(start, i + 1))
                            start = i + 1
                        }
                    }
                }
            }
        }
        return out
    }

    private fun parseEntry(obj: String): Entry? {
        val matchId = stringField(obj, "matchId") ?: return null
        val winnerId = stringField(obj, "winnerId") ?: return null
        val tries = (longField(obj, "tries")?.toInt() ?: 0).coerceAtLeast(0)
        val firstAttemptAtMs = longField(obj, "firstAttemptAtMs") ?: 0L
        return Entry(matchId, winnerId, tries, firstAttemptAtMs)
    }

    private fun stringField(obj: String, name: String): String? {
        val regex = Regex("\"$name\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")
        return regex.find(obj)?.groupValues?.getOrNull(1)?.let { unquote(it) }
    }

    private fun longField(obj: String, name: String): Long? {
        val regex = Regex("\"$name\"\\s*:\\s*(-?\\d+)")
        return regex.find(obj)?.groupValues?.getOrNull(1)?.toLongOrNull()
    }
}

/**
 * Live-result retry queue (Conan defect 2026-12-16, Mu'adh assignment):
 * same pattern as [EloQueue] — at most 5 tries, at most 7 days old,
 * stored as JSON in DataStore (`result_retry_queue_data`), hand-rolled
 * JSON so it stays testable without Robolectric. When saving a live
 * race result fails transiently, the whole finish payload is queued
 * here instead of being lost: the match is not finished, the room is
 * not closed and the rejoin cache is not cleared until the result row
 * is actually stored (drainResultQueue completes the finish then).
 */
object ResultQueue {

    const val MAX_TRIES = 5
    const val MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000

    data class Entry(
        val matchId: String,
        val roomId: String,
        val playerId: String,
        /** Empty string = draw (no winner). */
        val winnerId: String,
        val score: Int,
        val correct: Int,
        val wrong: Int,
        val bestStreak: Int,
        val durationSeconds: Long,
        val answersJson: String,
        /** EloGuard verdict at finish time; Elo applies only if true. */
        val plausible: Boolean,
        val tries: Int = 0,
        val firstAttemptAtMs: Long = 0L,
    )

    fun shouldRetry(entry: Entry, nowMs: Long): Boolean =
        entry.tries < MAX_TRIES && (nowMs - entry.firstAttemptAtMs) <= MAX_AGE_MS

    fun toJson(entries: List<Entry>): String {
        val sb = StringBuilder("[")
        entries.forEachIndexed { i, e ->
            if (i > 0) sb.append(",")
            sb.append(
                "{\"matchId\":${quote(e.matchId)}," +
                    "\"roomId\":${quote(e.roomId)}," +
                    "\"playerId\":${quote(e.playerId)}," +
                    "\"winnerId\":${quote(e.winnerId)}," +
                    "\"score\":${e.score}," +
                    "\"correct\":${e.correct}," +
                    "\"wrong\":${e.wrong}," +
                    "\"bestStreak\":${e.bestStreak}," +
                    "\"durationSeconds\":${e.durationSeconds}," +
                    "\"answersJson\":${quote(e.answersJson)}," +
                    "\"plausible\":${if (e.plausible) 1 else 0}," +
                    "\"tries\":${e.tries}," +
                    "\"firstAttemptAtMs\":${e.firstAttemptAtMs}}",
            )
        }
        sb.append("]")
        return sb.toString()
    }

    fun fromJson(json: String): List<Entry> {
        val trimmed = json.trim()
        if (trimmed.isEmpty() || !trimmed.startsWith("[") || !trimmed.endsWith("]")) return emptyList()
        val inner = trimmed.substring(1, trimmed.length - 1).trim()
        if (inner.isEmpty()) return emptyList()
        return try {
            // One entry per (match, player): duplicates would insert the
            // result twice; blanks would burn retries on nothing.
            splitObjects(inner).mapNotNull { parseEntry(it) }
                .filter { it.matchId.isNotBlank() && it.playerId.isNotBlank() }
                .distinctBy { it.matchId to it.playerId }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun quote(s: String): String =
        "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"")
            .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t") + "\""

    private fun unquote(s: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    else -> sb.append(s[i + 1])
                }
                i += 2
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }

    /** Split `{...},{...}` into its top-level objects (brace-depth scan). */
    private fun splitObjects(inner: String): List<String> {
        val out = mutableListOf<String>()
        var depth = 0
        var start = 0
        var inString = false
        var escaped = false
        for (i in inner.indices) {
            val c = inner[i]
            if (inString) {
                if (escaped) escaped = false else if (c == '\\') escaped = true else if (c == '"') inString = false
            } else {
                when (c) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) {
                            out.add(inner.substring(start, i + 1))
                            start = i + 1
                        }
                    }
                }
            }
        }
        return out
    }

    private fun parseEntry(obj: String): Entry? {
        val matchId = stringField(obj, "matchId") ?: return null
        val playerId = stringField(obj, "playerId") ?: return null
        return Entry(
            matchId = matchId,
            roomId = stringField(obj, "roomId") ?: "",
            playerId = playerId,
            winnerId = stringField(obj, "winnerId") ?: "",
            score = (longField(obj, "score")?.toInt() ?: 0),
            correct = (longField(obj, "correct")?.toInt() ?: 0),
            wrong = (longField(obj, "wrong")?.toInt() ?: 0),
            bestStreak = (longField(obj, "bestStreak")?.toInt() ?: 0),
            durationSeconds = longField(obj, "durationSeconds") ?: 0L,
            answersJson = stringField(obj, "answersJson") ?: "[]",
            plausible = (longField(obj, "plausible") ?: 0L) == 1L,
            tries = (longField(obj, "tries")?.toInt() ?: 0).coerceAtLeast(0),
            firstAttemptAtMs = longField(obj, "firstAttemptAtMs") ?: 0L,
        )
    }

    private fun stringField(obj: String, name: String): String? {
        val regex = Regex("\"$name\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")
        return regex.find(obj)?.groupValues?.getOrNull(1)?.let { unquote(it) }
    }

    private fun longField(obj: String, name: String): Long? {
        val regex = Regex("\"$name\"\\s*:\\s*(-?\\d+)")
        return regex.find(obj)?.groupValues?.getOrNull(1)?.toLongOrNull()
    }
}

/**
 * Random-matchmaking picks (SPEC §4.9, MAP §1.4): rooms created within the
 * last 90 seconds, host != me, oldest first, at most 3 tries.
 */
object Matchmaking {

    data class RoomCandidate(val id: String, val createdAtMs: Long, val hostId: String = "")

    fun pickRoomsToTry(rooms: List<RoomCandidate>, nowMs: Long, myId: String): List<RoomCandidate> {
        val windowMs = RoomRules.LIVE_ROOM_WINDOW.toMillis()
        return rooms
            .filter { it.hostId != myId }
            // Age strictly under 90 s: a room created exactly 90 s ago is stale.
            .filter { (nowMs - it.createdAtMs) in 0 until windowMs }
            .sortedBy { it.createdAtMs }
            .take(RoomRules.MAX_MATCH_ROOMS)
    }

    /** An atomic claim wins only when the server updated exactly one row. */
    fun claimWon(rowsUpdated: Int): Boolean = rowsUpdated == 1
}
