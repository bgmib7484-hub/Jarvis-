package com.jarvis.assistant.data

enum class OrbState {
    STANDBY,
    LISTENING,
    THINKING,
    SPEAKING
}

enum class ThemeMode(val storageKey: String, val label: String) {
    BLACK("black", "Black"),
    WHITE("white", "White");

    companion object {
        fun fromKey(value: String?): ThemeMode =
            entries.firstOrNull { it.storageKey.equals(value, ignoreCase = true) } ?: BLACK
    }
}

enum class LanguagePreference(val storageKey: String, val label: String) {
    AUTO("auto", "Auto (Telugu / English)"),
    ENGLISH("en", "English"),
    TELUGU("te", "తెలుగు (Telugu)");

    companion object {
        fun fromKey(value: String?): LanguagePreference =
            entries.firstOrNull { it.storageKey.equals(value, ignoreCase = true) } ?: AUTO
    }
}

enum class VoiceOption(
    val voiceName: String,
    val styleHint: String,
    val isDefault: Boolean = false
) {
    AOEDE("Aoede", "Breezy, expressive"),
    CHARON("Charon", "Calm, informative"),
    KORE("Kore", "Warm, confident", isDefault = true),
    FENRIR("Fenrir", "Bright, energetic"),
    PUCK("Puck", "Upbeat, playful"),
    LEDA("Leda", "Youthful, gentle"),
    ORUS("Orus", "Firm, composed"),
    ZEPHYR("Zephyr", "Crisp, clear");

    companion object {
        val DEFAULT = KORE
        fun fromName(name: String?): VoiceOption? =
            entries.firstOrNull { it.voiceName.equals(name?.trim(), ignoreCase = true) }
    }
}

sealed class ConnectionTestState {
    data object Idle : ConnectionTestState()
    data object Testing : ConnectionTestState()
    data class Success(val model: String, val latencyMs: Long) : ConnectionTestState()
    data class Failure(val reason: String) : ConnectionTestState()
}

sealed class VoicePreviewState {
    data object Idle : VoicePreviewState()
    data class Loading(val voice: VoiceOption) : VoicePreviewState()
    data class Playing(val voice: VoiceOption) : VoicePreviewState()
    data class Completed(val voice: VoiceOption) : VoicePreviewState()
    data class Error(val voice: VoiceOption, val reason: String) : VoicePreviewState()
}

sealed class WakeModelState {
    data object NotInstalled : WakeModelState()
    data object Checking : WakeModelState()
    data class Downloading(val percent: Int, val downloadedMb: Float, val totalMb: Float) : WakeModelState()
    data object Unpacking : WakeModelState()
    data class Ready(val path: String, val source: String) : WakeModelState()
    data class Error(val reason: String) : WakeModelState()
}

sealed class LiveSessionState {
    data object Idle : LiveSessionState()
    data object Connecting : LiveSessionState()
    data object Active : LiveSessionState()
    data class Reconnecting(val attempt: Int) : LiveSessionState()
    data class Error(val message: String) : LiveSessionState()
}

data class PendingConfirmation(
    val id: String,
    val title: String,
    val detail: String,
    val target: String,
    val actionLabel: String = "Confirm"
)

data class ToolExecutionEvent(
    val name: String,
    val status: String,
    val message: String,
    val timestampMs: Long = System.currentTimeMillis()
)

data class JarvisUiState(
    val orbState: OrbState = OrbState.STANDBY,
    val sessionState: LiveSessionState = LiveSessionState.Idle,
    val wakeListeningActive: Boolean = false,
    val wakeWordEnabled: Boolean = true,
    val wakeStatusText: String = "Wake word paused",
    val wakeModelState: WakeModelState = WakeModelState.Checking,
    val selectedVoice: VoiceOption = VoiceOption.DEFAULT,
    val activeVoice: VoiceOption = VoiceOption.DEFAULT,
    val themeMode: ThemeMode = ThemeMode.BLACK,
    val languagePreference: LanguagePreference = LanguagePreference.AUTO,
    val userName: String = "",
    val hasApiKey: Boolean = false,
    val maskedApiKey: String = "",
    val micPermissionGranted: Boolean = false,
    val notificationPermissionGranted: Boolean = false,
    val batteryOptimizationIgnored: Boolean = false,
    val accessibilityEnabled: Boolean = false,
    val accessibilityPackage: String = "",
    val liveTranscript: String = "",
    val statusMessage: String = "Tap orb to talk",
    val lastError: String? = null,
    val activeModel: String = "",
    val connectionTestState: ConnectionTestState = ConnectionTestState.Idle,
    val voicePreviewState: VoicePreviewState = VoicePreviewState.Idle,
    val pendingConfirmation: PendingConfirmation? = null,
    val lastToolEvent: ToolExecutionEvent? = null,
    val onboardingCompleted: Boolean = false,
    val showSettings: Boolean = false
)
