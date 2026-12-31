package com.sibaqalmaalumat.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sibaqalmaalumat.app.R
import com.sibaqalmaalumat.app.ui.theme.SibaqColors
import kotlin.math.roundToInt

/** Runner circle + gap: the marks row must start where the bar starts. */
private val RunnerCircleSize = 28.dp
private val RunnerBarGap = 8.dp

/**
 * Live animated race track (SPEC §2.7-ب): two faceless runners (a coloured
 * circle head with no eyes or mouth — the Islamic art direction) sliding
 * along a track with 25/50/75/100% marks and a vector finish flag.
 *
 * @param playerProgress 0..1, opponentProgress 0..1.
 * @param opponentIsTarget when true (campaign) the opponent lane shows a target icon.
 */
@Composable
fun RaceTrack(
    playerProgress: Float,
    opponentProgress: Float,
    playerName: String,
    opponentName: String,
    opponentIsTarget: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val playerAnim by animateFloatAsState(
        targetValue = playerProgress.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing),
        label = "player-runner",
    )
    val opponentAnim by animateFloatAsState(
        targetValue = opponentProgress.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing),
        label = "opponent-runner",
    )
    Column(modifier = modifier.fillMaxWidth()) {
        RunnerLane(
            progress = playerAnim,
            color = SibaqColors.Accent,
            label = playerName,
            isTarget = false,
        )
        Spacer(modifier = Modifier.height(6.dp))
        RunnerLane(
            progress = opponentAnim,
            color = MaterialTheme.colorScheme.primary,
            label = opponentName,
            isTarget = opponentIsTarget,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp, start = 4.dp, end = 4.dp),
        ) {
            Spacer(modifier = Modifier.width(RunnerCircleSize + RunnerBarGap))
            RaceMarks(modifier = Modifier.weight(1f))
        }
    }
}

/**
 * The 25/50/75/100% marks, each centred exactly on its fraction of the
 * available bar width. Placement mirrors automatically in RTL.
 */
@Composable
private fun RaceMarks(modifier: Modifier = Modifier) {
    val fractions = listOf(0.25f, 0.5f, 0.75f, 1f)
    val finishCd = stringResource(R.string.cd_finish_flag)
    Layout(
        modifier = modifier,
        content = {
            Text(
                text = "25%",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "50%",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "75%",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Icon(
                painter = painterResource(R.drawable.ic_flag),
                contentDescription = finishCd,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
            )
        },
    ) { measurables, constraints ->
        val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0)) }
        val width = if (constraints.hasBoundedWidth) {
            constraints.maxWidth
        } else {
            placeables.maxOfOrNull { it.width } ?: 0
        }
        val height = placeables.maxOfOrNull { it.height } ?: 0
        layout(width, height) {
            placeables.forEachIndexed { i, placeable ->
                val centreFromStart = (width * fractions[i]).roundToInt()
                placeable.placeRelative(
                    x = centreFromStart - placeable.width / 2,
                    y = (height - placeable.height) / 2,
                )
            }
        }
    }
}

@Composable
private fun RunnerLane(
    progress: Float,
    color: Color,
    label: String,
    isTarget: Boolean,
) {
    val targetCd = stringResource(R.string.cd_campaign_target)
    val progressCd = stringResource(R.string.cd_runner_progress, label, (progress * 100).toInt().toString())
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(RunnerCircleSize)
                .clip(CircleShape)
                .background(color),
            contentAlignment = Alignment.Center,
        ) {
            if (isTarget) {
                Icon(
                    painter = painterResource(R.drawable.ic_target),
                    contentDescription = targetCd,
                    tint = if (color == SibaqColors.Gold) Color(0xFF1A1206) else Color.White,
                    modifier = Modifier.size(16.dp),
                )
            } else {
                Text(
                    text = label.take(1),
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Black),
                    color = if (color == SibaqColors.Gold) Color(0xFF1A1206) else Color.White,
                )
            }
        }
        Spacer(modifier = Modifier.width(RunnerBarGap))
        Box(
            modifier = Modifier
                .weight(1f)
                .height(10.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .semantics { contentDescription = progressCd },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(progress.coerceIn(0f, 1f))
                    .height(10.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(color),
            )
        }
    }
}

/**
 * Shrinking timer ring (SPEC §3.2): accent -> gold -> red in the last 5 s,
 * with smooth sweep animation and subtle urgency pulse when running low.
 */
@Composable
fun TimerRing(
    secondsLeft: Int,
    totalSeconds: Int,
    modifier: Modifier = Modifier,
) {
    val targetFraction = if (totalSeconds <= 0) 0f else (secondsLeft.toFloat() / totalSeconds).coerceIn(0f, 1f)
    val animatedFraction by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
        label = "timer-sweep",
    )
    val targetColor = when {
        secondsLeft <= 5 -> SibaqColors.Red
        secondsLeft <= totalSeconds / 2 -> SibaqColors.Gold
        else -> SibaqColors.Accent
    }
    val color by animateColorAsState(
        targetValue = targetColor,
        animationSpec = tween(durationMillis = 250),
        label = "timer-color",
    )
    val urgent = secondsLeft in 1..5
    val pulseTransition = rememberInfiniteTransition(label = "timer-pulse")
    val pulseScale by pulseTransition.animateFloat(
        initialValue = 1f,
        targetValue = if (urgent) 1.07f else 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 450, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "timer-pulse-scale",
    )
    val timerCd = stringResource(R.string.cd_timer_remaining, secondsLeft)

    Box(
        modifier = modifier
            .size(64.dp)
            .scale(pulseScale)
            .semantics { contentDescription = timerCd },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(64.dp)) {
            drawCircle(
                color = Color.Gray.copy(alpha = 0.25f),
                radius = size.minDimension / 2 - 4.dp.toPx(),
                style = Stroke(width = 5.dp.toPx()),
            )
            drawArc(
                color = color,
                startAngle = -90f,
                sweepAngle = 360f * animatedFraction,
                useCenter = false,
                style = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round),
            )
            drawLine(
                color = color,
                start = Offset(size.width / 2, size.height / 2),
                end = Offset(size.width / 2, 6.dp.toPx()),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }
        Text(
            text = secondsLeft.toString(),
            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Black),
            color = if (urgent) SibaqColors.Red else MaterialTheme.colorScheme.onSurface,
        )
    }
}
