package com.sibaqalmaalumat.app.ui.online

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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sibaqalmaalumat.app.R
import com.sibaqalmaalumat.app.data.remote.Match
import com.sibaqalmaalumat.app.data.remote.Room
import com.sibaqalmaalumat.app.data.repository.OnlineRepository
import com.sibaqalmaalumat.app.ui.components.RaceTrack
import com.sibaqalmaalumat.app.ui.theme.SibaqColors
import kotlinx.coroutines.delay

/**
 * Terminal match statuses (Models.kt): polling must stop on every one of
 * them, not only "finished" — a cancelled/expired match never changes again,
 * so polling it forever would keep claiming «جارٍ الآن…» (Konan defect).
 */
internal fun isTerminalMatchStatus(status: String): Boolean =
    status == "finished" || status == "cancelled" || status == "expired"

/** Honest status line for the spectator screen, per match status. */
internal fun spectateStatusText(status: String): String = when (status) {
    "finished" -> "انتهت المباراة"
    "cancelled" -> "أُلغيت المباراة"
    "expired" -> "انتهت صلاحية المباراة"
    else -> "جارٍ الآن…"
}

/**
 * Spectator screen (SPEC §4.10, §2.4-7): read-only watch of a live match
 * via the 2 s polling fallback. Shows both lanes and the final scoreboard,
 * then offers "ابدأ سباقك الآن".
 */
@Composable
fun SpectateScreen(
    room: Room,
    online: OnlineRepository,
    onBack: () -> Unit,
    onStartMyRace: () -> Unit,
) {
    var match by remember { mutableStateOf<Match?>(null) }
    var retryTick by remember { mutableStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(room.id, retryTick) {
        while (true) {
            try {
                val m = online.spectateMatch(room)
                if (m == null) {
                    error = "تعذر العثور على هذه المباراة"
                    break
                }
                match = m
                if (isTerminalMatchStatus(m.status)) break
            } catch (_: Exception) {
                error = "انقطع الاتصال — أعد المحاولة"
                break
            }
            delay(2000)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
    ) {
        com.sibaqalmaalumat.app.ui.components.BackButton(onBack = onBack)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_search),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp),
            )
            Text(stringResource(R.string.spectate_title), style = MaterialTheme.typography.displaySmall)
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            "تشاهد سباقاً حياً للقراءة فقط — لا يمكنك الإجابة هنا.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(16.dp))

        val m = match
        if (error != null) {
            Text(error!!, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            Spacer(modifier = Modifier.height(12.dp))
            Button(
                onClick = { error = null; retryTick++ },
                modifier = Modifier.fillMaxWidth().height(52.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = SibaqColors.Gold,
                    contentColor = androidx.compose.ui.graphics.Color(0xFF1A1206),
                ),
            ) {
                Text("أعد المحاولة", style = MaterialTheme.typography.labelLarge)
            }
        } else if (m == null) {
            Text("جارٍ تحميل المباراة…", style = MaterialTheme.typography.bodyMedium)
        } else {
            val total = room.questionCount.coerceAtLeast(1)
            RaceTrack(
                playerProgress = m.player1Score / 10f / total,
                opponentProgress = m.player2Score / 10f / total,
                playerName = "اللاعب 1",
                opponentName = "اللاعب 2",
            )
            Spacer(modifier = Modifier.height(16.dp))
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ),
                shape = RoundedCornerShape(16.dp),
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text(
                        "اللاعب 1: ${m.player1Score} · اللاعب 2: ${m.player2Score}",
                        style = MaterialTheme.typography.displayMedium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "السؤال ${(maxOf(m.player1QuestionIndex, m.player2QuestionIndex) + 1).coerceAtMost(room.questionCount)} من ${room.questionCount}",
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        spectateStatusText(m.status),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                    if (m.status == "finished" && m.winnerId != null &&
                        (m.winnerId == m.player1Id || m.winnerId == m.player2Id)
                    ) {
                        Text(
                            "الفائز: " + if (m.winnerId == m.player1Id) "اللاعب 1" else "اللاعب 2",
                            style = MaterialTheme.typography.titleMedium,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
            Button(
                onClick = onStartMyRace,
                modifier = Modifier.fillMaxWidth().height(56.dp),
                colors = ButtonDefaults.buttonColors(containerColor = SibaqColors.Gold, contentColor = androidx.compose.ui.graphics.Color(0xFF1A1206)),
            ) {
                Text("ابدأ سباقك الآن", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Black))
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
        OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth().height(48.dp)) {
            Text("رجوع", style = MaterialTheme.typography.labelLarge)
        }
    }
}
