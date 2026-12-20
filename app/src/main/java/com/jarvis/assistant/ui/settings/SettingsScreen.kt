package com.jarvis.assistant.ui.settings

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AccessibilityNew
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.assistant.R
import com.jarvis.assistant.data.ConnectionTestState
import com.jarvis.assistant.data.JarvisUiState
import com.jarvis.assistant.data.ThemeMode
import com.jarvis.assistant.data.VoiceOption
import com.jarvis.assistant.data.VoicePreviewState
import com.jarvis.assistant.data.WakeModelState
import com.jarvis.assistant.wake.VoskModelManager

private enum class ActiveSettingsSheet {
    NONE,
    API_KEY,
    VOICE,
    WAKE_WORD,
    THEME,
    PHONE_CONTROL
}

/**
 * Exactly FIVE settings rows as specified:
 * 1. API Key
 * 2. Voice
 * 3. Wake Word
 * 4. Theme
 * 5. Phone Control
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    uiState: JarvisUiState,
    onClose: () -> Unit,
    onSaveApiKey: (String) -> Boolean,
    onClearApiKey: () -> Unit,
    onTestConnection: () -> Unit,
    onSelectVoice: (VoiceOption) -> Unit,
    onToggleWakeWord: (Boolean) -> Unit,
    onDownloadWakeModel: () -> Unit,
    onCancelWakeDownload: () -> Unit,
    onDeleteWakeModel: () -> Unit,
    onSelectTheme: (ThemeMode) -> Unit,
    onRequestMicPermission: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onClose)

    val context = LocalContext.current
    val bg = MaterialTheme.colorScheme.background
    val fg = MaterialTheme.colorScheme.onBackground
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val border = MaterialTheme.colorScheme.outline

    var activeSheet by remember { mutableStateOf(ActiveSettingsSheet.NONE) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(bg)
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 600.dp)
                .align(Alignment.TopCenter)
                .padding(horizontal = 20.dp)
        ) {
            // Top Bar
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp, bottom = 16.dp)
            ) {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.testTag("settings_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = stringResource(R.string.action_back),
                        tint = fg
                    )
                }
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.settings_title),
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Normal),
                    color = fg
                )
            }

            HorizontalDivider(color = border, thickness = 1.dp)

            // Row 1: API Key
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
            ) {
                SettingsRow(
                    icon = Icons.Outlined.Key,
                    title = stringResource(R.string.settings_row_api_key),
                    subtitle = if (uiState.hasApiKey) uiState.maskedApiKey else "Not configured",
                    testTag = "settings_row_api_key",
                    onClick = { activeSheet = ActiveSettingsSheet.API_KEY }
                )
                HorizontalDivider(color = border.copy(alpha = 0.7f), thickness = 1.dp)

                // Row 2: Voice
                SettingsRow(
                    icon = Icons.Outlined.GraphicEq,
                    title = stringResource(R.string.settings_row_voice),
                    subtitle = "${uiState.selectedVoice.voiceName} · ${uiState.selectedVoice.styleHint}",
                    testTag = "settings_row_voice",
                    onClick = { activeSheet = ActiveSettingsSheet.VOICE }
                )
                HorizontalDivider(color = border.copy(alpha = 0.7f), thickness = 1.dp)

                // Row 3: Wake Word
                SettingsRow(
                    icon = Icons.Outlined.Mic,
                    title = stringResource(R.string.settings_row_wake_word),
                    subtitle = if (uiState.wakeWordEnabled) {
                        "On · ${uiState.wakeStatusText}"
                    } else {
                        "Off"
                    },
                    testTag = "settings_row_wake_word",
                    onClick = { activeSheet = ActiveSettingsSheet.WAKE_WORD }
                )
                HorizontalDivider(color = border.copy(alpha = 0.7f), thickness = 1.dp)

                // Row 4: Theme
                SettingsRow(
                    icon = Icons.Outlined.Contrast,
                    title = stringResource(R.string.settings_row_theme),
                    subtitle = uiState.themeMode.label,
                    testTag = "settings_row_theme",
                    onClick = { activeSheet = ActiveSettingsSheet.THEME }
                )
                HorizontalDivider(color = border.copy(alpha = 0.7f), thickness = 1.dp)

                // Row 5: Phone Control
                SettingsRow(
                    icon = Icons.Outlined.AccessibilityNew,
                    title = stringResource(R.string.settings_row_phone_control),
                    subtitle = if (uiState.accessibilityEnabled) "Enabled" else "Disabled",
                    testTag = "settings_row_phone_control",
                    onClick = { activeSheet = ActiveSettingsSheet.PHONE_CONTROL }
                )
                HorizontalDivider(color = border.copy(alpha = 0.7f), thickness = 1.dp)
            }

            Text(
                text = "MODEL · ${uiState.activeModel}",
                style = MaterialTheme.typography.labelMedium,
                color = muted.copy(alpha = 0.75f),
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(vertical = 16.dp)
            )
        }
    }

    if (activeSheet != ActiveSettingsSheet.NONE) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { activeSheet = ActiveSettingsSheet.NONE },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            contentColor = fg
        ) {
            when (activeSheet) {
                ActiveSettingsSheet.API_KEY -> ApiKeySheet(
                    uiState = uiState,
                    context = context,
                    onSave = onSaveApiKey,
                    onClear = onClearApiKey,
                    onTest = onTestConnection,
                    onDismiss = { activeSheet = ActiveSettingsSheet.NONE }
                )
                ActiveSettingsSheet.VOICE -> VoiceSheet(
                    uiState = uiState,
                    onSelectVoice = onSelectVoice,
                    onDismiss = { activeSheet = ActiveSettingsSheet.NONE }
                )
                ActiveSettingsSheet.WAKE_WORD -> WakeWordSheet(
                    uiState = uiState,
                    context = context,
                    onToggleWakeWord = onToggleWakeWord,
                    onDownloadModel = onDownloadWakeModel,
                    onCancelDownload = onCancelWakeDownload,
                    onDeleteModel = onDeleteWakeModel,
                    onRequestMicPermission = onRequestMicPermission,
                    onRequestNotificationPermission = onRequestNotificationPermission
                )
                ActiveSettingsSheet.THEME -> ThemeSheet(
                    selected = uiState.themeMode,
                    onSelect = {
                        onSelectTheme(it)
                        activeSheet = ActiveSettingsSheet.NONE
                    }
                )
                ActiveSettingsSheet.PHONE_CONTROL -> PhoneControlSheet(
                    uiState = uiState,
                    context = context
                )
                ActiveSettingsSheet.NONE -> Unit
            }
        }
    }
}

@Composable
private fun SettingsRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    testTag: String,
    onClick: () -> Unit
) {
    val fg = MaterialTheme.colorScheme.onBackground
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag)
            .clickable(onClick = onClick)
            .padding(vertical = 18.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.width(18.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = fg
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = muted
            )
        }
        Icon(
            imageVector = Icons.Outlined.ChevronRight,
            contentDescription = null,
            tint = muted,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
private fun ApiKeySheet(
    uiState: JarvisUiState,
    context: Context,
    onSave: (String) -> Boolean,
    onClear: () -> Unit,
    onTest: () -> Unit,
    onDismiss: () -> Unit
) {
    val fg = MaterialTheme.colorScheme.onSurface
    val bg = MaterialTheme.colorScheme.background
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val border = MaterialTheme.colorScheme.outline

    var input by remember { mutableStateOf("") }
    var feedback by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .padding(bottom = 32.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Text("API Key", style = MaterialTheme.typography.titleLarge, color = fg)
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = if (uiState.hasApiKey) {
                "Stored: ${uiState.maskedApiKey}"
            } else {
                "Enter your Gemini API key. It is encrypted locally with Android Keystore."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = muted
        )
        Spacer(modifier = Modifier.height(16.dp))

        OutlinedTextField(
            value = input,
            onValueChange = { input = it; feedback = null },
            label = { Text("Gemini API key") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = fg,
                unfocusedBorderColor = border,
                focusedLabelColor = fg,
                unfocusedLabelColor = muted,
                cursorColor = fg,
                focusedTextColor = fg,
                unfocusedTextColor = fg
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("api_key_input")
        )

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedButton(
                onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    val clip = clipboard?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                    if (clip.isNotBlank()) {
                        input = clip.trim()
                        feedback = "Pasted from clipboard."
                    } else {
                        feedback = "Clipboard is empty."
                    }
                },
                border = BorderStroke(1.dp, border),
                modifier = Modifier
                    .weight(1f)
                    .testTag("api_key_paste_button")
            ) {
                Text(stringResource(R.string.action_paste), color = fg)
            }
            Button(
                onClick = {
                    if (input.isBlank()) {
                        feedback = "Paste or type a key first."
                    } else if (onSave(input)) {
                        input = ""
                        feedback = "Saved securely on device."
                    } else {
                        feedback = "Encryption failed on this device."
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = fg, contentColor = bg),
                modifier = Modifier
                    .weight(1f)
                    .testTag("api_key_save_button")
            ) {
                Text(stringResource(R.string.action_save))
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedButton(
                onClick = {
                    onClear()
                    input = ""
                    feedback = "API key cleared."
                },
                border = BorderStroke(1.dp, border),
                modifier = Modifier
                    .weight(1f)
                    .testTag("api_key_clear_button")
            ) {
                Text(stringResource(R.string.action_clear), color = fg)
            }
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .weight(1f)
                    .testTag("api_key_cancel_button")
            ) {
                Text(stringResource(R.string.action_cancel), color = muted)
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        Button(
            onClick = onTest,
            enabled = uiState.connectionTestState !is ConnectionTestState.Testing,
            colors = ButtonDefaults.buttonColors(containerColor = fg, contentColor = bg),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("api_key_test_button")
        ) {
            if (uiState.connectionTestState is ConnectionTestState.Testing) {
                CircularProgressIndicator(
                    color = bg,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Testing…")
            } else {
                Text(stringResource(R.string.action_test_connection))
            }
        }

        val testStatus = when (val s = uiState.connectionTestState) {
            is ConnectionTestState.Idle -> feedback
            is ConnectionTestState.Testing -> "Opening Gemini Live handshake…"
            is ConnectionTestState.Success -> "Connected to ${s.model} in ${s.latencyMs}ms."
            is ConnectionTestState.Failure -> s.reason
        }
        if (!testStatus.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = testStatus,
                style = MaterialTheme.typography.bodyMedium,
                color = fg,
                modifier = Modifier.testTag("api_key_test_status")
            )
        }

        Spacer(modifier = Modifier.height(18.dp))
        HorizontalDivider(color = border)
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = stringResource(R.string.security_byok_warning),
            style = MaterialTheme.typography.labelSmall,
            color = muted,
            lineHeight = 16.sp
        )
    }
}

@Composable
private fun VoiceSheet(
    uiState: JarvisUiState,
    onSelectVoice: (VoiceOption) -> Unit,
    onDismiss: () -> Unit
) {
    val fg = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val border = MaterialTheme.colorScheme.outline

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .padding(bottom = 28.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Text("Voice", style = MaterialTheme.typography.titleLarge, color = fg)
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "Tap any voice to save and hear a live Gemini preview.",
            style = MaterialTheme.typography.bodyMedium,
            color = muted
        )
        Spacer(modifier = Modifier.height(12.dp))

        val previewMsg = when (val p = uiState.voicePreviewState) {
            is VoicePreviewState.Idle -> null
            is VoicePreviewState.Loading -> "Connecting preview for ${p.voice.voiceName}…"
            is VoicePreviewState.Playing -> "Playing ${p.voice.voiceName}…"
            is VoicePreviewState.Completed -> "${p.voice.voiceName} activated."
            is VoicePreviewState.Error -> p.reason
        }
        if (previewMsg != null) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, border),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
            ) {
                Text(
                    text = previewMsg,
                    style = MaterialTheme.typography.bodyMedium,
                    color = fg,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        VoiceOption.entries.forEach { option ->
            val selected = option == uiState.selectedVoice
            val isLoading = (uiState.voicePreviewState as? VoicePreviewState.Loading)?.voice == option
            val isPlaying = (uiState.voicePreviewState as? VoicePreviewState.Playing)?.voice == option

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("voice_option_${option.voiceName.lowercase()}")
                    .clickable { onSelectVoice(option) }
                    .padding(vertical = 14.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (option.isDefault) "${option.voiceName} (Default)" else option.voiceName,
                        style = MaterialTheme.typography.titleMedium,
                        color = fg
                    )
                    Text(
                        text = option.styleHint,
                        style = MaterialTheme.typography.bodyMedium,
                        color = muted
                    )
                }
                when {
                    isLoading -> CircularProgressIndicator(
                        color = fg,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp)
                    )
                    isPlaying -> Text("PLAYING", style = MaterialTheme.typography.labelMedium, color = fg)
                    selected -> Icon(Icons.Outlined.Check, contentDescription = "Selected", tint = fg)
                }
            }
            HorizontalDivider(color = border.copy(alpha = 0.5f))
        }

        Spacer(modifier = Modifier.height(12.dp))
        TextButton(
            onClick = onDismiss,
            modifier = Modifier.align(Alignment.End)
        ) {
            Text(stringResource(R.string.action_close), color = fg)
        }
    }
}

@Composable
private fun WakeWordSheet(
    uiState: JarvisUiState,
    context: Context,
    onToggleWakeWord: (Boolean) -> Unit,
    onDownloadModel: () -> Unit,
    onCancelDownload: () -> Unit,
    onDeleteModel: () -> Unit,
    onRequestMicPermission: () -> Unit,
    onRequestNotificationPermission: () -> Unit
) {
    val fg = MaterialTheme.colorScheme.onSurface
    val bg = MaterialTheme.colorScheme.background
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val border = MaterialTheme.colorScheme.outline

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .padding(bottom = 32.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Text("Wake Word", style = MaterialTheme.typography.titleLarge, color = fg)
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Offline phrases: \"Hey Jarvis\", \"OK Jarvis\", \"Jarvis\".",
            style = MaterialTheme.typography.bodyMedium,
            color = muted
        )

        Spacer(modifier = Modifier.height(16.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Enable Wake Word", style = MaterialTheme.typography.titleMedium, color = fg)
                Text(uiState.wakeStatusText, style = MaterialTheme.typography.bodyMedium, color = muted)
            }
            Switch(
                checked = uiState.wakeWordEnabled,
                onCheckedChange = onToggleWakeWord,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = bg,
                    checkedTrackColor = fg,
                    uncheckedThumbColor = muted,
                    uncheckedTrackColor = bg,
                    uncheckedBorderColor = border
                ),
                modifier = Modifier.testTag("wake_word_switch")
            )
        }

        Spacer(modifier = Modifier.height(16.dp))
        HorizontalDivider(color = border)
        Spacer(modifier = Modifier.height(14.dp))

        Text("Offline Model (${VoskModelManager.MODEL_DIR_NAME})", style = MaterialTheme.typography.titleMedium, color = fg)
        Spacer(modifier = Modifier.height(6.dp))

        when (val m = uiState.wakeModelState) {
            is WakeModelState.Checking -> Text("Checking local storage…", style = MaterialTheme.typography.bodyMedium, color = muted)
            is WakeModelState.NotInstalled -> {
                Text(
                    "Model not installed (~41 MB download from Alpha Cephei).",
                    style = MaterialTheme.typography.bodyMedium,
                    color = muted
                )
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = onDownloadModel,
                    colors = ButtonDefaults.buttonColors(containerColor = fg, contentColor = bg),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("download_vosk_button")
                ) {
                    Text(stringResource(R.string.action_download_model))
                }
            }
            is WakeModelState.Downloading -> {
                Text(
                    String.format("Downloading %.1f / %.1f MB (%d%%)", m.downloadedMb, m.totalMb, m.percent),
                    style = MaterialTheme.typography.bodyMedium,
                    color = fg
                )
                Spacer(modifier = Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { m.percent / 100f },
                    color = fg,
                    trackColor = border,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onCancelDownload,
                    border = BorderStroke(1.dp, border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.action_cancel), color = fg)
                }
            }
            is WakeModelState.Unpacking -> {
                Text("Unpacking model locally…", style = MaterialTheme.typography.bodyMedium, color = fg)
                Spacer(modifier = Modifier.height(8.dp))
                LinearProgressIndicator(color = fg, trackColor = border, modifier = Modifier.fillMaxWidth())
            }
            is WakeModelState.Ready -> {
                Text("Installed (${m.source})", style = MaterialTheme.typography.bodyMedium, color = fg)
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onDeleteModel,
                    border = BorderStroke(1.dp, border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Remove Downloaded Model", color = fg)
                }
            }
            is WakeModelState.Error -> {
                Text(m.reason, style = MaterialTheme.typography.bodyMedium, color = fg)
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = onDownloadModel,
                    colors = ButtonDefaults.buttonColors(containerColor = fg, contentColor = bg),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Retry Download")
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
        HorizontalDivider(color = border)
        Spacer(modifier = Modifier.height(12.dp))

        if (!uiState.micPermissionGranted) {
            OutlinedButton(
                onClick = onRequestMicPermission,
                border = BorderStroke(1.dp, border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.action_enable_mic), color = fg)
            }
            Spacer(modifier = Modifier.height(8.dp))
        }

        if (!uiState.notificationPermissionGranted) {
            OutlinedButton(
                onClick = onRequestNotificationPermission,
                border = BorderStroke(1.dp, border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Allow Notifications", color = fg)
            }
            Spacer(modifier = Modifier.height(8.dp))
        }

        OutlinedButton(
            onClick = {
                val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.fromParts("package", context.packageName, null)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching { context.startActivity(intent) }.onFailure {
                    runCatching { context.startActivity(fallback) }
                }
            },
            border = BorderStroke(1.dp, border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                if (uiState.batteryOptimizationIgnored) "Battery Unrestricted ✓" else stringResource(R.string.action_open_battery),
                color = fg
            )
        }

        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = stringResource(R.string.privacy_mic_disclosure),
            style = MaterialTheme.typography.labelSmall,
            color = muted,
            lineHeight = 16.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Android 12+ and 14+ restrict starting microphone services from the background. Continuous listening works best while Jarvis is started from the foreground with a persistent notification.",
            style = MaterialTheme.typography.labelSmall,
            color = muted,
            lineHeight = 16.sp
        )
    }
}

@Composable
private fun ThemeSheet(
    selected: ThemeMode,
    onSelect: (ThemeMode) -> Unit
) {
    val fg = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val border = MaterialTheme.colorScheme.outline

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .padding(bottom = 32.dp)
    ) {
        Text("Theme", style = MaterialTheme.typography.titleLarge, color = fg)
        Spacer(modifier = Modifier.height(12.dp))

        ThemeMode.entries.forEach { mode ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("theme_option_${mode.storageKey}")
                    .clickable { onSelect(mode) }
                    .padding(vertical = 18.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(mode.label, style = MaterialTheme.typography.titleMedium, color = fg)
                    Text(
                        if (mode == ThemeMode.BLACK) "Pure #000000 with white orb" else "Pure #FFFFFF with black orb",
                        style = MaterialTheme.typography.bodyMedium,
                        color = muted
                    )
                }
                if (mode == selected) {
                    Icon(Icons.Outlined.Check, contentDescription = "Selected", tint = fg)
                }
            }
            HorizontalDivider(color = border.copy(alpha = 0.6f))
        }
    }
}

@Composable
private fun PhoneControlSheet(
    uiState: JarvisUiState,
    context: Context
) {
    val fg = MaterialTheme.colorScheme.onSurface
    val bg = MaterialTheme.colorScheme.background
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .padding(bottom = 32.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Text("Phone Control", style = MaterialTheme.typography.titleLarge, color = fg)
        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = if (uiState.accessibilityEnabled) {
                "AccessibilityService status: Enabled"
            } else {
                "AccessibilityService status: Disabled"
            },
            style = MaterialTheme.typography.titleMedium,
            color = fg,
            modifier = Modifier.testTag("accessibility_status_label")
        )
        Spacer(modifier = Modifier.height(10.dp))

        Text(
            text = stringResource(R.string.privacy_accessibility_disclosure),
            style = MaterialTheme.typography.bodyMedium,
            color = muted,
            lineHeight = 20.sp
        )
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = "Hard-blocked apps: Banking, UPI, Wallet, PayPal, Google Pay, PhonePe, Paytm, Authenticator, 1Password, Bitwarden, KeePass, and all password/PIN/CVV/card fields.",
            style = MaterialTheme.typography.labelSmall,
            color = muted,
            lineHeight = 16.sp
        )

        Spacer(modifier = Modifier.height(20.dp))
        Button(
            onClick = {
                val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching { context.startActivity(intent) }
            },
            colors = ButtonDefaults.buttonColors(containerColor = fg, contentColor = bg),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("open_accessibility_settings_button")
        ) {
            Text(stringResource(R.string.action_open_accessibility))
        }
    }
}
