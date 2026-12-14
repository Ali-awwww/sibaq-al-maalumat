package com.sibaqalmaalumat.app.ui.team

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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sibaqalmaalumat.app.data.local.TeamEntity
import com.sibaqalmaalumat.app.domain.usecase.TeamRules
import com.sibaqalmaalumat.app.ui.theme.SibaqColors

/**
 * Teams (SPEC §4.12, §2.2-ج): my team (name + one of 8 avatars) and
 * battles against the three FIXED rival teams. The screen says plainly
 * that rivals are a training simulation — real teams + chat are LATER.
 */
@Composable
fun TeamScreen(
    team: TeamEntity?,
    onCreateTeam: (String, String) -> Unit,
    onBattle: (TeamRules.RivalTeam) -> Unit,
    onBack: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var avatar by remember { mutableStateOf("⭐") }
    val avatars = listOf("⭐", "🌙", "🕌", "📖", "⚔️", "🛡️", "🦅", "🌟")

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
    ) {
        com.sibaqalmaalumat.app.ui.components.BackButton(onBack = onBack)
        Text("⚔️ فريقي", style = MaterialTheme.typography.displaySmall)
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            "معركة فريق = سباق ضد بوت يلعب فيه فريقك ضد فريق محاكاة للتدريب.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(12.dp))
        if (team == null) {
            Text("أنشئ فريقك (اسم + أيقونة):", style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(30) },
                label = { Text("اسم الفريق") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            Spacer(modifier = Modifier.height(8.dp))
            androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                avatars.forEach { a ->
                    OutlinedButton(
                        onClick = { avatar = a },
                        modifier = Modifier.height(48.dp).semantics {
                            contentDescription = "أيقونة الفريق $a"
                            stateDescription = if (a == avatar) "مختارة" else "غير مختارة"
                        },
                        colors = if (a == avatar) ButtonDefaults.outlinedButtonColors(containerColor = SibaqColors.Gold.copy(alpha = 0.25f)) else ButtonDefaults.outlinedButtonColors(),
                    ) { Text(a, style = MaterialTheme.typography.titleLarge) }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            Button(
                onClick = { onCreateTeam(name, avatar) },
                enabled = name.isNotBlank(),
                modifier = Modifier.fillMaxWidth().height(52.dp),
                colors = ButtonDefaults.buttonColors(containerColor = SibaqColors.Gold, contentColor = androidx.compose.ui.graphics.Color(0xFF1A1206)),
            ) {
                Text("أنشئ الفريق", style = MaterialTheme.typography.labelLarge)
            }
        } else {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("${team.avatarId} ${team.name}", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Black))
                    Text("رمز الفريق: ${team.code}", style = MaterialTheme.typography.bodyMedium)
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
            Text("⚔️ تحدَّ فريقاً محاكاةً للتدريب", style = MaterialTheme.typography.titleLarge)
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                "الفرق المنافسة محاكاة محلية للتدريب — ليست لاعبين حقيقيين. كل إجابة صحيحة تضيف 3 نقاط حليف لفريقك.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(8.dp))
            TeamRules.RIVAL_TEAMS.forEach { rival ->
                Card(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${rival.emoji} ${rival.name}", style = MaterialTheme.typography.titleMedium)
                            Text("فريق محاكاة للتدريب", style = MaterialTheme.typography.bodySmall)
                        }
                        Button(
                            onClick = { onBattle(rival) },
                            modifier = Modifier.height(48.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = SibaqColors.Gold, contentColor = androidx.compose.ui.graphics.Color(0xFF1A1206)),
                        ) {
                            Text("تحدَّ", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
        OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth().height(48.dp)) {
            Text("رجوع", style = MaterialTheme.typography.labelLarge)
        }
    }
}
