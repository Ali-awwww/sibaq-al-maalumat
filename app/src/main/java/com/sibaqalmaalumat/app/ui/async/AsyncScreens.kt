package com.sibaqalmaalumat.app.ui.async

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sibaqalmaalumat.app.R
import com.sibaqalmaalumat.app.data.remote.Room
import com.sibaqalmaalumat.app.data.repository.AsyncRepository
import com.sibaqalmaalumat.app.ui.theme.SibaqColors

/**
 * Async matches (SPEC §4.11): «مبارياتي» list with the «🔴 دورك» badge,
 * create (2/4/6/8 players) and join by code. One screen, one purpose.
 */
@Composable
fun AsyncListScreen(
    viewModel: AsyncViewModel,
    onPlayTurn: (com.sibaqalmaalumat.app.data.remote.Match) -> Unit,
    onCompare: (Room) -> Unit,
    onRaceReady: () -> Unit,
    onBack: () -> Unit,
) {
    val matches by viewModel.matches.collectAsState()
    val myTurnCount by viewModel.myTurnCount.collectAsState()
    val error by viewModel.error.collectAsState()
    var showSetup by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }

    LaunchedEffect(Unit) { viewModel.loadMatches() }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
    ) {
        com.sibaqalmaalumat.app.ui.components.BackButton(onBack = onBack)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_sync),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp),
            )
            Text(stringResource(R.string.async_title), style = MaterialTheme.typography.displaySmall)
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            "العب جولتك في وقتك خلال 48 ساعة — الجميع يلعب نفس الأسئلة.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (myTurnCount > 0) {
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.error),
                )
                Text(
                    stringResource(R.string.async_your_turn_count, myTurnCount),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        if (error != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(error!!, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
        Spacer(modifier = Modifier.height(12.dp))
        Button(
            onClick = { showSetup = true },
            modifier = Modifier.fillMaxWidth().height(52.dp),
            colors = ButtonDefaults.buttonColors(containerColor = SibaqColors.Gold, contentColor = androidx.compose.ui.graphics.Color(0xFF1A1206)),
        ) {
            Text("أنشئ مباراة غير متزامنة", style = MaterialTheme.typography.labelLarge)
        }
        Spacer(modifier = Modifier.height(12.dp))
        if (showSetup) {
            AsyncSetupCard(
                onCreate = { count -> viewModel.createAsync(count, 10, onRaceReady) },
                onDismiss = { showSetup = false },
            )
            Spacer(modifier = Modifier.height(12.dp))
        }
        OutlinedTextField(
            value = code,
            onValueChange = { code = it.uppercase().filter { c -> c.isLetterOrDigit() }.take(6) },
            label = { Text("رمز غرفة للانضمام (6 أحرف)") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Button(
            onClick = { viewModel.joinAsync(code, onRaceReady) },
            enabled = code.length == 6,
            modifier = Modifier.fillMaxWidth().height(52.dp),
            colors = ButtonDefaults.buttonColors(containerColor = SibaqColors.Gold, contentColor = androidx.compose.ui.graphics.Color.Black),
        ) {
            Text("انضم بالرمز", style = MaterialTheme.typography.labelLarge, color = androidx.compose.ui.graphics.Color.Black)
        }
        Spacer(modifier = Modifier.height(16.dp))
        if (matches.isEmpty()) {
            Text("لا توجد مباريات بعد — أنشئ أول مباراة!", style = MaterialTheme.typography.bodyMedium)
        } else {
            matches.forEach { match ->
                AsyncMatchCard(
                    match = match,
                    onPlayTurn = { onPlayTurn(match) },
                    onCompare = {
                        onCompare(
                            Room(
                                id = match.roomId, code = "", hostId = match.player1Id,
                                status = match.status, mode = "async", maxPlayers = 2,
                                questionCount = 10, questionSeconds = 15, matchSeconds = null,
                                questionLang = "ar", createdAt = match.createdAt,
                                claimedBy = null, dailyChallengeDate = null,
                            ),
                        )
                    },
                )
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
        OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth().height(48.dp)) {
            Text("رجوع", style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun AsyncSetupCard(onCreate: (Int) -> Unit, onDismiss: () -> Unit) {
    var count by remember { mutableStateOf(2) }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("عدد اللاعبين", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(2, 4, 6, 8).forEach { n ->
                    OutlinedButton(
                        onClick = { count = n },
                        modifier = Modifier.height(48.dp).semantics {
                            contentDescription = "$n لاعبين"
                            stateDescription = if (n == count) "مختار" else "غير مختار"
                        },
                        colors = if (n == count) {
                            ButtonDefaults.outlinedButtonColors(
                                containerColor = SibaqColors.Gold.copy(alpha = 0.25f),
                            )
                        } else {
                            ButtonDefaults.outlinedButtonColors()
                        },
                    ) {
                        if (n == count) {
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
            Text("10 أسئلة، 15 ثانية لكل سؤال، 48 ساعة للعب.", style = MaterialTheme.typography.bodyMedium)
            Spacer(modifier = Modifier.height(8.dp))
            Button(
                onClick = { onCreate(count) },
                modifier = Modifier.fillMaxWidth().height(52.dp),
                colors = ButtonDefaults.buttonColors(containerColor = SibaqColors.Gold, contentColor = androidx.compose.ui.graphics.Color(0xFF1A1206)),
            ) {
                Text("إنشاء ($count لاعبين)", style = MaterialTheme.typography.labelLarge)
            }
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                Text("إلغاء", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/** Match status in Arabic — never show the raw server value (SPEC §3: logic first). */
private fun asyncStatusLabel(status: String): String = when (status) {
    "waiting" -> "بانتظار اللعب"
    "playing" -> "جارية"
    "finished" -> "مكتملة"
    "expired" -> "منتهية"
    "cancelled" -> "ملغاة"
    else -> "حالة غير معروفة"
}

@Composable
private fun AsyncMatchCard(
    match: com.sibaqalmaalumat.app.data.remote.Match,
    onPlayTurn: () -> Unit,
    onCompare: () -> Unit,
) {
    // Same judgment as the turn counter and the play-turn guard, expiry
    // included: a waiting match past 48 hours reads «منتهية» with no play
    // button instead of «دورك — العب» (Konan defect at a835cc6).
    val nowMs = System.currentTimeMillis()
    val myTurn = AsyncRepository.isMyTurn(match, nowMs)
    val statusLabel = asyncStatusLabel(AsyncRepository.effectiveStatus(match, nowMs))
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
                if (myTurn) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.error),
                        )
                        Text(
                            stringResource(R.string.async_your_turn_play),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                } else {
                    Text(
                        "مباراة $statusLabel",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Text(
                    "نقاطي: ${match.player1Score} · $statusLabel",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (myTurn) {
                Button(onClick = onPlayTurn, modifier = Modifier.height(48.dp), colors = ButtonDefaults.buttonColors(containerColor = SibaqColors.Gold, contentColor = androidx.compose.ui.graphics.Color(0xFF1A1206))) {
                    Text("العب", style = MaterialTheme.typography.labelLarge)
                }
            } else {
                OutlinedButton(onClick = onCompare, modifier = Modifier.height(48.dp)) {
                    Text("قارن", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

/** Compare screen (SPEC §4.11): every player's answers side by side. */
@Composable
fun AsyncCompareScreen(
    data: AsyncViewModel.CompareData,
    onWrongRematch: () -> Unit,
    onBack: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
    ) {
        com.sibaqalmaalumat.app.ui.components.BackButton(onBack = onBack)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_bar_chart),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp),
            )
            Text(stringResource(R.string.async_compare_title), style = MaterialTheme.typography.displaySmall)
        }
        Spacer(modifier = Modifier.height(8.dp))
        data.matches.forEachIndexed { index, m ->
            val row = data.results.firstOrNull { it.matchId == m.id }
            Card(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(14.dp),
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        "اللاعب ${index + 1}",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Black),
                    )
                    Text(
                        "النقاط: ${row?.score ?: m.player1Score} · صحيح: ${row?.correct ?: 0} · خطأ: ${row?.wrong ?: 0}",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (data.winnerId == m.player1Id) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_trophy),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                stringResource(R.string.async_winner_badge),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        }
        if (data.results.isEmpty()) {
            Text("لم يُرسل أحد نتائجه بعد.", style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(modifier = Modifier.height(16.dp))
        Button(
            onClick = onWrongRematch,
            enabled = data.results.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().height(52.dp),
            colors = ButtonDefaults.buttonColors(containerColor = SibaqColors.Gold, contentColor = androidx.compose.ui.graphics.Color(0xFF1A1206)),
        ) {
            Text("أعد لعب أسئلتي الخاطئة", style = MaterialTheme.typography.labelLarge)
        }
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth().height(48.dp)) {
            Text("رجوع", style = MaterialTheme.typography.labelLarge)
        }
    }
}
