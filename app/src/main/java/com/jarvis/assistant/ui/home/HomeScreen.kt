package com.jarvis.assistant.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.assistant.R
import com.jarvis.assistant.data.JarvisUiState
import com.jarvis.assistant.data.LanguagePreference
import com.jarvis.assistant.data.LiveSessionState
import com.jarvis.assistant.data.OrbState
import com.jarvis.assistant.ui.orb.FibonacciOrb

@Composable
fun HomeScreen(
    uiState: JarvisUiState,
    orbAudioLevel: Float,
    onOrbClick: () -> Unit,
    onMicClick: () -> Unit,
    onStopClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onCycleLanguage: () -> Unit,
    onConfirmAction: () -> Unit,
    onDenyAction: () -> Unit,
    onDismissOnboarding: () -> Unit,
    onStartSetupInSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = MaterialTheme.colorScheme.background
    val fg = MaterialTheme.colorScheme.onBackground
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val border = MaterialTheme.colorScheme.outline

    val orbDescription = when (uiState.orbState) {
        OrbState.STANDBY -> stringResource(R.string.orb_content_desc_standby)
        OrbState.LISTENING -> stringResource(R.string.orb_content_desc_listening)
        OrbState.THINKING -> stringResource(R.string.orb_content_desc_thinking)
        OrbState.SPEAKING -> stringResource(R.string.orb_content_desc_speaking)
    }

    val stateLabel = when (uiState.orbState) {
        OrbState.STANDBY -> stringResource(R.string.status_standby).uppercase()
        OrbState.LISTENING -> stringResource(R.string.status_listening).uppercase()
        OrbState.THINKING -> stringResource(R.string.status_thinking).uppercase()
        OrbState.SPEAKING -> stringResource(R.string.status_speaking).uppercase()
    }

    val languageChipText = when (uiState.languagePreference) {
        LanguagePreference.AUTO -> "AUTO"
        LanguagePreference.ENGLISH -> "EN"
        LanguagePreference.TELUGU -> "తెలుగు"
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(bg)
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 560.dp)
                .align(Alignment.Center)
                .padding(horizontal = 24.dp)
        ) {
            // Minimal monochrome header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp)
            ) {
                Column {
                    Text(
                        text = "JARVIS",
                        style = MaterialTheme.typography.labelLarge.copy(
                            letterSpacing = 4.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        color = fg
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(
                                    if (uiState.wakeListeningActive || uiState.sessionState is LiveSessionState.Active) {
                                        fg
                                    } else {
                                        muted.copy(alpha = 0.55f)
                                    }
                                )
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = uiState.wakeStatusText,
                            style = MaterialTheme.typography.labelSmall,
                            color = muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        onClick = onCycleLanguage,
                        shape = RoundedCornerShape(20.dp),
                        color = bg,
                        border = BorderStroke(1.dp, border),
                        modifier = Modifier.testTag("language_cycle_chip")
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .padding(horizontal = 12.dp, vertical = 14.dp)
                        ) {
                            Text(
                                text = languageChipText,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.Medium,
                                    letterSpacing = 0.8.sp
                                ),
                                color = fg
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(4.dp))

                    IconButton(
                        onClick = onSettingsClick,
                        modifier = Modifier.testTag("open_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Settings,
                            contentDescription = stringResource(R.string.action_settings),
                            tint = fg,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.weight(1f))

            // Hero 700-dot 3D Fibonacci Orb
            FibonacciOrb(
                orbState = uiState.orbState,
                audioLevel = orbAudioLevel,
                contentDescriptionText = orbDescription,
                onClick = onOrbClick,
                modifier = Modifier
                    .fillMaxWidth(0.82f)
                    .widthIn(max = 360.dp)
            )

            Spacer(modifier = Modifier.height(28.dp))

            // Crisp state readout
            Text(
                text = stateLabel,
                style = MaterialTheme.typography.labelMedium.copy(
                    letterSpacing = 3.2.sp
                ),
                color = if (uiState.orbState == OrbState.STANDBY) muted else fg,
                modifier = Modifier.testTag("orb_state_label")
            )

            Spacer(modifier = Modifier.height(10.dp))

            val caption = when {
                !uiState.lastError.isNullOrBlank() -> uiState.lastError
                uiState.liveTranscript.isNotBlank() -> uiState.liveTranscript
                else -> uiState.statusMessage
            }

            Text(
                text = caption,
                style = MaterialTheme.typography.bodyMedium,
                color = if (!uiState.lastError.isNullOrBlank()) fg else muted,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
            )

            AnimatedVisibility(
                visible = uiState.lastToolEvent != null && uiState.sessionState is LiveSessionState.Active,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                val tool = uiState.lastToolEvent
                if (tool != null) {
                    Text(
                        text = tool.message,
                        style = MaterialTheme.typography.labelSmall,
                        color = muted.copy(alpha = 0.85f),
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 8.dp, start = 16.dp, end = 16.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.weight(1f))

            // Minimal bottom control cluster
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(24.dp),
                modifier = Modifier
                    .padding(bottom = 28.dp)
                    .windowInsetsPadding(WindowInsets.navigationBars)
            ) {
                // Voice profile badge (tap opens settings)
                Text(
                    text = uiState.activeVoice.voiceName.uppercase(),
                    style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 1.6.sp),
                    color = muted,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onSettingsClick)
                        .padding(horizontal = 12.dp, vertical = 14.dp)
                )

                val isSessionActive = uiState.sessionState is LiveSessionState.Active ||
                    uiState.sessionState is LiveSessionState.Connecting ||
                    uiState.sessionState is LiveSessionState.Reconnecting

                // Primary tactile microphone / stop action
                Surface(
                    onClick = if (isSessionActive) onStopClick else onMicClick,
                    shape = CircleShape,
                    color = fg,
                    contentColor = bg,
                    modifier = Modifier
                        .size(68.dp)
                        .testTag(if (isSessionActive) "stop_session_button" else "start_mic_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = when {
                                isSessionActive -> Icons.Outlined.Stop
                                !uiState.micPermissionGranted -> Icons.Outlined.MicOff
                                else -> Icons.Outlined.Mic
                            },
                            contentDescription = if (isSessionActive) {
                                stringResource(R.string.action_stop)
                            } else {
                                "Start voice conversation"
                            },
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }

                // Active model indicator (compact)
                Text(
                    text = if (uiState.hasApiKey) "LIVE" else "SETUP",
                    style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 1.6.sp),
                    color = if (uiState.hasApiKey) fg else muted,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onSettingsClick)
                        .padding(horizontal = 12.dp, vertical = 14.dp)
                )
            }
        }
    }

    // Explicit user confirmation dialog for sensitive actions (calls, send/pay/delete taps)
    val confirmation = uiState.pendingConfirmation
    if (confirmation != null) {
        AlertDialog(
            onDismissRequest = onDenyAction,
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            titleContentColor = fg,
            textContentColor = muted,
            title = {
                Text(
                    text = confirmation.title,
                    style = MaterialTheme.typography.titleMedium
                )
            },
            text = {
                Text(
                    text = confirmation.detail,
                    style = MaterialTheme.typography.bodyLarge,
                    color = fg
                )
            },
            confirmButton = {
                Button(
                    onClick = onConfirmAction,
                    colors = ButtonDefaults.buttonColors(containerColor = fg, contentColor = bg),
                    modifier = Modifier.testTag("confirm_sensitive_action_button")
                ) {
                    Text(confirmation.actionLabel)
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = onDenyAction,
                    border = BorderStroke(1.dp, border),
                    modifier = Modifier.testTag("deny_sensitive_action_button")
                ) {
                    Text(stringResource(R.string.action_deny), color = fg)
                }
            }
        )
    }

    // First-run minimal setup guide
    if (!uiState.onboardingCompleted && !uiState.hasApiKey && !uiState.showSettings) {
        AlertDialog(
            onDismissRequest = onDismissOnboarding,
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            titleContentColor = fg,
            textContentColor = muted,
            title = {
                Text(
                    text = "Welcome to Jarvis",
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Quick setup to start speaking in Telugu or English:",
                        style = MaterialTheme.typography.bodyMedium,
                        color = fg
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text("1. Add your Gemini API key in Settings", style = MaterialTheme.typography.bodyMedium)
                    Text("2. Test the live connection", style = MaterialTheme.typography.bodyMedium)
                    Text("3. Allow microphone & notifications", style = MaterialTheme.typography.bodyMedium)
                    Text("4. Optionally download the offline wake model", style = MaterialTheme.typography.bodyMedium)
                    Text("5. Enable Phone Control if desired", style = MaterialTheme.typography.bodyMedium)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDismissOnboarding()
                        onStartSetupInSettings()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = fg, contentColor = bg),
                    modifier = Modifier.testTag("onboarding_open_settings_button")
                ) {
                    Text(stringResource(R.string.action_settings))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = onDismissOnboarding,
                    modifier = Modifier.testTag("onboarding_skip_button")
                ) {
                    Text("Later", color = muted)
                }
            }
        )
    }
}
