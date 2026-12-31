package com.sibaqalmaalumat.app.ui.league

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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sibaqalmaalumat.app.R
import com.sibaqalmaalumat.app.domain.usecase.WeeklyLeague
import com.sibaqalmaalumat.app.ui.theme.SibaqColors

/**
 * Weekly league board (SPEC §2.8): one weekly league, Monday–Sunday,
 * three grades (bronze 100 / silver 250 / gold 500 weekly XP). The board
 * is LOCAL: my weekly XP + tier, and my recent opponents (best race
 * score) — the GLOBAL weekly board needs server aggregation that does
 * not exist, so it is shown honestly as unavailable, never faked.
 */
@Composable
fun WeeklyLeagueScreen(
    weeklyPoints: Int,
    tier: WeeklyLeague.Tier,
    recentOpponents: List<Pair<String, Int>>,
    onBack: () -> Unit,
) {
    val nextTier = when (tier) {
        WeeklyLeague.Tier.NONE -> WeeklyLeague.Tier.BRONZE to WeeklyLeague.BRONZE_AT
        WeeklyLeague.Tier.BRONZE -> WeeklyLeague.Tier.SILVER to WeeklyLeague.SILVER_AT
        WeeklyLeague.Tier.SILVER -> WeeklyLeague.Tier.GOLD to WeeklyLeague.GOLD_AT
        WeeklyLeague.Tier.GOLD -> null
    }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_trophy),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp),
            )
            Text(stringResource(R.string.league_title), style = MaterialTheme.typography.displaySmall)
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            "اجمع نقاط خبرة هذا الأسبوع، من الاثنين إلى الأحد، لتصعد إلى درجة أعلى.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(16.dp))
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = SibaqColors.Gold.copy(alpha = 0.15f)),
            shape = RoundedCornerShape(16.dp),
        ) {
            Column(modifier = Modifier.padding(18.dp)) {
                Text("نقاط خبرتي هذا الأسبوع: $weeklyPoints", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Black))
                Text("درجتي: ${tier.labelAr}", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                if (nextTier != null) {
                    Text(
                        "بقيت ${nextTier.second - weeklyPoints} نقطة خبرة للدرجة ${nextTier.first.labelAr}",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                } else {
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
                        Text(stringResource(R.string.league_gold_reached), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
        Text("خصومي الأخيرون (محلياً):", style = MaterialTheme.typography.titleLarge)
        if (recentOpponents.isEmpty()) {
            Text("لا خصوم بعد — العب سباقاً أونلاين أو غير متزامن!", style = MaterialTheme.typography.bodyMedium)
        } else {
            recentOpponents.forEachIndexed { index, (name, best) ->
                Card(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text("${index + 1}. $name", style = MaterialTheme.typography.titleMedium)
                        Text("أفضل نتيجة: $best", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            "اللوحة العالمية الأسبوعية غير متوفرة بعد — تحتاج تجميعاً خادمياً غير موجود، ولن نعرض أرقاماً مختلقة.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(12.dp))
        OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth().height(48.dp)) {
            Text("رجوع", style = MaterialTheme.typography.labelLarge)
        }
    }
}
