package com.sibaqalmaalumat.app.domain.model

/** The eight leagues (SPEC §5.4). Season = calendar month. */
enum class League(val labelAr: String, val promoteAt: Int?) {
    IRON("حديد", 100),
    BRONZE("برونز", 140),
    SILVER("فضة", 180),
    GOLD("ذهب", 220),
    PLATINUM("بلاتين", 260),
    DIAMOND("ماسي", 320),
    MASTER("أستاذ", 400),
    CHAMPION("بطل", null);

    companion object {
        /**
         * League for a season-points total. [promoteAt] is the points
         * needed to leave a league for the next one (7 thresholds for
         * 8 leagues): 100 points promotes حديد -> برونز, and 400
         * promotes أستاذ -> بطل. The old loop assigned the league whose
         * threshold was met, so everyone sat one league low and بطل
         * was unreachable.
         */
        fun forPoints(points: Int): League {
            var current = IRON
            for ((index, league) in entries.withIndex()) {
                val threshold = league.promoteAt ?: break
                if (points >= threshold) current = entries[index + 1] else break
            }
            return current
        }
    }
}

/** XP titles (SPEC §5.4). */
enum class Title(val minXp: Int, val labelAr: String) {
    STUDENT(0, "طالب علم"),
    RISING_READER(100, "قارئ صاعد"),
    HAFIZ(250, "حافظ"),
    LITTLE_SCHOLAR(500, "عالم صغير"),
    IMAM_OF_KNOWLEDGE(1000, "إمام المعرفة"),
    SHEIKH_OF_RACE(2000, "شيخ السباق");

    companion object {
        fun forXp(xp: Int): Title =
            entries.filter { xp >= it.minXp }.maxByOrNull { it.minXp } ?: STUDENT
    }
}

/** The seven achievements (SPEC §5.4). */
enum class Achievement(val id: String, val labelAr: String, val emoji: String, val conditionAr: String) {
    FIRST_WIN("first-win", "أول فوز", "🏆", "فز بأول سباق"),
    STREAK_3("streak-3", "سلسلة نارية", "🔥", "أجب صحيحاً 3 مرات متتالية"),
    PERFECT("perfect", "علامة كاملة", "💯", "أجب عن كل الأسئلة صحيحاً"),
    DAILY("daily", "تحدي اليوم", "📅", "أكمل تحدي اليوم"),
    RACES_10("races-10", "متسابق مخضرم", "🎖️", "العب 10 سباقات"),
    XP_500("xp-500", "جامع النقاط", "💎", "اجمع 500 نقطة خبرة"),
    CHAMPION("champion", "بطل البطولة", "👑", "فز بالبطولة كاملة");
}

/** The eight faceless avatars (SPEC §5.4) — emoji content icons, no images, no faces. */
enum class Avatar(val id: String, val labelAr: String, val emoji: String) {
    DEFAULT("default", "الحرف الأول", ""),
    LION("lion", "أسد", "🦁"),
    FALCON("falcon", "صقر", "🦅"),
    CRESCENT("crescent", "هلال", "🌙"),
    BOOK("book", "كتاب", "📖"),
    STAR("star", "نجمة", "⭐"),
    LANTERN("lantern", "فانوس", "🏮"),
    SHIELD("shield", "درع", "🛡️");

    companion object {
        fun fromId(id: String): Avatar = entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

/** Companions (SPEC §5.4) — faceless; each has cheer lines + a win line. */
enum class SibaqCompanion(
    val id: String,
    val labelAr: String,
    val emoji: String,
    val cheersAr: List<String>,
    val winLineAr: String,
) {
    SIRAJ(
        "siraj", "سراج", "🌟",
        listOf("أحسنت! واصل التقدم", "إجابة موفقة، إلى الأمام", "علمك ينمو مع كل إجابة"),
        "فوز مستحق! سراج فخور بك",
    ),
    NOOR(
        "noor", "نور", "💡",
        listOf("نور العلم يضيء طريقك", "إجابة صحيحة، بارك الله فيك", "خطوة أخرى نحو القمة"),
        "تألقت اليوم! نورك ساطع",
    ),
    HAKEEM(
        "hakeem", "حكيم", "🧭",
        listOf("الحكمة ثمرة العلم", "إجابة حكيمة كعادتك", "كل سؤال يزيدك حكمة"),
        "فوز الحكماء! أحسنت صنعاً",
    ),
    BADR(
        "badr", "بدر", "🌕",
        listOf("مثل البدر، إجابتك مضيئة", "تقدم ثابت نحو النصر", "علمك يكتمل كالبدر"),
        "اكتمل بدرك الليلة! فوز جميل",
    );

    companion object {
        fun fromId(id: String): SibaqCompanion = entries.firstOrNull { it.id == id } ?: SIRAJ
    }
}

/** A single race in the local history (last 50, SPEC §5.4). */
data class RaceHistoryEntry(
    val date: Long,
    val mode: String,
    val score: Int,
    val correct: Int,
    val total: Int,
    val won: Boolean,
    val opponentName: String,
)

/**
 * The player profile — one local row (SPEC §5.1 ProfileEntity).
 * XP/level/titles derive from [xp] via Scoring.
 */
data class Profile(
    val name: String = "ضيف",
    val isGuest: Boolean = true,
    val wins: Int = 0,
    val games: Int = 0,
    val totalAnswered: Int = 0,
    val totalCorrect: Int = 0,
    val bestStreak: Int = 0,
    val bestSurvivalStreak: Int = 0,
    val bestTimeTrial60: Int = 0,
    val bestTimeTrial120: Int = 0,
    val xp: Int = 0,
    val achievements: Set<String> = emptySet(),
    val googleEmail: String? = null,
    val googleName: String? = null,
    val avatarId: String = Avatar.DEFAULT.id,
    val companionId: String = SibaqCompanion.SIRAJ.id,
    val soundFx: Boolean = true,
    val music: Boolean = false,
    val haptics: Boolean = true,
    val kidsMode: Boolean = false,
    val language: String = "ar",
    val theme: String = "dark",
    /** Elo rating, starts at 1200 (SPEC §5.4); updated by the Elo RPC. */
    val rating: Int = 1200,
) {
    /** Answer accuracy 0..1 (0 when nothing answered yet). */
    val accuracy: Double get() =
        if (totalAnswered <= 0) 0.0 else (totalCorrect.toDouble() / totalAnswered).coerceIn(0.0, 1.0)
    val avatar: Avatar get() = Avatar.fromId(avatarId)
    val companion: SibaqCompanion get() = SibaqCompanion.fromId(companionId)
    val title: Title get() = Title.forXp(xp)

    /**
     * «مسح بيانات اللعب المحلية» (Konan 2026-12-16): zero ONLY the
     * play fields (wins/games/answers/streaks/bests/XP/achievements/
     * rating). Identity (name, guest/Google, avatar, companion) and
     * settings (sound, music, haptics, kids mode, language, theme)
     * survive, exactly as the confirmation dialog promises.
     */
    fun clearedPlayData(): Profile = copy(
        wins = 0,
        games = 0,
        totalAnswered = 0,
        totalCorrect = 0,
        bestStreak = 0,
        bestSurvivalStreak = 0,
        bestTimeTrial60 = 0,
        bestTimeTrial120 = 0,
        xp = 0,
        achievements = emptySet(),
        rating = 1200,
    )
}
