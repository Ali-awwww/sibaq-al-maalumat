package com.sibaqalmaalumat.app.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sibaqalmaalumat.app.data.local.SettingsStore
import com.sibaqalmaalumat.app.data.repository.ProfileRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

data class SettingsUiState(
    val language: String = "ar",
    val theme: String = "dark",
    val soundFx: Boolean = true,
    val music: Boolean = false,
    val haptics: Boolean = true,
    val kidsMode: Boolean = false,
    val autoAdvance: Boolean = true,
    val notifications: Boolean = false,
)

/** Standalone settings (slice 3, SPEC §3.8). */
class SettingsViewModel(
    private val settings: SettingsStore,
    private val profiles: ProfileRepository,
) : ViewModel() {

    private val _ui = MutableStateFlow(SettingsUiState())
    val ui: StateFlow<SettingsUiState> = _ui.asStateFlow()

    init {
        viewModelScope.launch {
            refreshFromProfile()
        }
    }

    private suspend fun refreshFromProfile() {
        val p = profiles.get()
        _ui.value = _ui.value.copy(
            language = p.language,
            theme = p.theme,
            soundFx = p.soundFx,
            music = p.music,
            haptics = p.haptics,
            kidsMode = p.kidsMode,
            autoAdvance = settings.autoAdvance.first(),
        )
    }

    fun setLanguage(value: String, onSaved: () -> Unit = {}) =
        updateState({ it.copy(language = value) }, onSaved)
    fun setTheme(value: String) = updateState({ it.copy(theme = value) })
    fun setSoundFx(value: Boolean) = updateState({ it.copy(soundFx = value) })
    fun setMusic(value: Boolean) = updateState({ it.copy(music = value) })
    fun setHaptics(value: Boolean) = updateState({ it.copy(haptics = value) })
    fun setKidsMode(value: Boolean) = updateState({ it.copy(kidsMode = value) })
    fun setAutoAdvance(value: Boolean) {
        viewModelScope.launch {
            _ui.value = _ui.value.copy(autoAdvance = value)
            settings.setAutoAdvance(value)
        }
    }
    fun setNotifications(value: Boolean) = updateState({ it.copy(notifications = value) })

    private fun updateState(
        transform: (SettingsUiState) -> SettingsUiState,
        onSaved: () -> Unit = {},
    ) {
        viewModelScope.launch {
            val next = transform(_ui.value)
            _ui.value = next
            val p = profiles.get()
            profiles.save(
                p.copy(
                    language = next.language,
                    theme = next.theme,
                    soundFx = next.soundFx,
                    music = next.music,
                    haptics = next.haptics,
                    kidsMode = next.kidsMode,
                ),
            )
            settings.setLanguage(next.language)
            settings.setTheme(next.theme)
            settings.setSoundFx(next.soundFx)
            settings.setMusic(next.music)
            settings.setHaptics(next.haptics)
            settings.setKidsMode(next.kidsMode)
            onSaved()
        }
    }

    /**
     * Clear local play data (with confirmation in the UI). Only the
     * play fields zero and the race history is deleted; identity and
     * settings survive (Konan 2026-12-16 — this used to save a fresh
     * Profile(), wiping language/theme/sound/haptics/kids/name/
     * avatar/companion despite the dialog promising settings stay,
     * and left the SettingsStore mirror inconsistent). The preserved
     * settings are re-mirrored so profile and store agree.
     */
    fun clearLocalData(onDone: () -> Unit) {
        viewModelScope.launch {
            val cleared = profiles.clearPlayData()
            settings.setLanguage(cleared.language)
            settings.setTheme(cleared.theme)
            settings.setSoundFx(cleared.soundFx)
            settings.setMusic(cleared.music)
            settings.setHaptics(cleared.haptics)
            settings.setKidsMode(cleared.kidsMode)
            refreshFromProfile()
            onDone()
        }
    }
}

/**
 * Settings screen (SPEC §3.8): language (AR/EN switches direction at once),
 * theme, sound FX, music (off by default), haptics, notifications, kids
 * mode, clear local data, about.
 */
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    notificationPermissionGranted: Boolean,
) {
    val ui by viewModel.ui.collectAsState()
    var showClearConfirm by remember { mutableStateOf(false) }
    var cleared by remember { mutableStateOf(false) }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("مسح بيانات اللعب المحلية؟") },
            text = { Text("سيُصفَّر ملفك المحلي (النقاط، الإنجازات، السجل). مستويات الحملة وإعداداتك تبقى كما هي. لا يمكن التراجع.") },
            confirmButton = {
                Button(
                    onClick = {
                        showClearConfirm = false
                        viewModel.clearLocalData { cleared = true }
                    },
                    modifier = Modifier.height(48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) { Text("مسح") }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }, modifier = Modifier.height(48.dp)) { Text("إلغاء") }
            },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack, modifier = Modifier.height(48.dp)) {
                Text("→ رجوع", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(modifier = Modifier.weight(1f))
            Text("الإعدادات", style = MaterialTheme.typography.titleLarge)
        }
        Spacer(modifier = Modifier.height(14.dp))

        SectionCard("اللغة") {
            val context = androidx.compose.ui.platform.LocalContext.current
            Row(modifier = Modifier.fillMaxWidth()) {
                OptionChip("العربية", selected = ui.language == "ar", modifier = Modifier.weight(1f)) {
                    viewModel.setLanguage("ar") {
                        (context as? android.app.Activity)?.recreate()
                    }
                }
                OptionChip("English", selected = ui.language == "en", modifier = Modifier.weight(1f)) {
                    viewModel.setLanguage("en") {
                        (context as? android.app.Activity)?.recreate()
                    }
                }
            }
            Text(
                "تبديل اللغة يعكس اتجاه الواجهة فوراً (RTL/LTR)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(modifier = Modifier.height(10.dp))

        SectionCard("السمة") {
            Row(modifier = Modifier.fillMaxWidth()) {
                OptionChip("داكن", selected = ui.theme == "dark", modifier = Modifier.weight(1f)) { viewModel.setTheme("dark") }
                OptionChip("فاتح", selected = ui.theme == "light", modifier = Modifier.weight(1f)) { viewModel.setTheme("light") }
                OptionChip("النظام", selected = ui.theme == "system", modifier = Modifier.weight(1f)) { viewModel.setTheme("system") }
            }
        }
        Spacer(modifier = Modifier.height(10.dp))

        SectionCard("الصوت والاهتزاز") {
            ToggleRow("المؤثرات الصوتية", ui.soundFx) { viewModel.setSoundFx(it) }
            ToggleRow("الاهتزاز", ui.haptics) { viewModel.setHaptics(it) }
        }
        Spacer(modifier = Modifier.height(10.dp))

        SectionCard("الإشعارات") {
            ToggleRow("تذكيرات محلية", ui.notifications && notificationPermissionGranted) {
                if (it) {
                    viewModel.setNotifications(true)
                    if (!notificationPermissionGranted) onRequestNotificationPermission()
                } else {
                    viewModel.setNotifications(false)
                }
            }
            if (!notificationPermissionGranted) {
                Text(
                    "تحتاج إذن الإشعارات — فعّله عند الطلب أو من إعدادات النظام",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(modifier = Modifier.height(10.dp))

        SectionCard("اللعب") {
            ToggleRow(
                androidx.compose.ui.res.stringResource(com.sibaqalmaalumat.app.R.string.settings_kids_mode),
                ui.kidsMode,
            ) { viewModel.setKidsMode(it) }
            ToggleRow(
                androidx.compose.ui.res.stringResource(com.sibaqalmaalumat.app.R.string.settings_auto_advance),
                ui.autoAdvance,
            ) { viewModel.setAutoAdvance(it) }
            Text(
                androidx.compose.ui.res.stringResource(com.sibaqalmaalumat.app.R.string.settings_auto_advance_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(modifier = Modifier.height(10.dp))

        SectionCard("البيانات") {
            OutlinedButton(
                onClick = { showClearConfirm = true },
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) {
                Text("مسح بيانات اللعب المحلية")
            }
            if (cleared) {
                Text("تم المسح", style = MaterialTheme.typography.bodyMedium)
            }
        }
        Spacer(modifier = Modifier.height(10.dp))

        SectionCard("عن التطبيق") {
            Text("سباق المعلومات — v${com.sibaqalmaalumat.app.BuildConfig.VERSION_NAME} (${com.sibaqalmaalumat.app.BuildConfig.VERSION_CODE})", style = MaterialTheme.typography.bodyMedium)
            Text("سياسة الخصوصية: لا حساب، لا بيانات تُرسل دون إذنك.", style = MaterialTheme.typography.bodySmall)
            Text(
                "المصادر: القرآن الكريم، صحيح البخاري ومسلم، كتب السيرة والتاريخ المعتمدة.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(14.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .toggleable(
                value = checked,
                role = androidx.compose.ui.semantics.Role.Switch,
                onValueChange = onChange,
            )
            .semantics { contentDescription = label },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        // The row is the clickable target (>=48dp); the Switch itself is display-only.
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun OptionChip(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Card(
        modifier = modifier
            .padding(2.dp)
            .height(48.dp)
            .clickable(onClick = onClick)
            .semantics {
                contentDescription = label
                stateDescription = if (selected) "مختار" else "غير مختار"
            },
        colors = CardDefaults.cardColors(
            containerColor = if (selected) com.sibaqalmaalumat.app.ui.theme.SibaqColors.Gold
            else MaterialTheme.colorScheme.surfaceVariant,
        ),
        shape = RoundedCornerShape(12.dp),
    ) {
        androidx.compose.foundation.layout.Box(
            modifier = Modifier.fillMaxWidth().height(48.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) {
                    androidx.compose.ui.graphics.Color(0xFF1A1206)
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            )
        }
    }
}
