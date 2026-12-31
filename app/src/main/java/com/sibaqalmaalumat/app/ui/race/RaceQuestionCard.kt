package com.sibaqalmaalumat.app.ui.race

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.sibaqalmaalumat.app.R
import com.sibaqalmaalumat.app.domain.model.AnswerRecord
import com.sibaqalmaalumat.app.domain.model.Question
import com.sibaqalmaalumat.app.domain.model.QuestionType
import com.sibaqalmaalumat.app.ui.theme.SibaqColors

/**
 * Displays the active question card with either ORDER selection rows or the
 * 2x2 dark violet/gold answer cards (with wrong-answer shake animation) plus
 * the report-question trigger and dialog.
 */
@Composable
internal fun QuestionCard(
    question: Question,
    english: Boolean,
    answered: Boolean,
    lastAnswer: AnswerRecord?,
    displayOptions: List<String>,
    pickedOrder: List<String>,
    removedOptionIndices: Set<Int> = emptySet(),
    onAnswer: (Int) -> Unit,
    onToggleOrder: (String) -> Unit,
    onConfirmOrder: () -> Unit,
    reported: Boolean = false,
    onReport: (String) -> Unit = {},
) {
    var showReportDialog by remember(question.id) { mutableStateOf(false) }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(20.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Chip(text = question.category)
                Chip(text = question.difficulty.labelAr)
                Chip(
                    text = stringResource(
                        when (question.type) {
                            QuestionType.MCQ -> R.string.race_type_mcq
                            QuestionType.BOOLEAN -> R.string.race_type_boolean
                            QuestionType.ORDER -> R.string.race_type_order
                            QuestionType.COMPLETE -> R.string.race_type_complete
                        },
                    ),
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = question.displayQuestion(english),
                style = MaterialTheme.typography.headlineMedium,
                textAlign = TextAlign.Start,
            )
            if (english && question.enQuestion != null) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = question.questionText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.height(14.dp))

            if (question.type == QuestionType.ORDER) {
                OrderOptionsList(
                    question = question,
                    english = english,
                    answered = answered,
                    displayOptions = displayOptions,
                    pickedOrder = pickedOrder,
                    onToggleOrder = onToggleOrder,
                    onConfirmOrder = onConfirmOrder,
                )
            } else {
                ChoiceOptionsGrid(
                    question = question,
                    english = english,
                    answered = answered,
                    lastAnswer = lastAnswer,
                    displayOptions = displayOptions,
                    removedOptionIndices = removedOptionIndices,
                    onAnswer = onAnswer,
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
            val reportLabel = stringResource(R.string.race_report_question)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = { showReportDialog = true },
                    enabled = !reported,
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("report_question_button")
                        .semantics { contentDescription = reportLabel },
                ) {
                    Icon(
                        painter = painterResource(if (reported) R.drawable.ic_check else R.drawable.ic_flag),
                        contentDescription = null,
                        tint = if (reported) MaterialTheme.colorScheme.secondary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (reported) stringResource(R.string.race_reported) else reportLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (reported) MaterialTheme.colorScheme.secondary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (reported) {
                    Text(
                        text = stringResource(R.string.race_report_saved),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (showReportDialog) {
                ReportQuestionDialog(
                    onDismiss = { showReportDialog = false },
                    onReport = { reason ->
                        onReport(reason)
                        showReportDialog = false
                    },
                )
            }
        }
    }
}

@Composable
private fun OrderOptionsList(
    question: Question,
    english: Boolean,
    answered: Boolean,
    displayOptions: List<String>,
    pickedOrder: List<String>,
    onToggleOrder: (String) -> Unit,
    onConfirmOrder: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        displayOptions.forEach { option ->
            val pickedIndex = pickedOrder.indexOf(option)
            val chosen = pickedIndex >= 0
            val correctOrder = question.displayCorrectOrder(english)
            val isOrderCorrect = answered && chosen && correctOrder.getOrNull(pickedIndex) == option
            val isOrderWrong = answered && chosen && !isOrderCorrect
            val shakeOffset = remember(question.id, option) { Animatable(0f) }
            LaunchedEffect(isOrderWrong) {
                if (isOrderWrong) {
                    shakeOffset.snapTo(0f)
                    shakeOffset.animateTo(
                        targetValue = 0f,
                        animationSpec = keyframes {
                            durationMillis = 360
                            -10f at 45
                            10f at 95
                            -7f at 150
                            7f at 205
                            -4f at 260
                            4f at 310
                            0f at 360
                        },
                    )
                }
            }
            val targetBg = when {
                isOrderCorrect -> Color(0xFF14532D)
                isOrderWrong -> Color(0xFF7F1D1D)
                chosen -> SibaqColors.Gold.copy(alpha = 0.2f)
                else -> MaterialTheme.colorScheme.surfaceVariant
            }
            val targetBorder = when {
                isOrderCorrect -> Color(0xFF4ADE80)
                isOrderWrong -> Color(0xFFF87171)
                chosen -> SibaqColors.Gold
                else -> MaterialTheme.colorScheme.outlineVariant
            }
            val bg by animateColorAsState(targetBg, tween(200), label = "order-bg")
            val borderColor by animateColorAsState(targetBorder, tween(200), label = "order-border")
            val contentAlpha by animateFloatAsState(
                targetValue = if (answered && !chosen) 0.48f else 1f,
                animationSpec = tween(220),
                label = "order-alpha",
            )
            val fg = when {
                isOrderCorrect -> Color(0xFFECFDF5)
                isOrderWrong -> Color(0xFFFEF2F2)
                chosen -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.onSurface
            }
            val orderCd = if (chosen) {
                stringResource(R.string.race_cd_order_selected, option, pickedIndex + 1)
            } else {
                stringResource(R.string.race_cd_order_option, option)
            }
            val scale by animateFloatAsState(
                targetValue = if (chosen && !answered) 1.015f else 1f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMedium,
                ),
                label = "order-scale",
            )
            Surface(
                onClick = { if (!answered) onToggleOrder(option) },
                enabled = !answered,
                shape = RoundedCornerShape(14.dp),
                color = bg,
                border = BorderStroke(if (chosen || isOrderCorrect || isOrderWrong) 1.5.dp else 1.dp, borderColor),
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer { translationX = shakeOffset.value }
                    .scale(scale)
                    .alpha(contentAlpha)
                    .heightIn(min = 56.dp)
                    .semantics { contentDescription = orderCd },
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    isOrderCorrect -> Color(0xFF4ADE80).copy(alpha = 0.25f)
                                    isOrderWrong -> Color(0xFFF87171).copy(alpha = 0.25f)
                                    chosen -> SibaqColors.Gold
                                    else -> MaterialTheme.colorScheme.surface
                                },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (chosen) "${pickedIndex + 1}" else "•",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Black),
                            color = if (chosen && !answered) Color(0xFF1A1206) else fg,
                        )
                    }
                    Text(
                        text = option,
                        style = MaterialTheme.typography.titleMedium,
                        color = fg,
                        modifier = Modifier.weight(1f),
                    )
                    if (isOrderCorrect || isOrderWrong) {
                        Icon(
                            painter = painterResource(
                                if (isOrderCorrect) R.drawable.ic_check else R.drawable.ic_close,
                            ),
                            contentDescription = null,
                            tint = fg,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
    Spacer(modifier = Modifier.height(10.dp))
    Button(
        onClick = onConfirmOrder,
        enabled = !answered && pickedOrder.size == displayOptions.size,
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .testTag("confirm_order_button"),
        colors = ButtonDefaults.buttonColors(
            containerColor = SibaqColors.Gold,
            contentColor = Color(0xFF1A1206),
        ),
    ) {
        Text(stringResource(R.string.race_order_confirm), style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun ChoiceOptionsGrid(
    question: Question,
    english: Boolean,
    answered: Boolean,
    lastAnswer: AnswerRecord?,
    displayOptions: List<String>,
    removedOptionIndices: Set<Int>,
    onAnswer: (Int) -> Unit,
) {
    val optionLetters = listOf(
        stringResource(R.string.race_option_letter_a),
        stringResource(R.string.race_option_letter_b),
        stringResource(R.string.race_option_letter_c),
        stringResource(R.string.race_option_letter_d),
    )
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        displayOptions.chunked(2).forEachIndexed { rowIndex, row ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                row.forEachIndexed { colIndex, option ->
                    val displayPosition = rowIndex * 2 + colIndex
                    val isGoldAccent = displayPosition % 2 == 0
                    val letter = optionLetters.getOrElse(displayPosition) { "•" }
                    val originalIndex = question.displayOptions(english).indexOf(option)
                    val isCorrect = originalIndex == question.correctIndex
                    val isChosen = lastAnswer?.chosenIndex == originalIndex
                    val isRemoved = originalIndex in removedOptionIndices
                    val isDimmedAfterAnswer = answered && !isCorrect && !isChosen
                    val shakeOffset = remember(question.id, originalIndex) { Animatable(0f) }

                    LaunchedEffect(answered, isChosen, isCorrect) {
                        if (answered && isChosen && !isCorrect) {
                            shakeOffset.snapTo(0f)
                            shakeOffset.animateTo(
                                targetValue = 0f,
                                animationSpec = keyframes {
                                    durationMillis = 360
                                    -10f at 45
                                    10f at 95
                                    -7f at 150
                                    7f at 205
                                    -4f at 260
                                    4f at 310
                                    0f at 360
                                },
                            )
                        }
                    }

                    val accentColor = if (isGoldAccent) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.secondary
                    }
                    val targetBg = when {
                        isRemoved -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                        answered && isCorrect -> Color(0xFF14532D)
                        answered && isChosen -> Color(0xFF7F1D1D)
                        else -> MaterialTheme.colorScheme.surfaceVariant
                    }
                    val targetBorder = when {
                        isRemoved -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                        answered && isCorrect -> Color(0xFF4ADE80)
                        answered && isChosen -> Color(0xFFF87171)
                        isDimmedAfterAnswer -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                        else -> accentColor.copy(alpha = 0.55f)
                    }
                    val targetAlpha = when {
                        isRemoved -> 0.45f
                        isDimmedAfterAnswer -> 0.42f
                        else -> 1f
                    }
                    val bg by animateColorAsState(targetBg, tween(220), label = "answer-bg")
                    val borderColor by animateColorAsState(targetBorder, tween(220), label = "answer-border")
                    val cardAlpha by animateFloatAsState(targetAlpha, tween(220), label = "answer-alpha")
                    val fg = when {
                        isRemoved -> MaterialTheme.colorScheme.onSurfaceVariant
                        answered && isCorrect -> Color(0xFFECFDF5)
                        answered && isChosen -> Color(0xFFFEF2F2)
                        else -> MaterialTheme.colorScheme.onSurface
                    }
                    val badgeBg = when {
                        isRemoved -> MaterialTheme.colorScheme.surface.copy(alpha = 0.5f)
                        answered && isCorrect -> Color(0xFF4ADE80).copy(alpha = 0.25f)
                        answered && isChosen -> Color(0xFFF87171).copy(alpha = 0.25f)
                        else -> accentColor.copy(alpha = 0.16f)
                    }
                    val badgeFg = when {
                        isRemoved -> MaterialTheme.colorScheme.onSurfaceVariant
                        answered && isCorrect -> Color(0xFF4ADE80)
                        answered && isChosen -> Color(0xFFF87171)
                        else -> accentColor
                    }
                    val targetScale = when {
                        answered && isCorrect -> 1.025f
                        answered && isChosen -> 0.975f
                        isRemoved -> 0.96f
                        else -> 1f
                    }
                    val scale by animateFloatAsState(
                        targetValue = targetScale,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessMedium,
                        ),
                        label = "answer-scale",
                    )
                    val optionCd = if (isRemoved) {
                        stringResource(R.string.race_cd_option_removed, option)
                    } else {
                        stringResource(R.string.race_cd_option, option)
                    }
                    Surface(
                        onClick = { if (!answered && !isRemoved) onAnswer(originalIndex) },
                        enabled = !answered && !isRemoved,
                        shape = RoundedCornerShape(16.dp),
                        color = bg,
                        border = BorderStroke(
                            width = if (answered && (isCorrect || isChosen)) 2.dp else 1.25.dp,
                            color = borderColor,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .heightIn(min = 76.dp)
                            .graphicsLayer { translationX = shakeOffset.value }
                            .scale(scale)
                            .alpha(cardAlpha)
                            .testTag("answer_option_$originalIndex")
                            .semantics { contentDescription = optionCd },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(badgeBg)
                                    .border(
                                        width = 1.dp,
                                        color = badgeFg.copy(alpha = 0.45f),
                                        shape = CircleShape,
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = letter,
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Black),
                                    color = badgeFg,
                                    maxLines = 1,
                                )
                            }
                            Text(
                                text = option,
                                textDecoration = if (isRemoved) TextDecoration.LineThrough else null,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = fg,
                                textAlign = TextAlign.Start,
                                modifier = Modifier.weight(1f),
                            )
                            when {
                                isRemoved -> Icon(
                                    painter = painterResource(R.drawable.ic_content_cut),
                                    contentDescription = null,
                                    tint = fg,
                                    modifier = Modifier.size(16.dp),
                                )
                                answered && isCorrect -> Icon(
                                    painter = painterResource(R.drawable.ic_check),
                                    contentDescription = null,
                                    tint = Color(0xFF4ADE80),
                                    modifier = Modifier.size(18.dp),
                                )
                                answered && isChosen -> Icon(
                                    painter = painterResource(R.drawable.ic_close),
                                    contentDescription = null,
                                    tint = Color(0xFFF87171),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
                if (row.size == 1) Spacer(modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun ReportQuestionDialog(
    onDismiss: () -> Unit,
    onReport: (String) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.race_report_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    "wrong_answer" to stringResource(R.string.race_report_wrong_answer),
                    "unclear" to stringResource(R.string.race_report_unclear),
                    "duplicate" to stringResource(R.string.race_report_duplicate),
                ).forEach { (reason, label) ->
                    OutlinedButton(
                        onClick = { onReport(reason) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                    ) {
                        Text(label, style = MaterialTheme.typography.labelLarge)
                    }
                }
                Text(
                    text = stringResource(R.string.race_report_privacy_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.height(48.dp),
            ) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

@Composable
private fun Chip(text: String) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(text, style = MaterialTheme.typography.labelMedium)
    }
}
