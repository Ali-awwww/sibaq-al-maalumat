package com.sibaqalmaalumat.app.ui.team

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sibaqalmaalumat.app.R
import com.sibaqalmaalumat.app.data.local.TeamEntity
import com.sibaqalmaalumat.app.domain.usecase.TeamRules
import com.sibaqalmaalumat.app.ui.theme.SibaqColors

/**
 * Teams (SPEC §4.12, §2.2-ج): my team (name + one of 8 avatars) and
 * battles against the three FIXED rival teams. The screen says plainly
 * that rivals are a training simulation — real teams + chat are LATER.
 *
 * The team card itself carries «تعديل» and «مغادرة» (Konan 2026-12-16):
 * editing reuses the creation form prefilled with the current name/avatar
 * and keeps the current team code; leaving (after a clear confirmation)
 * returns to the creation form. No new screen.
 */
@Composable
fun TeamScreen(
    team: TeamEntity?,
    onCreateTeam: (String, String) -> Unit,
    onUpdateTeam: (String, String) -> Unit,
    onLeaveTeam: () -> Unit,
    onBattle: (TeamRules.RivalTeam) -> Unit,
    onBack: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var avatar by remember { mutableStateOf("⭐") }
    var editing by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
    ) {
        com.sibaqalmaalumat.app.ui.components.BackButton(onBack = onBack)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_shield),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp),
            )
            Text(stringResource(R.string.team_title), style = MaterialTheme.typography.displaySmall)
        }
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
            TeamForm(
                name = name,
                avatar = avatar,
                onNameChange = { name = it },
                onAvatarChange = { avatar = it },
                submitLabel = "أنشئ الفريق",
                onSubmit = { onCreateTeam(name, avatar) },
            )
        } else {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("${team.avatarId} ${team.name}", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Black))
                    Text("رمز الفريق: ${team.code}", style = MaterialTheme.typography.bodyMedium)
                    if (!editing) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    name = team.name
                                    avatar = team.avatarId
                                    editing = true
                                },
                                modifier = Modifier.weight(1f).height(48.dp),
                            ) {
                                Text("تعديل", style = MaterialTheme.typography.labelLarge)
                            }
                            OutlinedButton(
                                onClick = { confirmLeave = true },
                                modifier = Modifier.weight(1f).height(48.dp),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = MaterialTheme.colorScheme.error,
                                ),
                            ) {
                                Text("مغادرة", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            }
            if (editing) {
                Spacer(modifier = Modifier.height(12.dp))
                Text("عدّل فريقك (يبقى رمز الفريق كما هو):", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(8.dp))
                TeamForm(
                    name = name,
                    avatar = avatar,
                    onNameChange = { name = it },
                    onAvatarChange = { avatar = it },
                    submitLabel = "حفظ التعديل",
                    onSubmit = {
                        onUpdateTeam(name, avatar)
                        editing = false
                    },
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { editing = false },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) {
                    Text("إلغاء التعديل", style = MaterialTheme.typography.labelLarge)
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_shield),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
                Text(stringResource(R.string.team_challenge_title), style = MaterialTheme.typography.titleLarge)
            }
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

    if (confirmLeave && team != null) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text("مغادرة الفريق؟") },
            text = {
                Text("سيُحذف فريق «${team.name}» ورمزه ${team.code} من جهازك، وستعود إلى إنشاء فريق جديد. لا يمكن التراجع.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmLeave = false
                        editing = false
                        onLeaveTeam()
                    },
                ) {
                    Text("مغادرة", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmLeave = false }) {
                    Text("إلغاء")
                }
            },
        )
    }
}

/** The one team form (name + one of 8 avatars), shared by create and edit. */
@Composable
private fun TeamForm(
    name: String,
    avatar: String,
    onNameChange: (String) -> Unit,
    onAvatarChange: (String) -> Unit,
    submitLabel: String,
    onSubmit: () -> Unit,
) {
    val avatars = listOf("⭐", "🌙", "🕌", "📖", "⚔️", "🛡️", "🦅", "🌟")
    OutlinedTextField(
        value = name,
        onValueChange = { onNameChange(it.take(30)) },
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
                onClick = { onAvatarChange(a) },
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
        onClick = onSubmit,
        enabled = name.isNotBlank(),
        modifier = Modifier.fillMaxWidth().height(52.dp),
        colors = ButtonDefaults.buttonColors(containerColor = SibaqColors.Gold, contentColor = androidx.compose.ui.graphics.Color(0xFF1A1206)),
    ) {
        Text(submitLabel, style = MaterialTheme.typography.labelLarge)
    }
}
