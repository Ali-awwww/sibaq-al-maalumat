package com.sibaqalmaalumat.app

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import com.sibaqalmaalumat.app.data.local.BankLoader
import com.sibaqalmaalumat.app.data.local.SettingsStore
import com.sibaqalmaalumat.app.data.local.SibaqDatabase
import com.sibaqalmaalumat.app.data.repository.ProfileRepository
import com.sibaqalmaalumat.app.data.repository.QuestionRepository
import com.sibaqalmaalumat.app.domain.model.Achievement
import com.sibaqalmaalumat.app.domain.model.Profile
import com.sibaqalmaalumat.app.domain.model.RaceMode
import com.sibaqalmaalumat.app.domain.model.RaceResult
import com.sibaqalmaalumat.app.ui.campaign.CampaignScreen
import com.sibaqalmaalumat.app.ui.campaign.CampaignViewModel
import com.sibaqalmaalumat.app.ui.hifz.HifzScreen
import com.sibaqalmaalumat.app.ui.hifz.HifzViewModel
import com.sibaqalmaalumat.app.ui.home.HomeScreen
import com.sibaqalmaalumat.app.ui.home.HomeViewModel
import com.sibaqalmaalumat.app.ui.profile.ProfileScreen
import com.sibaqalmaalumat.app.ui.profile.ProfileViewModel
import com.sibaqalmaalumat.app.ui.profile.RanksScreen
import com.sibaqalmaalumat.app.ui.race.RaceScreen
import com.sibaqalmaalumat.app.ui.race.RaceViewModel
import com.sibaqalmaalumat.app.ui.result.ResultScreen
import com.sibaqalmaalumat.app.ui.settings.SettingsScreen
import com.sibaqalmaalumat.app.ui.settings.SettingsViewModel
import com.sibaqalmaalumat.app.ui.theme.SibaqTheme
import com.sibaqalmaalumat.app.util.Haptics
import com.sibaqalmaalumat.app.util.Sounds
import kotlinx.coroutines.runBlocking
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * Robolectric NATIVE screenshot harness (robolectric-screenshots skill).
 * Runs ONLY with -Dscreenshots=true. Seeds realistic data from the real
 * in-memory database so screens look like what the user sees.
 * PNG 822x1782, Arabic RTL, light + dark, font scale 1.3.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "ar-ldrtl-w411dp-h891dp-xhdpi")
class ScreenshotTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ScreenshotHostActivity>()

    private val outDir: File
        get() {
            val dir = File(
                System.getProperty("screenshot.dir")
                    ?: "/home/hatch/workspace/sibaq-android-cycle/screenshots/smoke",
            )
            dir.mkdirs()
            return dir
        }

    /** Seeded in-memory database + sample profile (a returning player). */
    private fun seededContainer(): Triple<SibaqDatabase, ProfileRepository, QuestionRepository> {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val db = SibaqDatabase.inMemory(context)
        runBlocking {
            BankLoader.seedIfEmpty(context, db)
            val profiles = ProfileRepository(db)
            profiles.save(
                Profile(
                    name = "أبو معاذ",
                    isGuest = true,
                    wins = 12,
                    games = 20,
                    totalAnswered = 180,
                    totalCorrect = 142,
                    bestStreak = 7,
                    bestSurvivalStreak = 15,
                    bestTimeTrial60 = 9,
                    bestTimeTrial120 = 18,
                    xp = 370,
                    achievements = setOf(Achievement.FIRST_WIN.id, Achievement.STREAK_3.id),
                    avatarId = "crescent",
                    companionId = "siraj",
                ),
            )
        }
        return Triple(db, ProfileRepository(db), QuestionRepository(db))
    }

    private fun sounds(): Sounds {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        return Sounds(context).also { it.enabled = false }
    }

    private fun haptics(): Haptics {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        return Haptics(context).also { it.enabled = false }
    }

    // ---- Smoke: home ----

    @Test
    fun shootHomeDark() {
        assumeScreenshotsEnabled()
        applyFontScale(1.3f)
        val (db, profiles, _) = seededContainer()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val vm = HomeViewModel(profiles, SettingsStore(context), db = db)
        composeRule.setContent {
            ScreenTheme(theme = "dark") {
                HomeScreen(
                    viewModel = vm,
                    onPlayNow = { _, _ -> },
                    onMode = {},
                    onOpenProfile = {},
                    onOpenCampaign = {},
                    onOpenHifz = {},
                    onOpenSettings = {},
                    onShowOfflineMessage = {},
                )
            }
        }
        composeRule.waitForIdle()
        pumpUntil { vm.ui.value.newQuestionsCount != null }
        composeRule.waitForIdle()
        auditAccessibility()
        capture("home_dark")
    }

    @Test
    fun shootHomeLight() {
        assumeScreenshotsEnabled()
        applyFontScale(1.3f)
        val (_, profiles, _) = seededContainer()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val vm = HomeViewModel(profiles, SettingsStore(context))
        composeRule.setContent {
            ScreenTheme(theme = "light") {
                HomeScreen(
                    viewModel = vm,
                    onPlayNow = { _, _ -> },
                    onMode = {},
                    onOpenProfile = {},
                    onOpenCampaign = {},
                    onOpenHifz = {},
                    onOpenSettings = {},
                    onShowOfflineMessage = {},
                )
            }
        }
        composeRule.waitForIdle()
        auditAccessibility()
        capture("home_light")
    }

    // ---- Race: during question + after answer ----

    @Test
    fun shootRaceDark() {
        assumeScreenshotsEnabled()
        applyFontScale(1.3f)
        val (_, profiles, questions) = seededContainer()
        val vm = RaceViewModel(questions, profiles, sounds(), haptics(), timersEnabled = false)
        // Pre-start the race: composition-launched coroutines are not pumped
        // the same way by Robolectric's paused main looper.
        vm.start(RaceMode.TRAINING)
        waitForRace(vm)
        composeRule.setContent {
            ScreenTheme(theme = "dark") {
                RaceScreen(
                    viewModel = vm,
                    mode = RaceMode.TRAINING,
                    level = 0,
                    hifzType = null,
                    category = "",
                    kidsMode = false,
                    english = false,
                    companionName = "سراج",
                    onFinish = {},
                    onQuit = {},
                )
            }
        }
        composeRule.waitForIdle()
        auditAccessibility()
        capture("race_dark")
    }

    @Test
    fun shootRaceAnsweredDark() {
        assumeScreenshotsEnabled()
        applyFontScale(1.3f)
        val (_, profiles, questions) = seededContainer()
        val vm = RaceViewModel(questions, profiles, sounds(), haptics(), timersEnabled = false)
        vm.start(RaceMode.TRAINING)
        waitForRace(vm)
        composeRule.setContent {
            ScreenTheme(theme = "dark") {
                RaceScreen(
                    viewModel = vm,
                    mode = RaceMode.TRAINING,
                    level = 0,
                    hifzType = null,
                    category = "",
                    kidsMode = false,
                    english = false,
                    companionName = "سراج",
                    onFinish = {},
                    onQuit = {},
                )
            }
        }
        composeRule.waitForIdle()
        // Answer the first question correctly to reveal the explanation card.
        val state = vm.state.value
        val q = state?.currentQuestion
        if (q?.correctIndex != null) {
            vm.answer(q.correctIndex)
        }
        composeRule.waitForIdle()
        capture("race_answered_dark")
    }

    // ---- Result: win ----

    @Test
    fun shootResultWinDark() {
        assumeScreenshotsEnabled()
        applyFontScale(1.3f)
        val (_, profiles, questions) = seededContainer()
        val bank = runBlocking { questions.regularBank().take(10) }
        val answers = bank.mapIndexed { i, q ->
            com.sibaqalmaalumat.app.domain.model.AnswerRecord(
                question = q,
                chosenIndex = q.correctIndex,
                chosenOrder = null,
                correct = i < 8,
                points = if (i < 8) 10 else 0,
                answerTimeMs = 4200,
                beforeBot = true,
            )
        }
        val result = RaceResult(
            mode = RaceMode.TRAINING,
            playerScore = 80,
            opponentScore = 60,
            opponentName = "سراج",
            correct = 8,
            total = 10,
            won = true,
            xpEarned = 95,
            answers = answers,
            newAchievements = listOf(Achievement.FIRST_WIN),
        )
        composeRule.setContent {
            ScreenTheme(theme = "dark") {
                ResultScreen(
                    result = result,
                    companionName = "سراج",
                    onRematch = {},
                    onHome = {},
                    onShare = {},
                )
            }
        }
        composeRule.waitForIdle()
        auditAccessibility()
        capture("result_win_dark")
    }

    // ---- Result: draw (Conan defect 2026-12-17: draw read as a loss) ----

    @Test
    fun shootResultDrawDark() {
        assumeScreenshotsEnabled()
        applyFontScale(1.3f)
        val (_, _, questions) = seededContainer()
        val bank = runBlocking { questions.regularBank().take(10) }
        val answers = bank.mapIndexed { i, q ->
            com.sibaqalmaalumat.app.domain.model.AnswerRecord(
                question = q,
                chosenIndex = q.correctIndex,
                chosenOrder = null,
                correct = i < 5,
                points = if (i < 5) 10 else 0,
                answerTimeMs = 4200,
                beforeBot = true,
            )
        }
        val result = RaceResult(
            mode = RaceMode.RANDOM_ONLINE,
            playerScore = 50,
            opponentScore = 50,
            opponentName = "الخصم",
            correct = 5,
            total = 10,
            won = false,
            xpEarned = 40,
            answers = answers,
        )
        composeRule.setContent {
            ScreenTheme(theme = "dark") {
                ResultScreen(
                    result = result,
                    companionName = "سراج",
                    onRematch = {},
                    onHome = {},
                    onShare = {},
                )
            }
        }
        composeRule.waitForIdle()
        auditAccessibility()
        capture("result_draw_dark")
    }

    // ---- Campaign ----

    @Test
    fun shootCampaignDark() {
        assumeScreenshotsEnabled()
        applyFontScale(1.3f)
        val (db, _, _) = seededContainer()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val vm = CampaignViewModel(db, SettingsStore(context))
        composeRule.setContent {
            ScreenTheme(theme = "dark") {
                CampaignScreen(viewModel = vm, onPlayLevel = {}, onBack = {})
            }
        }
        composeRule.waitForIdle()
        auditAccessibility()
        capture("campaign_dark")
    }

    // ---- Hifz ----

    @Test
    fun shootHifzDark() {
        assumeScreenshotsEnabled()
        applyFontScale(1.3f)
        val (db, _, _) = seededContainer()
        val vm = HifzViewModel(db)
        composeRule.setContent {
            ScreenTheme(theme = "dark") {
                HifzScreen(viewModel = vm, onTrain = { _, _ -> }, onBack = {})
            }
        }
        composeRule.waitForIdle()
        auditAccessibility()
        capture("hifz_dark")
    }

    // ---- Profile + ranks + settings ----

    @Test
    fun shootProfileDark() {
        assumeScreenshotsEnabled()
        applyFontScale(1.3f)
        val (_, profiles, questions) = seededContainer()
        val vm = ProfileViewModel(profiles, questions)
        composeRule.setContent {
            ScreenTheme(theme = "dark") {
                ProfileScreen(viewModel = vm, onOpenSettings = {}, onOpenRanks = {})
            }
        }
        composeRule.waitForIdle()
        auditAccessibility()
        capture("profile_dark")
    }

    @Test
    fun shootRanksDark() {
        assumeScreenshotsEnabled()
        applyFontScale(1.3f)
        val (_, profiles, questions) = seededContainer()
        val vm = ProfileViewModel(profiles, questions)
        composeRule.setContent {
            ScreenTheme(theme = "dark") {
                RanksScreen(viewModel = vm)
            }
        }
        composeRule.waitForIdle()
        auditAccessibility()
        capture("ranks_dark")
    }

    @Test
    fun shootSettingsDark() {
        assumeScreenshotsEnabled()
        applyFontScale(1.3f)
        val (_, profiles, _) = seededContainer()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val vm = SettingsViewModel(SettingsStore(context), profiles)
        composeRule.setContent {
            ScreenTheme(theme = "dark") {
                SettingsScreen(
                    viewModel = vm,
                    onBack = {},
                    onRequestNotificationPermission = {},
                    notificationPermissionGranted = true,
                )
            }
        }
        composeRule.waitForIdle()
        auditAccessibility()
        capture("settings_dark")
    }

    // ---- Slice 9: full SPEC §7.3 set (24 shots, light + dark, font 1.3) ----

    /** A fake transport for screenshot tests: no network, ever. */
    private class FakeShotTransport : com.sibaqalmaalumat.app.data.remote.HttpTransport {
        override fun request(
            method: String,
            url: String,
            headers: Map<String, String>,
            body: String?,
        ): com.sibaqalmaalumat.app.data.remote.HttpResponse {
            if (method == "GET" && url.contains("/matches?room_id=eq.")) {
                return com.sibaqalmaalumat.app.data.remote.HttpResponse(
                    200,
                    """[{"id":"match-1","room_id":"room-1","player1_id":"host-1","player2_id":"user-1",
                        "player1_score":50,"player2_score":30,"player1_question_index":5,
                        "player2_question_index":4,"status":"playing","winner_id":null,
                        "match_type":"random","question_ids":[1,2,3],"expires_at":null,
                        "challenge_date":null,"created_at":"2026-12-12T00:00:00Z"}]""",
                )
            }
            return com.sibaqalmaalumat.app.data.remote.HttpResponse(404, "{}")
        }
    }

    private fun shotRepos(): com.sibaqalmaalumat.app.data.remote.SupabaseClient {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val transport = FakeShotTransport()
        val auth = com.sibaqalmaalumat.app.data.remote.SupabaseAuth(
            transport,
            SettingsStore(context),
        )
        return com.sibaqalmaalumat.app.data.remote.SupabaseClient(transport, auth)
    }

    private fun pumpUntil(timeoutMs: Long = 5000, condition: () -> Boolean) {
        val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
        val started = System.currentTimeMillis()
        while (!condition() && System.currentTimeMillis() - started < timeoutMs) {
            Thread.sleep(100)
            looper.idle()
        }
        check(condition()) { "condition not met in screenshot test" }
    }

    private fun raceScreenContent(
        vm: RaceViewModel,
        mode: RaceMode,
        theme: String,
        kidsMode: Boolean = false,
        english: Boolean = false,
    ) {
        composeRule.setContent {
            ScreenTheme(theme = theme) {
                RaceScreen(
                    viewModel = vm,
                    mode = mode,
                    level = 0,
                    hifzType = null,
                    category = "",
                    kidsMode = kidsMode,
                    english = english,
                    companionName = "سراج",
                    onFinish = {},
                    onQuit = {},
                )
            }
        }
        composeRule.waitForIdle()
    }

    @Test fun shootRaceLight() {
        assumeScreenshotsEnabled()
        applyFontScale(1.3f)
        val (_, profiles, questions) = seededContainer()
        val vm = RaceViewModel(questions, profiles, sounds(), haptics(), timersEnabled = false)
        vm.start(RaceMode.TRAINING)
        waitForRace(vm)
        raceScreenContent(vm, RaceMode.TRAINING, "light")
        auditAccessibility()
        capture("race_light")
    }

    @Test fun shootRaceAnsweredLight() {
        assumeScreenshotsEnabled()
        applyFontScale(1.3f)
        val (_, profiles, questions) = seededContainer()
        val vm = RaceViewModel(questions, profiles, sounds(), haptics(), timersEnabled = false)
        vm.start(RaceMode.TRAINING)
        waitForRace(vm)
        raceScreenContent(vm, RaceMode.TRAINING, "light")
        val q = vm.state.value?.currentQuestion
        if (q?.correctIndex != null) vm.answer(q.correctIndex)
        composeRule.waitForIdle()
        capture("race_answered_light")
    }

    @Test fun shootRaceOrderDark() {
        assumeScreenshotsEnabled()
        applyFontScale(1.3f)
        val (_, profiles, questions) = seededContainer()
        val bank = runBlocking { questions.regularBank() }
        val orderQuestions = bank.filter { it.type == com.sibaqalmaalumat.app.domain.model.QuestionType.ORDER }.take(10)
        Assume.assumeTrue("bank has ORDER questions", orderQuestions.isNotEmpty())
        val vm = RaceViewModel(questions, profiles, sounds(), haptics(), timersEnabled = false)
        vm.startAsync(orderQuestions, 15)
        pumpUntil { vm.state.value != null }
        raceScreenContent(vm, RaceMode.ASYNC, "dark")
        auditAccessibility()
        capture("race_order_dark")
    }

    @Test fun shootRaceOrderEnglishDark() {
        assumeScreenshotsEnabled()
        applyFontScale(1.3f)
        val (_, profiles, questions) = seededContainer()
        val bank = runBlocking { questions.regularBank() }
        val orderQuestions = bank.filter {
            it.type == com.sibaqalmaalumat.app.domain.model.QuestionType.ORDER
        }.take(10)
        Assume.assumeTrue("bank has ORDER questions", orderQuestions.isNotEmpty())
        val vm = RaceViewModel(questions, profiles, sounds(), haptics(), timersEnabled = false)
        vm.startAsync(orderQuestions, 15)
        pumpUntil { vm.state.value != null }
        raceScreenContent(vm, RaceMode.ASYNC, "dark", english = true)
        auditAccessibility()
        capture("race_order_english_dark")
    }

    @Test fun shootLeagueDark() {
        assumeScreenshotsEnabled()
        applyFontScale(1.3f)
        composeRule.setContent {
            ScreenTheme(theme = "dark") {
                com.sibaqalmaalumat.app.ui.league.WeeklyLeagueScreen(
                    weeklyPoints = 180,
                    tier = com.sibaqalmaalumat.app.domain.usecase.WeeklyLeague.Tier.BRONZE,
                    recentOpponents = listOf("سارة" to 80, "يوسف" to 65),
                    onBack = {},
                )
            }
        }
        composeRule.waitForIdle()
        auditAccessibility()
        capture("league_dark")
    }

    @Test fun shootRaceWaitingOpponentDark() {
        assumeScreenshotsEnabled()
        applyFontScale(1.3f)
        val (_, profiles, questions) = seededContainer()
        val bank = runBlocking { questions.regularBank().take(5) }
        val vm = RaceViewModel(questions, profiles, sounds(), haptics(), timersEnabled = false)
        val session = com.sibaqalmaalumat.app.domain.model.LiveSession(
            matchId = "m1", roomId = "r1", roomCode = "ABC123",
            mode = RaceMode.FRIEND_ROOM, isPlayer1 = true,
            myUserId = "me", opponentUserId = "opp", opponentName = "سارة",
            questionIds = bank.map { it.id }, questionCount = 2,
            questionSeconds = 15, matchSeconds = null,
        )
        val link = object : com.sibaqalmaalumat.app.domain.model.LiveRaceLink {
            override suspend fun pushScore(score: Int, questionIndex: Int) {}
            override suspend fun pollOpponent(): Pair<Int, Int>? = 0 to 0
            override suspend fun finish(
                data: com.sibaqalmaalumat.app.domain.model.LiveFinishData,
            ) {}
        }
        vm.startOnline(session, bank, link)
        pumpUntil { vm.state.value != null }
        // Answer both regular questions; the opponent has answered none, so
        // the race must wait with a clear banner instead of declaring a win.
        repeat(2) {
            val q = vm.state.value!!.currentQuestion!!
            vm.answer(q.correctIndex ?: 0)
            vm.nextEarly()
        }
        pumpUntil { vm.state.value?.waitingForOpponent == true }
        raceScreenContent(vm, RaceMode.FRIEND_ROOM, "dark")
        capture("race_waiting_opponent_dark")
    }

    @Test fun shootResultWinLight() {
        assumeScreenshotsEnabled()
        applyFontScale(1.3f)
        shootResult(theme = "light", won = true, name = "result_win_light")
    }

    @Test fun shootResultLossDark() {
        assumeScreenshotsEnabled()
        applyFontScale(1.3f)
        shootResult(theme = "dark", won = false, name = "result_loss_dark")
    }

    private fun shootResult(theme: String, won: Boolean, name: String) {
        val (_, _, questions) = seededContainer()
        val bank = runBlocking { questions.regularBank().take(10) }
        val answers = bank.mapIndexed { i, q ->
            com.sibaqalmaalumat.app.domain.model.AnswerRecord(
                question = q,
                chosenIndex = q.correctIndex,
                chosenOrder = null,
                correct = if (won) i < 8 else i < 4,
                points = if (won && i < 8) 10 else if (!won && i < 4) 10 else 0,
                answerTimeMs = 4200,
                beforeBot = true,
            )
        }
        val result = RaceResult(
            mode = RaceMode.TRAINING,
            playerScore = if (won) 80 else 40,
            opponentScore = if (won) 60 else 80,
            opponentName = "سراج",
            correct = if (won) 8 else 4,
            total = 10,
            won = won,
            xpEarned = if (won) 95 else 40,
            answers = answers,
            newAchievements = if (won) listOf(Achievement.FIRST_WIN) else emptyList(),
        )
        composeRule.setContent {
            ScreenTheme(theme = theme) {
                ResultScreen(
                    result = result,
                    companionName = "سراج",
                    onRematch = {},
                    onHome = {},
                    onShare = {},
                )
            }
        }
        composeRule.waitForIdle()
        auditAccessibility()
        capture(name)
    }

    @Test fun shootShareCardDark() {
        assumeScreenshotsEnabled()
        applyFontScale(1.3f)
        val (_, _, questions) = seededContainer()
        val bank = runBlocking { questions.regularBank().take(10) }
        val answers = bank.mapIndexed { i, q ->
            com.sibaqalmaalumat.app.domain.model.AnswerRecord(
                question = q, chosenIndex = q.correctIndex, chosenOrder = null,
                correct = i < 8, points = if (i < 8) 10 else 0,
                answerTimeMs = 4200, beforeBot = true,
            )
        }
        val result = RaceResult(
            mode = RaceMode.TRAINING, playerScore = 80, opponentScore = 60,
            opponentName = "سراج", correct = 8, total = 10, won = true,
            xpEarned = 95, answers = answers,
        )
        composeRule.setContent {
            ScreenTheme(theme = "light") {
                com.sibaqalmaalumat.app.ui.share.ShareResultCard(
                    result = result, playerName = "أبو معاذ", streakDays = 7,
                )
            }
        }
        composeRule.waitForIdle()
        capture("result_share_dark")
    }

    @Test fun shootCampaignLight() {
        assumeScreenshotsEnabled()
        applyFontScale(1.3f)
        val (db, _, _) = seededContainer()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val vm = CampaignViewModel(db, SettingsStore(context))
        composeRule.setContent {
            ScreenTheme(theme = "light") {
                CampaignScreen(viewModel = vm, onPlayLevel = {}, onBack = {})
            }
        }
        composeRule.waitForIdle()
        auditAccessibility()
        capture("campaign_light")
    }

    @Test fun shootHifzLight() {
        assumeScreenshotsEnabled()
        applyFontScale(1.3f)
        val (db, _, _) = seededContainer()
        val vm = HifzViewModel(db)
        composeRule.setContent {
            ScreenTheme(theme = "light") {
                HifzScreen(viewModel = vm, onTrain = { _, _ -> }, onBack = {})
            }
        }
        composeRule.waitForIdle()
        auditAccessibility()
        capture("hifz_light")
    }

    @Test fun shootProfileLight() {
        assumeScreenshotsEnabled()
        applyFontScale(1.3f)
        val (_, profiles, questions) = seededContainer()
        val vm = ProfileViewModel(profiles, questions)
        composeRule.setContent {
            ScreenTheme(theme = "light") {
                ProfileScreen(viewModel = vm, onOpenSettings = {}, onOpenRanks = {})
            }
        }
        composeRule.waitForIdle()
        auditAccessibility()
        capture("profile_light")
    }

    @Test fun shootRanksLight() {
        assumeScreenshotsEnabled()
        applyFontScale(1.3f)
        val (_, profiles, questions) = seededContainer()
        val vm = ProfileViewModel(profiles, questions)
        composeRule.setContent {
            ScreenTheme(theme = "light") {
                RanksScreen(viewModel = vm)
            }
        }
        composeRule.waitForIdle()
        auditAccessibility()
        capture("ranks_light")
    }

    @Test fun shootSettingsLight() {
        assumeScreenshotsEnabled()
        applyFontScale(1.3f)
        val (_, profiles, _) = seededContainer()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val vm = SettingsViewModel(SettingsStore(context), profiles)
        composeRule.setContent {
            ScreenTheme(theme = "light") {
                SettingsScreen(
                    viewModel = vm,
                    onBack = {},
                    onRequestNotificationPermission = {},
                    notificationPermissionGranted = true,
                )
            }
        }
        composeRule.waitForIdle()
        auditAccessibility()
        capture("settings_light")
    }

    @Test fun shootTeacherHostDark() {
        assumeScreenshotsEnabled()
        applyFontScale(1.3f)
        val (db, _, questions) = seededContainer()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val client = shotRepos()
        val transport = FakeShotTransport()
        val auth = com.sibaqalmaalumat.app.data.remote.SupabaseAuth(transport, SettingsStore(context))
        val repo = com.sibaqalmaalumat.app.data.repository.TeacherRepository(
            com.sibaqalmaalumat.app.data.remote.SupabaseClient(transport, auth), auth, db,
        )
        val vm = com.sibaqalmaalumat.app.ui.teacher.TeacherViewModel(repo, questions)
        vm.createSession()
        pumpUntil { vm.code.value != null }
        val bank = runBlocking { questions.regularBank() }
        composeRule.setContent {
            ScreenTheme(theme = "dark") {
                com.sibaqalmaalumat.app.ui.teacher.TeacherScreen(viewModel = vm, bank = bank, onBack = {})
            }
        }
        composeRule.waitForIdle()
        auditAccessibility()
        capture("teacher_host_dark")
    }

    @Test fun shootTeacherStudentDark() {
        assumeScreenshotsEnabled()
        applyFontScale(1.3f)
        val (db, _, questions) = seededContainer()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val transport = FakeShotTransport()
        val auth = com.sibaqalmaalumat.app.data.remote.SupabaseAuth(transport, SettingsStore(context))
        val repo = com.sibaqalmaalumat.app.data.repository.TeacherRepository(
            com.sibaqalmaalumat.app.data.remote.SupabaseClient(transport, auth), auth, db,
        )
        val vm = com.sibaqalmaalumat.app.ui.teacher.TeacherViewModel(repo, questions)
        val bank = runBlocking { questions.regularBank() }
        composeRule.setContent {
            ScreenTheme(theme = "dark") {
                com.sibaqalmaalumat.app.ui.teacher.TeacherScreen(viewModel = vm, bank = bank, onBack = {})
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("انضمام طالب").performClick()
        composeRule.waitForIdle()
        auditAccessibility()
        capture("teacher_student_dark")
    }


    @Test fun shootTeacherReportDark() {
        assumeScreenshotsEnabled()
        applyFontScale(1.3f)
        val report = com.sibaqalmaalumat.app.domain.usecase.TeacherReportRules.build(
            listOf(
                com.sibaqalmaalumat.app.domain.usecase.TeacherReportRules.Answer("سارة", 1, true),
                com.sibaqalmaalumat.app.domain.usecase.TeacherReportRules.Answer("سارة", 2, false),
                com.sibaqalmaalumat.app.domain.usecase.TeacherReportRules.Answer("عمر", 1, true),
                com.sibaqalmaalumat.app.domain.usecase.TeacherReportRules.Answer("عمر", 2, true),
                com.sibaqalmaalumat.app.domain.usecase.TeacherReportRules.Answer("ليان", 1, false),
            )
        )
        composeRule.setContent {
            ScreenTheme(theme = "dark") {
                com.sibaqalmaalumat.app.ui.share.TeacherReportCard(
                    report = report,
                    questionText = { qid -> if (qid == 1) "ما أول سورة نزلت؟" else "كم عدد أجزاء القرآن؟" },
                )
            }
        }
        composeRule.waitForIdle()
        auditAccessibility()
        capture("teacher_report_dark")
    }

    @Test fun shootFriendSheetDark() {
        assumeScreenshotsEnabled()
        applyFontScale(1.3f)
        val (db, profiles, questions) = seededContainer()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val settings = SettingsStore(context)
        val transport = FakeShotTransport()
        val auth = com.sibaqalmaalumat.app.data.remote.SupabaseAuth(transport, settings)
        val client = com.sibaqalmaalumat.app.data.remote.SupabaseClient(transport, auth)
        val online = com.sibaqalmaalumat.app.data.repository.OnlineRepository(auth, client, db, settings, profiles)
        val raceVm = RaceViewModel(questions, profiles, sounds(), haptics(), timersEnabled = false)
        val vm = com.sibaqalmaalumat.app.ui.online.OnlineViewModel(online, questions, raceVm)
        composeRule.setContent {
            ScreenTheme(theme = "dark") {
                com.sibaqalmaalumat.app.ui.online.FriendRoomSheet(viewModel = vm, onRaceReady = {}, onDismiss = {})
            }
        }
        composeRule.waitForIdle()
        auditAccessibility()
        capture("friend_sheet_dark")
    }

    @Test fun shootAsyncListDark() {
        assumeScreenshotsEnabled()
        applyFontScale(1.3f)
        val (db, profiles, questions) = seededContainer()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val settings = SettingsStore(context)
        val transport = FakeShotTransport()
        val auth = com.sibaqalmaalumat.app.data.remote.SupabaseAuth(transport, settings)
        val client = com.sibaqalmaalumat.app.data.remote.SupabaseClient(transport, auth)
        val repo = com.sibaqalmaalumat.app.data.repository.AsyncRepository(client, auth, settings, db)
        runBlocking {
            db.asyncMatchCacheDao().upsert(
                com.sibaqalmaalumat.app.data.local.AsyncMatchCacheEntity(
                    matchId = "match-1", code = "ABC123", status = "waiting",
                    myScore = 0, mySubmitted = false,
                    updatedAt = System.currentTimeMillis(),
                    expiresAt = System.currentTimeMillis() + 48L * 60 * 60 * 1000,
                ),
            )
        }
        val raceVm = RaceViewModel(questions, profiles, sounds(), haptics(), timersEnabled = false)
        val vm = com.sibaqalmaalumat.app.ui.async.AsyncViewModel(repo, questions, raceVm)
        composeRule.setContent {
            ScreenTheme(theme = "dark") {
                com.sibaqalmaalumat.app.ui.async.AsyncListScreen(
                    viewModel = vm, onPlayTurn = {}, onCompare = {}, onRaceReady = {}, onBack = {},
                )
            }
        }
        composeRule.waitForIdle()
        auditAccessibility()
        capture("async_list_dark")
    }

    @Test fun shootAsyncCompareDark() {
        assumeScreenshotsEnabled()
        applyFontScale(1.3f)
        val room = com.sibaqalmaalumat.app.data.remote.Room(
            id = "room-1", code = "ABC123", hostId = "host-1", status = "finished",
            mode = "async", maxPlayers = 2, questionCount = 10, questionSeconds = 15,
            matchSeconds = null, questionLang = "ar", createdAt = "2026-12-12T00:00:00Z",
            claimedBy = null, dailyChallengeDate = null,
        )
        val matches = listOf(
            com.sibaqalmaalumat.app.data.remote.Match(
                id = "m1", roomId = "room-1", player1Id = "player-1", player2Id = null,
                player1Score = 80, player2Score = 0, player1QuestionIndex = 10,
                player2QuestionIndex = 0, status = "finished", winnerId = "player-1",
                matchType = "async", questionIds = listOf(1, 2, 3), expiresAt = null,
                challengeDate = null, createdAt = "2026-12-12T00:00:00Z",
            ),
            com.sibaqalmaalumat.app.data.remote.Match(
                id = "m2", roomId = "room-1", player1Id = "player-2", player2Id = null,
                player1Score = 60, player2Score = 0, player1QuestionIndex = 10,
                player2QuestionIndex = 0, status = "finished", winnerId = null,
                matchType = "async", questionIds = listOf(1, 2, 3), expiresAt = null,
                challengeDate = null, createdAt = "2026-12-12T00:00:00Z",
            ),
        )
        val results = listOf(
            com.sibaqalmaalumat.app.data.remote.ResultRow(
                matchId = "m1", playerId = "player-1", score = 80, correct = 8, wrong = 2,
                durationSeconds = 120, answersJson = "[]",
            ),
            com.sibaqalmaalumat.app.data.remote.ResultRow(
                matchId = "m2", playerId = "player-2", score = 60, correct = 6, wrong = 4,
                durationSeconds = 150, answersJson = "[]",
            ),
        )
        val data = com.sibaqalmaalumat.app.ui.async.AsyncViewModel.CompareData(
            room = room, matches = matches, results = results, winnerId = "player-1",
        )
        composeRule.setContent {
            ScreenTheme(theme = "dark") {
                com.sibaqalmaalumat.app.ui.async.AsyncCompareScreen(
                    data = data, onWrongRematch = {}, onBack = {},
                )
            }
        }
        composeRule.waitForIdle()
        auditAccessibility()
        capture("async_compare_dark")
    }

    @Test fun shootDailyDark() {
        assumeScreenshotsEnabled()
        applyFontScale(1.3f)
        val (_, profiles, questions) = seededContainer()
        val vm = RaceViewModel(questions, profiles, sounds(), haptics(), timersEnabled = false)
        vm.start(RaceMode.DAILY)
        waitForRace(vm)
        raceScreenContent(vm, RaceMode.DAILY, "dark")
        auditAccessibility()
        capture("daily_dark")
    }

    @Test fun shootTournamentDark() {
        assumeScreenshotsEnabled()
        applyFontScale(1.3f)
        val vm = com.sibaqalmaalumat.app.ui.tournament.TournamentViewModel()
        composeRule.setContent {
            ScreenTheme(theme = "dark") {
                com.sibaqalmaalumat.app.ui.tournament.TournamentScreen(
                    viewModel = vm, onPlayRound = { _, _ -> }, onBack = {}, onHome = {},
                )
            }
        }
        composeRule.waitForIdle()
        auditAccessibility()
        capture("tournament_dark")
    }

    @Test fun shootTimeTrialDark() {
        assumeScreenshotsEnabled()
        applyFontScale(1.3f)
        val (_, profiles, questions) = seededContainer()
        val vm = RaceViewModel(questions, profiles, sounds(), haptics(), timersEnabled = false)
        vm.start(RaceMode.TIME_TRIAL_60)
        waitForRace(vm)
        raceScreenContent(vm, RaceMode.TIME_TRIAL_60, "dark")
        auditAccessibility()
        capture("time_trial_dark")
    }

    @Test fun shootKidsDark() {
        assumeScreenshotsEnabled()
        applyFontScale(1.3f)
        val (_, profiles, questions) = seededContainer()
        val vm = RaceViewModel(questions, profiles, sounds(), haptics(), timersEnabled = false)
        vm.start(RaceMode.TRAINING, kidsMode = true)
        waitForRace(vm)
        raceScreenContent(vm, RaceMode.TRAINING, "dark", kidsMode = true)
        auditAccessibility()
        capture("kids_dark")
    }

    @Test fun shootQuestsDark() {
        assumeScreenshotsEnabled()
        applyFontScale(1.3f)
        val (db, profiles, _) = seededContainer()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val settings = SettingsStore(context)
        val vm = com.sibaqalmaalumat.app.ui.home.QuestsViewModel(
            com.sibaqalmaalumat.app.data.repository.QuestRepository(db), profiles, settings,
        )
        composeRule.setContent {
            ScreenTheme(theme = "dark") {
                com.sibaqalmaalumat.app.ui.home.QuestsSheetContent(viewModel = vm, onDismiss = {})
            }
        }
        composeRule.waitForIdle()
        auditAccessibility()
        capture("quests_dark")
    }

    @Test fun shootWheelDark() {
        assumeScreenshotsEnabled()
        applyFontScale(1.3f)
        val (db, profiles, _) = seededContainer()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val settings = SettingsStore(context)
        val vm = com.sibaqalmaalumat.app.ui.home.WheelViewModel(
            settings, com.sibaqalmaalumat.app.data.repository.PowerRepository(db), profiles,
        )
        composeRule.setContent {
            ScreenTheme(theme = "dark") {
                com.sibaqalmaalumat.app.ui.home.WheelSheetContent(viewModel = vm, onDismiss = {})
            }
        }
        composeRule.waitForIdle()
        auditAccessibility()
        capture("wheel_dark")
    }

    @Test fun shootWaitMiniDark() {
        assumeScreenshotsEnabled()
        applyFontScale(1.3f)
        val (_, profiles, _) = seededContainer()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val vm = HomeViewModel(profiles, SettingsStore(context))
        composeRule.setContent {
            ScreenTheme(theme = "dark") {
                // Same layout as the real NavGraph: NavHost (weight 1f) with the
                // mini-window docked BELOW it — never overlaid on the content.
                androidx.compose.foundation.layout.Column(
                    modifier = Modifier.fillMaxSize(),
                ) {
                    androidx.compose.foundation.layout.Box(
                        modifier = Modifier.weight(1f, fill = true),
                    ) {
                        HomeScreen(
                            viewModel = vm,
                            onPlayNow = { _, _ -> },
                            onMode = {},
                            onOpenProfile = {},
                            onOpenCampaign = {},
                            onOpenHifz = {},
                            onOpenSettings = {},
                            onShowOfflineMessage = {},
                        )
                    }
                    com.sibaqalmaalumat.app.ui.online.WaitMiniWindow(
                        roomCode = "ABC123",
                        startedAtMs = System.currentTimeMillis(),
                        totalSeconds = 60,
                        onExpand = {},
                        onCancel = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        auditAccessibility()
        capture("wait_mini_dark")
    }

    @Test fun shootSpectateDark() {
        assumeScreenshotsEnabled()
        applyFontScale(1.3f)
        val (db, profiles, _) = seededContainer()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val settings = SettingsStore(context)
        val transport = FakeShotTransport()
        val auth = com.sibaqalmaalumat.app.data.remote.SupabaseAuth(transport, settings)
        val client = com.sibaqalmaalumat.app.data.remote.SupabaseClient(transport, auth)
        val online = com.sibaqalmaalumat.app.data.repository.OnlineRepository(auth, client, db, settings, profiles)
        val room = com.sibaqalmaalumat.app.data.remote.Room(
            id = "room-1", code = "ABC123", hostId = "host-1", status = "playing",
            mode = "random", maxPlayers = 2, questionCount = 10, questionSeconds = 15,
            matchSeconds = null, questionLang = "ar", createdAt = "2026-12-12T00:00:00Z",
            claimedBy = null, dailyChallengeDate = null,
        )
        composeRule.setContent {
            ScreenTheme(theme = "dark") {
                com.sibaqalmaalumat.app.ui.online.SpectateScreen(
                    room = room, online = online, onBack = {}, onStartMyRace = {},
                )
            }
        }
        composeRule.waitForIdle()
        pumpUntil { true }
        auditAccessibility()
        capture("spectate_dark")
    }

    private fun assumeScreenshotsEnabled() {
        Assume.assumeTrue(
            "Screenshot tests run only with -Dscreenshots=true",
            System.getProperty("screenshots") == "true",
        )
    }

    /** Pump Robolectric's paused main looper until the race state appears. */
    private fun waitForRace(vm: RaceViewModel) {
        var waited = 0
        while (vm.state.value == null && waited < 100) {
            Thread.sleep(100)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            waited++
        }
        checkNotNull(vm.state.value) { "race did not start in the screenshot test" }
    }

    private fun applyFontScale(scale: Float) {
        val resources = composeRule.activity.resources
        val config = Configuration(resources.configuration)
        config.fontScale = scale
        @Suppress("DEPRECATION")
        resources.updateConfiguration(config, resources.displayMetrics)
    }

    private fun auditAccessibility() {
        val failures = mutableListOf<String>()
        val density = composeRule.density
        fun walk(node: SemanticsNode) {
            val config = node.config
            if (config.contains(SemanticsActions.OnClick)) {
                // Use the node's layout size, not boundsInRoot: nodes below
                // the fold are clipped to 0x0 by boundsInRoot in a scrollable
                // column, while their real tap target is the layout size.
                val widthDp = with(density) { node.size.width.toDp().value }
                val heightDp = with(density) { node.size.height.toDp().value }
                val label = config.getOrNull(SemanticsProperties.Text)
                    ?.joinToString(" ") { it.text }
                    ?: config.getOrNull(SemanticsProperties.ContentDescription)
                        ?.joinToString(" ")
                if (widthDp < 48f || heightDp < 48f) {
                    failures += "Small target ${widthDp}x${heightDp} dp: $label"
                }
                if (label.isNullOrBlank()) {
                    failures += "Clickable with no text or description (${widthDp}x${heightDp} dp)"
                }
            }
            node.children.forEach(::walk)
        }
        walk(composeRule.onRoot().fetchSemanticsNode())
        check(failures.isEmpty()) { failures.joinToString("\n") }
    }

/**
 * Theme + background Surface for a screenshot.
 *
 * A bare setContent has LocalContentColor = Black, so default-coloured text
 * (titles, "السؤال 1 من 10"...) renders black-on-dark in the shot while the
 * real app — where every screen sits inside the Scaffold's Surface — shows
 * it in onBackground. The Surface here reproduces the real app's surface.
 */
@Composable
private fun ScreenTheme(theme: String, content: @Composable () -> Unit) {
    SibaqTheme(theme = theme) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
            content = content,
        )
    }
}

    private fun capture(name: String) {
        val view = composeRule.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val out = File(outDir, "$name.png")
        FileOutputStream(out).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
