package com.sibaqalmaalumat.app.domain.usecase

/**
 * Slice 8 rules (SPEC §2.8, §2.4-15, §4.14): version comparison for the
 * daily update check, trending categories from local play counts, and
 * the local-reminder decisions. All pure — no Android, no network.
 */
object UpdateCheck {

    /**
     * Current Android version, taken from the build itself. This was a
     * hand-maintained constant stuck at 1.0.5 while the app shipped
     * 1.0.7, so the update card offered users their own (or an older)
     * version as an "update".
     */
    val CURRENT_VERSION: String = com.sibaqalmaalumat.app.BuildConfig.VERSION_NAME

    /** The showcase repo id for this app (repo-web/update-check.js). */
    const val REPO = "sibaq-al-maalumat"

    const val API_URL = "https://apps-showcase.pages.dev/api/latest"

    /**
     * The ONLY place an update APK may come from (v1.0.5, Konan review):
     * this repo's own GitHub release downloads over https. The apkUrl in
     * the /api/latest response is untrusted input — a compromised or
     * forged response must never point the user at a stranger's APK
     * dressed as an update. Exact-prefix match, so look-alike hosts
     * (github.com.evil.com), userinfo tricks (github.com@evil.com),
     * plain http, and other repos all fail.
     */
    const val TRUSTED_APK_PREFIX =
        "https://github.com/Ali-awwww/sibaq-al-maalumat/releases/download/"

    /** True only for an .apk under [TRUSTED_APK_PREFIX] with a clean path. */
    fun isTrustedApkUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val u = url.trim()
        if (!u.startsWith(TRUSTED_APK_PREFIX)) return false
        val rest = u.removePrefix(TRUSTED_APK_PREFIX)
        // <tag>/<file>.apk — no query, fragment, backslash, whitespace,
        // control chars, or dot segments that could wander out of the
        // release-download path.
        if (rest.isEmpty() || !rest.endsWith(".apk", ignoreCase = true)) return false
        // '%' too: an encoded slash/dot-segment (%2f, %2e%2e) must not
        // wander out of the release-download path after decoding.
        if (rest.any { it.isWhitespace() || it.isISOControl() || it == '\\' || it == '?' || it == '#' || it == '%' }) {
            return false
        }
        val segments = rest.split('/')
        if (segments.size < 2) return false
        if (segments.any { it.isEmpty() || it == "." || it == ".." }) return false
        return true
    }

    /**
     * True only when the tag segment of a trusted APK URL is exactly
     * [tag] (Konan 2026-12-16): a forged /api/latest response must not
     * pair a new version label with an APK from a different (older or
     * attacker-chosen) release of this repo. Exact match — "v1.0.10"
     * in the URL does not satisfy tag "1.0.10" and vice versa.
     */
    fun apkUrlTagMatches(apkUrl: String?, tag: String?): Boolean {
        if (apkUrl.isNullOrBlank() || tag.isNullOrBlank()) return false
        if (!isTrustedApkUrl(apkUrl)) return false
        val urlTag = apkUrl.trim().removePrefix(TRUSTED_APK_PREFIX).substringBefore('/')
        return urlTag == tag.trim()
    }

    /** Numeric comparison, part by part: 1.5.10 > 1.5.9 (never lexicographic). */
    fun compareVersions(a: String, b: String): Int {
        fun parts(v: String): List<Int> =
            v.trim().removePrefix("v").removePrefix("V").split(".")
                // Leading digits per part: "1.0.7-beta" is 1.0.7, not 1.0.0.
                .map { part -> part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }
        val pa = parts(a)
        val pb = parts(b)
        val len = maxOf(pa.size, pb.size)
        for (i in 0 until len) {
            val na = pa.getOrNull(i) ?: 0
            val nb = pb.getOrNull(i) ?: 0
            if (na != nb) return if (na < nb) -1 else 1
        }
        return 0
    }

    /** An update is available only for a strictly newer version. */
    fun isUpdateAvailable(latest: String?, current: String): Boolean {
        if (latest.isNullOrBlank()) return false
        return compareVersions(latest, current) > 0
    }
}

/**
 * Discover (SPEC §2.4-15): «رائجة لديك» comes from LOCAL category play
 * counts only in v1 — the public server-side trending needs server
 * aggregation that does not exist. Stored format: `name=count,name=count`
 * (category names never contain `=` or `,`).
 */
object DiscoverRules {

    fun encodeCounts(counts: Map<String, Int>): String =
        counts.entries.joinToString(",") { "${it.key}=${it.value}" }

    fun decodeCounts(stored: String?): Map<String, Int> {
        if (stored.isNullOrBlank()) return emptyMap()
        return stored.split(",").mapNotNull { part ->
            val eq = part.lastIndexOf('=')
            if (eq <= 0) return@mapNotNull null
            val name = part.substring(0, eq)
            val count = part.substring(eq + 1).toIntOrNull() ?: return@mapNotNull null
            if (count <= 0) return@mapNotNull null
            name to count
        }.toMap()
    }

    /** Most-played categories first (ties keep insertion order). */
    fun topCategories(stored: String?, limit: Int): List<Pair<String, Int>> =
        if (limit <= 0) emptyList() else decodeCounts(stored).entries
            .sortedByDescending { it.value }
            .take(limit)
            .map { it.key to it.value }

    fun recordPlay(stored: String?, category: String): String {
        // A blank or separator-bearing category would corrupt the format.
        if (category.isBlank() || category.any { it == ',' || it == '=' }) {
            return encodeCounts(decodeCounts(stored))
        }
        val counts = decodeCounts(stored).toMutableMap()
        counts[category] = (counts[category] ?: 0) + 1
        return encodeCounts(counts)
    }
}

/**
 * Local reminder decisions (SPEC §4.14): each reminder fires at most once
 * a day, and only when its condition is actually true.
 */
object ReminderRules {

    /**
     * A reminder counts as delivered only if it can actually reach the
     * user: runtime permission granted (API 33+), app notifications not
     * switched off, and the reminder channel not blocked (importance
     * NONE). Otherwise notify() is dropped silently and the caller must
     * NOT write the reminded_<kind>_<today> marker, so a later run the
     * same day can still deliver once the block is lifted.
     */
    fun canDeliverReminder(
        permissionGranted: Boolean,
        appNotificationsEnabled: Boolean,
        channelEnabled: Boolean,
    ): Boolean = permissionGranted && appNotificationsEnabled && channelEnabled

    fun shouldRemindAsyncTurn(myTurnPending: Boolean, alreadyRemindedToday: Boolean): Boolean =
        myTurnPending && !alreadyRemindedToday

    fun shouldRemindDaily(dailyDone: Boolean, alreadyRemindedToday: Boolean): Boolean =
        !dailyDone && !alreadyRemindedToday

    fun shouldRemindStreak(streakDays: Int, playedToday: Boolean, alreadyRemindedToday: Boolean): Boolean =
        streakDays > 0 && !playedToday && !alreadyRemindedToday

    /**
     * Where tapping a reminder lands: the async list for a pending turn,
     * the daily race for the daily challenge, home for the streak.
     */
    fun destinationFor(kind: String): String = when (kind) {
        "async" -> "async"
        "daily" -> "daily"
        else -> "home"
    }
}
