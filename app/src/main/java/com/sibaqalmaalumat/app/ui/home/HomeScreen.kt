package com.sibaqalmaalumat.app.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sibaqalmaalumat.app.R
import com.sibaqalmaalumat.app.data.local.MatchCacheEntity
import com.sibaqalmaalumat.app.domain.model.Bot
import com.sibaqalmaalumat.app.domain.model.RaceMode
import com.sibaqalmaalumat.app.domain.usecase.MatchLength
import com.sibaqalmaalumat.app.ui.theme.SibaqColors

/**
 * Home screen (SPEC §3.1): start playing at once and know where you stand
 * today. Composed from focused section components for readability.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onPlayNow: (Bot, Int) -> Unit,
    onMode: (RaceMode) -> Unit,
    onOpenProfile: () -> Unit,
    onOpenCampaign: () -> Unit,
    onPlayCampaignLevel: (Int) -> Unit = { onOpenCampaign() },
    onOpenHifz: () -> Unit,
    onOpenSettings: () -> Unit,
    onShowOfflineMessage: (String) -> Unit,
    questsViewModel: QuestsViewModel? = null,
    wheelViewModel: WheelViewModel? = null,
    onOpenOnline: (String) -> Unit = {},
    onOpenAsync: () -> Unit = {},
    onOpenTeam: () -> Unit = {},
    onOpenTeacher: () -> Unit = {},
    onOpenLeague: () -> Unit = {},
    onOpenUpdate: (String) -> Unit = {},
    onDismissUpdate: () -> Unit = {},
    rejoinable: MatchCacheEntity? = null,
    onRejoin: () -> Unit = {},
    selectedCategory: String = "",
    onCategoryChange: (String) -> Unit = {},
    questionCount: Int = MatchLength.DEFAULT,
    onSelectQuestionCount: (Int) -> Unit = {},
) {
    val ui by viewModel.ui.collectAsState()
    var showHowTo by remember { mutableStateOf(false) }
    var showAllModes by remember { mutableStateOf(false) }
    var giftClaimed by remember { mutableStateOf(false) }
    var showQuests by remember { mutableStateOf(false) }
    var showWheel by remember { mutableStateOf(false) }
    var showTimeTrialChoice by remember { mutableStateOf(false) }
    var selectedBot by remember { mutableStateOf(Bot.SIRAJ) }
    var selectedCount by remember(questionCount) { mutableStateOf(questionCount) }
    val sheetState = rememberModalBottomSheetState()

    val questsUnavailableMsg = stringResource(R.string.home_quests_unavailable)
    val wheelUnavailableMsg = stringResource(R.string.home_wheel_unavailable)

    LaunchedEffect(Unit) { viewModel.refresh() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        HomeHeroSection(
            campaignLevel = ui.campaignLevel,
            campaignCompletedCount = ui.campaignCompletedCount,
            campaignCompleted = ui.campaignCompleted,
            onPlayCampaignLevel = { onPlayCampaignLevel(ui.campaignLevel) },
            onOpenCampaignMap = onOpenCampaign,
            selectedBot = selectedBot,
            onSelectBot = { selectedBot = it },
            selectedCategory = selectedCategory,
            onCategoryChange = onCategoryChange,
            selectedCount = selectedCount,
            onSelectCount = { n ->
                selectedCount = n
                onSelectQuestionCount(n)
            },
            showHowTo = showHowTo,
            onToggleHowTo = { showHowTo = !showHowTo },
            onPlayNow = { onPlayNow(selectedBot, selectedCount) },
        )

        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = stringResource(
                when {
                    ui.giftAvailable && !giftClaimed -> R.string.home_status_gift_waiting
                    !ui.dailyDone -> R.string.home_status_daily_ready
                    else -> R.string.home_status_daily_done
                },
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center,
        )

        Spacer(modifier = Modifier.height(8.dp))

        ui.updateInfo?.let { info ->
            HomeUpdateCard(
                version = info.version,
                notes = info.notes,
                onOpenUpdate = { onOpenUpdate(info.apkUrl) },
                onDismissUpdate = onDismissUpdate,
            )
            Spacer(modifier = Modifier.height(8.dp))
        }

        if (rejoinable != null) {
            HomeRejoinCard(rejoinable = rejoinable, onRejoin = onRejoin)
            Spacer(modifier = Modifier.height(8.dp))
        }

        HomeStreakCard(
            streakDays = ui.streakDays,
            newQuestionsCount = ui.newQuestionsCount,
            giftAvailable = ui.giftAvailable,
            giftClaimed = giftClaimed,
            giftResult = ui.giftResult,
            onClaimGift = {
                viewModel.claimDailyGift()
                giftClaimed = true
            },
        )

        Spacer(modifier = Modifier.height(8.dp))
        HomeProfileMiniCard(profile = ui.profile, onClick = onOpenProfile)
        Spacer(modifier = Modifier.height(8.dp))
        HomeStatsRow(profile = ui.profile)
        Spacer(modifier = Modifier.height(8.dp))
        HomeDailyChallengeCard(
            dailyDone = ui.dailyDone,
            onPlayDaily = { onMode(RaceMode.DAILY) },
        )

        Spacer(modifier = Modifier.height(10.dp))
        HomeModesSection(
            selectedBot = selectedBot,
            selectedCategory = selectedCategory,
            selectedCount = selectedCount,
            showAllModes = showAllModes,
            questsDone = ui.questsDone,
            onToggleAllModes = { showAllModes = !showAllModes },
            onPlayNow = { onPlayNow(selectedBot, selectedCount) },
            onMode = onMode,
            onShowTimeTrial = { showTimeTrialChoice = true },
            onOpenCampaign = onOpenCampaign,
            onOpenOnline = onOpenOnline,
            onOpenHifz = onOpenHifz,
            onOpenAsync = onOpenAsync,
            onOpenTeacher = onOpenTeacher,
            onOpenTeam = onOpenTeam,
            onOpenSettings = onOpenSettings,
            onOpenQuests = {
                if (questsViewModel != null) showQuests = true
                else onShowOfflineMessage(questsUnavailableMsg)
            },
            onOpenWheel = {
                if (wheelViewModel != null) showWheel = true
                else onShowOfflineMessage(wheelUnavailableMsg)
            },
        )

        Spacer(modifier = Modifier.height(10.dp))
        HomeDiscoverSection(
            weeklyTierLabel = ui.weeklyTier.labelAr,
            weeklyPoints = ui.weeklyPoints,
            trending = ui.trending,
            recentOpponents = ui.recentOpponents,
            onOpenLeague = onOpenLeague,
        )
        Spacer(modifier = Modifier.height(12.dp))
    }

    if (showTimeTrialChoice) {
        AlertDialog(
            onDismissRequest = { showTimeTrialChoice = false },
            title = { Text(stringResource(R.string.home_time_trial_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            showTimeTrialChoice = false
                            onMode(RaceMode.TIME_TRIAL_60)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SibaqColors.Gold,
                            contentColor = Color(0xFF1A1206),
                        ),
                    ) {
                        Text(
                            text = stringResource(R.string.home_time_trial_60),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                    Button(
                        onClick = {
                            showTimeTrialChoice = false
                            onMode(RaceMode.TIME_TRIAL_120)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SibaqColors.Gold,
                            contentColor = Color(0xFF1A1206),
                        ),
                    ) {
                        Text(
                            text = stringResource(R.string.home_time_trial_120),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(
                    onClick = { showTimeTrialChoice = false },
                    modifier = Modifier.height(48.dp),
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    if (showQuests && questsViewModel != null) {
        ModalBottomSheet(onDismissRequest = { showQuests = false }, sheetState = sheetState) {
            QuestsSheetContent(viewModel = questsViewModel, onDismiss = { showQuests = false })
        }
    }
    if (showWheel && wheelViewModel != null) {
        ModalBottomSheet(onDismissRequest = { showWheel = false }, sheetState = sheetState) {
            WheelSheetContent(viewModel = wheelViewModel, onDismiss = { showWheel = false })
        }
    }
}
