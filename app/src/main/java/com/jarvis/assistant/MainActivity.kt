package com.jarvis.assistant

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jarvis.assistant.data.LanguagePreference
import com.jarvis.assistant.ui.home.HomeScreen
import com.jarvis.assistant.ui.settings.SettingsScreen
import com.jarvis.assistant.ui.theme.JarvisTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val controller = (application as JarvisApp).controller

        setContent {
            val uiState by controller.uiState.collectAsStateWithLifecycle()
            val orbLevel by controller.orbAudioLevel.collectAsStateWithLifecycle()
            val lifecycleOwner = LocalLifecycleOwner.current

            val micPermissionLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { granted ->
                controller.refreshSystemStatuses()
                if (granted && uiState.wakeWordEnabled) {
                    controller.startWakeWordServiceIfEligible()
                }
            }

            val notificationPermissionLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { _ ->
                controller.refreshSystemStatuses()
            }

            LaunchedEffect(lifecycleOwner) {
                lifecycleOwner.lifecycle.addObserver(
                    LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME) {
                            controller.refreshSystemStatuses()
                        }
                    }
                )
            }

            JarvisTheme(themeMode = uiState.themeMode) {
                if (uiState.showSettings) {
                    SettingsScreen(
                        uiState = uiState,
                        onClose = { controller.closeSettings() },
                        onSaveApiKey = { controller.saveApiKey(it) },
                        onClearApiKey = { controller.clearApiKey() },
                        onTestConnection = { controller.testGeminiConnection() },
                        onSelectVoice = { controller.selectAndPreviewVoice(it) },
                        onToggleWakeWord = { enabled ->
                            if (enabled && !uiState.micPermissionGranted) {
                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                            controller.setWakeWordEnabled(enabled)
                        },
                        onDownloadWakeModel = { controller.downloadVoskModel() },
                        onCancelWakeDownload = { controller.cancelVoskDownload() },
                        onDeleteWakeModel = { controller.deleteVoskModel() },
                        onSelectTheme = { controller.setThemeMode(it) },
                        onRequestMicPermission = {
                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        },
                        onRequestNotificationPermission = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        }
                    )
                } else {
                    HomeScreen(
                        uiState = uiState,
                        orbAudioLevel = orbLevel,
                        onOrbClick = {
                            if (!uiState.micPermissionGranted) {
                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            } else {
                                controller.onOrbTapped()
                            }
                        },
                        onMicClick = {
                            if (!uiState.micPermissionGranted) {
                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            } else {
                                controller.startLiveSession()
                            }
                        },
                        onStopClick = { controller.stopLiveSession(resumeWake = true) },
                        onSettingsClick = { controller.openSettings() },
                        onCycleLanguage = {
                            val entries = LanguagePreference.entries
                            val next = entries[(entries.indexOf(uiState.languagePreference) + 1) % entries.size]
                            controller.setLanguagePreference(next)
                        },
                        onConfirmAction = { controller.resolveConfirmation(true) },
                        onDenyAction = { controller.resolveConfirmation(false) },
                        onDismissOnboarding = { controller.completeOnboarding() },
                        onStartSetupInSettings = { controller.openSettings() }
                    )
                }
            }
        }
    }
}
