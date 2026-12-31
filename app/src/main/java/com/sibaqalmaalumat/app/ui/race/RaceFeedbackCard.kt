package com.sibaqalmaalumat.app.ui.race

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.sibaqalmaalumat.app.R
import com.sibaqalmaalumat.app.domain.model.AnswerRecord
import com.sibaqalmaalumat.app.domain.model.Power
import com.sibaqalmaalumat.app.domain.model.Question
import com.sibaqalmaalumat.app.domain.model.QuestionType
import com.sibaqalmaalumat.app.domain.usecase.AntiCheatRules
import com.sibaqalmaalumat.app.domain.usecase.PowerRules
import com.sibaqalmaalumat.app.ui.theme.SibaqColors

/**
 * Animated explanation card shown after answering, plus a subtle hint when
 * auto-advance is disabled in Settings.
 */
@Composable
internal fun RaceFeedbackCard(
    visible: Boolean,
    lastAnswer: AnswerRecord?,
    question: Question,
    english: Boolean,
    companionName: String,
    waitingForOpponent: Boolean,
    autoAdvance: Boolean,
    onNext: () -> Unit,
) {
    AnimatedVisibility(
        visible = visible && lastAnswer != null,
        enter = fadeIn(tween(220)) + expandVertically(
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioLowBouncy,
                stiffness = Spring.StiffnessMediumLow,
            ),
        ),
        exit = fadeOut(tween(120)) + shrinkVertically(),
    ) {
        lastAnswer?.let { answerRecord ->
            Column {
                Spacer(modifier = Modifier.height(12.dp))
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = if (answerRecord.correct) SibaqColors.Accent.copy(alpha = 0.14f)
                        else SibaqColors.Red.copy(alpha = 0.12f),
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                painter = painterResource(
                                    if (answerRecord.correct) R.drawable.ic_check else R.drawable.ic_close,
                                ),
                                contentDescription = null,
                                tint = if (answerRecord.correct) MaterialTheme.colorScheme.secondary else SibaqColors.Red,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = if (answerRecord.correct) {
                                    stringResource(R.string.race_answer_correct, answerRecord.points)
                                } else {
                                    stringResource(R.string.race_answer_wrong, correctAnswerText(question, english))
                                },
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                        if (answerRecord.tooFast) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = AntiCheatRules.FLAGGED_LABEL_AR,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = question.displayExplanation(english),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = stringResource(R.string.label_source, question.source),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = stringResource(
                                if (answerRecord.correct) R.string.race_companion_correct
                                else R.string.race_companion_wrong,
                                companionName,
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        if (!autoAdvance && !waitingForOpponent) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = stringResource(R.string.race_manual_next_hint),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        if (!waitingForOpponent) {
                            Button(
                                onClick = onNext,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("race_next_question_button"),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = SibaqColors.Gold,
                                    contentColor = Color(0xFF1A1206),
                                ),
                            ) {
                                Text(
                                    text = stringResource(R.string.race_next_question),
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Row of power-up buttons displayed while the current question is unanswered. */
@Composable
internal fun PowerButtonsRow(
    visible: Boolean,
    powersLeft: Set<Power>,
    question: Question,
    questionBonusSeconds: Int,
    onUsePower: (Power) -> Unit,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(150)),
        exit = fadeOut(tween(120)),
    ) {
        Column {
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PowerButton(
                    iconRes = R.drawable.ic_skip_next,
                    label = stringResource(R.string.race_power_skip),
                    enabled = Power.SKIP in powersLeft,
                    modifier = Modifier.weight(1f).testTag("power_skip_button"),
                ) {
                    onUsePower(Power.SKIP)
                }
                val removeTwoApplicable = PowerRules.canRemoveTwo(question)
                PowerButton(
                    iconRes = R.drawable.ic_content_cut,
                    label = stringResource(R.string.race_power_remove_two),
                    enabled = Power.REMOVE_TWO in powersLeft && removeTwoApplicable,
                    modifier = Modifier.weight(1f).testTag("power_remove_two_button"),
                ) {
                    onUsePower(Power.REMOVE_TWO)
                }
                PowerButton(
                    iconRes = R.drawable.ic_add_time,
                    label = stringResource(R.string.race_power_extra_time),
                    enabled = Power.EXTRA_TIME in powersLeft,
                    modifier = Modifier.weight(1f).testTag("power_extra_time_button"),
                ) {
                    onUsePower(Power.EXTRA_TIME)
                }
            }
            if (Power.REMOVE_TWO in powersLeft && !PowerRules.canRemoveTwo(question)) {
                Text(
                    text = stringResource(R.string.race_remove_two_hint),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            if (questionBonusSeconds > 0) {
                Text(
                    text = stringResource(R.string.race_bonus_seconds, questionBonusSeconds),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            Text(
                text = stringResource(R.string.race_speed_hint),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

@Composable
private fun PowerButton(
    @DrawableRes iconRes: Int,
    label: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(48.dp),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false)
    }
}

private fun correctAnswerText(question: Question, english: Boolean): String {
    return when (question.type) {
        QuestionType.ORDER -> question.displayCorrectOrder(english).joinToString(" ← ")
        else -> {
            val idx = question.correctIndex ?: return ""
            question.displayOptions(english).getOrNull(idx) ?: ""
        }
    }
}
