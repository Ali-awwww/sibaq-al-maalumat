package com.sibaqalmaalumat.app.ui.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sibaqalmaalumat.app.domain.model.League
import com.sibaqalmaalumat.app.ui.components.AvatarView
import com.sibaqalmaalumat.app.ui.theme.SibaqColors

/**
 * Ranks screen (SPEC §3.7): tabs "الكل" (top 25 by total_score, then
 * games_won) and "الأسبوعي". BUILD-1 is offline-only: the board is built
 * from the local race history (recent opponents) + the player, with a clear
 * "needs internet" note for the global board (slice 6).
 */

/**
 * The local rows are all-time (profile.xp + opponents' totals over the whole
 * history), so they belong to the "الكل" tab only. The weekly tab must not
 * show them under a weekly heading (Conan defect 2026-12-17 at cc9a5ac).
 */
internal fun shouldShowAllTimeRows(tab: Int): Boolean = tab == 0
@Composable
fun RanksScreen(viewModel: ProfileViewModel) {
    val ui by viewModel.ui.collectAsState()
    var tab by remember { mutableIntStateOf(0) }
    val profile = ui.profile

    // Local board: the player + recent opponents, ranked by score in history.
    val opponents = ui.history
        .filter { it.opponentName != "سراج" && it.opponentName != "حافظ" && it.opponentName != "قارئ" }
        .groupBy { it.opponentName }
        .map { (name, races) -> name to races.sumOf { it.score } }
        .sortedByDescending { it.second }
    val rows = listOf(Triple(profile.name, profile.xp, true)) +
        opponents.map { Triple(it.first, it.second, false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text("الترتيب", style = MaterialTheme.typography.displaySmall)
        Text(
            "الترتيب العالمي يحتاج إنترنت — يُعرض هنا ترتيبك المحلي",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(12.dp))
        TabRow(selectedTabIndex = tab) {
            Tab(selected = tab == 0, onClick = { tab = 0 }) {
                Text("الكل", modifier = Modifier.height(48.dp).wrapContentHeight(Alignment.CenterVertically))
            }
            Tab(selected = tab == 1, onClick = { tab = 1 }) {
                Text("الأسبوعي", modifier = Modifier.height(48.dp).wrapContentHeight(Alignment.CenterVertically))
            }
        }
        Spacer(modifier = Modifier.height(12.dp))

        if (tab == 1) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(14.dp),
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("الدوري الأسبوعي", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "نقاط أسبوعك ودرجتك تظهر في شاشة «الدوري الأسبوعي» من الرئيسية — هنا لا نعرض رقماً غير أسبوعي.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        "الدرجات: برونزي 100 · فضي 250 · ذهبي 500 نقطة خبرة أسبوعية",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }

        if (!shouldShowAllTimeRows(tab)) {
            // Weekly tab: the card above explains where weekly points live;
            // all-time rows are never shown here.
        } else if (rows.isEmpty()) {
            Text("كن أول من يلعب!", style = MaterialTheme.typography.titleMedium)
        } else {
            rows.sortedByDescending { it.second }.take(25).forEachIndexed { index, (name, points, isMe) ->
                Card(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (isMe) SibaqColors.Emerald.copy(alpha = 0.16f)
                        else MaterialTheme.colorScheme.surface,
                    ),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("${index + 1}", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Black))
                        AvatarView(
                            avatar = if (isMe) {
                                profile.avatar
                            } else {
                                com.sibaqalmaalumat.app.domain.model.Avatar.DEFAULT
                            },
                            name = name,
                            size = 40.dp,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(name, style = MaterialTheme.typography.titleMedium)
                            Text(
                                "الدوري: ${League.forPoints(points).labelAr}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text("$points", style = MaterialTheme.typography.titleLarge)
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}

