package com.sibaqalmaalumat.app.ui.online

import androidx.compose.foundation.clickable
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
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
import com.sibaqalmaalumat.app.data.remote.Room
import com.sibaqalmaalumat.app.domain.model.LiveSession
import com.sibaqalmaalumat.app.ui.theme.SibaqColors
import kotlinx.coroutines.delay

/**
 * Online bottom sheets (SPEC §3, §4.9, §4.10): random match, friend room,
 * live-room browser. One sheet, one purpose; every online state says
 * plainly what is happening and what to do next.
 */

/** A 1-second ticker counting down from [totalSeconds]. */
@Composable
private fun WaitCountdown(totalSeconds: Int, startedAtMs: Long): Int {
    var left by remember { mutableStateOf(totalSeconds) }
    LaunchedEffect(startedAtMs) {
        while (true) {
            val elapsed = ((System.currentTimeMillis() - startedAtMs) / 1000).toInt()
            left = (totalSeconds - elapsed).coerceAtLeast(0)
            if (left <= 0) break
            delay(1000)
        }
    }
    return left
}

@Composable
fun RandomMatchSheet(
    viewModel: OnlineViewModel,
    onRaceReady: (LiveSession) -> Unit,
    onBotRace: () -> Unit,
    onDismiss: () -> Unit,
) {
    val state by viewModel.randomState.collectAsState()
    Column(modifier = Modifier.fillMaxWidth().padding(20.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_globe),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp),
            )
            Text(
                stringResource(R.string.online_random_title),
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Black),
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        when (val s = state) {
            RandomState.Idle -> {
                Text("مطابقة عشوائية مع لاعب آخر — نفس الأسئلة للطرفين.", style = MaterialTheme.typography.bodyMedium)
                Spacer(modifier = Modifier.height(12.dp))
                Button(
                    onClick = { viewModel.startRandomMatch(onRaceReady) },
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = SibaqColors.Gold, contentColor = androidx.compose.ui.graphics.Color(0xFF1A1206)),
                ) {
                    Text("ابحث عن خصم", style = MaterialTheme.typography.labelLarge)
                }
            }
            RandomState.Searching -> {
                Text("جارٍ البحث عن خصم…", style = MaterialTheme.typography.bodyMedium)
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedButton(onClick = { viewModel.cancelWait(); onDismiss() }, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                    Text("إلغاء", style = MaterialTheme.typography.labelLarge)
                }
            }
            is RandomState.Waiting -> {
                val left = WaitCountdown(60, s.startedAtMs)
                Text("غرفتك جاهزة — بانتظار خصم…", style = MaterialTheme.typography.titleMedium)
                Text("الرمز: ${s.room.code} · بقي $left ثانية", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "يمكنك إغلاق هذه النافذة والتصفح — تظهر نافذة مصغرة بالرمز والعداد.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedButton(onClick = { viewModel.cancelWait(); onDismiss() }, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                    Text("إلغاء الانتظار", style = MaterialTheme.typography.labelLarge)
                }
            }
            RandomState.TimedOut -> {
                Text("لم ينضم أحد خلال 60 ثانية — أُغلقت الغرفة.", style = MaterialTheme.typography.bodyMedium)
                Spacer(modifier = Modifier.height(12.dp))
                Button(
                    onClick = { viewModel.resetRandom(); onBotRace() },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = SibaqColors.Gold, contentColor = androidx.compose.ui.graphics.Color(0xFF1A1206)),
                ) {
                    Text("العب ضد سراج بدلاً من ذلك", style = MaterialTheme.typography.labelLarge)
                }
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(onClick = { viewModel.resetRandom() }, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                    Text("حاول مجدداً", style = MaterialTheme.typography.labelLarge)
                }
            }
            is RandomState.Error -> {
                Text(s.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedButton(onClick = { viewModel.resetRandom() }, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                    Text("حاول مجدداً", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth().height(48.dp)) {
            Text("إغلاق", style = MaterialTheme.typography.labelLarge)
        }
    }
}

/**
 * Friend-room code field state, keyed on [initialCode]: a new invite link
 * arriving while the sheet is open replaces the field's old code, so a
 * failed auto-join leaves the new code visible and the manual join button
 * joins the linked room, not the previous one (Conan defect at 71a2143).
 */
@Composable
internal fun rememberFriendRoomCode(initialCode: String?): MutableState<String> =
    remember(initialCode) { mutableStateOf(initialCode ?: "") }

@Composable
fun FriendRoomSheet(
    viewModel: OnlineViewModel,
    onRaceReady: (LiveSession) -> Unit,
    onDismiss: () -> Unit,
    initialCode: String? = null,
) {
    val state by viewModel.friendState.collectAsState()
    var code by rememberFriendRoomCode(initialCode)
    var questionCount by remember { mutableStateOf(10) }
    var questionSeconds by remember { mutableStateOf(15) }
    // Deep link: join immediately with the shared code.
    LaunchedEffect(initialCode) {
        if (initialCode != null && initialCode.length == 6) {
            viewModel.joinFriendRoom(initialCode, onRaceReady)
        }
    }
    Column(modifier = Modifier.fillMaxWidth().padding(20.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_key),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp),
            )
            Text(
                stringResource(R.string.online_friend_title),
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Black),
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        when (val s = state) {
            FriendState.Idle, is FriendState.Error -> {
                if (s is FriendState.Error) {
                    Text(s.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    Spacer(modifier = Modifier.height(8.dp))
                }
                Text("أنشئ غرفة وشارك رمزها، أو انضم برمز صديقك.", style = MaterialTheme.typography.bodyMedium)
                Spacer(modifier = Modifier.height(12.dp))
                Text("عدد الأسئلة", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    com.sibaqalmaalumat.app.domain.usecase.MatchLength.CHOICES.forEach { n ->
                        OutlinedButton(
                            onClick = { questionCount = n },
                            modifier = Modifier.height(48.dp).semantics {
                                contentDescription = "$n أسئلة"
                                stateDescription =
                                    if (n == questionCount) "مختار" else "غير مختار"
                            },
                            colors = if (n == questionCount) {
                                ButtonDefaults.outlinedButtonColors(
                                    containerColor = SibaqColors.Gold.copy(alpha = 0.25f),
                                )
                            } else {
                                ButtonDefaults.outlinedButtonColors()
                            },
                        ) {
                            if (n == questionCount) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_check),
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                            }
                            Text("$n")
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text("ثوانٍ لكل سؤال", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(10, 15, 20, 30).forEach { n ->
                        OutlinedButton(
                            onClick = { questionSeconds = n },
                            modifier = Modifier.height(48.dp).semantics {
                                contentDescription = "$n ثانية لكل سؤال"
                                stateDescription =
                                    if (n == questionSeconds) "مختار" else "غير مختار"
                            },
                            colors = if (n == questionSeconds) {
                                ButtonDefaults.outlinedButtonColors(
                                    containerColor = SibaqColors.Gold.copy(alpha = 0.25f),
                                )
                            } else {
                                ButtonDefaults.outlinedButtonColors()
                            },
                        ) {
                            if (n == questionSeconds) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_check),
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                            }
                            Text("$n")
                        }
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
                Button(
                    onClick = { viewModel.createFriendRoom(questionCount, questionSeconds, onRaceReady) },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = SibaqColors.Gold, contentColor = androidx.compose.ui.graphics.Color(0xFF1A1206)),
                ) {
                    Text("أنشئ غرفة", style = MaterialTheme.typography.labelLarge)
                }
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it.uppercase().filter { c -> c.isLetterOrDigit() }.take(6) },
                    label = { Text("رمز الغرفة (6 أحرف)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = { viewModel.joinFriendRoom(code, onRaceReady) },
                    enabled = code.length == 6,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = SibaqColors.Gold, contentColor = androidx.compose.ui.graphics.Color.Black),
                ) {
                    Text("انضم بالرمز", style = MaterialTheme.typography.labelLarge, color = androidx.compose.ui.graphics.Color.Black)
                }
            }
            FriendState.Joining -> {
                Text("جارٍ الاتصال…", style = MaterialTheme.typography.bodyMedium)
            }
            is FriendState.Waiting -> {
                val left = WaitCountdown(120, s.startedAtMs)
                Text("الغرفة ${s.room.code} جاهزة", style = MaterialTheme.typography.titleMedium)
                Text("شارك الرمز مع صديقك — بانتظار انضمامه (بقي $left ثانية).", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "يمكنك إغلاق هذه النافذة والتصفح — تظهر نافذة مصغرة بالرمز والعداد.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedButton(onClick = { viewModel.cancelWait(); onDismiss() }, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                    Text("إلغاء الغرفة", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth().height(48.dp)) {
            Text("إغلاق", style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
fun LiveRoomsSheet(
    viewModel: OnlineViewModel,
    onSpectate: (Room) -> Unit,
    onDismiss: () -> Unit,
) {
    val rooms by viewModel.liveRooms.collectAsState()
    val loading by viewModel.liveRoomsLoading.collectAsState()
    LaunchedEffect(Unit) {
        viewModel.loadLiveRooms()
    }
    Column(modifier = Modifier.fillMaxWidth().padding(20.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_search),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp),
            )
            Text(
                stringResource(R.string.online_live_rooms_title),
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Black),
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            "شاهد سباقاً حياً للقراءة فقط — بلا أكواد وبلا مشاركة.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(12.dp))
        if (rooms.isEmpty()) {
            Text(
                if (loading) {
                    "جارٍ تحميل الغرف الحية…"
                } else {
                    "لا توجد غرف حية الآن — كن أول من يلعب!"
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(
                onClick = { viewModel.loadLiveRooms() },
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) {
                Text("تحديث القائمة", style = MaterialTheme.typography.labelLarge)
            }
        } else {
            rooms.forEach { room ->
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
                            Text(
                                text = if (room.mode == "random") "سباق سريع" else "غرفة أصدقاء",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                "${room.questionCount} أسئلة · ${if (room.status == "waiting") "بانتظار خصم" else "جارٍ الآن"}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Button(
                            onClick = { onSpectate(room) },
                            modifier = Modifier.height(48.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = SibaqColors.Gold, contentColor = androidx.compose.ui.graphics.Color(0xFF1A1206)),
                        ) {
                            Text("مشاهدة", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
        OutlinedButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth().height(48.dp)) {
            Text("إغلاق", style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** Floating mini-window while waiting in a room (SPEC §4.10). */
@Composable
fun WaitMiniWindow(
    roomCode: String,
    startedAtMs: Long,
    totalSeconds: Int,
    onExpand: () -> Unit,
    onCancel: () -> Unit,
) {
    val left = WaitCountdown(totalSeconds, startedAtMs)
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
            .clickable(onClick = onExpand),
        colors = CardDefaults.cardColors(
            containerColor = SibaqColors.Gold.copy(alpha = 0.2f),
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        shape = RoundedCornerShape(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("الغرفة $roomCode — بانتظار خصم ($left ث)", style = MaterialTheme.typography.titleMedium)
                Text("اضغط لعرض نافذة الانتظار", style = MaterialTheme.typography.bodySmall)
            }
            OutlinedButton(onClick = onExpand, modifier = Modifier.height(48.dp)) {
                Text("عرض", style = MaterialTheme.typography.labelLarge)
            }
            val cancelWaitCd = stringResource(R.string.online_cancel_wait)
            OutlinedButton(
                onClick = onCancel,
                modifier = Modifier.height(48.dp).semantics {
                    contentDescription = cancelWaitCd
                },
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_close),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}
