package com.sibaqalmaalumat.app.data.local

import android.content.Context
import com.sibaqalmaalumat.app.domain.model.Difficulty
import com.sibaqalmaalumat.app.domain.model.HifzType
import com.sibaqalmaalumat.app.domain.model.Question
import com.sibaqalmaalumat.app.domain.model.QuestionType
import org.json.JSONArray
import org.json.JSONObject

/**
 * Bank loader (slice 0): parses the bundled `questions.json` /
 * `hifz_questions.json` assets (extracted from the web bank as data) into
 * Room entities with plain org.json — no serialization library involved.
 */
object BankLoader {

    /** Parse one asset file into entities. */
    fun parseAsset(json: String): List<QuestionEntity> {
        val array = JSONArray(json)
        val out = ArrayList<QuestionEntity>(array.length())
        for (i in 0 until array.length()) {
            out.add(parseOne(array.getJSONObject(i)))
        }
        return out
    }

    fun parseOne(o: JSONObject): QuestionEntity {
        val en = o.optJSONObject("en")
        return QuestionEntity(
            id = o.getInt("id"),
            category = o.optString("category", ""),
            difficulty = difficultyCode(o.optString("difficulty", "متوسط")),
            type = o.optString("type", "mcq").uppercase(),
            questionText = o.optString("question", ""),
            optionsJson = o.optJSONArray("options")?.toString() ?: "[]",
            correctIndex = if (o.has("correct") && !o.isNull("correct")) o.getInt("correct") else null,
            correctOrderJson = o.optJSONArray("correctOrder")?.toString(),
            explanation = o.optString("explanation", ""),
            source = o.optString("source", ""),
            enQuestion = en?.optString("question"),
            enOptionsJson = en?.optJSONArray("options")?.toString(),
            enExplanation = en?.optString("explanation"),
            hifzType = o.optString("hifzType").takeIf { it.isNotEmpty() },
            isRamadan = o.optBoolean("isRamadan", false),
        )
    }

    private fun difficultyCode(label: String): String = when (label.trim()) {
        "سهل" -> "EASY"
        "متوسط" -> "MEDIUM"
        "صعب" -> "HARD"
        else -> "MEDIUM"
    }

    /** Map a Room entity back to the domain model. */
    fun toDomain(e: QuestionEntity): Question {
        val options = jsonStrings(e.optionsJson)
        // The bank stores correctOrder as INDICES into `options` ([0,1,2,3]);
        // the domain model promises option texts. Resolve here so no screen
        // ever renders a bare number in place of an answer.
        val correctOrder = e.correctOrderJson?.let { resolveOrder(it, options) }
        val enOptions = e.enOptionsJson?.let { jsonStrings(it) }
        // English ORDER: the same correctOrder indices point into the
        // parallel English options, so the English sequence is exact.
        val enCorrectOrder = if (enOptions != null && e.correctOrderJson != null) {
            resolveOrder(e.correctOrderJson, enOptions, options)
        } else {
            null
        }
        return Question(
            id = e.id,
            category = e.category,
            difficulty = Difficulty.valueOf(e.difficulty),
            type = QuestionType.valueOf(e.type),
            questionText = e.questionText,
            options = options,
            correctIndex = e.correctIndex,
            correctOrder = correctOrder,
            explanation = e.explanation,
            source = e.source,
            enQuestion = e.enQuestion,
            enOptions = enOptions,
            enExplanation = e.enExplanation,
            hifzType = HifzType.fromId(e.hifzType),
            isRamadan = e.isRamadan,
            enCorrectOrder = enCorrectOrder,
        )
    }

    /**
     * Resolve a stored correctOrder array: number entries are indices into
     * [options], string entries are already option texts (kept as-is).
     * Out-of-range indices are dropped rather than rendered as numbers.
     */
    private fun resolveOrder(
        json: String,
        options: List<String>,
        sourceOptions: List<String> = options,
    ): List<String> {
        val array = JSONArray(json)
        val out = ArrayList<String>(array.length())
        for (i in 0 until array.length()) {
            val raw = array.get(i)
            when (raw) {
                is Number -> options.getOrNull(raw.toInt())?.let { out.add(it) }
                // String entries are option texts in [sourceOptions]; map
                // them to the parallel text in [options] (same index).
                is String -> {
                    val index = sourceOptions.indexOf(raw)
                    if (index >= 0) options.getOrNull(index)?.let { out.add(it) } else out.add(raw)
                }
                else -> { /* ignore */ }
            }
        }
        return out
    }

    private fun jsonStrings(json: String): List<String> {
        val array = JSONArray(json)
        return List(array.length()) { array.getString(it) }
    }

    /**
     * Seed the Room bank from assets when it is empty. Returns counts
     * (regular, hifz). Kept for compatibility; startup uses [syncBank].
     */
    suspend fun seedIfEmpty(context: Context, db: SibaqDatabase): Pair<Int, Int> =
        syncBank(context, db)

    private const val BANK_FINGERPRINT_FILE = "bank_fingerprint.txt"


    /**
     * Keep the Room bank identical to the bundled assets.
     *
     * The old seed-once logic (plus the BANK_SEEDED flag) meant question
     * fixes/additions shipped in an app update NEVER reached existing
     * installs: the first-seeded bank lived forever. Now the asset bytes
     * are fingerprinted (SHA-256 + row count, stored in a small file);
     * when the fingerprint or the row count differs, the bank is
     * re-parsed, upserted, and rows that left the bank are deleted.
     * Unchanged bank = one asset read + hash, no parse, no DB writes.
     * Returns counts actually written (0 to 0 when already in sync).
     */
    suspend fun syncBank(context: Context, db: SibaqDatabase): Pair<Int, Int> {
        val regularBytes = context.assets.open("questions.json").use { it.readBytes() }
        val hifzBytes = context.assets.open("hifz_questions.json").use { it.readBytes() }
        val fingerprint = sha256Hex(regularBytes + hifzBytes)
        val marker = java.io.File(context.filesDir, BANK_FINGERPRINT_FILE)
        val stored = try { marker.readText().trim() } catch (_: Exception) { "" }
        val dao = db.questionDao()
        val storedCount = stored.substringAfter(':', "").toIntOrNull()
        if (stored.substringBefore(':') == fingerprint &&
            storedCount != null && dao.count() == storedCount
        ) {
            return 0 to 0
        }
        val regular = parseAsset(String(regularBytes, Charsets.UTF_8))
        val hifz = parseAsset(String(hifzBytes, Charsets.UTF_8))
        val all = regular + hifz
        dao.insertAll(all)
        dao.deleteNotIn(all.map { it.id })
        try {
            marker.writeText("$fingerprint:${all.size}")
        } catch (_: Exception) {
            // Marker is an optimization; without it the next launch
            // simply re-syncs (idempotent upsert).
        }
        return regular.size to hifz.size
    }

    private fun sha256Hex(bytes: ByteArray): String =
        java.security.MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }
}
