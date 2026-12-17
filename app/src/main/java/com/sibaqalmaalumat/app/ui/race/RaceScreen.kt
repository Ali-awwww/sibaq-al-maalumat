package com.sibaqalmaalumat.app.ui.race

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sibaqalmaalumat.app.domain.model.Bot
import com.sibaqalmaalumat.app.domain.model.HifzType
import com.sibaqalmaalumat.app.domain.model.Power
import com.sibaqalmaalumat.app.domain.model.Question
import com.sibaqalmaalumat.app.domain.model.QuestionType
import com.sibaqalmaalumat.app.domain.model.RaceMode
import com.sibaqalmaalumat.app.domain.selection.Mulberry32
import com.sibaqalmaalumat.app.domain.selection.seededShuffle
import com.sibaqalmaalumat.app.ui.components.RaceTrack
import com.sibaqalmaalumat.app.ui.components.TimerRing
import com.sibaqalmaalumat.app.ui.theme.SibaqColors

/**
 * Race screen (SPEC §3.2, §2.7-أ): one question filling the screen, 4 giant
 * colour-fixed answer buttons, timer ring only, no badges or explanation
 * while the question is showing. Explanation + companion bubble appear
 * only after answering.
 */
@Composable
fun RaceScreen(
    viewModel: RaceViewModel,
    mode: RaceMode,
    level: Int,
    hifzType: HifzType?,
    category: String,
    kidsMode: Boolean,
    english: Boolean,
    companionName: String,
    onFinish: () -> Unit,
    onQuit: () -> Unit,
    opponent: Bot = Bot.SIRAJ,
    /** Picked match length for choosable modes (5/10/15/20). */
    questionCount: Int = com.sibaqalmaalumat.app.domain.usecase.MatchLength.DEFAULT,
) {
    val state by viewModel.state.collectAsState()
    val result by viewModel.result.collectAsState()
    val secondsLeft by viewModel.secondsLeft.collectAsState()
    val modeSecondsLeft by viewModel.modeSecondsLeft.collectAsState()
    val pickedOrder by viewModel.pickedOrder.collectAsState()
    val reportedIds by viewModel.reportedQuestionIds.collectAsState()

    // Quitting must actually end the race (Vegeta v1.0.14): navigating
    // away alone left the live state in the shared ViewModel, so the
    // next mode resumed the abandoned race instead of starting.
    val quitRace = {
        viewModel.quit()
        viewModel.reset()
        onQuit()
    }
    // System back must end the race too, not just pop the screen.
    BackHandler { quitRace() }
    LaunchedEffect(mode, level, category) {
        // Start when there is no live race, after a finished race, or
        // when the live race is a different mode than the one requested
        // (an abandoned race must never hijack a new mode). A pre-started
        // race of the requested mode (online/async/ghost, screenshot
        // tests) is kept as-is.
        val current = viewModel.state.value
        if (shouldStartRace(current?.mode, current?.finished ?: true, mode)) {
            viewModel.reset()
            viewModel.start(mode, level, hifzType, category, kidsMode, opponent, questionCount)
        }
    }
    LaunchedEffect(result) {
        if (result != null) onFinish()
    }

    val s = state
    if (s == null) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            Spacer(modifier = Modifier.height(16.dp))
            Text("جارٍ تجهيز السباق…", style = MaterialTheme.typography.bodyLarge)
            Spacer(modifier = Modifier.height(16.dp))
            OutlinedButton(onClick = quitRace, modifier = Modifier.height(48.dp)) {
                Text("رجوع", style = MaterialTheme.typography.labelLarge)
            }
        }
        return
    }
    val question = s.currentQuestion
    if (question == null) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text("لا توجد أسئلة متاحة لهذا النمط", style = MaterialTheme.typography.bodyLarge)
            Spacer(modifier = Modifier.height(16.dp))
            Button(
                onClick = quitRace,
                modifier = Modifier.height(52.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = SibaqColors.Gold,
                    contentColor = Color(0xFF1A1206),
                ),
            ) {
                Text("العودة", style = MaterialTheme.typography.labelLarge)
            }
        }
        return
    }

    // Answer order shuffled per race (seeded by race start + question):
    // seeding by question id alone put the correct answer in the same
    // position every time the question appeared, so positions could be
    // memorised instead of answers learned.
    val displayOptions = remember(question.id, english, s.raceStartedAtMs, s.questionIndex) {
        // ORDER pool = the options in the player's language (English options
        // are parallel to Arabic), shuffled; the check accepts either order.
        seededShuffle(
            question.displayOptions(english),
            Mulberry32(question.id * 31 + (s.raceStartedAtMs % Int.MAX_VALUE).toInt() + s.questionIndex),
        )
    }
    // The current question is answered once an answer record exists for it.
    val answered = s.answers.size > s.questionIndex
    val lastAnswer = if (answered) s.answers.lastOrNull() else null

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        // Top row: quit | question counter | streak + completed.
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(
                onClick = quitRace,
                modifier = Modifier.height(48.dp).semantics { contentDescription = "إنهاء السباق" },
            ) {
                Text("✕ إنهاء", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(
                text = when (s.mode) {
                    RaceMode.SURVIVAL -> "السلسلة ${s.streak} 🔥"
                    RaceMode.TIME_TRIAL_60, RaceMode.TIME_TRIAL_120 -> "صحيح ${s.answers.count { it.correct }}"
                    else -> "السؤال ${s.questionIndex + 1} من ${s.totalQuestions}"
                },
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = "🔥 ${s.streak}",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Live race track.
        RaceTrack(
            playerProgress = if (s.totalQuestions > 0) s.answers.count { it.correct }.toFloat() / s.totalQuestions else 0f,
            opponentProgress = if (s.totalQuestions > 0) {
                (s.opponentScore / 10).toFloat() / s.totalQuestions
            } else {
                0f
            },
            playerName = "أنت",
            opponentName = s.opponentName,
            opponentIsTarget = s.mode == RaceMode.CAMPAIGN,
        )

        Spacer(modifier = Modifier.height(12.dp))

        // Timer row: ring + mode clock (time trial only) + kids banner.
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TimerRing(secondsLeft = secondsLeft, totalSeconds = s.effectiveQuestionSeconds)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (modeSecondsLeft != null) {
                    Text(
                        text = "⏱ ${modeSecondsLeft}s",
                        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Black),
                        color = if ((modeSecondsLeft ?: 99) <= 10) SibaqColors.Red else MaterialTheme.colorScheme.onSurface,
                    )
                }
                if (kidsMode) {
                    Text("🎈 وضع الأطفال", style = MaterialTheme.typography.labelMedium)
                }
            }
            Text(
                text = "صحيح ${s.answers.count { it.correct }} من ${s.totalQuestions}",
                style = MaterialTheme.typography.titleMedium,
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        // One banner at a time (SPEC §3.2): waiting, tiebreak, kids mode.
        if (s.waitingForOpponent) {
            Text(
                "أنهيت أسئلتك — بانتظار إجابة ${s.opponentName} الأخيرة…",
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Black),
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(8.dp))
        } else if (s.tiebreakActive) {
            Text(
                "⚡ سؤال فاصل — من يجيب صحيحاً وحده يفوز",
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Black),
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(8.dp))
        }

        // Question card.
        QuestionCard(
            question = question,
            english = english,
            answered = answered,
            lastAnswer = lastAnswer,
            displayOptions = displayOptions,
            pickedOrder = pickedOrder,
            removedOptionIndices = s.removedOptionIndices,
            onAnswer = { viewModel.answer(it) },
            onToggleOrder = { viewModel.toggleOrderOption(it) },
            onConfirmOrder = { viewModel.confirmOrder() },
            reported = question.id in reportedIds,
            onReport = { reason -> viewModel.reportCurrentQuestion(reason) },
        )

        if (answered && lastAnswer != null) {
            Spacer(modifier = Modifier.height(12.dp))
            // Explanation card (only after answering, SPEC §2.7-أ).
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = if (lastAnswer.correct) SibaqColors.Emerald.copy(alpha = 0.14f)
                    else SibaqColors.Red.copy(alpha = 0.12f),
                    // Translucent tint: contentColorFor() would pick black for
                    // emerald; the card is dark, so force the surface text color.
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ),
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = if (lastAnswer.correct) "✓ إجابة صحيحة! كسبت ${lastAnswer.points} نقاط" else "✗ الإجابة الصحيحة: ${correctAnswerText(question, english)}",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    if (lastAnswer.tooFast) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = com.sibaqalmaalumat.app.domain.usecase.AntiCheatRules.FLAGGED_LABEL_AR,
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
                        text = "المصدر: ${question.source}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    // Companion bubble.
                    Text(
                        text = "$companionName: ${if (lastAnswer.correct) "أحسنت! واصل التقدم" else "لا بأس، تعلمت شيئاً جديداً"}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    if (!s.waitingForOpponent) Button(
                        onClick = { viewModel.nextEarly() },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = SibaqColors.Gold, contentColor = androidx.compose.ui.graphics.Color(0xFF1A1206)),
                    ) {
                        Text("السؤال التالي ←", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }

        if (!answered) {
            Spacer(modifier = Modifier.height(12.dp))
            // Powers footer (once per race, SPEC §4.1).
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PowerButton(icon = Power.SKIP.emoji, label = "تخطّ", enabled = Power.SKIP in s.powersLeft, modifier = Modifier.weight(1f)) {
                    viewModel.usePower(Power.SKIP)
                }
                // Remove-two is disabled (not consumed) on ORDER and
                // صح/خطأ questions, where it cannot apply.
                val removeTwoApplicable =
                    com.sibaqalmaalumat.app.domain.usecase.PowerRules.canRemoveTwo(question)
                PowerButton(
                    icon = Power.REMOVE_TWO.emoji,
                    label = "احذف خيارين",
                    enabled = Power.REMOVE_TWO in s.powersLeft && removeTwoApplicable,
                    modifier = Modifier.weight(1f),
                ) {
                    viewModel.usePower(Power.REMOVE_TWO)
                }
                PowerButton(
                    icon = Power.EXTRA_TIME.emoji,
                    label = "وقت إضافي",
                    enabled = Power.EXTRA_TIME in s.powersLeft,
                    modifier = Modifier.weight(1f),
                ) {
                    viewModel.usePower(Power.EXTRA_TIME)
                }
            }
            if (Power.REMOVE_TWO in s.powersLeft &&
                !com.sibaqalmaalumat.app.domain.usecase.PowerRules.canRemoveTwo(question)
            ) {
                Text(
                    "حذف خيارين لا ينطبق على أسئلة الترتيب وصح/خطأ — لن يُستهلك هنا",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            if (s.questionBonusSeconds > 0) {
                Text(
                    "وقت إضافي: +${s.questionBonusSeconds} ثوانٍ لهذا السؤال",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            Text(
                "أجب قبل الخصم لتحصل على 10 نقاط بدلاً من 5",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun PowerButton(
    icon: String,
    label: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    // Icon and label are separate single-line texts (text-wrap-guard):
    // one combined string let an emoji variation selector break the label
    // onto a second line under its icon.
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(48.dp),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
    ) {
        Text(icon, style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false)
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

@Composable
private fun QuestionCard(
    question: Question,
    english: Boolean,
    answered: Boolean,
    lastAnswer: com.sibaqalmaalumat.app.domain.model.AnswerRecord?,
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
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip(text = question.category)
                Chip(text = question.difficulty.labelAr)
                Chip(
                    text = when (question.type) {
                        QuestionType.MCQ -> "اختيار من متعدد"
                        QuestionType.BOOLEAN -> "صح / خطأ"
                        QuestionType.ORDER -> "رتّب"
                        QuestionType.COMPLETE -> "أكمل"
                    },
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
                // Tap-to-order pool + confirm button.
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    displayOptions.forEach { option ->
                        val pickedIndex = pickedOrder.indexOf(option)
                        val chosen = pickedIndex >= 0
                        val correctOrder = question.displayCorrectOrder(english)
                        val bg = when {
                            answered && chosen && correctOrder.getOrNull(pickedIndex) == option -> SibaqColors.EmeraldDeep
                            answered && chosen -> Color(0xFFB3261E)
                            chosen -> SibaqColors.Gold
                            else -> MaterialTheme.colorScheme.surfaceVariant
                        }
                        // White on the unchosen surfaceVariant was invisible
                        // in the light theme; gold needs black text.
                        val fg = when {
                            chosen && !answered -> Color(0xFF1A1206)
                            answered && chosen -> Color.White
                            else -> MaterialTheme.colorScheme.onSurface
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(bg)
                                .then(
                                    if (!answered) {
                                        Modifier.clickable { onToggleOrder(option) }
                                    } else {
                                        Modifier
                                    },
                                )
                                .semantics {
                                    contentDescription =
                                        "خيار الترتيب: $option" +
                                        if (chosen) "، اخترته رقم ${pickedIndex + 1}" else ""
                                },
                        ) {
                            Row(
                                modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = if (chosen) "${pickedIndex + 1}. " else "",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = fg,
                                )
                                Text(option, style = MaterialTheme.typography.titleMedium, color = fg)
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = onConfirmOrder,
                    enabled = !answered && pickedOrder.size == displayOptions.size,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = SibaqColors.Gold, contentColor = androidx.compose.ui.graphics.Color(0xFF1A1206)),
                ) {
                    Text("تأكيد الترتيب", style = MaterialTheme.typography.labelLarge)
                }
            } else {
                // 2x2 grid of giant colour-fixed answers (Kahoot-style, SPEC §2.7-أ).
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    displayOptions.chunked(2).forEach { row ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            row.forEach { option ->
                                val originalIndex = question.displayOptions(english).indexOf(option)
                                val isCorrect = originalIndex == question.correctIndex
                                val isChosen = lastAnswer?.chosenIndex == originalIndex
                                val isRemoved = originalIndex in removedOptionIndices
                                val bg = when {
                                    isRemoved -> MaterialTheme.colorScheme.surfaceVariant
                                    answered && isCorrect -> SibaqColors.AnswerGreen
                                    answered && isChosen -> Color(0xFFB3261E)
                                    else -> SibaqColors.AnswerColors[displayOptions.indexOf(option) % 4]
                                }
                                // White on the yellow answer is 2.38:1.
                                val fg = when {
                                    isRemoved -> MaterialTheme.colorScheme.onSurfaceVariant
                                    bg == SibaqColors.AnswerYellow -> Color(0xFF1A1206)
                                    else -> Color.White
                                }
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 72.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(bg)
                                        .semantics {
                                            contentDescription =
                                                if (isRemoved) "خيار محذوف: $option" else "إجابة: $option"
                                        },
                                ) {
                                    TextButton(
                                        onClick = { if (!answered && !isRemoved) onAnswer(originalIndex) },
                                        enabled = !answered && !isRemoved,
                                        modifier = Modifier.fillMaxSize(),
                                    ) {
                                        Text(
                                            text = option + when {
                                                isRemoved -> " ✂"
                                                answered && isCorrect -> " ✓"
                                                answered && isChosen -> " ✗"
                                                else -> ""
                                            },
                                            textDecoration = if (isRemoved) {
                                                androidx.compose.ui.text.style.TextDecoration.LineThrough
                                            } else {
                                                null
                                            },
                                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                            color = fg,
                                            textAlign = TextAlign.Center,
                                        )
                                    }
                                }
                            }
                            if (row.size == 1) Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            // Report this question: one tap, reason choice, saved on the
            // device at once (no account), sent later when online.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = { showReportDialog = true },
                    enabled = !reported,
                    modifier = Modifier.height(48.dp)
                        .semantics { contentDescription = "أبلغ عن سؤال" },
                ) {
                    Text(
                        text = if (reported) "تم الإبلاغ ✓" else "⚑ أبلغ عن سؤال",
                        style = MaterialTheme.typography.labelLarge,
                        color = if (reported) MaterialTheme.colorScheme.secondary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (reported) {
                    Text(
                        text = "حُفظ بلاغك وسيُرسل عند الاتصال",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (showReportDialog) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { showReportDialog = false },
                    title = { Text("ما مشكلة هذا السؤال؟") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(
                                "wrong_answer" to "الإجابة الصحيحة خاطئة",
                                "unclear" to "الصياغة غير واضحة",
                                "duplicate" to "سؤال مكرر",
                            ).forEach { (reason, label) ->
                                OutlinedButton(
                                    onClick = {
                                        onReport(reason)
                                        showReportDialog = false
                                    },
                                    modifier = Modifier.fillMaxWidth().height(48.dp),
                                ) {
                                    Text(label, style = MaterialTheme.typography.labelLarge)
                                }
                            }
                            Text(
                                "يُحفظ البلاغ على جهازك فوراً، دون حساب، ويُرسل عند الاتصال.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    confirmButton = {},
                    dismissButton = {
                        TextButton(
                            onClick = { showReportDialog = false },
                            modifier = Modifier.height(48.dp),
                        ) {
                            Text("إلغاء")
                        }
                    },
                )
            }
        }
    }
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

/** Whether entering the race screen must deal a fresh race. */
internal fun shouldStartRace(currentMode: RaceMode?, currentFinished: Boolean, requested: RaceMode): Boolean =
    currentMode == null || currentFinished || currentMode != requested
