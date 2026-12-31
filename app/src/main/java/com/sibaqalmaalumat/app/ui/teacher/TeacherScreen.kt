package com.sibaqalmaalumat.app.ui.teacher

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sibaqalmaalumat.app.R
import com.sibaqalmaalumat.app.domain.model.Question
import com.sibaqalmaalumat.app.domain.usecase.TeacherRules
import com.sibaqalmaalumat.app.ui.theme.SibaqColors
import kotlinx.coroutines.launch

/**
 * Teacher mode (SPEC §3.6): two role tabs — «لوحة المعلم» / «انضمام طالب».
 * Host: create session (5-digit code + copy), pick a question from the
 * bank (search + category filter), send it, live answers panel, end.
 * Student: join by code + name, answer card (same 2×2 grid), one status
 * line. Offline: the session runs on this device only, and the UI says so.
 */
@Composable
fun TeacherScreen(
    viewModel: TeacherViewModel,
    bank: List<Question>,
    onBack: () -> Unit,
) {
    val code by viewModel.code.collectAsState()
    val isHost by viewModel.isHost.collectAsState()
    val status by viewModel.status.collectAsState()
    val error by viewModel.error.collectAsState()
    val localOnly by viewModel.localOnly.collectAsState()
    val currentQuestion by viewModel.currentQuestion.collectAsState()
    val answers by viewModel.liveAnswers.collectAsState()
    val mySessions by viewModel.mySessions.collectAsState()
    val finished by viewModel.finished.collectAsState()
    val answerSubmission by viewModel.answerSubmission.collectAsState()
    val report by viewModel.report.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var tab by remember { mutableStateOf(0) } // 0 = host, 1 = student
    var search by remember { mutableStateOf("") }
    var category by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) { viewModel.loadMySessions() }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
    ) {
        com.sibaqalmaalumat.app.ui.components.BackButton(onBack = onBack)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_school),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp),
            )
            Text(stringResource(R.string.teacher_title), style = MaterialTheme.typography.displaySmall)
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            "معلم يرسل الأسئلة وطلاب يجيبون حياً في جلسة واحدة.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (localOnly) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                "دون إنترنت: الجلسة تعمل على هذا الجهاز فقط.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        if (error != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(error!!, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
        Spacer(modifier = Modifier.height(12.dp))

        if (code == null) {
            // Role tabs.
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { tab = 0 },
                    modifier = Modifier.weight(1f).height(48.dp),
                    colors = if (tab == 0) ButtonDefaults.outlinedButtonColors(containerColor = SibaqColors.Accent.copy(alpha = 0.2f)) else ButtonDefaults.outlinedButtonColors(),
                ) { Text("لوحة المعلم", style = MaterialTheme.typography.labelLarge) }
                OutlinedButton(
                    onClick = { tab = 1 },
                    modifier = Modifier.weight(1f).height(48.dp),
                    colors = if (tab == 1) ButtonDefaults.outlinedButtonColors(containerColor = SibaqColors.Accent.copy(alpha = 0.2f)) else ButtonDefaults.outlinedButtonColors(),
                ) { Text("انضمام طالب", style = MaterialTheme.typography.labelLarge) }
            }
            Spacer(modifier = Modifier.height(12.dp))
            if (tab == 0) {
                Button(
                    onClick = { viewModel.createSession() },
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = SibaqColors.Gold, contentColor = androidx.compose.ui.graphics.Color(0xFF1A1206)),
                ) {
                    Text("أنشئ جلسة", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Black))
                }
                Spacer(modifier = Modifier.height(12.dp))
                if (mySessions.isNotEmpty()) {
                    Text("جلساتي السابقة:", style = MaterialTheme.typography.titleMedium)
                    mySessions.take(5).forEach { s ->
                        Text(
                            "الرمز ${s.code} · " +
                                (if (s.role == "host") "معلم" else "طالب") + " · " +
                                when (s.status) {
                                    "active" -> "جارية"
                                    "finished" -> "منتهية"
                                    else -> s.status
                                },
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            } else {
                StudentJoinCard(onJoin = { c, name -> viewModel.joinSession(c, name) })
            }
        } else {
            // Active session.
            Text("رمز الجلسة: $code", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Black))
            Text(status, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            Spacer(modifier = Modifier.height(12.dp))
            if (isHost && finished) {
                // Session report (v1.0.3): per-student scores + per-question
                // correct rates, shareable as text or image.
                com.sibaqalmaalumat.app.ui.share.TeacherReportCard(
                    report = report,
                    questionText = { qid -> bank.firstOrNull { it.id == qid }?.questionText },
                )
                Spacer(modifier = Modifier.height(12.dp))
                Button(
                    onClick = {
                        com.sibaqalmaalumat.app.ui.share.shareText(
                            context,
                            com.sibaqalmaalumat.app.domain.usecase.TeacherReportRules.toText(report) { qid ->
                                bank.firstOrNull { it.id == qid }?.questionText
                            },
                            "شارك تقرير الجلسة",
                        )
                    },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = SibaqColors.Gold, contentColor = androidx.compose.ui.graphics.Color(0xFF1A1206)),
                ) {
                    Text("شارك التقرير كنص", style = MaterialTheme.typography.labelLarge)
                }
                Spacer(modifier = Modifier.height(8.dp))
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { viewModel.resetSession() },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) {
                    Text("جلسة جديدة", style = MaterialTheme.typography.labelLarge)
                }
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            val bmp = com.sibaqalmaalumat.app.ui.share.renderTeacherReportImage(
                                context, report,
                            ) { qid -> bank.firstOrNull { it.id == qid }?.questionText }
                            com.sibaqalmaalumat.app.ui.share.shareBitmap(context, bmp)
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) {
                    Text("شارك التقرير كصورة", style = MaterialTheme.typography.labelLarge)
                }
            } else if (isHost) {
                // Question picker: search + category filter.
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    label = { Text("ابحث في الأسئلة…") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                Spacer(modifier = Modifier.height(8.dp))
                val categories = bank.map { it.category }.distinct()
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedButton(
                        onClick = { category = null },
                        modifier = Modifier.height(48.dp),
                        colors = if (category == null) {
                            ButtonDefaults.outlinedButtonColors(
                                containerColor = SibaqColors.Gold.copy(alpha = 0.25f),
                            )
                        } else {
                            ButtonDefaults.outlinedButtonColors()
                        },
                    ) {
                        if (category == null) {
                            Icon(
                                painter = painterResource(R.drawable.ic_check),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                        }
                        Text("الكل")
                    }
                    categories.forEach { c ->
                        OutlinedButton(
                            onClick = { category = c },
                            modifier = Modifier.height(48.dp),
                            colors = if (category == c) {
                                ButtonDefaults.outlinedButtonColors(
                                    containerColor = SibaqColors.Gold.copy(alpha = 0.25f),
                                )
                            } else {
                                ButtonDefaults.outlinedButtonColors()
                            },
                        ) {
                            if (category == c) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_check),
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                            }
                            Text(c)
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                val allFiltered = bank.filter { q ->
                    (category == null || q.category == category) &&
                        TeacherRules.matchesQuestionSearch(q.questionText, search)
                }
                val filtered = allFiltered.take(10)
                if (filtered.isEmpty()) {
                    Text(
                        "لا أسئلة تطابق البحث — جرّب كلمة أخرى أو فئة أخرى.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                } else if (allFiltered.size > filtered.size) {
                    Text(
                        "تُعرض أول ${filtered.size} من ${allFiltered.size} سؤالاً — ابحث لتضييق النتائج.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }
                filtered.forEach { q ->
                    Card(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(q.questionText, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            Button(
                                onClick = { viewModel.sendQuestion(q) },
                                modifier = Modifier.height(48.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = SibaqColors.Gold, contentColor = androidx.compose.ui.graphics.Color(0xFF1A1206)),
                            ) {
                                Text("أرسل", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
                Text("إجابات الطلاب الحية:", style = MaterialTheme.typography.titleMedium)
                if (answers.isEmpty()) {
                    Text("لم يجب أحد بعد.", style = MaterialTheme.typography.bodyMedium)
                } else {
                    answers.forEach { a ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                painter = painterResource(if (a.correct) R.drawable.ic_check else R.drawable.ic_close),
                                contentDescription = null,
                                tint = if (a.correct) MaterialTheme.colorScheme.secondary else SibaqColors.Red,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                "${a.name}: ${stringResource(if (a.correct) R.string.teacher_correct else R.string.teacher_wrong)}",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedButton(
                    onClick = { viewModel.finishSession() },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) {
                    Text("إنهاء الجلسة", style = MaterialTheme.typography.labelLarge)
                }
            } else {
                // Student: answer card for the current question. Success
                // and the final lock come from the confirmed remote
                // result in the ViewModel, never from the tap itself.
                val q = currentQuestion
                if (q == null) {
                    Text("بانتظار سؤال المعلم…", style = MaterialTheme.typography.bodyMedium)
                } else {
                    Text(q.questionText, style = MaterialTheme.typography.titleLarge)
                    Spacer(modifier = Modifier.height(12.dp))
                    q.options.chunked(2).forEach { rowOptions ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            rowOptions.forEach { option ->
                                val index = q.options.indexOf(option)
                                OutlinedButton(
                                    onClick = { viewModel.submitAnswer(index) },
                                    enabled = answerSubmission.canAnswer(q.id),
                                    modifier = Modifier.weight(1f).height(56.dp),
                                ) {
                                    Text(option, style = MaterialTheme.typography.labelLarge)
                                }
                            }
                            if (rowOptions.size == 1) Spacer(modifier = Modifier.weight(1f))
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                    when {
                        answerSubmission.isSending(q.id) -> Text(
                            "جارٍ إرسال إجابتك…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        answerSubmission.showsSent(q.id) -> Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_check),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                stringResource(R.string.teacher_answer_sent),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                        }
                        answerSubmission.hasFailed(q.id) -> {
                            Text(
                                "لم تُرسل إجابتك — تحقق من الاتصال ثم حاول مرة أخرى",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Button(
                                onClick = { viewModel.retryAnswer() },
                                modifier = Modifier.fillMaxWidth().height(48.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = SibaqColors.Gold, contentColor = androidx.compose.ui.graphics.Color(0xFF1A1206)),
                            ) {
                                Text("إعادة الإرسال", style = MaterialTheme.typography.labelLarge)
                            }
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

@Composable
private fun StudentJoinCard(onJoin: (String, String) -> Unit) {
    var code by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    Column {
        OutlinedTextField(
            value = code,
            onValueChange = { code = it.filter { c -> c.isDigit() }.take(5) },
            label = { Text("رمز الجلسة (5 أرقام)") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = name,
            onValueChange = { name = it.take(20) },
            label = { Text("اسمك") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        Spacer(modifier = Modifier.height(12.dp))
        Button(
            onClick = { onJoin(code, name) },
            enabled = code.length == 5 && name.isNotBlank(),
            modifier = Modifier.fillMaxWidth().height(52.dp),
            colors = ButtonDefaults.buttonColors(containerColor = SibaqColors.Gold, contentColor = androidx.compose.ui.graphics.Color(0xFF1A1206)),
        ) {
            Text("انضم", style = MaterialTheme.typography.labelLarge)
        }
    }
}
