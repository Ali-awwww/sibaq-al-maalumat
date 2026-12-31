package com.sibaqalmaalumat.app.ui.campaign

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sibaqalmaalumat.app.R
import com.sibaqalmaalumat.app.ui.theme.SibaqColors
import kotlinx.coroutines.launch

/**
 * Campaign map (SPEC §3.4): 5 chapters x 10 levels with clickable Chapter 1-5
 * jump tabs, a visual connecting path rail per chapter, and level nodes showing
 * number, stars (0-3), and question count. Locked levels are not clickable.
 */
@Composable
fun CampaignScreen(
    viewModel: CampaignViewModel,
    onPlayLevel: (Int) -> Unit,
    onBack: () -> Unit,
) {
    val ui by viewModel.ui.collectAsState()
    val scrollState = rememberScrollState()
    val scope = rememberCoroutineScope()
    val chapterOffsets = remember { mutableStateMapOf<Int, Int>() }
    val defaultChapter = ((ui.unlockedLevel - 1) / 10 + 1).coerceIn(1, 5)
    var activeChapter by remember(defaultChapter) { mutableIntStateOf(defaultChapter) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack, modifier = Modifier.height(48.dp)) {
                Text(
                    "→ ${stringResource(R.string.action_back)}",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.weight(1f))
            Text(stringResource(R.string.campaign_title), style = MaterialTheme.typography.titleLarge)
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            stringResource(R.string.campaign_progress_line, ui.completedCount, ui.unlockedLevel),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(10.dp))
        Button(
            onClick = { onPlayLevel(ui.unlockedLevel) },
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .testTag("campaign_play_current_button"),
            colors = ButtonDefaults.buttonColors(
                containerColor = SibaqColors.Gold,
                contentColor = Color(0xFF1A1206),
            ),
            shape = RoundedCornerShape(14.dp),
        ) {
            Text(
                if (ui.completedCount >= 50) {
                    stringResource(R.string.campaign_play_completed)
                } else {
                    stringResource(R.string.campaign_play_level, ui.unlockedLevel)
                },
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Black),
            )
        }
        Spacer(modifier = Modifier.height(12.dp))

        // Clickable Chapter 1-5 jump tabs.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            (1..5).forEach { chapter ->
                val chapterLevels = ui.levels.filter { it.level in (chapter - 1) * 10 + 1..chapter * 10 }
                val chapterDone = chapterLevels.isNotEmpty() && chapterLevels.all { it.stars > 0 }
                val isSelected = activeChapter == chapter
                val tabCd = stringResource(R.string.cd_campaign_chapter_tab, chapter)
                Surface(
                    onClick = {
                        activeChapter = chapter
                        val targetY = chapterOffsets[chapter]
                        if (targetY != null) {
                            scope.launch { scrollState.animateScrollTo(targetY.coerceAtLeast(0)) }
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    color = if (isSelected) SibaqColors.Gold.copy(alpha = 0.22f)
                    else MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        width = if (isSelected) 1.5.dp else 1.dp,
                        color = if (isSelected) SibaqColors.Gold else MaterialTheme.colorScheme.outlineVariant,
                    ),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("campaign_chapter_tab_$chapter")
                        .semantics { contentDescription = tabCd },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (chapterDone) {
                            Icon(
                                painter = painterResource(R.drawable.ic_check),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        Text(
                            text = stringResource(R.string.campaign_chapter_tab, chapter),
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontWeight = if (isSelected) FontWeight.Black else FontWeight.SemiBold,
                            ),
                            color = if (isSelected) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(14.dp))

        (1..5).forEach { chapter ->
            val chapterLevels = ui.levels.filter { it.level in (chapter - 1) * 10 + 1..chapter * 10 }
            val chapterCompleted = chapterLevels.count { it.stars > 0 }
            val done = chapterLevels.isNotEmpty() && chapterCompleted == chapterLevels.size
            val chapterUnlocked = chapterLevels.any { it.unlocked }
            val railColor = when {
                done -> MaterialTheme.colorScheme.secondary
                chapterUnlocked -> SibaqColors.Gold
                else -> MaterialTheme.colorScheme.outlineVariant
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .onGloballyPositioned { coords ->
                        chapterOffsets[chapter] = coords.positionInParent().y.toInt()
                    },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(12.dp)
                                .clip(CircleShape)
                                .background(railColor),
                        )
                        Text(
                            text = stringResource(R.string.campaign_chapter_title, chapter),
                            style = MaterialTheme.typography.titleLarge,
                        )
                        if (done) {
                            Text(
                                text = "— ${stringResource(R.string.campaign_chapter_done)}",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                            Icon(
                                painter = painterResource(R.drawable.ic_check),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    Text(
                        text = "$chapterCompleted/${chapterLevels.size}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))

                // Visual vertical connecting path rail beside each chapter's 2-column grid.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .width(12.dp)
                            .fillMaxHeight(),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(2.dp))
                                .background(railColor.copy(alpha = if (chapterUnlocked) 0.65f else 0.35f)),
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        chapterLevels.chunked(2).forEach { row ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                row.forEach { level ->
                                    LevelNode(
                                        level = level,
                                        modifier = Modifier.weight(1f),
                                    ) { onPlayLevel(level.level) }
                                }
                                if (row.size == 1) Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
            }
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
        border = if (level.stars > 0) BorderStroke(1.dp, SibaqColors.Gold.copy(alpha = 0.4f)) else null,
        shape = RoundedCornerShape(14.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!level.unlocked) {
                    Icon(
                        painter = painterResource(R.drawable.ic_lock),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                }
                Text(
                    text = "${level.level}",
                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Black),
                )
            }
            if (level.stars > 0) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    repeat(level.stars) {
                        Icon(
                            painter = painterResource(R.drawable.ic_star),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            } else {
                Text(
                    text = stringResource(R.string.campaign_no_stars),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = if (level.unlocked) {
                    stringResource(R.string.campaign_level_questions, level.questionCount)
                } else {
                    stringResource(R.string.campaign_unlock_prev)
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
