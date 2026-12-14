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

    /**
     * Bundled-bank version (PUBLISHING.md § تحديث بنك الأسئلة).
     * The bank grows continuously; installed apps only receive a new
     * bundled bank when this number rises. On any bank edit: bump
     * BANK_VERSION by 1 and update the two hashes below —
     * BankVersionTest fails (printing the correct hashes) if the JSON
     * changed without them.
     */
    const val BANK_VERSION = 1
    const val QUESTIONS_SHA256_16 = "cb1f29cb8e7153ce"
    const val HIFZ_SHA256_16 = "4110155d9ddfe2ee"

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

    /** Seed the Room bank from assets when it is empty. Returns counts (regular, hifz). */
    suspend fun seedIfEmpty(context: Context, db: SibaqDatabase): Pair<Int, Int> {
        val dao = db.questionDao()
        if (dao.count() > 0) return 0 to 0
        val regular = parseAsset(context.assets.open("questions.json").bufferedReader().readText())
        val hifz = parseAsset(context.assets.open("hifz_questions.json").bufferedReader().readText())
        dao.insertAll(regular + hifz)
        return regular.size to hifz.size
    }

    /**
     * Replace the whole Room bank with the bundled assets (bank update
     * after an app update). Progress tables are untouched. Returns
     * counts (regular, hifz).
     */
    suspend fun syncBank(context: Context, db: SibaqDatabase): Pair<Int, Int> {
        val regular = parseAsset(context.assets.open("questions.json").bufferedReader().readText())
        val hifz = parseAsset(context.assets.open("hifz_questions.json").bufferedReader().readText())
        db.questionDao().replaceAll(regular + hifz)
        return regular.size to hifz.size
    }
}
