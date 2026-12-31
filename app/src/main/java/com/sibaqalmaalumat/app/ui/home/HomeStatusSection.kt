package com.sibaqalmaalumat.app.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sibaqalmaalumat.app.R
import com.sibaqalmaalumat.app.data.local.MatchCacheEntity
import com.sibaqalmaalumat.app.domain.model.Profile
import com.sibaqalmaalumat.app.domain.scoring.Scoring
import com.sibaqalmaalumat.app.ui.components.AvatarView
import com.sibaqalmaalumat.app.ui.theme.SibaqColors

/** Update notice card shown only when a strictly newer app version is available. */
@Composable
internal fun HomeUpdateCard(
    version: String,
    notes: String,
    onOpenUpdate: () -> Unit,
    onDismissUpdate: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = SibaqColors.Gold.copy(alpha = 0.2f)),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_update),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
                Text(
                    text = stringResource(R.string.home_update_available, version),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            if (notes.isNotBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(notes, style = MaterialTheme.typography.bodyMedium)
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onOpenUpdate,
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("update_app_button"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SibaqColors.Gold,
                        contentColor = Color(0xFF1A1206),
                    ),
                ) {
                    Text(
                        text = stringResource(R.string.home_update_action),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
                OutlinedButton(
                    onClick = onDismissUpdate,
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("dismiss_update_button"),
                ) {
                    Text(
                        text = stringResource(R.string.home_update_dismiss_today),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
}

/** Rejoin card shown when the player has an interrupted live match. */
@Composable
internal fun HomeRejoinCard(
    rejoinable: MatchCacheEntity,
    onRejoin: () -> Unit,
) {
    val _unused = rejoinable
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = SibaqColors.Gold.copy(alpha = 0.2f)),
        shape = RoundedCornerShape(16.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.home_rejoin_message),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp),
            )
            Button(
                onClick = onRejoin,
                modifier = Modifier
                    .height(48.dp)
                    .testTag("rejoin_race_button"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = SibaqColors.Gold,
                    contentColor = Color(0xFF1A1206),
                ),
            ) {
                Text(
                    text = stringResource(R.string.home_rejoin_action),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

/** Daily streak and gift card. */
@Composable
internal fun HomeStreakCard(
    streakDays: Int,
    newQuestionsCount: Int?,
    giftAvailable: Boolean,
    giftClaimed: Boolean,
    giftResult: String?,
    onClaimGift: () -> Unit,
) {
    val canClaim = giftAvailable && !giftClaimed
    val claimCd = stringResource(R.string.home_cd_gift_claim)
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (canClaim) {
                    Modifier
                        .testTag("claim_gift_card")
                        .clickable(onClick = onClaimGift)
                        .semantics { contentDescription = claimCd }
                } else {
                    Modifier
                },
            ),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_flame),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = stringResource(R.string.home_streak_days, streakDays),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                Text(
                    text = "●".repeat(streakDays.coerceIn(0, 7)) +
                        "○".repeat(7 - streakDays.coerceIn(0, 7)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                if (newQuestionsCount != null) {
                    Text(
                        text = stringResource(R.string.home_new_questions_count, newQuestionsCount),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            when {
                canClaim -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_gift),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = stringResource(R.string.home_gift_claim),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                giftResult != null -> Text(
                    text = stringResource(R.string.home_gift_today_result, giftResult),
                    style = MaterialTheme.typography.labelLarge,
                )
                else -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.home_gift_claimed),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Icon(
                        painter = painterResource(R.drawable.ic_check),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

/** Compact player profile summary with XP progress bar. */
@Composable
internal fun HomeProfileMiniCard(
    profile: Profile,
    onClick: () -> Unit,
) {
    val inLevel = Scoring.xpInLevel(profile.xp)
    val xpText = stringResource(R.string.home_xp_progress, inLevel)
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("profile_mini_card")
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AvatarView(avatar = profile.avatar, name = profile.name, size = 52.dp)
            Column(
                modifier = Modifier
                    .padding(start = 12.dp)
                    .weight(1f),
            ) {
                Text(profile.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    text = stringResource(
                        R.string.home_profile_level,
                        profile.title.labelAr,
                        Scoring.levelForXp(profile.xp),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .semantics { contentDescription = xpText },
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth((inLevel / 250f).coerceIn(0f, 1f))
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(SibaqColors.Accent),
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = xpText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Three-up KPI row displaying wins, accuracy, and best streak. */
@Composable
internal fun HomeStatsRow(profile: Profile) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        HomeStatCard(
            label = stringResource(R.string.label_wins),
            value = "${profile.wins}",
            modifier = Modifier.weight(1f),
        )
        HomeStatCard(
            label = stringResource(R.string.label_accuracy),
            value = "${(profile.accuracy * 100).toInt()}%",
            modifier = Modifier.weight(1f),
        )
        HomeStatCard(
            label = stringResource(R.string.label_streak),
            value = "${profile.bestStreak}",
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun HomeStatCard(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(14.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Black),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Daily challenge card with completion state and primary CTA. */
@Composable
internal fun HomeDailyChallengeCard(
    dailyDone: Boolean,
    onPlayDaily: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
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
                    painter = painterResource(R.drawable.ic_calendar),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
                Text(
                    text = stringResource(R.string.home_daily_title),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = stringResource(
                    if (dailyDone) R.string.home_daily_done_desc else R.string.home_daily_pending_desc,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Button(
                onClick = onPlayDaily,
                enabled = !dailyDone,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("daily_challenge_button"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = SibaqColors.Gold,
                    contentColor = Color(0xFF1A1206),
                ),
            ) {
                if (dailyDone) {
                    Icon(
                        painter = painterResource(R.drawable.ic_check),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                }
                Text(
                    text = stringResource(
                        if (dailyDone) R.string.home_status_daily_done else R.string.home_daily_play,
                    ),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}
