package com.sibaqalmaalumat.app.domain.model

/** Question difficulty, matching the bank's Arabic labels. */
enum class Difficulty(val labelAr: String) {
    EASY("سهل"),
    MEDIUM("متوسط"),
    HARD("صعب");

    companion object {
        fun fromLabel(label: String): Difficulty = when (label.trim()) {
            "سهل" -> EASY
            "متوسط" -> MEDIUM
            "صعب" -> HARD
            else -> MEDIUM
        }
    }
}

/** Question type, matching the bank's `type` field. */
enum class QuestionType {
    MCQ, BOOLEAN, ORDER, COMPLETE;

    companion object {
        fun fromRaw(raw: String): QuestionType = when (raw.trim().lowercase()) {
            "mcq" -> MCQ
            "boolean" -> BOOLEAN
            "order" -> ORDER
            "complete" -> COMPLETE
            else -> MCQ
        }
    }
}

/** Hifz training types (SPEC §4.6). */
enum class HifzType(val id: String, val labelAr: String) {
    COMPLETE_AYAH("complete-ayah", "أكمل الآية"),
    ORDER_AYAT("order-ayat", "رتّب الآيات"),
    MUTASHABIHAT("mutashabihat", "المتشابهات"),
    IDENTIFY_SURAH("identify-surah", "حدّد السورة");

    companion object {
        fun fromId(id: String?): HifzType? = entries.firstOrNull { it.id == id }
    }
}

/**
 * The six question categories of the local bank (round 2, Ali's decision:
 * the player chooses the category). Names match the bank's `category`
 * values exactly; "" (or anything unknown) means «الكل» — no filter, the
 * pre-picker behaviour.
 */
object QuestionCategories {
    const val ALL_LABEL = "الكل"

    val ALL: List<String> = listOf(
        "القرآن",
        "الحديث",
        "الفقه",
        "السيرة",
        "العقيدة",
        "التاريخ",
    )

    /** A known category name, or null for «الكل» / blank / unknown input. */
    fun normalize(raw: String?): String? = raw?.trim()?.takeIf { it in ALL }
}

/**
 * A single bank question. The local Room bank (SPEC §5.1) is the single
 * source of truth; Supabase `questions` is a mirror only.
 */
data class Question(
    val id: Int,
    val category: String,
    val difficulty: Difficulty,
    val type: QuestionType,
    val questionText: String,
    /** Answer options in display order (empty for ORDER, which uses [correctOrder]). */
    val options: List<String>,
    /** Index into [options] for MCQ/BOOLEAN/COMPLETE; null for ORDER. */
    val correctIndex: Int?,
    /** The correct order (list of option texts) for ORDER questions. */
    val correctOrder: List<String>?,
    val explanation: String,
    val source: String,
    val enQuestion: String?,
    val enOptions: List<String>?,
    val enExplanation: String?,
    val hifzType: HifzType?,
    val isRamadan: Boolean = false,
    /** The correct order in English (parallel to [enOptions]); null when untranslated. */
    val enCorrectOrder: List<String>? = null,
) {
    /**
     * True when this question has a complete English translation: a
     * non-blank question and one non-blank option per Arabic option.
     * A partial translation (blank text, missing options) counts as
     * untranslated, so English mode never renders a blank question or
     * an option list too short for [correctIndex].
     */
    val hasEnglish: Boolean get() =
        !enQuestion.isNullOrBlank() &&
            enOptions != null && enOptions.size == options.size &&
            enOptions.all { it.isNotBlank() }

    /** The display question in the requested language (SPEC §2.8: untranslated shows Arabic + notice). */
    fun displayQuestion(english: Boolean): String =
        if (english && hasEnglish) enQuestion!! else questionText

    /** The display options in the requested language. */
    fun displayOptions(english: Boolean): List<String> =
        if (english && hasEnglish) enOptions!! else options

    /** The correct ORDER sequence in the requested language (Arabic fallback). */
    fun displayCorrectOrder(english: Boolean): List<String> {
        val en = enCorrectOrder
        return if (english && en != null && correctOrder != null &&
            en.size == correctOrder.size && en.all { it.isNotBlank() }
        ) en else correctOrder ?: emptyList()
    }

    /** True when [picked] is the correct ORDER sequence in either language. */
    fun isCorrectOrder(picked: List<String>): Boolean =
        picked.isNotEmpty() && (picked == correctOrder || picked == enCorrectOrder)

    /** The display explanation in the requested language. */
    fun displayExplanation(english: Boolean): String =
        if (english && !enExplanation.isNullOrBlank()) enExplanation else explanation
}
