package com.sibaqalmaalumat.app.ui.hifz

import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sibaqalmaalumat.app.R
import com.sibaqalmaalumat.app.domain.model.HifzType
import com.sibaqalmaalumat.app.ui.theme.SibaqColors

/**
 * Hifz screen (SPEC §3.5): 4 training types + the 12-surah tracker.
 * Training opens the race screen in hifz mode (§4.6).
 */
@Composable
fun HifzScreen(
    viewModel: HifzViewModel,
    onTrain: (HifzType?, Int) -> Unit,
    onBack: () -> Unit,
    /** Remembered match-length pick + its persistence. */
    questionCount: Int = com.sibaqalmaalumat.app.domain.usecase.MatchLength.DEFAULT,
    onSelectQuestionCount: (Int) -> Unit = {},
) {
    val ui by viewModel.ui.collectAsState()
    var selectedCount by androidx.compose.runtime.remember(questionCount) {
        androidx.compose.runtime.mutableStateOf(questionCount)
    }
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
            Text("اختبر حفظك — 4 أنواع تدريب", style = MaterialTheme.typography.titleLarge)
        }
        Spacer(modifier = Modifier.height(12.dp))
        com.sibaqalmaalumat.app.ui.components.QuestionCountPicker(
            selectedCount = selectedCount,
            onSelectCount = { n ->
                selectedCount = n
                onSelectQuestionCount(n)
            },
        )
        Spacer(modifier = Modifier.height(6.dp))
        // The hifz bank holds 20 questions (5 per type) today: say so
        // plainly instead of promising a length a type cannot fill.
        Text(
            "المتاح حالياً: 20 سؤال حفظ — 5 في كل نوع، والتدريب الشامل يملأ اختيارك كاملاً.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(12.dp))
        Button(
            onClick = { onTrain(null, selectedCount) },
            modifier = Modifier.fillMaxWidth().height(56.dp),
            colors = ButtonDefaults.buttonColors(containerColor = SibaqColors.Gold, contentColor = androidx.compose.ui.graphics.Color(0xFF1A1206)),
            shape = RoundedCornerShape(14.dp),
        ) {
            Text("تدريب شامل — $selectedCount أسئلة ←", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Black))
        }
        Spacer(modifier = Modifier.height(14.dp))
        HifzType.entries.forEach { type ->
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .clickable { onTrain(type, selectedCount) },
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(type.labelAr, style = MaterialTheme.typography.titleMedium)
                    // One type holds 5 questions today; show the
                    // number the race will actually deal.
                    Text(
                        "${minOf(selectedCount, 5)} أسئلة",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
        Text("تتبع الحفظ", style = MaterialTheme.typography.titleLarge)
        Text(
            "حفظت ${ui.memorized.size} من 12",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            HIFZ_TRACKER_SURAH_NAMES.chunked(2).forEachIndexed { rowIndex, row ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEachIndexed { colIndex, name ->
                        val surahId = rowIndex * 2 + colIndex + 1
                        val done = surahId in ui.memorized
                        Card(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .toggleable(
                                    value = done,
                                    role = androidx.compose.ui.semantics.Role.Checkbox,
                                    onValueChange = { viewModel.toggleSurah(surahId) },
                                )
                                .semantics { contentDescription = "سورة $name" },
                            colors = CardDefaults.cardColors(
                                containerColor = if (done) SibaqColors.Accent.copy(alpha = 0.18f)
                                else MaterialTheme.colorScheme.surface,
                            ),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                            ) {
                                Text(name, style = MaterialTheme.typography.titleMedium)
                                if (done) {
                                    Row(
                                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_check),
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.secondary,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Text(
                                            stringResource(R.string.hifz_saved),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.secondary,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (row.size == 1) Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}
