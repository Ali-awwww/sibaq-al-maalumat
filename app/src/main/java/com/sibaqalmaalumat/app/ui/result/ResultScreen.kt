package com.sibaqalmaalumat.app.ui.result

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sibaqalmaalumat.app.domain.model.RaceMode
import com.sibaqalmaalumat.app.domain.model.RaceResult
import com.sibaqalmaalumat.app.ui.theme.SibaqColors

/**
 * Result screen (SPEC §3.3): trophy + title, count-up score, stats, and the
 * REMATCH button as the biggest button on the screen (§2.7-ج), then answer
 * review, share, and mode buttons.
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
    /** Async result: share a ghost-challenge link (score only, no answers). */
    onShareGhost: (() -> Unit)? = null,
    /** Tournament: next round button (SPEC §4.7). */
    onNextRound: (() -> Unit)? = null,
    /** Tournament end note, e.g. champion title line. */
    endNote: String? = null,
    /** Review answers in the player's language. */
    english: Boolean = false,
) {
    var showReview by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            when {
                result.won -> "🏆"
                result.draw -> "⚖️"
                else -> "🏁"
            },
            style = MaterialTheme.typography.displayLarge,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = when {
                result.draw -> "تعادل!"
                result.mode == RaceMode.CAMPAIGN && result.won -> "مستوى مكتمل!"
                result.won -> "انتصار ذهبي"
                result.mode == RaceMode.SURVIVAL -> "انتهى البقاء"
                result.mode == RaceMode.TIME_TRIAL_60 || result.mode == RaceMode.TIME_TRIAL_120 -> "انتهى الوقت"
                else -> "محاولة طيبة"
            },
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
                text = "إنجاز جديد: " + result.newAchievements.joinToString("، ") { "${it.emoji} ${it.labelAr}" },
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
            Column(modifier = Modifier.padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("النقاط", style = MaterialTheme.typography.labelLarge)
                Text(
                    text = "أنت ${result.playerScore} · ${result.opponentName} ${result.opponentScore}",
                    style = MaterialTheme.typography.displayMedium,
                )
                Text(
                    text = "كسبت ${result.xpEarned} نقطة خبرة",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.secondary,
                )
                if (result.stars > 0) {
                    Text(
                        text = "⭐".repeat(result.stars),
                        style = MaterialTheme.typography.headlineMedium,
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "نقاطك: إجابة صحيحة قبل الخصم 10 نقاط، وبعده 5. قدراتك في كل سباق: تخطٍّ، حذف خيارين، ووقت إضافي.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    StatCell(label = "صحيح", value = "${result.correct} من ${result.total}")
                    StatCell(label = "الدقة", value = "${(result.accuracy * 100).toInt()}%")
                    StatCell(label = "متوسط الوقت", value = "${result.averageAnswerTimeMs / 1000} ث")
                }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        // Rematch: the biggest button on the screen (SPEC §2.7-ج), only
        // where replaying the same mode is honest.
        if (result.mode in setOf(
                RaceMode.TRAINING, RaceMode.SURVIVAL,
                RaceMode.TIME_TRIAL_60, RaceMode.TIME_TRIAL_120,
                RaceMode.CAMPAIGN,
            )
        ) Button(
            onClick = onRematch,
            modifier = Modifier.fillMaxWidth().height(64.dp),
            colors = ButtonDefaults.buttonColors(containerColor = SibaqColors.Gold, contentColor = androidx.compose.ui.graphics.Color(0xFF1A1206)),
            shape = RoundedCornerShape(16.dp),
        ) {
            Text("↻ إعادة المباراة", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Black))
        }
        Spacer(modifier = Modifier.height(10.dp))
        OutlinedButton(
            onClick = { showReview = !showReview },
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) {
            Text(if (showReview) "إخفاء المراجعة" else "مراجعة الإجابات", style = MaterialTheme.typography.labelLarge)
        }
        Spacer(modifier = Modifier.height(10.dp))
        OutlinedButton(
            onClick = onShare,
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) {
            Text("شارك النتيجة", style = MaterialTheme.typography.labelLarge)
        }
        if (onShareGhost != null) {
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedButton(
                onClick = onShareGhost,
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) {
                Text("⚑ تحدَّ صديقاً برابط الشبح", style = MaterialTheme.typography.labelLarge)
            }
        }
        if (onNextRound != null) {
            Spacer(modifier = Modifier.height(10.dp))
            Button(
                onClick = onNextRound,
                modifier = Modifier.fillMaxWidth().height(56.dp),
                colors = ButtonDefaults.buttonColors(containerColor = SibaqColors.Gold, contentColor = androidx.compose.ui.graphics.Color.Black),
            ) {
                Text("الجولة التالية ←", style = MaterialTheme.typography.labelLarge, color = androidx.compose.ui.graphics.Color.Black)
            }
        }
        if (onNextLevel != null) {
            Spacer(modifier = Modifier.height(10.dp))
            Button(
                onClick = onNextLevel,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                colors = ButtonDefaults.buttonColors(containerColor = SibaqColors.Gold, contentColor = androidx.compose.ui.graphics.Color.Black),
            ) {
                Text("المستوى التالي ←", style = MaterialTheme.typography.labelLarge, color = androidx.compose.ui.graphics.Color.Black)
            }
        }
        if (onCampaignMap != null) {
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedButton(onClick = onCampaignMap, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                Text("خريطة الحملة", style = MaterialTheme.typography.labelLarge)
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        OutlinedButton(onClick = onHome, modifier = Modifier.fillMaxWidth().height(52.dp)) {
            Text("العودة للرئيسية", style = MaterialTheme.typography.labelLarge)
        }

        if (showReview) {
            Spacer(modifier = Modifier.height(16.dp))
            Text("مراجعة الإجابات", style = MaterialTheme.typography.titleLarge)
            Spacer(modifier = Modifier.height(8.dp))
            result.answers.forEachIndexed { index, record ->
                Card(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (record.correct) SibaqColors.Emerald.copy(alpha = 0.10f)
                        else SibaqColors.Red.copy(alpha = 0.08f),
                        // Same translucent-tint trap as the race explanation card:
                        // force the surface text color, never the computed black.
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
                            else -> "انتهى الوقت"
                        }
                        Text(
                            text = "إجابتك: $chosen ${if (record.correct) "✓" else "✗"}",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (!record.correct) {
                            val correctText = when (record.question.type) {
                                com.sibaqalmaalumat.app.domain.model.QuestionType.ORDER ->
                                    record.question.displayCorrectOrder(english).joinToString(" ← ")
                                else -> record.question.displayOptions(english)
                                    .getOrNull(record.question.correctIndex ?: -1) ?: ""
                            }
                            Text("الصحيحة: $correctText", style = MaterialTheme.typography.bodyMedium)
                        }
                        Text(
                            record.question.displayExplanation(english),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            "المصدر: ${record.question.source}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}

/**
 * Subtitle under the result title. A draw (won=false, equal scores in a
 * live race) gets its own branch first — checking [RaceResult.won] alone
 * made a draw read as a loss under the «تعادل!» title.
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
