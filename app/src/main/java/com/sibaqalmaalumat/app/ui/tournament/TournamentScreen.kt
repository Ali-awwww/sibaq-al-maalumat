package com.sibaqalmaalumat.app.ui.tournament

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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sibaqalmaalumat.app.R
import com.sibaqalmaalumat.app.domain.model.Bot
import com.sibaqalmaalumat.app.domain.usecase.TournamentRules
import com.sibaqalmaalumat.app.ui.components.CategoryPicker
import com.sibaqalmaalumat.app.ui.theme.SibaqColors

/**
 * Tournament screen (SPEC §4.7, §7.3 shot 19): 3 knockout rounds.
 * One clear decision per screen: start the next round, or see the result.
 */
@Composable
fun TournamentScreen(
    viewModel: TournamentViewModel,
    onPlayRound: (Bot, Int) -> Unit,
    onBack: () -> Unit,
    onHome: () -> Unit,
    // Player-chosen question category (round 2); "" = «الكل».
    selectedCategory: String = "",
    onCategoryChange: (String) -> Unit = {},
    /** Remembered match-length pick + its persistence. */
    questionCount: Int = com.sibaqalmaalumat.app.domain.usecase.MatchLength.DEFAULT,
    onSelectQuestionCount: (Int) -> Unit = {},
    /** Lock the picked length when round 1 starts. */
    onBeginTournament: (Int) -> Unit = {},
) {
    val state by viewModel.state.collectAsState()
    var selectedCount by androidx.compose.runtime.remember(questionCount) {
        androidx.compose.runtime.mutableStateOf(questionCount)
    }
    // The length can be picked before round 1 (and again for a new
    // tournament); once started it is locked for all 3 rounds.
    val canPickLength = !state.started || state.over
    val roundLength = if (canPickLength) selectedCount else state.questionCount
    val championXp = com.sibaqalmaalumat.app.domain.scoring.Scoring
        .tournamentChampionXp(roundLength)
    val earnedChampionXp = com.sibaqalmaalumat.app.domain.scoring.Scoring
        .tournamentChampionXp(state.questionCount)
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
                painter = painterResource(R.drawable.ic_crown),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp),
            )
            Text(stringResource(R.string.tournament_title), style = MaterialTheme.typography.displaySmall)
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            "3 جولات إقصائية — خسارة جولة تنهي البطولة، والفوز بالثلاث يمنحك لقب «بطل البطولة» و$championXp نقطة خبرة.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!state.over) {
            Spacer(modifier = Modifier.height(16.dp))
            CategoryPicker(
                selectedCategory = selectedCategory,
                onCategoryChange = onCategoryChange,
                note = "تسري على جولات البطولة",
            )
        }
        if (canPickLength) {
            Spacer(modifier = Modifier.height(14.dp))
            com.sibaqalmaalumat.app.ui.components.QuestionCountPicker(
                selectedCount = selectedCount,
                onSelectCount = { n ->
                    selectedCount = n
                    onSelectQuestionCount(n)
                },
                label = "عدد أسئلة كل جولة",
            )
        }
        Spacer(modifier = Modifier.height(16.dp))

        TournamentRules.roundOpponents().forEachIndexed { index, bot ->
            val round = index + 1
            val done = round < state.round || state.over
            val current = round == state.round && !state.over
            Card(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (current) SibaqColors.Gold.copy(alpha = 0.15f)
                    else MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ),
                shape = RoundedCornerShape(16.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "الجولة $round — ضد ${bot.nameAr}",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Black),
                    )
                    val roundStatus = when {
                        state.over && state.champion -> stringResource(R.string.tournament_round_won) to R.drawable.ic_check
                        state.over && round > state.round -> "لم تصل إليها" to null
                        done -> if (round < state.round) {
                            stringResource(R.string.tournament_round_won) to R.drawable.ic_check
                        } else {
                            stringResource(R.string.tournament_round_lost) to R.drawable.ic_close
                        }
                        current -> "جولتك الآن — $roundLength أسئلة" to null
                        else -> "بانتظار فوزك بالجولة السابقة" to null
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        roundStatus.second?.let { iconRes ->
                            Icon(
                                painter = painterResource(iconRes),
                                contentDescription = null,
                                tint = if (iconRes == R.drawable.ic_check) MaterialTheme.colorScheme.secondary else SibaqColors.Red,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        Text(
                            text = roundStatus.first,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (current) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Button(
                            onClick = {
                                if (!state.started) onBeginTournament(selectedCount)
                                onPlayRound(bot, roundLength)
                            },
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = SibaqColors.Gold, contentColor = androidx.compose.ui.graphics.Color(0xFF1A1206)),
                        ) {
                            Text("ابدأ الجولة $round ←", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }

        if (state.over) {
            Spacer(modifier = Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.champion) {
                    Icon(
                        painter = painterResource(R.drawable.ic_trophy),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(24.dp),
                    )
                    Spacer(modifier = Modifier.padding(start = 6.dp))
                }
                Text(
                    text = if (state.champion) {
                        stringResource(R.string.tournament_champion_banner, earnedChampionXp)
                    } else {
                        stringResource(R.string.tournament_eliminated)
                    },
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.primary,
                    textAlign = TextAlign.Center,
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            Button(
                onClick = { viewModel.reset() },
                modifier = Modifier.fillMaxWidth().height(52.dp),
                colors = ButtonDefaults.buttonColors(containerColor = SibaqColors.Gold, contentColor = androidx.compose.ui.graphics.Color(0xFF1A1206)),
            ) {
                Text("بطولة جديدة", style = MaterialTheme.typography.labelLarge)
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        OutlinedButton(onClick = onHome, modifier = Modifier.fillMaxWidth().height(48.dp)) {
            Text("العودة للرئيسية", style = MaterialTheme.typography.labelLarge)
        }
    }
}
