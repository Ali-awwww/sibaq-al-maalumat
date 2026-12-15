package com.sibaqalmaalumat.app.ui.home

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sibaqalmaalumat.app.data.local.MatchCacheEntity
import com.sibaqalmaalumat.app.domain.model.Profile
import com.sibaqalmaalumat.app.domain.model.RaceMode
import com.sibaqalmaalumat.app.domain.scoring.Scoring
import com.sibaqalmaalumat.app.ui.components.AvatarView
import com.sibaqalmaalumat.app.ui.components.CategoryPicker
import com.sibaqalmaalumat.app.ui.components.RaceTrack
import com.sibaqalmaalumat.app.ui.theme.SibaqColors

/**
 * Home screen (SPEC §3.1): start playing at once and know where you stand
 * today. One status line under the hero card, at most 6 mode cards visible.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onPlayNow: (com.sibaqalmaalumat.app.domain.model.Bot, Int) -> Unit,
    onMode: (RaceMode) -> Unit,
    onOpenProfile: () -> Unit,
    onOpenCampaign: () -> Unit,
    onOpenHifz: () -> Unit,
    onOpenSettings: () -> Unit,
    onShowOfflineMessage: (String) -> Unit,
    questsViewModel: QuestsViewModel? = null,
    wheelViewModel: WheelViewModel? = null,
    onOpenOnline: (String) -> Unit = {},
    onOpenAsync: () -> Unit = {},
    onOpenTeam: () -> Unit = {},
    onOpenTeacher: () -> Unit = {},
    onOpenLeague: () -> Unit = {},
    onOpenUpdate: (String) -> Unit = {},
    onDismissUpdate: () -> Unit = {},
    rejoinable: MatchCacheEntity? = null,
    onRejoin: () -> Unit = {},
    // Player-chosen question category (round 2); "" = «الكل».
    selectedCategory: String = "",
    onCategoryChange: (String) -> Unit = {},
    /** Remembered match-length pick (5/10/15/20) + its persistence. */
    questionCount: Int = com.sibaqalmaalumat.app.domain.usecase.MatchLength.DEFAULT,
    onSelectQuestionCount: (Int) -> Unit = {},
) {
    val ui by viewModel.ui.collectAsState()
    var showHowTo by remember { mutableStateOf(false) }
    var showAllModes by remember { mutableStateOf(false) }
    var giftClaimed by remember { mutableStateOf(false) }
    var showQuests by remember { mutableStateOf(false) }
    var showWheel by remember { mutableStateOf(false) }
    var showTimeTrialChoice by remember { mutableStateOf(false) }
    // Robot difficulty, chosen by the player (Ali): three clear levels.
    var selectedBot by remember {
        mutableStateOf(com.sibaqalmaalumat.app.domain.model.Bot.SIRAJ)
    }
    // Match length, chosen by the player and remembered (Ali).
    var selectedCount by remember(questionCount) { mutableStateOf(questionCount) }
    val sheetState = rememberModalBottomSheetState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        // Hero card: mini animated track + one big Play button.
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(24.dp),
            border = androidx.compose.foundation.BorderStroke(
                1.dp, SibaqColors.Gold.copy(alpha = 0.55f),
            ),
        ) {
            Column(modifier = Modifier.padding(18.dp)) {
                Text(
                    "🕌 سباق المعلومات",
                    style = MaterialTheme.typography.displaySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    "اختبر معلوماتك الإسلامية في سباق ممتع",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(12.dp))
                RaceTrack(
                    playerProgress = 0.35f,
                    opponentProgress = 0.3f,
                    playerName = "أنت",
                    opponentName = selectedBot.nameAr,
                )
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    "مستوى الروبوت",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(
                        com.sibaqalmaalumat.app.domain.model.Bot.SIRAJ to "سراج · سهل",
                        com.sibaqalmaalumat.app.domain.model.Bot.HAFIZ to "حافظ · متوسط",
                        com.sibaqalmaalumat.app.domain.model.Bot.QARI to "قارئ · صعب",
                    ).forEach { (bot, label) ->
                        OutlinedButton(
                            onClick = { selectedBot = bot },
                            modifier = Modifier.weight(1f).height(48.dp)
                                .semantics {
                                    contentDescription = "مستوى الروبوت: $label"
                                },
                            colors = if (bot == selectedBot) {
                                ButtonDefaults.outlinedButtonColors(
                                    containerColor = SibaqColors.Gold.copy(alpha = 0.25f),
                                )
                            } else {
                                ButtonDefaults.outlinedButtonColors()
                            },
                        ) {
                            Text(
                                (if (bot == selectedBot) "✓ " else "") + label,
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
                CategoryPicker(
                    selectedCategory = selectedCategory,
                    onCategoryChange = onCategoryChange,
                    note = "تسري على التدريب والبقاء وسباق الزمن والبطولة",
                )
                Spacer(modifier = Modifier.height(12.dp))
                com.sibaqalmaalumat.app.ui.components.QuestionCountPicker(
                    selectedCount = selectedCount,
                    onSelectCount = { n ->
                        selectedCount = n
                        onSelectQuestionCount(n)
                    },
                )
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = { onPlayNow(selectedBot, selectedCount) },
                    modifier = Modifier.fillMaxWidth().height(60.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = SibaqColors.Gold, contentColor = androidx.compose.ui.graphics.Color(0xFF1A1206)),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Text("▶ العب الآن", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Black))
                }
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { showHowTo = !showHowTo },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) {
                    Text("كيف تُلعب؟", style = MaterialTheme.typography.labelLarge)
                }
                if (showHowTo) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text("1. أجب عن السؤال قبل انتهاء الوقت.", style = MaterialTheme.typography.bodyMedium)
                    Text("2. الإجابة قبل الخصم تمنحك 10 نقاط، وبعده 5.", style = MaterialTheme.typography.bodyMedium)
                    Text("3. أكمل $selectedCount أسئلة وافُز بالسباق!", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }

        // One status line: the single most important thing today.
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = when {
                ui.giftAvailable && !giftClaimed -> "🎁 هدية اليوم بانتظارك"
                !ui.dailyDone -> "تحدي اليوم جاهز — 5 أسئلة"
                else -> "أكملت تحدي اليوم ✓"
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center,
        )

        Spacer(modifier = Modifier.height(10.dp))

        // Update card (slice 8, SPEC §4.14): only for a strictly newer version.
        if (ui.updateInfo != null) {
            val info = ui.updateInfo!!
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = SibaqColors.Gold.copy(alpha = 0.2f)),
                shape = RoundedCornerShape(16.dp),
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("⬆️ يوجد تحديث جديد ${info.version}", style = MaterialTheme.typography.titleMedium)
                    if (info.notes.isNotBlank()) {
                        Text(info.notes, style = MaterialTheme.typography.bodyMedium)
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { onOpenUpdate(info.apkUrl) },
                            modifier = Modifier.height(48.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = SibaqColors.Gold, contentColor = androidx.compose.ui.graphics.Color(0xFF1A1206)),
                        ) {
                            Text("تحديث", style = MaterialTheme.typography.labelLarge)
                        }
                        OutlinedButton(
                            onClick = onDismissUpdate,
                            modifier = Modifier.height(48.dp),
                        ) {
                            Text("لا تذكرني اليوم", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
        }

        // Rejoin an interrupted live race (slice 6, SPEC §2.2-أ).
        if (rejoinable != null) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = SibaqColors.Gold.copy(alpha = 0.2f)),
                shape = RoundedCornerShape(16.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("انقطع سباقك الحي — أكمل من حيث توقفت", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Button(
                        onClick = onRejoin,
                        modifier = Modifier.height(48.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = SibaqColors.Gold, contentColor = androidx.compose.ui.graphics.Color(0xFF1A1206)),
                    ) {
                        Text("أكمل السباق", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
        }

        // Streak card + daily gift.
        Card(
            modifier = Modifier.fillMaxWidth().then(
                if (ui.giftAvailable && !giftClaimed) {
                    Modifier.clickable {
                        viewModel.claimDailyGift()
                        giftClaimed = true
                    }.semantics { contentDescription = "خذ هدية اليوم" }
                } else {
                    Modifier
                },
            ),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text("🔥 سلسلة الأيام: ${ui.streakDays}", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "●".repeat(ui.streakDays.coerceIn(0, 7)) +
                            "○".repeat(7 - ui.streakDays.coerceIn(0, 7)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    if (ui.newQuestionsCount != null) {
                        Text(
                            text = "أسئلة جديدة لك: ${ui.newQuestionsCount}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (ui.giftAvailable && !giftClaimed) {
                    Text(
                        "🎁 خذ هديتك",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                } else if (ui.giftResult != null) {
                    Text("هديتك اليوم: ${ui.giftResult}", style = MaterialTheme.typography.labelLarge)
                } else {
                    Text("هدية اليوم ✓", style = MaterialTheme.typography.labelLarge)
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Profile mini card.
        ProfileMiniCard(profile = ui.profile, onClick = onOpenProfile)

        Spacer(modifier = Modifier.height(10.dp))

        // Stats grid: wins / accuracy / best streak.
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StatCard("الفوز", "${ui.profile.wins}", Modifier.weight(1f))
            StatCard("الدقة", "${(ui.profile.accuracy * 100).toInt()}%", Modifier.weight(1f))
            StatCard("السلسلة", "${ui.profile.bestStreak}", Modifier.weight(1f))
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Daily challenge card.
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(16.dp),
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
                Text("📅 التحدي اليومي", style = MaterialTheme.typography.titleMedium)
                Text(
                    if (ui.dailyDone) "أكملته ✓ وكسبت 50 نقطة خبرة" else "لم تُكمل تحدي اليوم بعد — 5 أسئلة",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = { onMode(RaceMode.DAILY) },
                    enabled = !ui.dailyDone,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = SibaqColors.Gold, contentColor = androidx.compose.ui.graphics.Color.Black),
                ) {
                    Text(if (ui.dailyDone) "أكملت تحدي اليوم ✓" else "العب التحدي", style = MaterialTheme.typography.labelLarge, color = androidx.compose.ui.graphics.Color.Black)
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Mode grid — at most 6 visible cards (SPEC §3.1).
        Text("أنماط اللعب", style = MaterialTheme.typography.titleLarge)
        Spacer(modifier = Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ModeCard("🎯 تدريب", "ضد ${selectedBot.nameAr} · ${selectedCategory.ifEmpty { "كل الفئات" }} · $selectedCount أسئلة", ready = true, modifier = Modifier.weight(1f)) { onPlayNow(selectedBot, selectedCount) }
                ModeCard("🔥 البقاء", "خطأ واحد ينهي السباق", ready = true, modifier = Modifier.weight(1f)) { onMode(RaceMode.SURVIVAL) }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ModeCard("⏱ سباق الزمن", "60 أو 120 ثانية", ready = true, modifier = Modifier.weight(1f)) { showTimeTrialChoice = true }
                ModeCard("🗺 الحملة", "50 مستوى", ready = true, modifier = Modifier.weight(1f)) { onOpenCampaign() }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ModeCard("🌐 سباق سريع", "مطابقة عشوائية", ready = false, modifier = Modifier.weight(1f)) {
                    onOpenOnline("random")
                }
                ModeCard("👑 البطولة", "3 جولات إقصائية", ready = true, modifier = Modifier.weight(1f)) {
                    onMode(RaceMode.TOURNAMENT)
                }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedButton(
            onClick = { showAllModes = !showAllModes },
            modifier = Modifier.fillMaxWidth().height(48.dp),
        ) {
            Text(if (showAllModes) "إخفاء الأنماط الأخرى" else "كل الأنماط", style = MaterialTheme.typography.labelLarge)
        }
        if (showAllModes) {
            Spacer(modifier = Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ModeCard("📖 الحفظ", "4 أنواع تدريب", ready = true, modifier = Modifier.weight(1f)) { onOpenHifz() }
                    ModeCard("🔑 غرفة أصدقاء", "أنشئ أو انضم برمز", ready = false, modifier = Modifier.weight(1f)) {
                        onOpenOnline("friend")
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ModeCard("🔄 غير متزامن", "العب في وقتك", ready = false, modifier = Modifier.weight(1f)) {
                        onOpenAsync()
                    }
                    ModeCard("🏫 المعلم", "جلسة أسئلة حية", ready = false, modifier = Modifier.weight(1f)) {
                        onOpenTeacher()
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ModeCard("⚔️ فريقي", "معركة محاكاة", ready = true, modifier = Modifier.weight(1f)) {
                        onOpenTeam()
                    }
                    ModeCard("🔍 مشاهدة", "شاهد سباقاً حياً", ready = false, modifier = Modifier.weight(1f)) {
                        onOpenOnline("live")
                    }
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Quick tools row.
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { /* kids mode toggle lives in settings; here it opens settings */ onOpenSettings() }, modifier = Modifier.weight(1f).height(48.dp)) {
                Text("🎈 إعدادات الأطفال", style = MaterialTheme.typography.labelLarge)
            }
            OutlinedButton(onClick = { if (questsViewModel != null) showQuests = true else onShowOfflineMessage("المهام غير متاحة") }, modifier = Modifier.weight(1f).height(48.dp)) {
                Text("✅ المهام: ${ui.questsDone} من 3", style = MaterialTheme.typography.labelLarge)
            }
            OutlinedButton(onClick = { if (wheelViewModel != null) showWheel = true else onShowOfflineMessage("العجلة غير متاحة") }, modifier = Modifier.weight(1f).height(48.dp)) {
                Text("🎡 العجلة", style = MaterialTheme.typography.labelLarge)
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Discover (slice 8, SPEC §2.4-15): weekly top players + «رائجة لديك».
        Text("🔍 اكتشف", style = MaterialTheme.typography.titleLarge)
        Spacer(modifier = Modifier.height(8.dp))
        Card(
            modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenLeague),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(16.dp),
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text("🏆 الدوري الأسبوعي — ${ui.weeklyTier.labelAr}", style = MaterialTheme.typography.titleMedium)
                Text(
                    "نقاط خبرتي هذا الأسبوع: ${ui.weeklyPoints} · اضغط لعرض اللوحة",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(16.dp),
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text("📈 رائجة لديك", style = MaterialTheme.typography.titleMedium)
                if (ui.trending.isEmpty()) {
                    Text(
                        "العب سباقات لتظهر مواضيعك الرائجة هنا.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    ui.trending.forEach { (category, count) ->
                        Text("• $category — $count ${if (count == 1) "مرة" else "مرات"}", style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (ui.recentOpponents.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("خصومك الأخيرون:", style = MaterialTheme.typography.titleMedium)
                    ui.recentOpponents.take(3).forEach { (name, best) ->
                        Text("• $name — أفضل نتيجة $best", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // "Did you know" banner + sources.
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = SibaqColors.Gold.copy(alpha = 0.12f)),
            shape = RoundedCornerShape(16.dp),
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text("هل تعلم؟", style = MaterialTheme.typography.titleMedium)
                Text(
                    "أول سورة نزلت كاملة هي سورة الفاتحة، وهي أعظم سورة في القرآن.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "المصادر: القرآن الكريم، صحيح البخاري ومسلم، كتب السيرة والتاريخ المعتمدة.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
        Text(
            "سباق المعلومات · v${com.sibaqalmaalumat.app.BuildConfig.VERSION_NAME}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(16.dp))
    }

    if (showTimeTrialChoice) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showTimeTrialChoice = false },
            title = { Text("سباق الزمن — اختر المدة") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            showTimeTrialChoice = false
                            onMode(RaceMode.TIME_TRIAL_60)
                        },
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SibaqColors.Gold,
                            contentColor = androidx.compose.ui.graphics.Color(0xFF1A1206),
                        ),
                    ) { Text("60 ثانية", style = MaterialTheme.typography.labelLarge) }
                    Button(
                        onClick = {
                            showTimeTrialChoice = false
                            onMode(RaceMode.TIME_TRIAL_120)
                        },
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SibaqColors.Gold,
                            contentColor = androidx.compose.ui.graphics.Color(0xFF1A1206),
                        ),
                    ) { Text("120 ثانية", style = MaterialTheme.typography.labelLarge) }
                }
            },
            confirmButton = {},
            dismissButton = {
                androidx.compose.material3.TextButton(
                    onClick = { showTimeTrialChoice = false },
                    modifier = Modifier.height(48.dp),
                ) { Text("إلغاء") }
            },
        )
    }

    // One reusable bottom sheet (SPEC §3): quests and wheel open here.
    if (showQuests && questsViewModel != null) {
        ModalBottomSheet(onDismissRequest = { showQuests = false }, sheetState = sheetState) {
            QuestsSheetContent(viewModel = questsViewModel, onDismiss = { showQuests = false })
        }
    }
    if (showWheel && wheelViewModel != null) {
        ModalBottomSheet(onDismissRequest = { showWheel = false }, sheetState = sheetState) {
            WheelSheetContent(viewModel = wheelViewModel, onDismiss = { showWheel = false })
        }
    }
}

@Composable
private fun ProfileMiniCard(profile: Profile, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            AvatarView(avatar = profile.avatar, name = profile.name, size = 52.dp)
            Column(modifier = Modifier.padding(start = 12.dp).weight(1f)) {
                Text(profile.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    "${profile.title.labelAr} · المستوى ${Scoring.levelForXp(profile.xp)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(6.dp))
                // XP bar, labelled in Arabic so RTL cannot flip the numbers.
                val inLevel = Scoring.xpInLevel(profile.xp)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .semantics { contentDescription = "$inLevel من 250 نقطة خبرة" },
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(inLevel / 250f)
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(SibaqColors.Emerald),
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    "$inLevel من 250 نقطة خبرة",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun StatCard(label: String, value: String, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(14.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(value, style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Black))
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ModeCard(
    title: String,
    subtitle: String,
    ready: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Card(
        modifier = modifier.heightIn(min = 48.dp).clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(18.dp),
        border = androidx.compose.foundation.BorderStroke(
            1.dp, MaterialTheme.colorScheme.outlineVariant,
        ),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                text = if (ready) "جاهز ✓" else "يحتاج إنترنت",
                style = MaterialTheme.typography.labelSmall,
                color = if (ready) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
            )
        }
    }
}
