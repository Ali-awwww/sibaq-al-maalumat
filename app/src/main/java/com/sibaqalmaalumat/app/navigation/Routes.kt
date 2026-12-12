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
    data object Race : Route("race?mode={mode}&level={level}&hifzType={hifzType}&category={category}&opponent={opponent}") {
        fun build(
            mode: String,
            level: Int = 0,
            hifzType: String = "",
            category: String = "",
            opponent: String = "",
        ): String = "race?mode=$mode&level=$level&hifzType=$hifzType&category=$category&opponent=$opponent"
    }
    data object Result : Route("result")
    data object Teacher : Route("teacher")
    data object Tournament : Route("tournament")
    data object Async : Route("async")
    data object Team : Route("team")
    data object League : Route("league")
}
