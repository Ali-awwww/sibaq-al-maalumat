package com.sibaqalmaalumat.app.ui.race

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.sibaqalmaalumat.app.R
import com.sibaqalmaalumat.app.domain.model.Bot
import com.sibaqalmaalumat.app.domain.model.HifzType
import com.sibaqalmaalumat.app.domain.model.RaceMode
import com.sibaqalmaalumat.app.domain.selection.Mulberry32
import com.sibaqalmaalumat.app.domain.selection.seededShuffle
import com.sibaqalmaalumat.app.domain.usecase.MatchLength
import com.sibaqalmaalumat.app.ui.theme.SibaqColors

/**
 * Race screen (SPEC §3.2, §2.7-أ): orchestrates [RaceHud], [QuestionCard],
 * [RaceFeedbackCard], and [PowerButtonsRow].
 */
@Composable
fun RaceScreen(
    viewModel: RaceViewModel,
    mode: RaceMode,
    level: Int,
    hifzType: HifzType?,
    category: String,
    kidsMode: Boolean,
    english: Boolean,
    companionName: String,
    onFinish: () -> Unit,
    onQuit: () -> Unit,
    opponent: Bot = Bot.SIRAJ,
    questionCount: Int = MatchLength.DEFAULT,
    autoAdvance: Boolean = true,
) {
    val state by viewModel.state.collectAsState()
    val result by viewModel.result.collectAsState()
    val secondsLeft by viewModel.secondsLeft.collectAsState()
    val modeSecondsLeft by viewModel.modeSecondsLeft.collectAsState()
    val pickedOrder by viewModel.pickedOrder.collectAsState()
    val reportedIds by viewModel.reportedQuestionIds.collectAsState()

    val quitRace = {
        viewModel.quit()
        viewModel.reset()
        onQuit()
    }
    BackHandler { quitRace() }
    LaunchedEffect(mode, level, category) {
        val current = viewModel.state.value
        if (shouldStartRace(current?.mode, current?.finished ?: true, mode)) {
            viewModel.reset()
            viewModel.start(mode, level, hifzType, category, kidsMode, opponent, questionCount)
        }
    }
    LaunchedEffect(result) {
        if (result != null) onFinish()
    }

    val s = state
    if (s == null) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            Spacer(modifier = Modifier.height(16.dp))
            Text(stringResource(R.string.race_loading), style = MaterialTheme.typography.bodyLarge)
            Spacer(modifier = Modifier.height(16.dp))
            OutlinedButton(
                onClick = quitRace,
                modifier = Modifier
                    .height(48.dp)
                    .testTag("race_loading_back_button"),
            ) {
                Text(stringResource(R.string.action_back), style = MaterialTheme.typography.labelLarge)
            }
        }
        return
    }
    val question = s.currentQuestion
    if (question == null) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(stringResource(R.string.race_no_questions), style = MaterialTheme.typography.bodyLarge)
            Spacer(modifier = Modifier.height(16.dp))
            Button(
                onClick = quitRace,
                modifier = Modifier
                    .height(52.dp)
                    .testTag("race_empty_back_button"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = SibaqColors.Gold,
                    contentColor = Color(0xFF1A1206),
                ),
            ) {
                Text(stringResource(R.string.action_return), style = MaterialTheme.typography.labelLarge)
            }
        }
        return
    }

    val answered = s.answers.size > s.questionIndex
    val lastAnswer = if (answered) s.answers.lastOrNull() else null
    val quitCd = stringResource(R.string.race_cd_quit)
    val youLabel = stringResource(R.string.label_you)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        RaceHud(
            state = s,
            secondsLeft = secondsLeft,
            modeSecondsLeft = modeSecondsLeft,
            kidsMode = kidsMode,
            youLabel = youLabel,
            quitCd = quitCd,
            onQuit = quitRace,
        )

        AnimatedContent(
            targetState = Triple(question, s.questionIndex, s.raceStartedAtMs),
            transitionSpec = {
                (fadeIn(tween(220)) + slideInHorizontally(tween(240)) { it / 6 }) togetherWith
                    (fadeOut(tween(150)) + slideOutHorizontally(tween(180)) { -it / 8 })
            },
            label = "question-transition",
        ) { (activeQuestion, qIndex, startedAt) ->
            val options = remember(activeQuestion.id, english, startedAt, qIndex) {
                seededShuffle(
                    activeQuestion.displayOptions(english),
                    Mulberry32(activeQuestion.id * 31 + (startedAt % Int.MAX_VALUE).toInt() + qIndex),
                )
            }
            val isCurrent = qIndex == s.questionIndex
            QuestionCard(
                question = activeQuestion,
                english = english,
                answered = isCurrent && answered,
                lastAnswer = if (isCurrent) lastAnswer else null,
                displayOptions = options,
                pickedOrder = if (isCurrent) pickedOrder else emptyList(),
                removedOptionIndices = if (isCurrent) s.removedOptionIndices else emptySet(),
                onAnswer = { viewModel.answer(it) },
                onToggleOrder = { viewModel.toggleOrderOption(it) },
                onConfirmOrder = { viewModel.confirmOrder() },
                reported = activeQuestion.id in reportedIds,
                onReport = { reason -> viewModel.reportCurrentQuestion(reason) },
            )
        }

        RaceFeedbackCard(
            visible = answered,
            lastAnswer = lastAnswer,
            question = question,
            english = english,
            companionName = companionName,
            waitingForOpponent = s.waitingForOpponent,
            autoAdvance = autoAdvance,
            onNext = { viewModel.nextEarly() },
        )

        PowerButtonsRow(
            visible = !answered,
            powersLeft = s.powersLeft,
            question = question,
            questionBonusSeconds = s.questionBonusSeconds,
            onUsePower = { viewModel.usePower(it) },
        )

        Spacer(modifier = Modifier.height(16.dp))
    }
}

/** Whether entering the race screen must deal a fresh race. */
internal fun shouldStartRace(currentMode: RaceMode?, currentFinished: Boolean, requested: RaceMode): Boolean =
    currentMode == null || currentFinished || currentMode != requested
