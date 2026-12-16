package com.sibaqalmaalumat.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sibaqalmaalumat.app.ui.theme.SibaqColors
import kotlin.math.roundToInt

/** Runner circle + gap: the marks row must start where the bar starts. */
private val RunnerCircleSize = 28.dp
private val RunnerBarGap = 8.dp

/**
 * Live animated race track (SPEC §2.7-ب): two faceless runners (a coloured
 * circle head with no eyes or mouth — the Islamic art direction) sliding
 * along a track with 25/50/75/100% marks and a finish flag. Every correct
 * answer slides the runner (no jumps).
 *
 * @param playerProgress 0..1, opponentProgress 0..1.
 * @param opponentIsTarget when true (campaign) the opponent lane shows a 🎯 target.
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
        animationSpec = tween(durationMillis = 420),
        label = "player-runner",
    )
    val opponentAnim by animateFloatAsState(
        targetValue = opponentProgress.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 420),
        label = "opponent-runner",
    )
    Column(modifier = modifier.fillMaxWidth()) {
        RunnerLane(
            progress = playerAnim,
            color = SibaqColors.Emerald,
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
        // Percentage marks + finish flag. The row mirrors the lane layout
        // (same 4dp padding, then circle + gap) so the marks span the bar
        // alone, and each mark is centred on its true fraction of the bar:
        // at 25% progress the fill tip lands on the «25%» mark, not «50%».
        Row(modifier = Modifier.fillMaxWidth().padding(top = 2.dp, start = 4.dp, end = 4.dp)) {
            Spacer(modifier = Modifier.width(RunnerCircleSize + RunnerBarGap))
            RaceMarks(modifier = Modifier.weight(1f))
        }
    }
}

/**
 * The 25/50/75/100% marks, each centred exactly on its fraction of the
 * available width (which is the progress bar's width alone — see the
 * spacer in [RaceTrack]). Placement is relative to the start edge, so in
 * RTL the 25% mark sits a quarter of the bar from the right, matching
 * the fill, which also grows from the start edge.
 */
@Composable
private fun RaceMarks(modifier: Modifier = Modifier) {
    val marks = listOf(0.25f to "25%", 0.5f to "50%", 0.75f to "75%", 1f to "🏁")
    Layout(
        modifier = modifier,
        content = {
            marks.forEach { (_, mark) ->
                Text(
                    text = mark,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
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
                val centreFromStart = (width * marks[i].first).roundToInt()
                // placeRelative mirrors for RTL; the finish flag's centre
                // sits on the bar's end edge, half of it past the edge.
                placeable.placeRelative(x = centreFromStart - placeable.width / 2, y = 0)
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
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(RunnerCircleSize)
                .clip(CircleShape)
                .background(color),
            contentAlignment = Alignment.Center,
        ) {
            // Faceless runner: a plain coloured circle — no eyes, no mouth.
            Text(
                text = if (isTarget) "🎯" else label.take(1),
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Black),
                color = if (color == SibaqColors.Gold) Color(0xFF1A1206) else Color.White,
            )
        }
        Spacer(modifier = Modifier.width(RunnerBarGap))
        Box(
            modifier = Modifier
                .weight(1f)
                .height(10.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .semantics { contentDescription = "$label ${((progress * 100).toInt())}%" },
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
 * Shrinking timer ring (SPEC §3.2): green -> amber -> red in the last 5 s,
 * with the number inside.
 */
@Composable
fun TimerRing(
    secondsLeft: Int,
    totalSeconds: Int,
    modifier: Modifier = Modifier,
) {
    val fraction = if (totalSeconds <= 0) 0f else secondsLeft.toFloat() / totalSeconds
    val color = when {
        secondsLeft <= 5 -> SibaqColors.Red
        secondsLeft <= totalSeconds / 2 -> SibaqColors.Gold
        else -> SibaqColors.Emerald
    }
    Box(
        modifier = modifier
            .size(64.dp)
            .semantics { contentDescription = "المتبقي $secondsLeft ثانية" },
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
                sweepAngle = 360f * fraction,
                useCenter = false,
                style = Stroke(width = 5.dp.toPx()),
            )
            // Tick marks at the centre for the flag pole look.
            drawLine(
                color = color,
                start = Offset(size.width / 2, size.height / 2),
                end = Offset(size.width / 2, 6.dp.toPx()),
                strokeWidth = 2.dp.toPx(),
            )
        }
        Text(
            text = secondsLeft.toString(),
            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Black),
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
