package com.sibaqalmaalumat.app.domain.usecase

/**
 * Anti-cheat guards (SPEC §2.2-ب): two cheap server-side checks before Elo
 * is applied. A result is implausible when its duration is below one second
 * per question, above the full question budget, or its score exceeds twice
 * the maximum (double-power cap).
 */
object EloGuard {

    fun isPlausibleResult(
        questionCount: Int,
        questionSeconds: Int,
        score: Int,
        durationSeconds: Long,
    ): Boolean {
        if (questionCount <= 0 || questionSeconds <= 0) return false
        if (durationSeconds < questionCount * 1L) return false
        if (durationSeconds > questionCount.toLong() * questionSeconds) return false
        if (score > questionCount * 10 * 2) return false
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
            splitObjects(inner).mapNotNull { parseEntry(it) }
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
        val tries = longField(obj, "tries")?.toInt() ?: 0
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
