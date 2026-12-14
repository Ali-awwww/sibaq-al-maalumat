package com.sibaqalmaalumat.app.data.local

import android.content.Context
import androidx.room.withTransaction
import com.sibaqalmaalumat.app.domain.model.Difficulty
import com.sibaqalmaalumat.app.domain.model.HifzType
import com.sibaqalmaalumat.app.domain.model.Question
import com.sibaqalmaalumat.app.domain.model.QuestionType
import org.json.JSONArray
import org.json.JSONObject

/**
 * Bank loader: parses the bundled `questions.json` / `hifz_questions.json`
 * assets into Room entities with plain org.json — no serialization library.
 *
 * Integrity contract (round 1, package D): parsing FAILS FAST on any
 * malformed question instead of silently defaulting. The assets are bundled
 * and covered by BankValidationTest, so a bad question must break the build,
 * never reach a player as an unwinnable or unsourced question. Every
 * question must carry a citable `source` (Ali's rule: no religious question
 * without a source — ayah with its reference, hadith with collection/grade).
 */
object BankLoader {

    /**
     * Version of the bundled bank. BUMP THIS on every change to
     * `questions.json` / `hifz_questions.json` (tools/bank_add.py does
     * it automatically). Installed apps
     * compare it against the stored version and re-seed when it grows —
     * without the bump, bank fixes/additions never reach existing installs.
     * v1 = original 1,030 + 20 seed; v2 = two source corrections
     * (2026-12-14). The local bank is the sole source of truth; Supabase
     * is an online mirror only and is never merged over it.
     */
    const val BANK_VERSION = 2
    const val QUESTIONS_SHA256_16 = "fd658d9a6bbe474e"
    const val HIFZ_SHA256_16 = "4110155d9ddfe2ee"

    private val TYPES = setOf("mcq", "boolean", "order", "complete")
    private val DIFFICULTIES = mapOf("سهل" to "EASY", "متوسط" to "MEDIUM", "صعب" to "HARD")

    /** Parse one asset file into entities, validating every question. */
    fun parseAsset(json: String): List<QuestionEntity> {
        val array = JSONArray(json)
        val out = ArrayList<QuestionEntity>(array.length())
        val seenIds = HashSet<Int>()
        for (i in 0 until array.length()) {
            val entity = parseOne(array.getJSONObject(i))
            require(seenIds.add(entity.id)) { "bank: duplicate question id ${entity.id}" }
            out.add(entity)
        }
        return out
    }

    fun parseOne(o: JSONObject): QuestionEntity {
        val id = o.getInt("id")
        fun fail(reason: String): Nothing =
            throw IllegalArgumentException("bank: question $id: $reason")

        if (id <= 0) fail("id must be positive")
        val category = o.optString("category", "").trim()
        val questionText = o.optString("question", "").trim()
        val explanation = o.optString("explanation", "").trim()
        val source = o.optString("source", "").trim()
        if (category.isEmpty()) fail("missing category")
        if (questionText.isEmpty()) fail("missing question text")
        if (explanation.isEmpty()) fail("missing explanation")
        if (source.isEmpty()) fail("missing source (every question needs a citable source)")

        val difficultyLabel = o.optString("difficulty", "").trim()
        val difficulty = DIFFICULTIES[difficultyLabel]
            ?: fail("unknown difficulty '$difficultyLabel' (expected سهل/متوسط/صعب)")
        val type = o.optString("type", "").trim().lowercase()
        if (type !in TYPES) fail("unknown type '$type' (expected mcq/boolean/order/complete)")

        val options = stringList(o.optJSONArray("options")) ?: fail("missing options")
        // The race UI identifies options by their text (indexOf / picked
        // order), so duplicate or blank option texts make a question
        // ambiguous or unwinnable.
        if (options.any { it.isBlank() }) fail("blank option")
        if (options.map { it.trim().lowercase() }.toSet().size != options.size) {
            fail("duplicate option texts")
        }
        when (type) {
            "boolean" -> if (options.size != 2) fail("boolean must have exactly 2 options")
            "mcq", "complete" -> if (options.size != 4) fail("$type must have exactly 4 options")
            "order" -> if (options.size < 3) fail("order must have at least 3 options")
        }

        val correctOrder = o.optJSONArray("correctOrder")
        val correctIndex: Int?
        if (type == "order") {
            // ORDER is graded by correctOrder only; the domain contract is
            // correctIndex == null. The bank historically stored a dummy
            // "correct": 0 on order questions — never propagate it.
            correctIndex = null
            if (correctOrder == null) fail("order question without correctOrder")
            val order = intList(correctOrder) ?: fail("correctOrder must be an array of indices")
            if (order.sorted() != options.indices.toList()) {
                fail("correctOrder $order is not a permutation of option indices")
            }
        } else {
            if (correctOrder != null) fail("$type question must not carry correctOrder")
            if (!o.has("correct") || o.isNull("correct")) fail("missing correct index")
            correctIndex = o.getInt("correct")
            if (correctIndex !in options.indices) {
                fail("correct index $correctIndex out of range for ${options.size} options")
            }
        }

        val hifzType = o.optString("hifzType").takeIf { it.isNotEmpty() }
        if (hifzType != null && HifzType.fromId(hifzType) == null) {
            fail("unknown hifzType '$hifzType'")
        }

        val en = o.optJSONObject("en")
        var enQuestion: String? = null
        var enOptionsJson: String? = null
        var enExplanation: String? = null
        if (en != null) {
            enQuestion = en.optString("question", "").trim().takeIf { it.isNotEmpty() }
                ?: fail("en block without a question")
            val enOptions = stringList(en.optJSONArray("options"))
                ?: fail("en block without options")
            if (enOptions.size != options.size) {
                fail("en options (${enOptions.size}) not parallel to options (${options.size})")
            }
            if (enOptions.any { it.isBlank() }) fail("blank en option")
            if (enOptions.map { it.trim().lowercase() }.toSet().size != enOptions.size) {
                fail("duplicate en option texts")
            }
            enOptionsJson = en.optJSONArray("options")?.toString()
            enExplanation = en.optString("explanation").takeIf { it.isNotBlank() }
        }

        return QuestionEntity(
            id = id,
            category = category,
            difficulty = difficulty,
            type = type.uppercase(),
            questionText = questionText,
            optionsJson = o.optJSONArray("options")?.toString() ?: "[]",
            correctIndex = correctIndex,
            correctOrderJson = correctOrder?.toString(),
            explanation = explanation,
            source = source,
            enQuestion = enQuestion,
            enOptionsJson = enOptionsJson,
            enExplanation = enExplanation,
            hifzType = hifzType,
            isRamadan = o.optBoolean("isRamadan", false),
        )
    }

    private fun stringList(array: JSONArray?): List<String>? {
        if (array == null) return null
        val out = ArrayList<String>(array.length())
        for (i in 0 until array.length()) {
            val value = array.opt(i)
            if (value !is String) return null
            out.add(value)
        }
        return out
    }

    private fun intList(array: JSONArray): List<Int>? {
        val out = ArrayList<Int>(array.length())
        for (i in 0 until array.length()) {
            val value = array.opt(i)
            if (value !is Number) return null
            out.add(value.toInt())
        }
        return out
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
        val type = QuestionType.entries.firstOrNull { it.name == e.type.uppercase() }
            ?: QuestionType.MCQ
        return Question(
            id = e.id,
            category = e.category,
            // Stored codes are EASY/MEDIUM/HARD; tolerate an Arabic label or
            // an unknown legacy value instead of crashing on valueOf.
            difficulty = Difficulty.entries.firstOrNull { it.name == e.difficulty.uppercase() }
                ?: Difficulty.fromLabel(e.difficulty),
            type = type,
            questionText = e.questionText,
            options = options,
            // Rows seeded before v2 stored a dummy 0 for ORDER questions.
            correctIndex = if (type == QuestionType.ORDER) null else e.correctIndex,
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
     * (Re)seed the Room bank from assets: upsert every bundled question and
     * drop rows that are no longer in the assets, atomically. Called on
     * first launch and whenever [BANK_VERSION] grows, so additions and
     * corrections reach existing installs. Returns counts (regular, hifz).
     */
    /** Seed only when the bank table is empty (tests / first launch). */
    suspend fun seedIfEmpty(context: Context, db: SibaqDatabase): Pair<Int, Int> {
        if (db.questionDao().count() > 0) return 0 to 0
        return seedOrUpdate(context, db)
    }

    suspend fun seedOrUpdate(context: Context, db: SibaqDatabase): Pair<Int, Int> {
        val regular = parseAsset(context.assets.open("questions.json").bufferedReader().readText())
        val hifz = parseAsset(context.assets.open("hifz_questions.json").bufferedReader().readText())
        val all = regular + hifz
        require(all.map { it.id }.toSet().size == all.size) {
            "bank: duplicate ids across questions.json and hifz_questions.json"
        }
        val dao = db.questionDao()
        db.withTransaction {
            dao.deleteAll()
            dao.insertAll(all)
        }
        return regular.size to hifz.size
    }

    /**
     * Replace the whole Room bank with the bundled assets (bank update
     * after an app update). Progress tables are untouched. Returns
     * counts (regular, hifz).
     */
    suspend fun syncBank(context: Context, db: SibaqDatabase): Pair<Int, Int> {
        val regularBytes = context.assets.open("questions.json").use { it.readBytes() }
        val hifzBytes = context.assets.open("hifz_questions.json").use { it.readBytes() }
        // Fingerprint gate (package B): unchanged assets = no rewrite.
        val fingerprint = sha256Hex(regularBytes + hifzBytes)
        val marker = java.io.File(context.filesDir, "bank_fingerprint.txt")
        val stored = try { marker.readText().trim() } catch (_: Exception) { "" }
        val storedCount = stored.substringAfter(':', "").toIntOrNull()
        if (stored.substringBefore(':') == fingerprint &&
            storedCount != null && db.questionDao().count() == storedCount
        ) {
            return 0 to 0
        }
        val regular = parseAsset(String(regularBytes, Charsets.UTF_8))
        val hifz = parseAsset(String(hifzBytes, Charsets.UTF_8))
        db.questionDao().replaceAll(regular + hifz)
        try {
            marker.writeText("$fingerprint:${regular.size + hifz.size}")
        } catch (_: Exception) {
            // Marker is an optimization; without it the next launch re-syncs.
        }
        return regular.size to hifz.size
    }

    private fun sha256Hex(bytes: ByteArray): String =
        java.security.MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }
}
