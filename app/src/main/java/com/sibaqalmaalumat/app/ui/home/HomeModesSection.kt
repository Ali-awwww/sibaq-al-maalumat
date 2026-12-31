package com.sibaqalmaalumat.app.ui.home

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sibaqalmaalumat.app.R
import com.sibaqalmaalumat.app.domain.model.Bot
import com.sibaqalmaalumat.app.domain.model.RaceMode

/** Primary 6-mode grid, expandable secondary modes, and quick tools row. */
@Composable
internal fun HomeModesSection(
    selectedBot: Bot,
    selectedCategory: String,
    selectedCount: Int,
    showAllModes: Boolean,
    questsDone: Int,
    onToggleAllModes: () -> Unit,
    onPlayNow: () -> Unit,
    onMode: (RaceMode) -> Unit,
    onShowTimeTrial: () -> Unit,
    onOpenCampaign: () -> Unit,
    onOpenOnline: (String) -> Unit,
    onOpenHifz: () -> Unit,
    onOpenAsync: () -> Unit,
    onOpenTeacher: () -> Unit,
    onOpenTeam: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenQuests: () -> Unit,
    onOpenWheel: () -> Unit,
) {
    val categoryLabel = selectedCategory.ifEmpty { stringResource(R.string.home_mode_all_categories) }
    Text(
        text = stringResource(R.string.home_modes_title),
        style = MaterialTheme.typography.titleLarge,
    )
    Spacer(modifier = Modifier.height(6.dp))
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            HomeModeCard(
                iconRes = R.drawable.ic_target,
                title = stringResource(R.string.home_mode_training),
                subtitle = stringResource(R.string.home_mode_training_sub, selectedBot.nameAr, categoryLabel, selectedCount),
                ready = true,
                modifier = Modifier.weight(1f).testTag("mode_training_card"),
                onClick = onPlayNow,
            )
            HomeModeCard(
                iconRes = R.drawable.ic_flame,
                title = stringResource(R.string.home_mode_survival),
                subtitle = stringResource(R.string.home_mode_survival_sub),
                ready = true,
                modifier = Modifier.weight(1f).testTag("mode_survival_card"),
                onClick = { onMode(RaceMode.SURVIVAL) },
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            HomeModeCard(
                iconRes = R.drawable.ic_timer,
                title = stringResource(R.string.home_mode_time_trial),
                subtitle = stringResource(R.string.home_mode_time_trial_sub),
                ready = true,
                modifier = Modifier.weight(1f).testTag("mode_time_trial_card"),
                onClick = onShowTimeTrial,
            )
            HomeModeCard(
                iconRes = R.drawable.ic_map,
                title = stringResource(R.string.home_mode_campaign),
                subtitle = stringResource(R.string.home_mode_campaign_sub),
                ready = true,
                modifier = Modifier.weight(1f).testTag("mode_campaign_card"),
                onClick = onOpenCampaign,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            HomeModeCard(
                iconRes = R.drawable.ic_globe,
                title = stringResource(R.string.home_mode_quick_race),
                subtitle = stringResource(R.string.home_mode_quick_race_sub),
                ready = false,
                modifier = Modifier.weight(1f).testTag("mode_quick_race_card"),
                onClick = { onOpenOnline("random") },
            )
            HomeModeCard(
                iconRes = R.drawable.ic_crown,
                title = stringResource(R.string.home_mode_tournament),
                subtitle = stringResource(R.string.home_mode_tournament_sub),
                ready = true,
                modifier = Modifier.weight(1f).testTag("mode_tournament_card"),
                onClick = { onMode(RaceMode.TOURNAMENT) },
            )
        }
    }
    Spacer(modifier = Modifier.height(8.dp))
    OutlinedButton(
        onClick = onToggleAllModes,
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .testTag("toggle_all_modes_button"),
    ) {
        Text(
            text = stringResource(if (showAllModes) R.string.home_modes_hide else R.string.home_modes_show_all),
            style = MaterialTheme.typography.labelLarge,
        )
    }
    AnimatedVisibility(
        visible = showAllModes,
        enter = fadeIn() + expandVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)),
        exit = fadeOut() + shrinkVertically(),
    ) {
        Column(
            modifier = Modifier.padding(top = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                HomeModeCard(
                    iconRes = R.drawable.ic_book,
                    title = stringResource(R.string.home_mode_hifz),
                    subtitle = stringResource(R.string.home_mode_hifz_sub),
                    ready = true,
                    modifier = Modifier.weight(1f).testTag("mode_hifz_card"),
                    onClick = onOpenHifz,
                )
                HomeModeCard(
                    iconRes = R.drawable.ic_key,
                    title = stringResource(R.string.home_mode_friend_room),
                    subtitle = stringResource(R.string.home_mode_friend_room_sub),
                    ready = false,
                    modifier = Modifier.weight(1f).testTag("mode_friend_room_card"),
                    onClick = { onOpenOnline("friend") },
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                HomeModeCard(
                    iconRes = R.drawable.ic_sync,
                    title = stringResource(R.string.home_mode_async),
                    subtitle = stringResource(R.string.home_mode_async_sub),
                    ready = false,
                    modifier = Modifier.weight(1f).testTag("mode_async_card"),
                    onClick = onOpenAsync,
                )
                HomeModeCard(
                    iconRes = R.drawable.ic_school,
                    title = stringResource(R.string.home_mode_teacher),
                    subtitle = stringResource(R.string.home_mode_teacher_sub),
                    ready = false,
                    modifier = Modifier.weight(1f).testTag("mode_teacher_card"),
                    onClick = onOpenTeacher,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                HomeModeCard(
                    iconRes = R.drawable.ic_team,
                    title = stringResource(R.string.home_mode_team),
                    subtitle = stringResource(R.string.home_mode_team_sub),
                    ready = true,
                    modifier = Modifier.weight(1f).testTag("mode_team_card"),
                    onClick = onOpenTeam,
                )
                HomeModeCard(
                    iconRes = R.drawable.ic_visibility,
                    title = stringResource(R.string.home_mode_spectate),
                    subtitle = stringResource(R.string.home_mode_spectate_sub),
                    ready = false,
                    modifier = Modifier.weight(1f).testTag("mode_spectate_card"),
                    onClick = { onOpenOnline("live") },
                )
            }
        }
    }

    Spacer(modifier = Modifier.height(10.dp))

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        QuickToolButton(
            iconRes = R.drawable.ic_child,
            label = stringResource(R.string.home_tool_kids),
            modifier = Modifier.weight(1f).testTag("quick_kids_button"),
            onClick = onOpenSettings,
        )
        QuickToolButton(
            iconRes = R.drawable.ic_checklist,
            label = stringResource(R.string.home_tool_quests, questsDone),
            modifier = Modifier.weight(1f).testTag("quick_quests_button"),
            onClick = onOpenQuests,
        )
        QuickToolButton(
            iconRes = R.drawable.ic_wheel,
            label = stringResource(R.string.home_tool_wheel),
            modifier = Modifier.weight(1f).testTag("quick_wheel_button"),
            onClick = onOpenWheel,
        )
    }
}

@Composable
private fun QuickToolButton(
    @DrawableRes iconRes: Int,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.height(48.dp),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun HomeModeCard(
    @DrawableRes iconRes: Int,
    title: String,
    subtitle: String,
    ready: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Card(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    tint = if (ready) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (ready) {
                    Icon(
                        painter = painterResource(R.drawable.ic_check),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(14.dp),
                    )
                }
                Text(
                    text = stringResource(if (ready) R.string.home_mode_ready else R.string.home_mode_online_required),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (ready) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}
