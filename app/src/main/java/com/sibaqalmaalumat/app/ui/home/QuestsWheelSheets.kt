package com.sibaqalmaalumat.app.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sibaqalmaalumat.app.R
import com.sibaqalmaalumat.app.domain.usecase.QuestRules
import com.sibaqalmaalumat.app.domain.usecase.WheelRules
import com.sibaqalmaalumat.app.ui.theme.SibaqColors

/**
 * Quests + wheel bottom sheets (SPEC §3.1, §3.14). One sheet, one purpose:
 * quests show today's three tasks; the wheel is one spin a day.
 */

@Composable
fun QuestsSheetContent(viewModel: QuestsViewModel, onDismiss: () -> Unit) {
    val rows by viewModel.rows.collectAsState()
    val streakDays by viewModel.streakDays.collectAsState()
    val streakClaimed by viewModel.streakClaimed.collectAsState()
    val claiming by viewModel.claiming.collectAsState()
    val message by viewModel.message.collectAsState()
    Column(modifier = Modifier.fillMaxWidth().padding(20.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_checklist),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp),
            )
            Text(
                stringResource(R.string.quests_title),
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Black),
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            "أكمل مهمة وخذ مكافأتها — تتجدد كل يوم.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(12.dp))
        rows.forEach { row ->
            Card(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ),
                shape = RoundedCornerShape(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(row.quest.labelAr, style = MaterialTheme.typography.titleMedium)
                        Text(
                            "التقدم ${row.progress} من ${row.quest.target}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            "المكافأة ${row.quest.rewardXp} نقطة خبرة",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Button(
                        onClick = { viewModel.claim(row.quest.id) },
                        enabled = row.complete && !row.claimed && row.quest.id !in claiming,
                        modifier = Modifier.height(48.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = SibaqColors.Gold, contentColor = androidx.compose.ui.graphics.Color(0xFF1A1206)),
                    ) {
                        if (row.claimed) {
                            Icon(
                                painter = painterResource(R.drawable.ic_check),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                        }
                        Text(
                            when {
                                row.claimed -> stringResource(R.string.quests_claimed)
                                row.complete -> "خذها"
                                else -> "لم تكتمل"
                            },
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
        }
        // Streak bonus row.
        val bonus = QuestRules.streakBonusXp(streakDays)
        if (bonus > 0) {
            Spacer(modifier = Modifier.height(8.dp))
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = SibaqColors.Gold.copy(alpha = 0.12f),
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ),
                shape = RoundedCornerShape(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_flame),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                stringResource(R.string.quests_streak_bonus_title),
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                        Text(
                            text = when (streakDays) {
                                1 -> "سلسلة يوم واحد"
                                2 -> "سلسلة يومين متتاليين"
                                else -> "سلسلة $streakDays أيام متتالية"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            "المكافأة $bonus نقطة خبرة",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Button(
                        onClick = { viewModel.claimStreakBonus() },
                        enabled = !streakClaimed && "streak-bonus" !in claiming,
                        modifier = Modifier.height(48.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = SibaqColors.Gold, contentColor = androidx.compose.ui.graphics.Color.Black),
                    ) {
                        if (streakClaimed) {
                            Icon(
                                painter = painterResource(R.drawable.ic_check),
                                contentDescription = null,
                                tint = androidx.compose.ui.graphics.Color.Black,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                        }
                        Text(
                            if (streakClaimed) stringResource(R.string.quests_claimed) else "خذها",
                            style = MaterialTheme.typography.labelLarge,
                            color = androidx.compose.ui.graphics.Color.Black,
                        )
                    }
                }
            }
        }
        if (message != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(message!!, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        }
        Spacer(modifier = Modifier.height(12.dp))
        OutlinedButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth().height(48.dp)) {
            Text("إغلاق", style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
fun WheelSheetContent(viewModel: WheelViewModel, onDismiss: () -> Unit) {
    val canSpin by viewModel.canSpin.collectAsState()
    val spun by viewModel.spun.collectAsState()
    val resultText by viewModel.resultText.collectAsState()
    val errorText by viewModel.errorText.collectAsState()
    Column(modifier = Modifier.fillMaxWidth().padding(20.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_wheel),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp),
            )
            Text(
                stringResource(R.string.wheel_title),
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Black),
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            "دورة واحدة كل يوم — الجائزة محددة سلفاً لهذا اليوم.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(12.dp))
        // The six segments, shown plainly (no fake animation).
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            WheelRules.segments().chunked(2).forEach { pair ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    pair.forEach { segment ->
                        val isWon = spun == segment
                        Card(
                            modifier = Modifier.weight(1f),
                            colors = CardDefaults.cardColors(
                                containerColor = if (isWon) SibaqColors.Gold.copy(alpha = 0.25f)
                                else MaterialTheme.colorScheme.surface,
                                contentColor = MaterialTheme.colorScheme.onSurface,
                            ),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Text(
                                segment.labelAr,
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    }
                    if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
        Spacer(modifier = Modifier.height(14.dp))
        if (errorText != null) {
            Text(
                errorText!!,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.error,
            )
            Spacer(modifier = Modifier.height(10.dp))
        }
        if (spun != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_sparkle),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    stringResource(R.string.wheel_prize_today, resultText ?: spun!!.labelAr),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
        }
        Button(
            onClick = { viewModel.spin() },
            enabled = canSpin,
            modifier = Modifier.fillMaxWidth().height(56.dp),
            colors = ButtonDefaults.buttonColors(containerColor = SibaqColors.Gold, contentColor = androidx.compose.ui.graphics.Color(0xFF1A1206)),
        ) {
            Text(if (canSpin) "أدر العجلة" else "دُرت اليوم — عُد غداً", style = MaterialTheme.typography.labelLarge)
        }
        Spacer(modifier = Modifier.height(10.dp))
        OutlinedButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth().height(48.dp)) {
            Text("إغلاق", style = MaterialTheme.typography.labelLarge)
        }
    }
}
