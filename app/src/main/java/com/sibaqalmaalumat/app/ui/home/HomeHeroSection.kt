package com.sibaqalmaalumat.app.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sibaqalmaalumat.app.R
import com.sibaqalmaalumat.app.domain.model.Bot
import com.sibaqalmaalumat.app.ui.components.CategoryPicker
import com.sibaqalmaalumat.app.ui.components.QuestionCountPicker
import com.sibaqalmaalumat.app.ui.components.RaceTrack
import com.sibaqalmaalumat.app.ui.theme.SibaqColors

/**
 * Hero card on the home screen: brand header, preview track, primary campaign
 * progression button (current level or completed badge), and local quick
 * training setup with bot/category/question-count pickers.
 */
@Composable
internal fun HomeHeroSection(
    campaignLevel: Int,
    campaignCompletedCount: Int,
    campaignCompleted: Boolean,
    onPlayCampaignLevel: () -> Unit,
    onOpenCampaignMap: () -> Unit,
    selectedBot: Bot,
    onSelectBot: (Bot) -> Unit,
    selectedCategory: String,
    onCategoryChange: (String) -> Unit,
    selectedCount: Int,
    onSelectCount: (Int) -> Unit,
    showHowTo: Boolean,
    onToggleHowTo: () -> Unit,
    onPlayNow: () -> Unit,
) {
    val botDifficultyLabel = stringResource(R.string.home_bot_difficulty_label)
    val playLabel = stringResource(R.string.home_play_now)
    val youLabel = stringResource(R.string.label_you)
    val campaignCd = if (campaignCompleted) {
        stringResource(R.string.home_cd_campaign_map_completed)
    } else {
        stringResource(R.string.home_cd_campaign_level, campaignLevel)
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, SibaqColors.Gold.copy(alpha = 0.55f)),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_mosque),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(34.dp),
                )
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.displaySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.home_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(8.dp))
            RaceTrack(
                playerProgress = 0.35f,
                opponentProgress = 0.30f,
                playerName = youLabel,
                opponentName = selectedBot.nameAr,
            )
            Spacer(modifier = Modifier.height(10.dp))

            // Primary Campaign Action: current level or completion badge.
            Button(
                onClick = if (campaignCompleted) onOpenCampaignMap else onPlayCampaignLevel,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 64.dp)
                    .testTag("campaign_current_level_button")
                    .semantics { contentDescription = campaignCd },
                colors = ButtonDefaults.buttonColors(
                    containerColor = SibaqColors.Gold,
                    contentColor = Color(0xFF1A1206),
                ),
                shape = RoundedCornerShape(16.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Icon(
                    painter = painterResource(
                        if (campaignCompleted) R.drawable.ic_trophy else R.drawable.ic_map,
                    ),
                    contentDescription = null,
                    modifier = Modifier.size(26.dp),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (campaignCompleted) {
                            stringResource(R.string.home_campaign_completed_title)
                        } else {
                            stringResource(R.string.home_campaign_continue, campaignLevel)
                        },
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Black),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (campaignCompleted) {
                            stringResource(R.string.home_campaign_completed_badge)
                        } else {
                            stringResource(R.string.home_campaign_progress, campaignCompletedCount)
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = Color(0xFF1A1206).copy(alpha = 0.82f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(
                    painter = painterResource(R.drawable.ic_play_arrow),
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(modifier = Modifier.height(10.dp))

            // Local Quick Training setup & button.
            Text(
                text = stringResource(R.string.home_training_section_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = botDifficultyLabel,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(modifier = Modifier.height(6.dp))
            val bots = listOf(
                Bot.SIRAJ to stringResource(R.string.home_bot_siraj),
                Bot.HAFIZ to stringResource(R.string.home_bot_hafiz),
                Bot.QARI to stringResource(R.string.home_bot_qari),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                bots.forEach { (bot, label) ->
                    val selected = bot == selectedBot
                    val scale by animateFloatAsState(
                        targetValue = if (selected) 1.03f else 1f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessMedium,
                        ),
                        label = "bot-chip-scale",
                    )
                    val cd = stringResource(R.string.home_cd_bot_level, label)
                    OutlinedButton(
                        onClick = { onSelectBot(bot) },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .scale(scale)
                            .semantics { contentDescription = cd },
                        colors = if (selected) {
                            ButtonDefaults.outlinedButtonColors(
                                containerColor = SibaqColors.Gold.copy(alpha = 0.25f),
                            )
                        } else {
                            ButtonDefaults.outlinedButtonColors()
                        },
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) SibaqColors.Gold else MaterialTheme.colorScheme.outlineVariant,
                        ),
                    ) {
                        if (selected) {
                            Icon(
                                painter = painterResource(R.drawable.ic_check),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                        }
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            CategoryPicker(
                selectedCategory = selectedCategory,
                onCategoryChange = onCategoryChange,
                note = stringResource(R.string.home_category_note),
            )
            Spacer(modifier = Modifier.height(8.dp))
            QuestionCountPicker(
                selectedCount = selectedCount,
                onSelectCount = onSelectCount,
            )
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedButton(
                onClick = onPlayNow,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .testTag("play_now_button"),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = SibaqColors.Accent.copy(alpha = 0.16f),
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ),
                border = BorderStroke(1.5.dp, SibaqColors.Gold),
                shape = RoundedCornerShape(16.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_play_arrow),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = playLabel,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            OutlinedButton(
                onClick = onToggleHowTo,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("how_to_play_button"),
            ) {
                Text(
                    text = stringResource(R.string.home_how_to_play),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
            AnimatedVisibility(
                visible = showHowTo,
                enter = fadeIn() + expandVertically(
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                ),
                exit = fadeOut() + shrinkVertically(),
            ) {
                Column(
                    modifier = Modifier.padding(top = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.home_how_to_step_1),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = stringResource(R.string.home_how_to_step_2),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = stringResource(R.string.home_how_to_step_3, selectedCount),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }
}
