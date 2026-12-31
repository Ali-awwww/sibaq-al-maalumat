package com.sibaqalmaalumat.app.ui.result

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sibaqalmaalumat.app.R
import com.sibaqalmaalumat.app.domain.model.QuestionType
import com.sibaqalmaalumat.app.domain.model.RaceMode
import com.sibaqalmaalumat.app.domain.model.RaceResult
import com.sibaqalmaalumat.app.ui.theme.SibaqColors

/**
 * Result screen (SPEC §3.3): animated vector trophy/badge, count-up score &
 * XP, staggered star reveal, giant REMATCH button, and animated answer review.
 */
@Composable
fun ResultScreen(
    result: RaceResult,
    companionName: String,
    onRematch: () -> Unit,
    onHome: () -> Unit,
    onNextLevel: (() -> Unit)? = null,
    onCampaignMap: (() -> Unit)? = null,
    onShare: () -> Unit = {},
    onShareGhost: (() -> Unit)? = null,
    onNextRound: (() -> Unit)? = null,
    endNote: String? = null,
    english: Boolean = false,
) {
    var showReview by remember { mutableStateOf(false) }
    var revealed by remember(result) { mutableStateOf(false) }
    LaunchedEffect(result) { revealed = true }

    val badgeScale by animateFloatAsState(
        targetValue = if (revealed) 1f else 0.5f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "result-badge-scale",
    )
    val animatedPlayerScore by animateIntAsState(
        targetValue = if (revealed) result.playerScore else 0,
        animationSpec = tween(durationMillis = 550, easing = FastOutSlowInEasing),
        label = "player-score-count",
    )
    val animatedOpponentScore by animateIntAsState(
        targetValue = if (revealed) result.opponentScore else 0,
        animationSpec = tween(durationMillis = 550, easing = FastOutSlowInEasing),
        label = "opponent-score-count",
    )
    val animatedXp by animateIntAsState(
        targetValue = if (revealed) result.xpEarned else 0,
        animationSpec = tween(durationMillis = 650, easing = FastOutSlowInEasing),
        label = "xp-count",
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            painter = painterResource(
                when {
                    result.won -> R.drawable.ic_trophy
                    result.draw -> R.drawable.ic_scale
                    else -> R.drawable.ic_flag
                },
            ),
            contentDescription = null,
            tint = if (result.won) SibaqColors.Gold else MaterialTheme.colorScheme.secondary,
            modifier = Modifier
                .size(64.dp)
                .scale(badgeScale),
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(
                when {
                    result.draw -> R.string.result_title_draw
                    result.mode == RaceMode.CAMPAIGN && result.won -> R.string.result_title_campaign_won
                    result.won -> R.string.result_title_won
                    result.mode == RaceMode.SURVIVAL -> R.string.result_title_survival_over
                    result.mode == RaceMode.TIME_TRIAL_60 || result.mode == RaceMode.TIME_TRIAL_120 ->
                        R.string.result_title_time_up
                    else -> R.string.result_title_good_try
                },
            ),
            style = MaterialTheme.typography.displaySmall,
            textAlign = TextAlign.Center,
        )
        Text(
            text = resultSubtitle(result),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = resultCompanionLine(result, companionName),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        if (result.note != null) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                result.note,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                textAlign = TextAlign.Center,
            )
        }
        if (endNote != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                endNote,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                textAlign = TextAlign.Center,
            )
        }
        if (result.newAchievements.isNotEmpty()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(
                    R.string.result_new_achievement,
                    result.newAchievements.joinToString("، ") { "${it.emoji} ${it.labelAr}" },
                ),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                textAlign = TextAlign.Center,
            )
        }
        Spacer(modifier = Modifier.height(16.dp))

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(20.dp),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(stringResource(R.string.label_points), style = MaterialTheme.typography.labelLarge)
                Text(
                    text = stringResource(
                        R.string.result_score_summary,
                        animatedPlayerScore,
                        result.opponentName,
                        animatedOpponentScore,
                    ),
                    style = MaterialTheme.typography.displayMedium,
                )
                Text(
                    text = stringResource(R.string.result_xp_earned, animatedXp),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.secondary,
                )
                if (result.stars > 0) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        repeat(result.stars) { index ->
                            val starScale by animateFloatAsState(
                                targetValue = if (revealed) 1f else 0f,
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioMediumBouncy,
                                    stiffness = Spring.StiffnessMediumLow - index * 30f,
                                ),
                                label = "star-scale-$index",
                            )
                            Icon(
                                painter = painterResource(R.drawable.ic_star),
                                contentDescription = null,
                                tint = SibaqColors.Gold,
                                modifier = Modifier
                                    .size(30.dp)
                                    .scale(starScale),
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.result_scoring_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    StatCell(
                        label = stringResource(R.string.result_stat_correct),
                        value = stringResource(R.string.result_stat_correct_value, result.correct, result.total),
                    )
                    StatCell(
                        label = stringResource(R.string.label_accuracy),
                        value = "${(result.accuracy * 100).toInt()}%",
                    )
                    StatCell(
                        label = stringResource(R.string.result_stat_avg_time),
                        value = stringResource(R.string.result_stat_seconds, result.averageAnswerTimeMs / 1000),
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        if (result.mode in setOf(
                RaceMode.TRAINING, RaceMode.SURVIVAL,
                RaceMode.TIME_TRIAL_60, RaceMode.TIME_TRIAL_120,
                RaceMode.CAMPAIGN,
            )
        ) {
            Button(
                onClick = onRematch,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .testTag("result_rematch_button"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = SibaqColors.Gold,
                    contentColor = Color(0xFF1A1206),
                ),
                shape = RoundedCornerShape(16.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_replay),
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.result_rematch),
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Black),
                )
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        OutlinedButton(
            onClick = { showReview = !showReview },
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .testTag("result_review_button"),
        ) {
            Text(
                text = stringResource(if (showReview) R.string.result_review_hide else R.string.result_review_show),
                style = MaterialTheme.typography.labelLarge,
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        OutlinedButton(
            onClick = onShare,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .testTag("result_share_button"),
        ) {
            Text(stringResource(R.string.result_share), style = MaterialTheme.typography.labelLarge)
        }
        if (onShareGhost != null) {
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedButton(
                onClick = onShareGhost,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("result_share_ghost_button"),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_flag),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.result_share_ghost), style = MaterialTheme.typography.labelLarge)
            }
        }
        if (onNextRound != null) {
            Spacer(modifier = Modifier.height(10.dp))
            Button(
                onClick = onNextRound,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .testTag("result_next_round_button"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = SibaqColors.Gold,
                    contentColor = Color(0xFF1A1206),
                ),
            ) {
                Text(stringResource(R.string.result_next_round), style = MaterialTheme.typography.labelLarge)
            }
        }
        if (onNextLevel != null) {
            Spacer(modifier = Modifier.height(10.dp))
            Button(
                onClick = onNextLevel,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("result_next_level_button"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = SibaqColors.Gold,
                    contentColor = Color(0xFF1A1206),
                ),
            ) {
                Text(stringResource(R.string.result_next_level), style = MaterialTheme.typography.labelLarge)
            }
        }
        if (onCampaignMap != null) {
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedButton(
                onClick = onCampaignMap,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("result_campaign_map_button"),
            ) {
                Text(stringResource(R.string.result_campaign_map), style = MaterialTheme.typography.labelLarge)
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        OutlinedButton(
            onClick = onHome,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .testTag("result_home_button"),
        ) {
            Text(stringResource(R.string.result_return_home), style = MaterialTheme.typography.labelLarge)
        }

        AnimatedVisibility(
            visible = showReview,
            enter = fadeIn() + expandVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)),
            exit = fadeOut() + shrinkVertically(),
        ) {
            Column(modifier = Modifier.padding(top = 16.dp)) {
                Text(stringResource(R.string.result_review_show), style = MaterialTheme.typography.titleLarge)
                Spacer(modifier = Modifier.height(8.dp))
                result.answers.forEachIndexed { index, record ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (record.correct) SibaqColors.Accent.copy(alpha = 0.10f)
                            else SibaqColors.Red.copy(alpha = 0.08f),
                            contentColor = MaterialTheme.colorScheme.onSurface,
                        ),
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                text = "${index + 1}. ${record.question.displayQuestion(english)}",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            val chosen = when {
                                record.chosenIndex != null && record.chosenIndex >= 0 ->
                                    record.question.displayOptions(english)
                                        .getOrNull(record.chosenIndex) ?: "—"
                                record.chosenOrder != null -> record.chosenOrder.joinToString(" ← ")
                                else -> stringResource(R.string.result_time_expired)
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.result_your_answer, chosen),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Icon(
                                    painter = painterResource(
                                        if (record.correct) R.drawable.ic_check else R.drawable.ic_close,
                                    ),
                                    contentDescription = null,
                                    tint = if (record.correct) MaterialTheme.colorScheme.secondary else SibaqColors.Red,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                            if (!record.correct) {
                                val correctText = when (record.question.type) {
                                    QuestionType.ORDER ->
                                        record.question.displayCorrectOrder(english).joinToString(" ← ")
                                    else -> record.question.displayOptions(english)
                                        .getOrNull(record.question.correctIndex ?: -1) ?: ""
                                }
                                Text(
                                    text = stringResource(R.string.result_correct_answer, correctText),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                            Text(
                                record.question.displayExplanation(english),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Text(
                                text = stringResource(R.string.label_source, record.question.source),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}

/**
 * Subtitle under the result title. A draw gets its own branch first.
 */
internal fun resultSubtitle(result: RaceResult): String = when {
    result.draw -> "تعادلتم في النقاط — سباق متكافئ حتى النهاية"
    result.mode == RaceMode.CAMPAIGN && result.won && result.campaignLevel >= 50 ->
        "أحسنت! أكملت الحملة كلها — 50 مستوى"
    result.mode == RaceMode.CAMPAIGN ->
        if (result.won) "أحسنت! فتحت المستوى التالي" else "حاول مجدداً — النجاح قريب"
    result.won -> "تفوقت على ${result.opponentName} — واصل التقدم"
    else -> "لا بأس — كل سباق يعلمك شيئاً جديداً"
}

/** Companion line under the subtitle; a draw is neither win nor loss. */
internal fun resultCompanionLine(result: RaceResult, companionName: String): String =
    "$companionName: " + when {
        result.draw -> "تعادل عادل — لم يتفوق أحد!"
        result.won -> "فوز مستحق!"
        else -> "المحاولة القادمة أفضل"
    }

@Composable
private fun StatCell(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Black))
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
