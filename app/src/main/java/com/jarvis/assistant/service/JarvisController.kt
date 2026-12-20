package com.jarvis.assistant.service

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.jarvis.assistant.audio.AudioPcmPlayer
import com.jarvis.assistant.audio.AudioPcmRecorder
import com.jarvis.assistant.audio.MicClient
import com.jarvis.assistant.audio.MicrophoneOwner
import com.jarvis.assistant.data.ConnectionTestState
import com.jarvis.assistant.data.JarvisPreferences
import com.jarvis.assistant.data.JarvisUiState
import com.jarvis.assistant.data.LanguagePreference
import com.jarvis.assistant.data.LiveSessionState
import com.jarvis.assistant.data.OrbState
import com.jarvis.assistant.data.PendingConfirmation
import com.jarvis.assistant.data.SecureKeyStore
import com.jarvis.assistant.data.ThemeMode
import com.jarvis.assistant.data.ToolExecutionEvent
import com.jarvis.assistant.data.VoiceOption
import com.jarvis.assistant.data.WakeModelState
import com.jarvis.assistant.live.GeminiLiveClient
import com.jarvis.assistant.live.GeminiLiveConfig
import com.jarvis.assistant.live.IncomingLiveEvent
import com.jarvis.assistant.live.LiveFunctionCall
import com.jarvis.assistant.live.PromptBuilder
import com.jarvis.assistant.live.VoicePreviewController
import com.jarvis.assistant.tools.JarvisAccessibilityService
import com.jarvis.assistant.tools.PhoneToolExecutor
import com.jarvis.assistant.tools.SafetyPolicy
import com.jarvis.assistant.wake.VoskModelManager
import com.jarvis.assistant.wake.VoskWakeWordEngine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Coordinates orb state, single-microphone handoffs (Vosk <-> Gemini Live),
 * foreground service lifecycle, reconnection, tool calls (max 25 steps/task),
 * confirmation gates, voice preview/switching, and system permissions.
 */
class JarvisController(
    private val context: Context
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val preferences = JarvisPreferences(appContext)
    val secureKeyStore = SecureKeyStore(appContext)
    val voskModelManager = VoskModelManager(appContext)

    private val micOwner = MicrophoneOwner()
    private val recorder = AudioPcmRecorder()
    private val player = AudioPcmPlayer()
    private val wakeEngine = VoskWakeWordEngine()
    private val liveClient = GeminiLiveClient()

    private val _uiState = MutableStateFlow(
        JarvisUiState(
            selectedVoice = preferences.selectedVoice,
            activeVoice = preferences.selectedVoice,
            wakeWordEnabled = preferences.wakeWordEnabled,
            themeMode = preferences.themeMode,
            languagePreference = preferences.languagePreference,
            userName = preferences.userName,
            hasApiKey = secureKeyStore.hasApiKey(),
            maskedApiKey = secureKeyStore.getMaskedApiKey(),
            activeModel = preferences.selectedModel,
            onboardingCompleted = preferences.onboardingCompleted
        )
    )
    val uiState: StateFlow<JarvisUiState> = _uiState.asStateFlow()

    private val _orbAudioLevel = MutableStateFlow(0f)
    val orbAudioLevel: StateFlow<Float> = _orbAudioLevel.asStateFlow()

    private val voicePreviewController = VoicePreviewController(
        scope = scope,
        onOrbLevel = { level ->
            if (_uiState.value.sessionState !is LiveSessionState.Active) {
                _orbAudioLevel.value = level
            }
        }
    )

    private var confirmationDeferred: CompletableDeferred<Boolean>? = null
    private var reconnectAttempts = 0
    private var reconnectJob: Job? = null
    private var manualStopRequested = false
    private var taskStepCount = 0
    private var pendingVoiceSwitchAfterReconnect: VoiceOption? = null

    private val toolExecutor = PhoneToolExecutor(
        context = appContext,
        onRequestConfirmation = { request -> requestUserConfirmation(request) },
        onSwitchVoice = { targetVoice -> switchVoiceLive(targetVoice) },
        onTaskDone = { summary ->
            taskStepCount = 0
            _uiState.update {
                it.copy(
                    statusMessage = summary,
                    lastToolEvent = ToolExecutionEvent("task_done", "ok", summary)
                )
            }
        }
    )

    init {
        // Observe live audio levels
        scope.launch {
            recorder.amplitude.collect { level ->
                if (_uiState.value.orbState == OrbState.LISTENING) {
                    _orbAudioLevel.value = level
                }
            }
        }
        scope.launch {
            player.amplitude.collect { level ->
                if (_uiState.value.orbState == OrbState.SPEAKING) {
                    _orbAudioLevel.value = level
                }
            }
        }
        scope.launch {
            player.isPlaying.collect { playing ->
                val state = _uiState.value
                if (state.sessionState is LiveSessionState.Active) {
                    if (playing && state.orbState != OrbState.SPEAKING) {
                        _uiState.update { it.copy(orbState = OrbState.SPEAKING, statusMessage = "Speaking") }
                    } else if (!playing && state.orbState == OrbState.SPEAKING) {
                        _uiState.update { it.copy(orbState = OrbState.LISTENING, statusMessage = "Listening") }
                    }
                }
            }
        }
        scope.launch {
            voskModelManager.state.collect { modelState ->
                _uiState.update { it.copy(wakeModelState = modelState) }
                if (modelState is WakeModelState.Ready &&
                    _uiState.value.wakeWordEnabled &&
                    _uiState.value.micPermissionGranted &&
                    _uiState.value.sessionState is LiveSessionState.Idle
                ) {
                    updateWakeStatusText()
                }
            }
        }
        scope.launch {
            voicePreviewController.state.collect { preview ->
                _uiState.update { it.copy(voicePreviewState = preview) }
            }
        }
        scope.launch {
            JarvisAccessibilityService.isConnected.collect { connected ->
                _uiState.update { it.copy(accessibilityEnabled = connected) }
            }
        }
        scope.launch {
            JarvisAccessibilityService.currentPackage.collect { pkg ->
                _uiState.update { it.copy(accessibilityPackage = pkg) }
            }
        }

        voskModelManager.refreshStatus()
        refreshSystemStatuses()
    }

    fun refreshSystemStatuses() {
        val micGranted = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        val notifGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val batteryIgnored = pm?.isIgnoringBatteryOptimizations(appContext.packageName) == true

        _uiState.update {
            it.copy(
                micPermissionGranted = micGranted,
                notificationPermissionGranted = notifGranted,
                batteryOptimizationIgnored = batteryIgnored,
                accessibilityEnabled = JarvisAccessibilityService.isConnected.value,
                hasApiKey = secureKeyStore.hasApiKey(),
                maskedApiKey = secureKeyStore.getMaskedApiKey()
            )
        }
        updateWakeStatusText()
    }

    fun openSettings() {
        refreshSystemStatuses()
        _uiState.update { it.copy(showSettings = true) }
    }

    fun closeSettings() {
        voicePreviewController.cancel()
        _uiState.update { it.copy(showSettings = false) }
    }

    fun completeOnboarding() {
        preferences.onboardingCompleted = true
        _uiState.update { it.copy(onboardingCompleted = true) }
    }

    fun setThemeMode(mode: ThemeMode) {
        preferences.themeMode = mode
        _uiState.update { it.copy(themeMode = mode) }
    }

    fun setLanguagePreference(pref: LanguagePreference) {
        preferences.languagePreference = pref
        _uiState.update { it.copy(languagePreference = pref) }
    }

    fun setUserName(name: String) {
        preferences.userName = name
        _uiState.update { it.copy(userName = name.trim()) }
    }

    fun saveApiKey(rawKey: String): Boolean {
        val ok = secureKeyStore.saveApiKey(rawKey)
        if (ok) {
            _uiState.update {
                it.copy(
                    hasApiKey = true,
                    maskedApiKey = secureKeyStore.getMaskedApiKey(),
                    connectionTestState = ConnectionTestState.Idle,
                    lastError = null
                )
            }
        }
        return ok
    }

    fun clearApiKey() {
        stopLiveSession(resumeWake = false)
        secureKeyStore.clearApiKey()
        _uiState.update {
            it.copy(
                hasApiKey = false,
                maskedApiKey = "",
                connectionTestState = ConnectionTestState.Idle
            )
        }
    }

    fun testGeminiConnection() {
        val apiKey = secureKeyStore.getApiKey()
        if (apiKey.isNullOrBlank()) {
            _uiState.update {
                it.copy(connectionTestState = ConnectionTestState.Failure("Save a Gemini API key first."))
            }
            return
        }
        _uiState.update { it.copy(connectionTestState = ConnectionTestState.Testing) }
        scope.launch {
            val result = liveClient.testConnection(
                apiKey = apiKey,
                preferredModel = preferences.selectedModel,
                voice = preferences.selectedVoice
            )
            if (result is ConnectionTestState.Success) {
                preferences.selectedModel = result.model
                _uiState.update {
                    it.copy(
                        connectionTestState = result,
                        activeModel = result.model,
                        lastError = null
                    )
                }
            } else {
                _uiState.update { it.copy(connectionTestState = result) }
            }
        }
    }

    fun selectAndPreviewVoice(voice: VoiceOption) {
        // 1. Save selection
        preferences.selectedVoice = voice
        _uiState.update { it.copy(selectedVoice = voice) }

        // Pause any active mic owner cleanly during preview playback
        val wasLive = _uiState.value.sessionState is LiveSessionState.Active
        if (wasLive) {
            stopLiveSession(resumeWake = false)
        }

        val apiKey = secureKeyStore.getApiKey().orEmpty()
        // 2-6. Connect -> request sample -> play -> close -> update state
        voicePreviewController.preview(
            apiKey = apiKey,
            model = preferences.selectedModel,
            voice = voice,
            onActivated = { activatedVoice, usedModel ->
                preferences.selectedModel = usedModel
                _uiState.update {
                    it.copy(
                        activeVoice = activatedVoice,
                        selectedVoice = activatedVoice,
                        activeModel = usedModel
                    )
                }
            }
        )
    }

    fun setWakeWordEnabled(enabled: Boolean) {
        preferences.wakeWordEnabled = enabled
        _uiState.update { it.copy(wakeWordEnabled = enabled) }
        if (enabled) {
            startWakeWordServiceIfEligible()
        } else {
            stopWakeWordCapture()
            if (_uiState.value.sessionState is LiveSessionState.Idle) {
                JarvisForegroundService.stop(appContext)
            }
        }
        updateWakeStatusText()
    }

    fun downloadVoskModel() {
        voskModelManager.startDownload(scope)
    }

    fun cancelVoskDownload() {
        voskModelManager.cancelDownload()
    }

    fun deleteVoskModel() {
        stopWakeWordCapture()
        voskModelManager.deleteModel()
        updateWakeStatusText()
    }

    fun onOrbTapped() {
        val state = _uiState.value
        when (state.orbState) {
            OrbState.STANDBY -> startLiveSession()
            OrbState.SPEAKING -> {
                // Barge-in interruption: flush playback immediately and keep listening
                player.flush()
                _uiState.update { it.copy(orbState = OrbState.LISTENING, statusMessage = "Listening") }
            }
            OrbState.LISTENING, OrbState.THINKING -> {
                stopLiveSession(resumeWake = true)
            }
        }
    }

    fun startWakeWordServiceIfEligible() {
        refreshSystemStatuses()
        val state = _uiState.value
        if (!state.wakeWordEnabled) {
            updateWakeStatusText()
            return
        }
        if (!state.micPermissionGranted) {
            _uiState.update { it.copy(wakeStatusText = "Microphone permission needed") }
            return
        }
        val modelPath = voskModelManager.getReadyModelPath()
        if (modelPath == null) {
            _uiState.update { it.copy(wakeStatusText = "Download wake model in Settings") }
            return
        }
        val started = JarvisForegroundService.startForWake(appContext)
        if (!started) {
            _uiState.update {
                it.copy(
                    wakeListeningActive = false,
                    wakeStatusText = "Blocked in background by Android"
                )
            }
        }
    }

    fun ensureWakeListeningFromService() {
        if (!_uiState.value.wakeWordEnabled) return
        if (_uiState.value.sessionState !is LiveSessionState.Idle) return
        scope.launch {
            startWakeWordCaptureInternal()
        }
    }

    private suspend fun startWakeWordCaptureInternal() {
        val modelPath = voskModelManager.getReadyModelPath() ?: run {
            _uiState.update {
                it.copy(wakeListeningActive = false, wakeStatusText = "Download wake model in Settings")
            }
            return
        }
        if (!_uiState.value.micPermissionGranted) {
            _uiState.update {
                it.copy(wakeListeningActive = false, wakeStatusText = "Microphone permission needed")
            }
            return
        }

        micOwner.acquire(MicClient.WAKE_WORD) { prev ->
            if (prev == MicClient.GEMINI_LIVE) {
                recorder.stop()
            }
        }

        val ok = wakeEngine.start(
            scope = scope,
            modelPath = modelPath,
            onWakeDetected = { phrase ->
                scope.launch {
                    Log.i(TAG, "Wake handoff triggered by: $phrase")
                    // Step 1-2: Stop Vosk & release AudioRecord cleanly before starting Live
                    stopWakeWordCapture()
                    // Step 3-4: Start Gemini Live session
                    startLiveSession(fromWakePhrase = phrase)
                }
            },
            onError = { msg ->
                scope.launch {
                    _uiState.update {
                        it.copy(wakeListeningActive = false, wakeStatusText = msg)
                    }
                    micOwner.release(MicClient.WAKE_WORD)
                }
            }
        )

        _uiState.update {
            it.copy(
                wakeListeningActive = ok,
                wakeStatusText = if (ok) "Listening for \"Hey Jarvis\"" else it.wakeStatusText
            )
        }
        if (ok) {
            JarvisForegroundService.updateText(appContext, "Say \"Hey Jarvis\" to talk.")
        }
    }

    private fun stopWakeWordCapture() {
        wakeEngine.stop(releaseModel = false)
        scope.launch { micOwner.release(MicClient.WAKE_WORD) }
        _uiState.update { it.copy(wakeListeningActive = false) }
        updateWakeStatusText()
    }

    fun startLiveSession(fromWakePhrase: String? = null) {
        refreshSystemStatuses()
        val apiKey = secureKeyStore.getApiKey()
        if (apiKey.isNullOrBlank()) {
            _uiState.update {
                it.copy(
                    lastError = "Add your Gemini API key in Settings first.",
                    statusMessage = "API key required"
                )
            }
            return
        }
        if (!_uiState.value.micPermissionGranted) {
            _uiState.update {
                it.copy(
                    lastError = "Allow microphone permission to talk with Jarvis.",
                    statusMessage = "Microphone required"
                )
            }
            return
        }

        voicePreviewController.cancel()
        manualStopRequested = false
        reconnectAttempts = 0
        taskStepCount = 0
        reconnectJob?.cancel()

        scope.launch {
            // Release Vosk capture cleanly before claiming mic for Gemini Live
            wakeEngine.stop(releaseModel = false)
            _uiState.update {
                it.copy(
                    wakeListeningActive = false,
                    sessionState = LiveSessionState.Connecting,
                    orbState = OrbState.THINKING,
                    statusMessage = if (fromWakePhrase != null) "Heard \"$fromWakePhrase\"…" else "Connecting…",
                    liveTranscript = "",
                    lastError = null
                )
            }
            JarvisForegroundService.startForLive(appContext)
            connectLiveInternal(apiKey, preferences.selectedModel, preferences.selectedVoice)
        }
    }

    private suspend fun connectLiveInternal(
        apiKey: String,
        model: String,
        voice: VoiceOption
    ) {
        micOwner.acquire(MicClient.GEMINI_LIVE) { prev ->
            if (prev == MicClient.WAKE_WORD) {
                wakeEngine.stop(releaseModel = false)
            }
        }

        player.start(scope)
        val prompt = PromptBuilder.buildSystemPrompt(
            userName = preferences.userName,
            languagePreference = preferences.languagePreference,
            currentVoice = voice
        )

        val candidates = GeminiLiveConfig.candidateModels(model)
        val targetModel = candidates.first()

        liveClient.connect(
            apiKey = apiKey,
            model = targetModel,
            voice = voice,
            systemInstruction = prompt,
            includeTools = true,
            listener = object : GeminiLiveClient.Listener {
                override fun onConnected(model: String) {
                    scope.launch {
                        reconnectAttempts = 0
                        preferences.selectedModel = model
                        _uiState.update {
                            it.copy(
                                sessionState = LiveSessionState.Active,
                                orbState = OrbState.LISTENING,
                                activeVoice = voice,
                                activeModel = model,
                                statusMessage = "Listening",
                                lastError = null
                            )
                        }
                        JarvisForegroundService.updateText(appContext, "Jarvis live session active")

                        val started = recorder.start(
                            scope = scope,
                            onChunk = { pcm -> liveClient.sendPcmAudio(pcm) },
                            onError = { err ->
                                scope.launch {
                                    _uiState.update { it.copy(lastError = err) }
                                    stopLiveSession(resumeWake = true)
                                }
                            }
                        )
                        if (!started) {
                            stopLiveSession(resumeWake = false)
                        }
                    }
                }

                override fun onEvent(event: IncomingLiveEvent) {
                    handleIncomingLiveEvent(event)
                }

                override fun onFailure(errorMessage: String, isAuthError: Boolean, isModelError: Boolean) {
                    scope.launch {
                        if (isModelError && !isAuthError) {
                            val nextModel = candidates.drop(1).firstOrNull { !it.equals(model, ignoreCase = true) }
                            if (nextModel != null && !manualStopRequested) {
                                Log.i(TAG, "Retrying with fallback Live model: $nextModel")
                                connectLiveInternal(apiKey, nextModel, voice)
                                return@launch
                            }
                        }

                        if (!isAuthError && !manualStopRequested && reconnectAttempts < GeminiLiveConfig.MAX_RECONNECT_ATTEMPTS) {
                            scheduleReconnect(apiKey, model, voice, errorMessage)
                            return@launch
                        }

                        _uiState.update {
                            it.copy(
                                sessionState = LiveSessionState.Error(errorMessage),
                                orbState = OrbState.STANDBY,
                                statusMessage = "Connection failed",
                                lastError = errorMessage
                            )
                        }
                        cleanupLiveHardware()
                    }
                }

                override fun onClosed(code: Int, reason: String) {
                    scope.launch {
                        val pendingVoice = pendingVoiceSwitchAfterReconnect
                        if (pendingVoice != null) {
                            pendingVoiceSwitchAfterReconnect = null
                            connectLiveInternal(apiKey, preferences.selectedModel, pendingVoice)
                            return@launch
                        }
                        if (!manualStopRequested && _uiState.value.sessionState is LiveSessionState.Active) {
                            stopLiveSession(resumeWake = true)
                        }
                    }
                }
            }
        )
    }

    private fun handleIncomingLiveEvent(event: IncomingLiveEvent) {
        when (event) {
            is IncomingLiveEvent.AudioChunk -> {
                player.enqueuePcm(event.pcmBytes)
                if (_uiState.value.orbState != OrbState.SPEAKING) {
                    _uiState.update { it.copy(orbState = OrbState.SPEAKING, statusMessage = "Speaking") }
                }
            }
            is IncomingLiveEvent.InputTranscript -> {
                _uiState.update { it.copy(liveTranscript = event.text) }
            }
            is IncomingLiveEvent.OutputTranscript -> {
                _uiState.update { it.copy(liveTranscript = event.text) }
            }
            is IncomingLiveEvent.OutputText -> {
                _uiState.update { it.copy(liveTranscript = event.text) }
            }
            is IncomingLiveEvent.Interrupted -> {
                player.flush()
                _uiState.update { it.copy(orbState = OrbState.LISTENING, statusMessage = "Listening") }
            }
            is IncomingLiveEvent.TurnComplete -> {
                if (!player.isPlaying.value && _uiState.value.sessionState is LiveSessionState.Active) {
                    _uiState.update { it.copy(orbState = OrbState.LISTENING, statusMessage = "Listening") }
                }
            }
            is IncomingLiveEvent.ToolCallBatch -> {
                scope.launch { handleToolCalls(event.calls) }
            }
            is IncomingLiveEvent.GoAway -> {
                val apiKey = secureKeyStore.getApiKey() ?: return
                scheduleReconnect(apiKey, preferences.selectedModel, preferences.selectedVoice, "Session renewing…")
            }
            else -> Unit
        }
    }

    private suspend fun handleToolCalls(calls: List<LiveFunctionCall>) {
        _uiState.update { it.copy(orbState = OrbState.THINKING, statusMessage = "Working…") }
        for (call in calls) {
            if (taskStepCount >= SafetyPolicy.MAX_STEPS_PER_TASK && call.name != "task_done") {
                val limitError = com.google.gson.JsonObject().apply {
                    addProperty("status", "error")
                    addProperty("retryable", false)
                    addProperty("message", "Reached maximum of ${SafetyPolicy.MAX_STEPS_PER_TASK} steps for one task. Stopping safely.")
                }
                liveClient.sendToolResponse(call.id, call.name, limitError)
                continue
            }

            taskStepCount++
            val response = toolExecutor.execute(call.name, call.args)
            val status = response.get("status")?.asString ?: "unknown"
            val msg = response.get("message")?.asString.orEmpty()
            _uiState.update {
                it.copy(lastToolEvent = ToolExecutionEvent(call.name, status, msg))
            }
            liveClient.sendToolResponse(call.id, call.name, response)
        }
        if (_uiState.value.sessionState is LiveSessionState.Active && !player.isPlaying.value) {
            _uiState.update { it.copy(orbState = OrbState.LISTENING, statusMessage = "Listening") }
        }
    }

    private suspend fun switchVoiceLive(targetVoice: VoiceOption): Result<String> {
        if (!GeminiLiveConfig.isVoiceAvailableForModel(targetVoice)) {
            return Result.failure(IllegalArgumentException("Voice ${targetVoice.voiceName} is unavailable."))
        }
        val apiKey = secureKeyStore.getApiKey()
            ?: return Result.failure(IllegalStateException("No API key configured."))

        preferences.selectedVoice = targetVoice
        _uiState.update { it.copy(selectedVoice = targetVoice) }

        // Only report success after the new voice session reconnects
        val handshake = CompletableDeferred<Result<String>>()
        val previousModel = preferences.selectedModel

        recorder.stop()
        player.flush()
        pendingVoiceSwitchAfterReconnect = null
        liveClient.disconnect()

        liveClient.connect(
            apiKey = apiKey,
            model = previousModel,
            voice = targetVoice,
            systemInstruction = PromptBuilder.buildSystemPrompt(
                userName = preferences.userName,
                languagePreference = preferences.languagePreference,
                currentVoice = targetVoice
            ),
            includeTools = true,
            listener = object : GeminiLiveClient.Listener {
                override fun onConnected(model: String) {
                    _uiState.update {
                        it.copy(
                            activeVoice = targetVoice,
                            selectedVoice = targetVoice,
                            activeModel = model,
                            sessionState = LiveSessionState.Active,
                            orbState = OrbState.LISTENING,
                            statusMessage = "Voice: ${targetVoice.voiceName}"
                        )
                    }
                    recorder.start(
                        scope = scope,
                        onChunk = { pcm -> liveClient.sendPcmAudio(pcm) },
                        onError = { _ -> stopLiveSession(resumeWake = true) }
                    )
                    if (!handshake.isCompleted) {
                        handshake.complete(Result.success("Switched voice to ${targetVoice.voiceName}."))
                    }
                }

                override fun onEvent(event: IncomingLiveEvent) {
                    handleIncomingLiveEvent(event)
                }

                override fun onFailure(errorMessage: String, isAuthError: Boolean, isModelError: Boolean) {
                    if (!handshake.isCompleted) {
                        handshake.complete(Result.failure(RuntimeException(errorMessage)))
                    }
                }

                override fun onClosed(code: Int, reason: String) {
                    if (!handshake.isCompleted) {
                        handshake.complete(Result.failure(RuntimeException(reason.ifBlank { "Voice switch cancelled." })))
                    }
                }
            }
        )

        return withTimeoutOrNull(12_000L) { handshake.await() }
            ?: Result.failure(RuntimeException("Timed out activating voice ${targetVoice.voiceName}."))
    }

    private fun scheduleReconnect(apiKey: String, model: String, voice: VoiceOption, reason: String) {
        reconnectJob?.cancel()
        reconnectAttempts++
        val delayMs = (1000L * reconnectAttempts).coerceAtMost(5000L)
        _uiState.update {
            it.copy(
                sessionState = LiveSessionState.Reconnecting(reconnectAttempts),
                orbState = OrbState.THINKING,
                statusMessage = "Reconnecting ($reconnectAttempts/${GeminiLiveConfig.MAX_RECONNECT_ATTEMPTS})…",
                lastError = reason
            )
        }
        reconnectJob = scope.launch {
            cleanupLiveHardware()
            delay(delayMs)
            if (!manualStopRequested) {
                connectLiveInternal(apiKey, model, voice)
            }
        }
    }

    fun stopLiveSession(resumeWake: Boolean) {
        manualStopRequested = true
        reconnectJob?.cancel()
        reconnectJob = null
        confirmationDeferred?.complete(false)
        confirmationDeferred = null
        liveClient.disconnect()
        scope.launch {
            cleanupLiveHardware()
            _uiState.update {
                it.copy(
                    sessionState = LiveSessionState.Idle,
                    orbState = OrbState.STANDBY,
                    pendingConfirmation = null,
                    statusMessage = "Tap orb to talk"
                )
            }
            if (resumeWake && _uiState.value.wakeWordEnabled && voskModelManager.getReadyModelPath() != null) {
                startWakeWordCaptureInternal()
            } else if (!_uiState.value.wakeWordEnabled) {
                JarvisForegroundService.stop(appContext)
            }
        }
    }

    fun stopAll(disableWakeTemporarily: Boolean = false) {
        manualStopRequested = true
        reconnectJob?.cancel()
        voicePreviewController.cancel()
        liveClient.disconnect()
        wakeEngine.stop(releaseModel = false)
        recorder.stop()
        player.stop()
        confirmationDeferred?.complete(false)
        confirmationDeferred = null
        scope.launch { micOwner.forceClear() }
        _orbAudioLevel.value = 0f
        _uiState.update {
            it.copy(
                sessionState = LiveSessionState.Idle,
                orbState = OrbState.STANDBY,
                wakeListeningActive = false,
                pendingConfirmation = null,
                statusMessage = if (disableWakeTemporarily) "Paused" else "Tap orb to talk"
            )
        }
    }

    private suspend fun cleanupLiveHardware() {
        recorder.stop()
        player.stop()
        micOwner.release(MicClient.GEMINI_LIVE)
        _orbAudioLevel.value = 0f
    }

    private suspend fun requestUserConfirmation(request: PendingConfirmation): Boolean {
        confirmationDeferred?.complete(false)
        val deferred = CompletableDeferred<Boolean>()
        confirmationDeferred = deferred
        _uiState.update { it.copy(pendingConfirmation = request) }
        val result = withTimeoutOrNull(60_000L) { deferred.await() } ?: false
        _uiState.update { it.copy(pendingConfirmation = null) }
        if (confirmationDeferred === deferred) confirmationDeferred = null
        return result
    }

    fun resolveConfirmation(approved: Boolean) {
        confirmationDeferred?.complete(approved)
        _uiState.update { it.copy(pendingConfirmation = null) }
    }

    fun reportForegroundRestriction(message: String) {
        _uiState.update {
            it.copy(
                wakeListeningActive = false,
                wakeStatusText = "Restricted by Android background limits",
                lastError = message
            )
        }
    }

    fun onForegroundServiceStopped() {
        wakeEngine.stop(releaseModel = false)
        _uiState.update { it.copy(wakeListeningActive = false) }
        updateWakeStatusText()
    }

    private fun updateWakeStatusText() {
        val state = _uiState.value
        val text = when {
            !state.wakeWordEnabled -> "Wake word off"
            state.wakeListeningActive -> "Listening for \"Hey Jarvis\""
            !state.micPermissionGranted -> "Microphone permission needed"
            state.wakeModelState is WakeModelState.NotInstalled -> "Wake model not downloaded"
            state.wakeModelState is WakeModelState.Downloading -> "Downloading wake model…"
            state.wakeModelState is WakeModelState.Unpacking -> "Unpacking wake model…"
            state.wakeModelState is WakeModelState.Error -> "Wake model error"
            state.wakeModelState is WakeModelState.Ready -> "Wake model ready"
            else -> "Wake word standby"
        }
        _uiState.update { it.copy(wakeStatusText = text) }
    }

    companion object {
        private const val TAG = "JarvisController"
    }
}
