package com.sibaqalmaalumat.app.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import android.content.Intent
import android.net.Uri
import com.sibaqalmaalumat.app.R
import com.sibaqalmaalumat.app.data.remote.SupabaseConfig
import com.sibaqalmaalumat.app.domain.model.Achievement
import com.sibaqalmaalumat.app.domain.model.Avatar
import com.sibaqalmaalumat.app.domain.model.SibaqCompanion
import com.sibaqalmaalumat.app.domain.model.League
import com.sibaqalmaalumat.app.domain.scoring.Scoring
import com.sibaqalmaalumat.app.ui.components.AvatarView
import com.sibaqalmaalumat.app.ui.theme.SibaqColors

/**
 * Profile screen (SPEC §3.7): avatar picker, name, title + level + XP bar,
 * KPI grid, EN counter, companion picker, league box, achievements grid.
 */
@Composable
fun ProfileScreen(
    viewModel: ProfileViewModel,
    onOpenSettings: () -> Unit,
    onOpenRanks: () -> Unit,
) {
    val ui by viewModel.ui.collectAsState()
    // Returning from the browser after Google sign-in resumes this
    // screen with the same ViewModel; refresh so the account card
    // shows the new signed-in state without leaving and re-entering.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.refresh()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val profile = ui.profile
    var editingName by remember { mutableStateOf(false) }
    var nameDraft by remember { mutableStateOf(profile.name) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AvatarView(avatar = profile.avatar, name = profile.name, size = 72.dp)
            Column(modifier = Modifier.padding(start = 14.dp).weight(1f)) {
                if (editingName) {
                    OutlinedTextField(
                        value = nameDraft,
                        onValueChange = { nameDraft = it.take(24) },
                        singleLine = true,
                        label = { Text("الاسم") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row {
                        TextButton(
                            onClick = {
                                viewModel.setName(nameDraft.trim().ifEmpty { "ضيف" })
                                editingName = false
                            },
                            modifier = Modifier.height(48.dp),
                        ) {
                            Text("حفظ الاسم", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        }
                        TextButton(
                            onClick = { editingName = false },
                            modifier = Modifier.height(48.dp),
                        ) {
                            Text("إلغاء", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                } else {
                    Text(profile.name, style = MaterialTheme.typography.headlineMedium)
                    TextButton(
                        onClick = {
                            nameDraft = profile.name
                            editingName = true
                        },
                        modifier = Modifier.height(48.dp),
                    ) {
                        Text("تعديل الاسم", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    }
                }
                Text(
                    "${profile.title.labelAr} · المستوى ${Scoring.levelForXp(profile.xp)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        // XP bar.
        val inLevel = Scoring.xpInLevel(profile.xp)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(10.dp)
                .semantics { contentDescription = "$inLevel من 250 نقطة خبرة" },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(5.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(inLevel / 250f)
                    .height(10.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(SibaqColors.Accent),
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text("$inLevel من 250 نقطة خبرة", style = MaterialTheme.typography.labelMedium)

        if (SupabaseConfig.GOOGLE_SIGN_IN_ENABLED) {
            val context = LocalContext.current
            Spacer(modifier = Modifier.height(14.dp))
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(12.dp),
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
                    Text("الحساب", style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(4.dp))
                    if (ui.signedInWithGoogle) {
                        Text(
                            "أنت مسجل الدخول بحساب Google. تقدمك على هذا الجهاز محفوظ كما هو.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        TextButton(
                            onClick = { viewModel.signOut() },
                            modifier = Modifier.height(48.dp),
                        ) {
                            Text("تسجيل الخروج", style = MaterialTheme.typography.labelLarge)
                        }
                    } else {
                        Text(
                            "تلعب الآن كضيف. سجل الدخول بحساب Google لحفظ حسابك، وتقدمك الحالي يبقى كما هو.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(
                            onClick = {
                                viewModel.beginGoogleSignIn { url ->
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                }
                            },
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                        ) {
                            Text("تسجيل الدخول بـ Google", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))
        // KPI grid.
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Kpi("فوز", "${profile.wins}", Modifier.weight(1f))
            Kpi("لعب", "${profile.games}", Modifier.weight(1f))
            Kpi("دقة", "${(profile.accuracy * 100).toInt()}%", Modifier.weight(1f))
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Kpi("أفضل سلسلة", "${profile.bestStreak}", Modifier.weight(1f))
            Kpi("أفضل بقاء", "${profile.bestSurvivalStreak}", Modifier.weight(1f))
            Kpi("أفضل زمن", "60ث: ${profile.bestTimeTrial60} · 120ث: ${profile.bestTimeTrial120}", Modifier.weight(1f))
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            "${ui.englishQuestionCount} من ${ui.totalQuestions} سؤالاً بالإنجليزية",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Spacer(modifier = Modifier.height(16.dp))
        Text("الأفاتار", style = MaterialTheme.typography.titleLarge)
        Spacer(modifier = Modifier.height(8.dp))
        androidx.compose.foundation.layout.FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Avatar.entries.forEach { avatar ->
                AvatarView(
                    avatar = avatar,
                    name = profile.name,
                    size = 48.dp,
                    onClick = { viewModel.setAvatar(avatar) },
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
        Text("المرافق", style = MaterialTheme.typography.titleLarge)
        Spacer(modifier = Modifier.height(8.dp))
        SibaqCompanion.entries.forEach { companion ->
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .heightIn(min = 48.dp)
                    .clickable { viewModel.setCompanion(companion) }
                    .semantics {
                        contentDescription = "المرافق ${companion.labelAr}"
                        stateDescription =
                            if (companion.id == profile.companionId) "مختار" else "غير مختار"
                    },
                colors = CardDefaults.cardColors(
                    containerColor = if (companion.id == profile.companionId) SibaqColors.Accent.copy(alpha = 0.16f)
                    else MaterialTheme.colorScheme.surface,
                ),
                shape = RoundedCornerShape(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("${companion.emoji} ${companion.labelAr}", style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.weight(1f))
                    if (companion.id == profile.companionId) {
                        Icon(
                            painter = painterResource(R.drawable.ic_check),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
        // League box.
        Card(
            modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenRanks),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(14.dp),
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text("الدوري", style = MaterialTheme.typography.titleMedium)
                Text(
                    "دوريك الحالي: ${League.forPoints(profile.xp).labelAr}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "اضغط لعرض لوحة الترتيب",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
        Text("الإنجازات", style = MaterialTheme.typography.titleLarge)
        Spacer(modifier = Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Achievement.entries.chunked(2).forEach { row ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { achievement ->
                        val unlocked = achievement.id in profile.achievements
                        Card(
                            modifier = Modifier.weight(1f),
                            colors = CardDefaults.cardColors(
                                containerColor = if (unlocked) SibaqColors.Gold.copy(alpha = 0.16f)
                                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            ),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text("${achievement.emoji} ${achievement.labelAr}", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    achievement.conditionAr,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    if (unlocked) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_check),
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.secondary,
                                            modifier = Modifier.size(14.dp),
                                        )
                                    }
                                    Text(
                                        stringResource(
                                            if (unlocked) R.string.profile_achievement_unlocked
                                            else R.string.profile_achievement_locked,
                                        ),
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                }
                            }
                        }
                    }
                    if (row.size == 1) Spacer(modifier = Modifier.weight(1f))
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
        Text("الإصدار الحالي: v${com.sibaqalmaalumat.app.BuildConfig.VERSION_NAME} (${com.sibaqalmaalumat.app.BuildConfig.VERSION_CODE})", style = MaterialTheme.typography.bodyMedium)
        Spacer(modifier = Modifier.height(8.dp))
        TextButton(onClick = onOpenSettings, modifier = Modifier.height(48.dp)) {
            Text("الإعدادات", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun Kpi(label: String, value: String, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(value, style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Black))
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
