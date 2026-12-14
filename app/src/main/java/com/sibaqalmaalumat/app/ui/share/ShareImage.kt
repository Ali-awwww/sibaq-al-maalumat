package com.sibaqalmaalumat.app.ui.share

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.sibaqalmaalumat.app.domain.model.RaceResult
import com.sibaqalmaalumat.app.ui.theme.SibaqColors
import com.sibaqalmaalumat.app.ui.theme.SibaqTheme
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Share result as PNG (SPEC §4.15, slice 9): a faceless emerald/gold
 * card — player name, score, opponent, accuracy, streak — rendered
 * off-screen with Compose, then shared via ACTION_SEND (WhatsApp,
 * Telegram…) or saved to the gallery. No faces anywhere (Islamic art
 * direction).
 */
@Composable
fun ShareResultCard(
    result: RaceResult,
    playerName: String,
    streakDays: Int,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(SibaqColors.DarkBg)
            .padding(28.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(Color.White)
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                "🕌 سباق المعلومات",
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Black),
                color = SibaqColors.GoldDeep,
            )
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                playerName,
                style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.Black),
                textAlign = TextAlign.Center,
            )
            Text(
                if (result.won) "🏆 فزت بالسباق!" else "انتهى السباق",
                style = MaterialTheme.typography.titleLarge,
                color = SibaqColors.GoldDeep,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                "أنت ${result.playerScore} · ${result.opponentName} ${result.opponentScore}",
                style = MaterialTheme.typography.displayMedium.copy(fontWeight = FontWeight.Black),
                textAlign = TextAlign.Center,
            )
            Text(
                "نتيجة السباق",
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                "الدقة: ${(result.accuracy * 100).toInt()}% · صحيح: ${result.correct} من ${result.total}",
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
            )
            Text(
                "🔥 السلسلة: $streakDays أيام · كسبت ${result.xpEarned} نقطة خبرة",
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
            )
            if (result.allyPoints > 0) {
                Text(
                    "نقاط الحليف: ${result.allyPoints}",
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                "هل تستطيع التفوق عليّ؟",
                style = MaterialTheme.typography.titleMedium,
                color = SibaqColors.GoldDeep,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** Render the share card off-screen to a bitmap (822 px wide, SPEC §7.3). */
suspend fun renderResultImage(
    context: Context,
    result: RaceResult,
    playerName: String,
    streakDays: Int,
): Bitmap = withContext(Dispatchers.Main) {
    val widthPx = 822
    val composeView = ComposeView(context)
    composeView.setContent {
        SibaqTheme(theme = "light") {
            ShareResultCard(result = result, playerName = playerName, streakDays = streakDays)
        }
    }
    val widthSpec = View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY)
    val heightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
    composeView.measure(widthSpec, heightSpec)
    val heightPx = composeView.measuredHeight.coerceAtLeast(1)
    composeView.layout(0, 0, widthPx, heightPx)
    val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    composeView.draw(canvas)
    bitmap
}

/** Share the PNG via ACTION_SEND; returns false when sharing failed. */
fun shareBitmap(context: Context, bitmap: Bitmap): Boolean {
    return try {
        val dir = File(context.cacheDir, "share").apply { mkdirs() }
        val file = File(dir, "sibaq-result.png")
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        val uri: Uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file,
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, "نتيجتي في سباق المعلومات!")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "شارك نتيجتك"))
        true
    } catch (_: Exception) {
        false
    }
}

/** Save the PNG to the gallery (optional, SPEC §4.15). Returns false on failure. */
fun saveBitmapToGallery(context: Context, bitmap: Bitmap): Boolean {
    return try {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "sibaq-result-${System.currentTimeMillis()}.png")
            put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/سباق المعلومات")
            }
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
        resolver.openOutputStream(uri)?.use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        true
    } catch (_: Exception) {
        false
    }
}

/** Teacher session report card (v1.0.3), same emerald/white share style. */
@Composable
fun TeacherReportCard(
    report: com.sibaqalmaalumat.app.domain.usecase.TeacherReportRules.Report,
    questionText: (Int) -> String?,
) {
    Box(
        modifier = Modifier.fillMaxWidth().background(SibaqColors.DarkBg).padding(28.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                .background(Color.White).padding(24.dp),
        ) {
            Text(
                "📋 تقرير جلسة المعلم",
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Black),
                color = SibaqColors.GoldDeep,
            )
            Spacer(modifier = Modifier.height(12.dp))
            Text("نتائج الطلاب", style = MaterialTheme.typography.titleMedium, color = Color(0xFF1A1A1A))
            if (report.students.isEmpty()) {
                Text("لا إجابات في هذه الجلسة.", style = MaterialTheme.typography.bodyLarge, color = Color(0xFF1A1A1A))
            } else {
                report.students.forEachIndexed { i, s ->
                    Text(
                        "${i + 1}. ${s.name}: ${s.correct} من ${s.answered} (${s.percent}%)",
                        style = MaterialTheme.typography.bodyLarge,
                        color = Color(0xFF1A1A1A),
                    )
                }
            }
            if (report.questions.isNotEmpty()) {
                Spacer(modifier = Modifier.height(12.dp))
                Text("نسبة الإجابة الصحيحة لكل سؤال", style = MaterialTheme.typography.titleMedium, color = Color(0xFF1A1A1A))
                report.questions.forEach { q ->
                    val label = questionText(q.questionId)?.take(60) ?: "سؤال ${q.questionId}"
                    Text(
                        "• $label — ${q.correct} من ${q.answered} (${q.percent}%)",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFF1A1A1A),
                    )
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                "🕌 سباق المعلومات",
                style = MaterialTheme.typography.titleMedium,
                color = SibaqColors.GoldDeep,
            )
        }
    }
}

/** Render the teacher report card off-screen (same path as result image). */
suspend fun renderTeacherReportImage(
    context: Context,
    report: com.sibaqalmaalumat.app.domain.usecase.TeacherReportRules.Report,
    questionText: (Int) -> String?,
): Bitmap = withContext(Dispatchers.Main) {
    val widthPx = 822
    val composeView = ComposeView(context)
    composeView.setContent {
        SibaqTheme(theme = "light") { TeacherReportCard(report, questionText) }
    }
    val widthSpec = View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY)
    val heightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
    composeView.measure(widthSpec, heightSpec)
    val heightPx = composeView.measuredHeight.coerceAtLeast(1)
    composeView.layout(0, 0, widthPx, heightPx)
    val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
    composeView.draw(Canvas(bitmap))
    bitmap
}

/** Share plain text via ACTION_SEND (teacher report text export). */
fun shareText(context: Context, text: String, chooserTitle: String): Boolean {
    return try {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(intent, chooserTitle))
        true
    } catch (_: Exception) {
        false
    }
}
