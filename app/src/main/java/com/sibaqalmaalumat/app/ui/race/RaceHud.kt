package com.sibaqalmaalumat.app.ui.race

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sibaqalmaalumat.app.R
import com.sibaqalmaalumat.app.domain.model.RaceMode
import com.sibaqalmaalumat.app.domain.model.RaceState
import com.sibaqalmaalumat.app.ui.components.RaceTrack
import com.sibaqalmaalumat.app.ui.components.TimerRing
import com.sibaqalmaalumat.app.ui.theme.SibaqColors

/**
 * Top race HUD: quit/counter/streak header, animated progress bar, optional
 * live score comparison chip, race track, timer ring row, status banners, and
 * animated streak 3+ bonus banner.
 */
@Composable
internal fun RaceHud(
    state: RaceState,
    secondsLeft: Int,
    modeSecondsLeft: Int?,
    kidsMode: Boolean,
    youLabel: String,
    quitCd: String,
    onQuit: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(
            onClick = onQuit,
            modifier = Modifier
                .height(48.dp)
                .testTag("race_quit_button")
                .semantics { contentDescription = quitCd },
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_close),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = stringResource(R.string.race_quit),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = when (state.mode) {
                RaceMode.SURVIVAL -> stringResource(R.string.race_survival_streak, state.streak)
                RaceMode.TIME_TRIAL_60, RaceMode.TIME_TRIAL_120 ->
                    stringResource(R.string.race_correct_count, state.answers.count { it.correct })
                else -> stringResource(R.string.race_question_counter, state.questionIndex + 1, state.totalQuestions)
            },
            style = MaterialTheme.typography.titleMedium,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_flame),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = "${state.streak}",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }

    // Animated visual progress bar for standard finite-question modes.
    if (state.mode != RaceMode.SURVIVAL &&
        state.mode != RaceMode.TIME_TRIAL_60 &&
        state.mode != RaceMode.TIME_TRIAL_120 &&
        state.totalQuestions > 0
    ) {
        val targetProgress = (state.answers.size.toFloat() / state.totalQuestions).coerceIn(0f, 1f)
        val animatedProgress by animateFloatAsState(
            targetValue = targetProgress,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessLow,
            ),
            label = "race-progress-bar",
        )
        Spacer(modifier = Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(animatedProgress)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(3.dp))
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(
                                MaterialTheme.colorScheme.secondary,
                                SibaqColors.Gold,
                            ),
                        ),
                    ),
            )
        }
    }

    // Live head-to-head score chip for online friend/random rooms.
    if (state.mode == RaceMode.RANDOM_ONLINE || state.mode == RaceMode.FRIEND_ROOM) {
        Spacer(modifier = Modifier.height(8.dp))
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("race_live_score_chip"),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
            border = BorderStroke(1.dp, SibaqColors.Gold.copy(alpha = 0.35f)),
        ) {
            Text(
                text = stringResource(
                    R.string.race_live_score_chip,
                    state.playerScore,
                    state.opponentName,
                    state.opponentScore,
                ),
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }

    Spacer(modifier = Modifier.height(8.dp))

    RaceTrack(
        playerProgress = if (state.totalQuestions > 0) state.answers.count { it.correct }.toFloat() / state.totalQuestions else 0f,
        opponentProgress = if (state.totalQuestions > 0) {
            (state.opponentScore / 10).toFloat() / state.totalQuestions
        } else {
            0f
        },
        playerName = youLabel,
        opponentName = state.opponentName,
        opponentIsTarget = state.mode == RaceMode.CAMPAIGN,
    )

    Spacer(modifier = Modifier.height(10.dp))

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TimerRing(secondsLeft = secondsLeft, totalSeconds = state.effectiveQuestionSeconds)
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (modeSecondsLeft != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_timer),
                        contentDescription = null,
                        tint = if (modeSecondsLeft <= 10) SibaqColors.Red else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(22.dp),
                    )
                    Text(
                        text = "${modeSecondsLeft}s",
                        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Black),
                        color = if (modeSecondsLeft <= 10) SibaqColors.Red else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            if (kidsMode) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_child),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(R.string.race_kids_badge),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
        Text(
            text = stringResource(
                R.string.race_correct_of_total,
                state.answers.count { it.correct },
                state.totalQuestions,
            ),
            style = MaterialTheme.typography.titleMedium,
        )
    }

    // Animated streak 3+ bonus banner.
    AnimatedVisibility(
        visible = state.streak >= 3,
        enter = fadeIn(tween(200)) + expandVertically(
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMediumLow,
            ),
        ),
        exit = fadeOut(tween(150)) + shrinkVertically(),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp)
                .testTag("race_streak_banner"),
            shape = RoundedCornerShape(12.dp),
            color = SibaqColors.Gold.copy(alpha = 0.16f),
            border = BorderStroke(1.dp, SibaqColors.Gold.copy(alpha = 0.65f)),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_flame),
                    contentDescription = null,
                    tint = SibaqColors.Gold,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.race_streak_banner, state.streak),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Black),
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }

    Spacer(modifier = Modifier.height(10.dp))

    if (state.waitingForOpponent) {
        Text(
            text = stringResource(R.string.race_waiting_opponent, state.opponentName),
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Black),
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(8.dp))
    } else if (state.tiebreakActive) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_bolt),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.race_tiebreak_banner),
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Black),
                color = MaterialTheme.colorScheme.primary,
                textAlign = TextAlign.Center,
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
    }
}
