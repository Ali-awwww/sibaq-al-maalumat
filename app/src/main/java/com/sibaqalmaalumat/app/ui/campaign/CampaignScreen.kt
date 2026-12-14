package com.sibaqalmaalumat.app.ui.campaign

import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sibaqalmaalumat.app.ui.theme.SibaqColors

/**
 * Campaign map (SPEC §3.4): 5 chapters x 10 levels, each node with its
 * number, stars (0-3) and question count. A locked level is not clickable.
 */
@Composable
fun CampaignScreen(
    viewModel: CampaignViewModel,
    onPlayLevel: (Int) -> Unit,
    onBack: () -> Unit,
) {
    val ui by viewModel.ui.collectAsState()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack, modifier = Modifier.height(48.dp)) {
                Text("→ رجوع", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(modifier = Modifier.weight(1f))
            Text("الحملة الفردية — 50 مستوى", style = MaterialTheme.typography.titleLarge)
        }
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            "أنجزت ${ui.completedCount} من 50 مستوى · المستوى المتاح الآن: ${ui.unlockedLevel}",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(12.dp))
        Button(
            onClick = { onPlayLevel(ui.unlockedLevel) },
            modifier = Modifier.fillMaxWidth().height(56.dp),
            colors = ButtonDefaults.buttonColors(containerColor = SibaqColors.Gold, contentColor = androidx.compose.ui.graphics.Color(0xFF1A1206)),
            shape = RoundedCornerShape(14.dp),
        ) {
            Text(
                if (ui.completedCount >= 50) {
                    "أكملت الحملة — أعد لعب المستوى 50"
                } else {
                    "العب المستوى ${ui.unlockedLevel} ←"
                },
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Black),
            )
        }
        Spacer(modifier = Modifier.height(16.dp))

        (1..5).forEach { chapter ->
            val chapterLevels = ui.levels.filter { it.level in (chapter - 1) * 10 + 1..chapter * 10 }
            val done = chapterLevels.all { it.stars > 0 }
            Text(
                text = "الفصل $chapter" + if (done) " — مكتمل ✓" else "",
                style = MaterialTheme.typography.titleLarge,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                chapterLevels.chunked(2).forEach { row ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { level ->
                            LevelNode(level = level, modifier = Modifier.weight(1f)) { onPlayLevel(level.level) }
                        }
                        if (row.size == 1) Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun LevelNode(level: CampaignLevelUi, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Card(
        modifier = modifier
            .clickable(enabled = level.unlocked, onClick = onClick)
            .semantics {
                contentDescription = if (level.unlocked) {
                    "المستوى ${level.level}، ${level.stars} نجوم، ${level.questionCount} أسئلة"
                } else {
                    "المستوى ${level.level} مقفل — أكمل المستوى السابق أولاً"
                }
            },
        colors = CardDefaults.cardColors(
            containerColor = if (level.unlocked) MaterialTheme.colorScheme.surface
            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        ),
        shape = RoundedCornerShape(14.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = if (level.unlocked) "${level.level}" else "🔒 ${level.level}",
                style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Black),
            )
            Text(
                text = if (level.stars > 0) "⭐".repeat(level.stars) else "بلا نجوم",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = if (level.unlocked) "${level.questionCount} أسئلة" else "أكمل السابق أولاً",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
