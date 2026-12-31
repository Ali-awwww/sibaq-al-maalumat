package com.sibaqalmaalumat.app.navigation

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarDefaults
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sibaqalmaalumat.app.R
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.sibaqalmaalumat.app.AppContainer
import com.sibaqalmaalumat.app.DeepLinkRequest
import com.sibaqalmaalumat.app.data.remote.Room
import com.sibaqalmaalumat.app.domain.model.Bot
import com.sibaqalmaalumat.app.domain.model.HifzType
import com.sibaqalmaalumat.app.domain.model.LiveSession
import com.sibaqalmaalumat.app.domain.model.QuestionCategories
import com.sibaqalmaalumat.app.domain.model.RaceMode
import com.sibaqalmaalumat.app.domain.scoring.Scoring
import com.sibaqalmaalumat.app.domain.usecase.TournamentRules
import com.sibaqalmaalumat.app.ui.async.AsyncCompareScreen
import com.sibaqalmaalumat.app.ui.async.AsyncListScreen
import com.sibaqalmaalumat.app.ui.async.AsyncViewModel
import com.sibaqalmaalumat.app.ui.league.WeeklyLeagueScreen
import com.sibaqalmaalumat.app.ui.online.FriendRoomSheet
import com.sibaqalmaalumat.app.ui.online.FriendState
import com.sibaqalmaalumat.app.ui.online.LiveRoomsSheet
import com.sibaqalmaalumat.app.ui.online.OnlineViewModel
import com.sibaqalmaalumat.app.ui.online.RandomMatchSheet
import com.sibaqalmaalumat.app.ui.online.RandomState
import com.sibaqalmaalumat.app.ui.online.SpectateScreen
import com.sibaqalmaalumat.app.ui.online.WaitMiniWindow
import com.sibaqalmaalumat.app.ui.campaign.CampaignScreen
import com.sibaqalmaalumat.app.ui.campaign.CampaignViewModel
import com.sibaqalmaalumat.app.ui.hifz.HifzScreen
import com.sibaqalmaalumat.app.ui.hifz.HifzViewModel
import com.sibaqalmaalumat.app.ui.home.HomeScreen
import com.sibaqalmaalumat.app.ui.home.HomeViewModel
import com.sibaqalmaalumat.app.ui.home.QuestsViewModel
import com.sibaqalmaalumat.app.ui.home.WheelViewModel
import com.sibaqalmaalumat.app.ui.profile.ProfileScreen
import com.sibaqalmaalumat.app.ui.profile.ProfileViewModel
import com.sibaqalmaalumat.app.ui.profile.RanksScreen
import com.sibaqalmaalumat.app.ui.race.RaceScreen
import com.sibaqalmaalumat.app.ui.race.RaceViewModel
import com.sibaqalmaalumat.app.ui.result.ResultScreen
import com.sibaqalmaalumat.app.ui.settings.SettingsScreen
import com.sibaqalmaalumat.app.ui.settings.SettingsViewModel
import com.sibaqalmaalumat.app.ui.teacher.TeacherScreen
import com.sibaqalmaalumat.app.ui.teacher.TeacherViewModel
import com.sibaqalmaalumat.app.ui.team.TeamScreen
import com.sibaqalmaalumat.app.ui.tournament.TournamentScreen
import com.sibaqalmaalumat.app.ui.tournament.TournamentViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * App navigation (SPEC §6.2): one NavHost, bottom nav with 5 items + the
 * centre big Play button. Sub-flows are bottom sheets, not routes.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SibaqNavGraph(
    container: AppContainer,
    navController: NavHostController = rememberNavController(),
    onRequestNotificationPermission: () -> Unit = {},
    notificationPermissionGranted: Boolean = false,
    deepLinkRequest: DeepLinkRequest? = null,
    initialDestination: String? = null,
    onDestinationHandled: () -> Unit = {},
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val navContext = LocalContext.current
    val showMessage: (String) -> Unit = { message ->
        scope.launch { snackbarHostState.showSnackbar(message) }
    }
    val backStack by navController.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route

    // The last race result is held here so the result screen survives nav.
    val raceVm = remember {
        RaceViewModel(
            container.questions,
            container.profiles,
            container.sounds,
            container.haptics,
            dailyRepository = container.daily,
            questRepository = container.quests,
            weeklyLeagueRepository = container.weeklyLeague,
            // Question reports save locally at once (no account needed) and
            // upload on a later launch when online (flushPendingReports).
            reportQuestion = { questionId, reason ->
                container.db.pendingReportDao().insert(
                    com.sibaqalmaalumat.app.data.local.PendingReportEntity(
                        questionId = questionId,
                        reason = reason,
                        createdAt = System.currentTimeMillis(),
                    ),
                )
                true
            },
            loadRecentQuestionIds = { container.settings.getRecentQuestionIds() },
            recordSeenQuestions = { ids -> container.settings.recordSeenQuestions(ids) },
            isAutoAdvanceEnabled = { container.settings.autoAdvance.first() },
        )
    }
    val tournamentVm = remember { TournamentViewModel() }
    val onlineVm = remember { OnlineViewModel(container.online, container.questions, raceVm) }
    val asyncVm = remember { AsyncViewModel(container.async, container.questions, raceVm) }
    val teacherVm = remember { TeacherViewModel(container.teacher, container.questions) }
    val homeVm = remember {
        HomeViewModel(
            container.profiles,
            container.settings,
            container.daily,
            container.powers,
            container.quests,
            container.weeklyLeague,
            com.sibaqalmaalumat.app.data.remote.UpdateChecker(container.httpTransport),
            container.db,
        )
    }
    // Player-chosen question category (round 2): "" = «الكل». Loaded once
    // from settings, persisted on every change, and passed to every mode
    // that accepts a category (training/survival/time-trial/tournament).
    // Daily/campaign/hifz and shared online sets stay fixed by design.
    val savedCategory by container.settings.selectedCategory
        .collectAsState(initial = "")
    var categoryOverride by remember { mutableStateOf<String?>(null) }
    val selectedCategory = categoryOverride
        ?: QuestionCategories.normalize(savedCategory) ?: ""
    val onCategoryChange: (String) -> Unit = { chosen ->
        val normalized = QuestionCategories.normalize(chosen) ?: ""
        categoryOverride = normalized
        scope.launch { container.settings.setSelectedCategory(normalized) }
    }
    var team by remember { mutableStateOf<com.sibaqalmaalumat.app.data.local.TeamEntity?>(null) }
    LaunchedEffect(Unit) { team = container.teams.myTeam() }
    // Which online sheet is open ("random" / "friend" / "live"), null = none.
    var onlineSheet by remember { mutableStateOf<String?>(null) }
    // The player's picked match length (5/10/15/20), remembered.
    val savedQuestionCount by container.settings.questionCount
        .collectAsState(
            initial = com.sibaqalmaalumat.app.domain.usecase.MatchLength.DEFAULT,
        )
    val onSelectQuestionCount: (Int) -> Unit = { n ->
        scope.launch { container.settings.setQuestionCount(n) }
    }
    var spectateRoom by remember { mutableStateOf<Room?>(null) }
    val sheetState = rememberModalBottomSheetState()
    val onRaceReady: (LiveSession) -> Unit = { session ->
        onlineSheet = null
        navController.navigate(Route.Race.build(session.mode.id))
    }
    // Deep links, cold or warm (SPEC §4): each request carries a nonce,
    // so a link tapped while the app runs — even the same invite code
    // again — is handled like a cold-start one.
    // sibaqalmaalumat://room?code=XXXXXX: open the friend sheet and join.
    // sibaqalmaalumat://ghost?d=...: start a ghost race against the
    // recorded score (v2 links carry no answers; v1 links still work).
    var pendingJoinCode by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(deepLinkRequest) {
        val request = deepLinkRequest ?: return@LaunchedEffect
        if (request.joinCode != null) {
            pendingJoinCode = request.joinCode
            onlineSheet = "friend"
        }
        val payload = com.sibaqalmaalumat.app.domain.usecase.GhostLink.decode(request.ghostData)
        if (payload != null) {
            asyncVm.playGhost(payload) {
                navController.navigate(Route.Race.build(RaceMode.GHOST.id))
            }
        }
    }
    // Reminder-notification tap: land on the async list / daily race / home.
    LaunchedEffect(initialDestination) {
        when (initialDestination) {
            "async" -> navController.navigate(Route.Async.path) { launchSingleTop = true }
            "daily" -> navController.navigate(Route.Race.build(RaceMode.DAILY.id)) {
                launchSingleTop = true
            }
            "home" -> navController.navigate(Route.Home.path) {
                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
            else -> return@LaunchedEffect
        }
        onDestinationHandled()
    }

    Scaffold(
        containerColor = androidx.compose.material3.MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            if (currentRoute != Route.Race.path && currentRoute != Route.Result.path) {
                SibaqBottomNav(
                    currentRoute = currentRoute,
                    onNavigate = { route ->
                        navController.navigate(route) {
                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    },
                    onPlay = {
                        navController.navigate(
                            Route.Race.build(
                                RaceMode.TRAINING.id,
                                category = selectedCategory,
                                count = savedQuestionCount,
                            ),
                        )
                    },
                )
            }
        },
    ) { padding ->
        Box(
            modifier = Modifier.fillMaxSize().padding(padding)
                // Luxurious dark-gold vignette behind every screen
                // (the light identity keeps its ivory background).
                .then(
                    if (androidx.compose.material3.MaterialTheme.colorScheme.background ==
                        com.sibaqalmaalumat.app.ui.theme.SibaqColors.DarkBg
                    ) {
                        Modifier.background(
                            com.sibaqalmaalumat.app.ui.theme.SibaqColors.BackgroundGradient,
                        )
                    } else {
                        Modifier
                    },
                ),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                NavHost(
                    navController = navController,
                    startDestination = Route.Home.path,
                    modifier = Modifier.weight(1f),
                ) {
                composable(Route.Home.path) {
                    val vm = homeVm
                    val questsVm = remember {
                        QuestsViewModel(container.quests, container.profiles, container.settings)
                    }
                    val wheelVm = remember {
                        WheelViewModel(container.settings, container.powers, container.profiles)
                    }
                    val rejoinable by onlineVm.rejoinable.collectAsState()
                    LaunchedEffect(Unit) { onlineVm.checkRejoin() }
                    HomeScreen(
                        viewModel = vm,
                        onPlayNow = { bot, count ->
                            navController.navigate(
                                Route.Race.build(
                                    RaceMode.TRAINING.id,
                                    category = selectedCategory,
                                    opponent = bot.name.lowercase(),
                                    count = count,
                                ),
                            )
                        },
                        questionCount = savedQuestionCount,
                        onSelectQuestionCount = onSelectQuestionCount,
                        onMode = { mode ->
                            when (mode) {
                                RaceMode.TIME_TRIAL_60 -> navController.navigate(Route.Race.build(RaceMode.TIME_TRIAL_60.id, category = selectedCategory))
                                RaceMode.TIME_TRIAL_120 -> navController.navigate(Route.Race.build(RaceMode.TIME_TRIAL_120.id, category = selectedCategory))
                                // Daily is the same 5 for everyone: no category.
                                RaceMode.DAILY -> navController.navigate(Route.Race.build(RaceMode.DAILY.id))
                                RaceMode.TOURNAMENT -> navController.navigate(Route.Tournament.path)
                                else -> navController.navigate(Route.Race.build(mode.id, category = selectedCategory))
                            }
                        },
                        onOpenProfile = { navController.navigate(Route.Profile.path) },
                        onOpenCampaign = { navController.navigate(Route.Campaign.path) },
                        onPlayCampaignLevel = { level ->
                            navController.navigate(Route.Race.build(RaceMode.CAMPAIGN.id, level = level))
                        },
                        onOpenHifz = { navController.navigate(Route.Hifz.path) },
                        onOpenSettings = { navController.navigate(Route.Settings.path) },
                        onShowOfflineMessage = showMessage,
                        questsViewModel = questsVm,
                        wheelViewModel = wheelVm,
                        onOpenOnline = { kind -> onlineSheet = kind },
                        onOpenAsync = { navController.navigate(Route.Async.path) },
                        onOpenTeam = { navController.navigate(Route.Team.path) },
                        onOpenTeacher = { navController.navigate(Route.Teacher.path) },
                        onOpenLeague = { navController.navigate(Route.League.path) },
                        onOpenUpdate = { url ->
                            // Last gate before opening (v1.0.5): only this
                            // repo's own GitHub release APKs may open.
                            if (com.sibaqalmaalumat.app.domain.usecase.UpdateCheck
                                    .isTrustedApkUrl(url)
                            ) {
                                val customTabs = androidx.browser.customtabs.CustomTabsIntent.Builder().build()
                                customTabs.launchUrl(navContext, android.net.Uri.parse(url))
                            } else {
                                showMessage("رابط التحديث غير موثوق — لم يُفتح")
                            }
                        },
                        onDismissUpdate = { vm.dismissUpdateToday() },
                        rejoinable = rejoinable,
                        onRejoin = { onlineVm.rejoinMatch(onRaceReady) },
                        selectedCategory = selectedCategory,
                        onCategoryChange = onCategoryChange,
                    )
                }
                composable(
                    route = Route.Race.path,
                    arguments = listOf(
                        navArgument("mode") { type = NavType.StringType; defaultValue = RaceMode.TRAINING.id },
                        navArgument("level") { type = NavType.IntType; defaultValue = 0 },
                        navArgument("hifzType") { type = NavType.StringType; defaultValue = "" },
                        navArgument("category") { type = NavType.StringType; defaultValue = "" },
                        navArgument("opponent") { type = NavType.StringType; defaultValue = "" },
                        navArgument("count") { type = NavType.IntType; defaultValue = 0 },
                    ),
                ) { entry ->
                    val modeId = entry.arguments?.getString("mode") ?: RaceMode.TRAINING.id
                    val mode = RaceMode.entries.firstOrNull { it.id == modeId } ?: RaceMode.TRAINING
                    val level = entry.arguments?.getInt("level") ?: 0
                    val hifzType = entry.arguments?.getString("hifzType")
                        ?.takeIf { it.isNotEmpty() }?.let { HifzType.fromId(it) }
                    val category = entry.arguments?.getString("category") ?: ""
                    val opponentId = entry.arguments?.getString("opponent") ?: ""
                    val opponent = Bot.entries.firstOrNull { it.name.lowercase() == opponentId } ?: Bot.SIRAJ
                    val countArg = entry.arguments?.getInt("count") ?: 0
                    // Language + kids mode come from Settings (they were
                    // hardcoded off, so English questions never showed).
                    val language by container.settings.language.collectAsState(initial = "ar")
                    val kidsMode by container.settings.kidsMode.collectAsState(initial = false)
                    val autoAdvance by container.settings.autoAdvance.collectAsState(initial = true)
                    RaceScreen(
                        viewModel = raceVm,
                        mode = mode,
                        level = level,
                        hifzType = hifzType,
                        category = category,
                        kidsMode = kidsMode,
                        english = language == "en",
                        companionName = "سراج",
                        onFinish = {
                            // Remove the finished race from the back stack:
                            // back from the result must not recompose
                            // RaceScreen and restart the same round (Konan
                            // defect at f5aea5e — tournament order broke
                            // and champion XP repeated).
                            navController.navigate(Route.Result.path) {
                                popUpTo(Route.Race.path) { inclusive = true }
                            }
                        },
                        onQuit = { navController.popBackStack() },
                        opponent = opponent,
                        // 0 = no explicit length on the route: deal the
                        // player's remembered pick.
                        questionCount = if (countArg > 0) countArg else savedQuestionCount,
                        autoAdvance = autoAdvance,
                    )
                }
                composable(Route.Result.path) {
                    val result = raceVm.result.collectAsState().value
                    if (result == null) {
                        // Restored after process death with no result held:
                        // leave via an effect, never navigate in composition.
                        LaunchedEffect(Unit) {
                            if (!navController.popBackStack()) {
                                navController.navigate(Route.Home.path) {
                                    popUpTo(Route.Home.path) { inclusive = true }
                                }
                            }
                        }
                    } else {
                        // Record campaign progress when a campaign race finishes.
                        val campaignVm = remember { CampaignViewModel(container.db, container.settings) }
                        val tournamentState by tournamentVm.state.collectAsState()
                        LaunchedEffect(result) {
                            if (result.mode == RaceMode.CAMPAIGN) {
                                campaignVm.recordLevel(
                                    result.campaignLevel,
                                    result.stars,
                                    result.playerScore,
                                    result.won,
                                )
                            }
                            // Discover counts (slice 8, SPEC §2.4-15): record
                            // the categories of the questions just played.
                            val counts = container.settings.getCategoryPlayCounts() ?: ""
                            var updated = counts
                            result.answers.map { it.question.category }.distinct().forEach { category ->
                                updated = com.sibaqalmaalumat.app.domain.usecase.DiscoverRules.recordPlay(updated, category)
                            }
                            if (updated != counts) container.settings.setCategoryPlayCounts(updated)
                            if (result.mode == RaceMode.ASYNC) {
                                // Submit my async turn (SPEC §4.11): score +
                                // result row; the compare screen reads it.
                                asyncVm.submitTurn(result) { ok ->
                                    if (!ok) showMessage("تعذر إرسال جولتك — ستُعاد المحاولة لاحقاً")
                                }
                            }
                            if (result.mode == RaceMode.TOURNAMENT) {
                                // Same result recorded once only; XP only
                                // when this call newly crowns the champion.
                                val newlyChampion =
                                    tournamentVm.recordRound(result.won, result)
                                if (newlyChampion) {
                                    // XP on every win (as the UI promises);
                                    // only the achievement is one-time.
                                    val profile = container.profiles.get()
                                    container.profiles.save(
                                        TournamentRules.applyChampionWin(
                                            profile,
                                            Scoring.tournamentChampionXp(
                                                tournamentVm.state.value.questionCount,
                                            ),
                                        ),
                                    )
                                }
                            }
                        }
                        val isTournament = result.mode == RaceMode.TOURNAMENT
                        val resultLanguage by container.settings.language
                            .collectAsState(initial = "ar")
                        ResultScreen(
                            result = result,
                            companionName = "سراج",
                            english = resultLanguage == "en",
                            onRematch = {
                                val raceRoute = when (result.mode) {
                                    RaceMode.CAMPAIGN -> Route.Race.build(
                                        RaceMode.CAMPAIGN.id,
                                        level = result.campaignLevel,
                                    )
                                    RaceMode.TOURNAMENT -> Route.Race.build(
                                        RaceMode.TOURNAMENT.id,
                                        category = selectedCategory,
                                        opponent = tournamentVm.state.value.opponent.name.lowercase(),
                                        count = tournamentVm.state.value.questionCount,
                                    )
                                    // Daily is fixed by design (same 5, no
                                    // category); hifz keeps its picked
                                    // length but takes no category.
                                    RaceMode.DAILY ->
                                        Route.Race.build(result.mode.id)
                                    RaceMode.HIFZ -> Route.Race.build(
                                        result.mode.id,
                                        count = result.questionCount,
                                    )
                                    // Free-pick modes rematch in the chosen
                                    // category and deal the same length again.
                                    else -> Route.Race.build(
                                        result.mode.id,
                                        category = selectedCategory,
                                        count = result.questionCount,
                                    )
                                }
                                navController.navigate(raceRoute) {
                                    popUpTo(Route.Home.path)
                                }
                            },
                            onHome = {
                                navController.navigate(Route.Home.path) {
                                    popUpTo(Route.Home.path) { inclusive = true }
                                }
                            },
                            onNextLevel = if (
                                result.mode == RaceMode.CAMPAIGN && result.won &&
                                result.campaignLevel < 50
                            ) {
                                {
                                    navController.navigate(
                                        Route.Race.build(
                                            RaceMode.CAMPAIGN.id,
                                            level = result.campaignLevel + 1,
                                        ),
                                    ) { popUpTo(Route.Home.path) }
                                }
                            } else null,
                            onCampaignMap = if (result.mode == RaceMode.CAMPAIGN) {
                                {
                                    navController.navigate(Route.Campaign.path) {
                                        popUpTo(Route.Home.path)
                                    }
                                }
                            } else null,
                            onNextRound = if (isTournament && !tournamentState.over) {
                                {
                                    navController.navigate(
                                        Route.Race.build(
                                            RaceMode.TOURNAMENT.id,
                                            category = selectedCategory,
                                            opponent = tournamentState.opponent.name.lowercase(),
                                            count = tournamentState.questionCount,
                                        ),
                                    ) {
                                        popUpTo(Route.Home.path)
                                    }
                                }
                            } else null,
                            endNote = if (isTournament) {
                                when {
                                    tournamentState.champion ->
                                        "🏆 بطل البطولة! كسبت " +
                                            "${Scoring.tournamentChampionXp(tournamentState.questionCount)} نقطة خبرة"
                                    tournamentState.over -> "انتهت البطولة — حاول مجدداً"
                                    else -> null
                                }
                            } else null,
                            onShareGhost = if (result.mode == RaceMode.ASYNC) {
                                {
                                    scope.launch {
                                        val profile = container.profiles.get()
                                        val link = asyncVm.ghostLink(result, profile.name)
                                        val send = android.content.Intent(
                                            android.content.Intent.ACTION_SEND,
                                        ).apply {
                                            type = "text/plain"
                                            putExtra(
                                                android.content.Intent.EXTRA_TEXT,
                                                "تحدَّ نتيجتي في سباق المعلومات: $link",
                                            )
                                        }
                                        runCatching {
                                            navContext.startActivity(
                                                android.content.Intent.createChooser(
                                                    send, "شارك رابط الشبح",
                                                ),
                                            )
                                        }.onFailure {
                                            showMessage("تعذرت المشاركة — حاول مجدداً")
                                        }
                                    }
                                }
                            } else {
                                null
                            },
                            onShare = {
                                // Share result as PNG (slice 9, SPEC §4.15):
                                // render the card off-screen, then ACTION_SEND.
                                scope.launch {
                                    try {
                                        val profile = container.profiles.get()
                                        val streak = container.settings.streakDays.let {
                                            runCatching { it.first() }.getOrDefault(0)
                                        }
                                        val bitmap = com.sibaqalmaalumat.app.ui.share.renderResultImage(
                                            navContext, result, profile.name, streak,
                                        )
                                        val ok = com.sibaqalmaalumat.app.ui.share.shareBitmap(navContext, bitmap)
                                        if (!ok) showMessage("تعذرت المشاركة — حاول مجدداً")
                                    } catch (_: Exception) {
                                        showMessage("تعذرت المشاركة — حاول مجدداً")
                                    }
                                }
                            },
                        )
                    }
                }
                composable(Route.Tournament.path) {
                    TournamentScreen(
                        viewModel = tournamentVm,
                        selectedCategory = selectedCategory,
                        onCategoryChange = onCategoryChange,
                        onPlayRound = { bot, count ->
                            navController.navigate(
                                Route.Race.build(
                                    RaceMode.TOURNAMENT.id,
                                    category = selectedCategory,
                                    opponent = bot.name.lowercase(),
                                    count = count,
                                ),
                            )
                        },
                        questionCount = savedQuestionCount,
                        onSelectQuestionCount = onSelectQuestionCount,
                        onBeginTournament = { count -> tournamentVm.begin(count) },
                        onBack = { navController.popBackStack() },
                        onHome = {
                            navController.navigate(Route.Home.path) {
                                popUpTo(Route.Home.path) { inclusive = true }
                            }
                        },
                    )
                }
                composable(Route.Campaign.path) {
                    val vm = remember { CampaignViewModel(container.db, container.settings) }
                    CampaignScreen(
                        viewModel = vm,
                        onPlayLevel = { level ->
                            navController.navigate(Route.Race.build(RaceMode.CAMPAIGN.id, level = level))
                        },
                        onBack = { navController.popBackStack() },
                    )
                }
                composable(Route.Hifz.path) {
                    val vm = remember { HifzViewModel(container.db) }
                    HifzScreen(
                        viewModel = vm,
                        onTrain = { type, count ->
                            navController.navigate(
                                Route.Race.build(
                                    RaceMode.HIFZ.id,
                                    hifzType = type?.id ?: "",
                                    count = count,
                                ),
                            )
                        },
                        questionCount = savedQuestionCount,
                        onSelectQuestionCount = onSelectQuestionCount,
                        onBack = { navController.popBackStack() },
                    )
                }
                composable(Route.Ranks.path) {
                    val vm = remember { ProfileViewModel(container.profiles, container.questions, container.auth) }
                    RanksScreen(viewModel = vm)
                }
                composable(Route.Profile.path) {
                    val vm = remember { ProfileViewModel(container.profiles, container.questions, container.auth) }
                    ProfileScreen(
                        viewModel = vm,
                        onOpenSettings = { navController.navigate(Route.Settings.path) },
                        onOpenRanks = { navController.navigate(Route.Ranks.path) },
                    )
                }
                composable(Route.Settings.path) {
                    val vm = remember { SettingsViewModel(container.settings, container.profiles) }
                    SettingsScreen(
                        viewModel = vm,
                        onBack = { navController.popBackStack() },
                        onRequestNotificationPermission = onRequestNotificationPermission,
                        notificationPermissionGranted = notificationPermissionGranted,
                    )
                }
                composable(Route.Teacher.path) {
                    val bankState = remember { mutableStateOf<List<com.sibaqalmaalumat.app.domain.model.Question>>(emptyList()) }
                    LaunchedEffect(Unit) { bankState.value = container.questions.regularBank() }
                    TeacherScreen(
                        viewModel = teacherVm,
                        bank = bankState.value,
                        onBack = { navController.popBackStack() },
                    )
                }
                composable(Route.Async.path) {
                    val compare by asyncVm.compare.collectAsState()
                    if (compare != null) {
                        AsyncCompareScreen(
                            data = compare!!,
                            onWrongRematch = {
                                asyncVm.wrongQuestionRematch(compare!!.room) {
                                    navController.navigate(Route.Race.build(RaceMode.ASYNC.id))
                                }
                            },
                            onBack = { asyncVm.clearCompare() },
                        )
                    } else {
                        AsyncListScreen(
                            viewModel = asyncVm,
                            onPlayTurn = { match ->
                                asyncVm.playTurnByMatch(match) {
                                    navController.navigate(Route.Race.build(RaceMode.ASYNC.id))
                                }
                            },
                            onCompare = { room ->
                                asyncVm.loadCompare(room)
                            },
                            onRaceReady = {
                                navController.navigate(Route.Race.build(RaceMode.ASYNC.id))
                            },
                            onBack = { navController.popBackStack() },
                        )
                    }
                }
                composable(Route.League.path) {
                    val homeUi by homeVm.ui.collectAsState()
                    WeeklyLeagueScreen(
                        weeklyPoints = homeUi.weeklyPoints,
                        tier = homeUi.weeklyTier,
                        recentOpponents = homeUi.recentOpponents,
                        onBack = { navController.popBackStack() },
                    )
                }
                composable(Route.Team.path) {
                    TeamScreen(
                        team = team,
                        onCreateTeam = { name, avatar ->
                            scope.launch {
                                if (container.teams.createTeam(name, avatar)) {
                                    team = container.teams.myTeam()
                                } else {
                                    showMessage("تعذر إنشاء الفريق — حاول مجدداً")
                                }
                            }
                        },
                        onUpdateTeam = { name, avatar ->
                            scope.launch {
                                if (container.teams.updateTeam(name, avatar)) {
                                    team = container.teams.myTeam()
                                    showMessage("تم حفظ تعديل الفريق")
                                } else {
                                    showMessage("تعذر تعديل الفريق — حاول مجدداً")
                                }
                            }
                        },
                        onLeaveTeam = {
                            scope.launch {
                                container.teams.leaveTeam()
                                team = container.teams.myTeam()
                                showMessage("غادرت الفريق")
                            }
                        },
                        onBattle = { rival ->
                            scope.launch {
                                val bank = container.questions.regularBank()
                                val picked = com.sibaqalmaalumat.app.domain.selection.QuestionSelection
                                    .trainingQuestions(bank, 10, rival.name.hashCode())
                                raceVm.reset()
                                raceVm.startTeamBattle(rival.name, picked)
                                navController.navigate(Route.Race.build(RaceMode.TEAM_BATTLE.id))
                            }
                        },
                        onBack = { navController.popBackStack() },
                    )
                }
                composable(Route.Spectate.path) {
                    val room = spectateRoom
                    if (room == null) {
                        LaunchedEffect(Unit) {
                            if (!navController.popBackStack()) {
                                navController.navigate(Route.Home.path) {
                                    popUpTo(Route.Home.path) { inclusive = true }
                                }
                            }
                        }
                    } else {
                        SpectateScreen(
                            room = room,
                            online = container.online,
                            onBack = { navController.popBackStack() },
                            onStartMyRace = {
                                navController.navigate(
                                    Route.Race.build(
                                        RaceMode.TRAINING.id,
                                        category = selectedCategory,
                                        count = savedQuestionCount,
                                    ),
                                ) {
                                    popUpTo(Route.Home.path)
                                }
                            },
                        )
                    }
                }
            }

            // Floating mini-window while waiting in a room (SPEC §4.10).
            val randomState by onlineVm.randomState.collectAsState()
            val friendState by onlineVm.friendState.collectAsState()
            val waiting: Pair<Triple<String, Long, Int>, String>? = when {
                randomState is RandomState.Waiting && onlineSheet == null -> {
                    val s = randomState as RandomState.Waiting
                    Triple(s.room.code, s.startedAtMs, 60) to "random"
                }
                friendState is FriendState.Waiting && onlineSheet == null -> {
                    val s = friendState as FriendState.Waiting
                    Triple(s.room.code, s.startedAtMs, 120) to "friend"
                }
                else -> null
            }
            if (waiting != null && currentRoute != Route.Race.path && currentRoute != Route.Result.path) {
                WaitMiniWindow(
                    roomCode = waiting.first.first,
                    startedAtMs = waiting.first.second,
                    totalSeconds = waiting.first.third,
                    onExpand = { onlineSheet = waiting.second },
                    onCancel = { onlineVm.cancelWait() },
                )
            }
        }

        // Online sheets (SPEC §3: one reusable bottom sheet).
        if (onlineSheet == "random") {
            ModalBottomSheet(onDismissRequest = { onlineSheet = null }, sheetState = sheetState) {
                RandomMatchSheet(
                    viewModel = onlineVm,
                    onRaceReady = onRaceReady,
                    onBotRace = {
                        onlineSheet = null
                        navController.navigate(
                            Route.Race.build(
                                RaceMode.TRAINING.id,
                                category = selectedCategory,
                                count = savedQuestionCount,
                            ),
                        )
                    },
                    onDismiss = { onlineSheet = null },
                )
            }
        }
        if (onlineSheet == "friend") {
            ModalBottomSheet(onDismissRequest = { onlineSheet = null; pendingJoinCode = null }, sheetState = sheetState) {
                FriendRoomSheet(
                    viewModel = onlineVm,
                    onRaceReady = onRaceReady,
                    onDismiss = { onlineSheet = null; pendingJoinCode = null },
                    initialCode = pendingJoinCode,
                )
            }
        }
        if (onlineSheet == "live") {
            ModalBottomSheet(onDismissRequest = { onlineSheet = null }, sheetState = sheetState) {
                LiveRoomsSheet(
                    viewModel = onlineVm,
                    onSpectate = { room ->
                        spectateRoom = room
                        onlineSheet = null
                        navController.navigate(Route.Spectate.path)
                    },
                    onDismiss = { onlineSheet = null },
                )
            }
        }
        }
    }
}

@Composable
private fun SibaqBottomNav(
    currentRoute: String?,
    onNavigate: (String) -> Unit,
    onPlay: () -> Unit,
) {
    Column {
        HorizontalDivider(
            thickness = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
        )
        NavigationBar(
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            tonalElevation = 2.dp,
            windowInsets = NavigationBarDefaults.windowInsets,
        ) {
            val playLabel = stringResource(R.string.nav_play)
            NavItem(
                label = stringResource(R.string.nav_home),
                iconRes = R.drawable.ic_home,
                selected = currentRoute == Route.Home.path,
            ) { onNavigate(Route.Home.path) }
            NavItem(
                label = stringResource(R.string.nav_campaign),
                iconRes = R.drawable.ic_map,
                selected = currentRoute == Route.Campaign.path,
            ) { onNavigate(Route.Campaign.path) }
            // Highlighted centre Play button (SPEC §3).
            NavigationBarItem(
                selected = false,
                onClick = onPlay,
                colors = NavigationBarItemDefaults.colors(
                    indicatorColor = Color.Transparent,
                    unselectedIconColor = Color(0xFF1A1206),
                    unselectedTextColor = MaterialTheme.colorScheme.primary,
                ),
                icon = {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(com.sibaqalmaalumat.app.ui.theme.SibaqColors.Gold)
                            .border(
                                width = 1.5.dp,
                                color = com.sibaqalmaalumat.app.ui.theme.SibaqColors.GoldLight.copy(alpha = 0.7f),
                                shape = CircleShape,
                            )
                            .semantics { contentDescription = playLabel },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_play_arrow),
                            contentDescription = null,
                            tint = Color(0xFF1A1206),
                            modifier = Modifier.size(26.dp),
                        )
                    }
                },
                label = {
                    Text(
                        text = playLabel,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    )
                },
            )
            NavItem(
                label = stringResource(R.string.nav_ranks),
                iconRes = R.drawable.ic_trophy,
                selected = currentRoute == Route.Ranks.path,
            ) { onNavigate(Route.Ranks.path) }
            NavItem(
                label = stringResource(R.string.nav_profile),
                iconRes = R.drawable.ic_person,
                selected = currentRoute == Route.Profile.path,
            ) { onNavigate(Route.Profile.path) }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.NavItem(
    label: String,
    @DrawableRes iconRes: Int,
    selected: Boolean,
    onClick: () -> Unit,
) {
    NavigationBarItem(
        selected = selected,
        onClick = onClick,
        colors = NavigationBarItemDefaults.colors(
            indicatorColor = MaterialTheme.colorScheme.primaryContainer,
            selectedIconColor = MaterialTheme.colorScheme.primary,
            selectedTextColor = MaterialTheme.colorScheme.primary,
            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
        icon = {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                modifier = Modifier.size(22.dp),
            )
        },
        label = {
            Text(
                text = label,
                maxLines = 1,
                style = MaterialTheme.typography.labelSmall,
            )
        },
    )
}
