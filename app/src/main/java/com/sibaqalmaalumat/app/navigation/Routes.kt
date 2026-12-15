package com.sibaqalmaalumat.app.navigation

/** Navigation routes (SPEC §6.2). Sub-flows are bottom sheets, not routes. */
sealed class Route(val path: String) {
    data object Home : Route("home")
    data object Campaign : Route("campaign")
    data object Ranks : Route("ranks")
    data object Profile : Route("profile")
    data object Settings : Route("settings")
    data object Hifz : Route("hifz")
    data object Spectate : Route("spectate")
    data object Race : Route(
        "race?mode={mode}&level={level}&hifzType={hifzType}&category={category}" +
            "&opponent={opponent}&count={count}",
    ) {
        fun build(
            mode: String,
            level: Int = 0,
            hifzType: String = "",
            category: String = "",
            opponent: String = "",
            /** Picked match length; 0 = the player's remembered pick. */
            count: Int = 0,
        ): String {
            // Encode every value: an Arabic category (or one containing
            // & ? #) interpolated raw would corrupt the argument parsing.
            fun enc(v: String) = java.net.URLEncoder.encode(v, "UTF-8")
            return "race?mode=${enc(mode)}&level=$level&hifzType=${enc(hifzType)}" +
                "&category=${enc(category)}&opponent=${enc(opponent)}&count=$count"
        }
    }
    data object Result : Route("result")
    data object Teacher : Route("teacher")
    data object Tournament : Route("tournament")
    data object Async : Route("async")
    data object Team : Route("team")
    data object League : Route("league")
}
