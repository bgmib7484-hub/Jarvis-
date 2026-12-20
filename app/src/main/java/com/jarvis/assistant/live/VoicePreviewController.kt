package com.jarvis.assistant.live

import com.jarvis.assistant.audio.AudioPcmPlayer
import com.jarvis.assistant.data.VoiceOption
import com.jarvis.assistant.data.VoicePreviewState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Runs a real Gemini Live voice preview session:
 * 1. Save selection (caller persists preference)
 * 2. Connect to Gemini Live
 * 3. Request a short voice sample
 * 4. Play returned 24 kHz PCM audio
 * 5. Close preview session
 * 6. Update voice preview state
 */
class VoicePreviewController(
    private val scope: CoroutineScope,
    private val onOrbLevel: (Float) -> Unit = {}
) {
    private val _state = MutableStateFlow<VoicePreviewState>(VoicePreviewState.Idle)
    val state: StateFlow<VoicePreviewState> = _state.asStateFlow()

    private var activeClient: GeminiLiveClient? = null
    private var activePlayer: AudioPcmPlayer? = null

    fun preview(
        apiKey: String,
        model: String,
        voice: VoiceOption,
        onActivated: (VoiceOption, String) -> Unit
    ) {
        cancel()
        if (apiKey.isBlank()) {
            _state.value = VoicePreviewState.Error(voice, "Add a Gemini API key to preview voices.")
            return
        }

        _state.value = VoicePreviewState.Loading(voice)
        scope.launch {
            val candidates = GeminiLiveConfig.candidateModels(model)
            var lastError = "Preview failed."
            for (candidate in candidates) {
                val result = runSinglePreview(apiKey, candidate, voice)
                if (result.succeeded) {
                    onActivated(voice, candidate)
                    _state.value = VoicePreviewState.Completed(voice)
                    return@launch
                }
                lastError = result.errorMessage ?: "Preview failed."
                if (!result.shouldTryFallback) break
            }
            _state.value = VoicePreviewState.Error(voice, lastError)
        }
    }

    private data class PreviewOutcome(
        val succeeded: Boolean,
        val errorMessage: String? = null,
        val shouldTryFallback: Boolean = false
    )

    private suspend fun runSinglePreview(
        apiKey: String,
        model: String,
        voice: VoiceOption
    ): PreviewOutcome {
        val client = GeminiLiveClient()
        val player = AudioPcmPlayer()
        activeClient = client
        activePlayer = player
        player.start(scope)

        val levelJob = scope.launch {
            player.amplitude.collect { onOrbLevel(it) }
        }

        val done = CompletableDeferred<PreviewOutcome>()
        var receivedAnyAudio = false

        client.connect(
            apiKey = apiKey,
            model = model,
            voice = voice,
            systemInstruction = "You are Jarvis speaking a brief one-sentence voice preview in English.",
            includeTools = false,
            listener = object : GeminiLiveClient.Listener {
                override fun onConnected(model: String) {
                    client.sendClientText(PromptBuilder.buildVoicePreviewPrompt(voice))
                }

                override fun onEvent(event: IncomingLiveEvent) {
                    when (event) {
                        is IncomingLiveEvent.AudioChunk -> {
                            if (!receivedAnyAudio) {
                                receivedAnyAudio = true
                                _state.value = VoicePreviewState.Playing(voice)
                            }
                            player.enqueuePcm(event.pcmBytes)
                        }
                        is IncomingLiveEvent.TurnComplete -> {
                            if (!done.isCompleted) {
                                done.complete(
                                    if (receivedAnyAudio) {
                                        PreviewOutcome(succeeded = true)
                                    } else {
                                        PreviewOutcome(false, "Voice sample returned no audio.")
                                    }
                                )
                            }
                        }
                        else -> Unit
                    }
                }

                override fun onFailure(errorMessage: String, isAuthError: Boolean, isModelError: Boolean) {
                    if (!done.isCompleted) {
                        done.complete(
                            PreviewOutcome(
                                succeeded = false,
                                errorMessage = errorMessage,
                                shouldTryFallback = isModelError && !isAuthError
                            )
                        )
                    }
                }

                override fun onClosed(code: Int, reason: String) {
                    if (!done.isCompleted) {
                        done.complete(
                            if (receivedAnyAudio) {
                                PreviewOutcome(succeeded = true)
                            } else {
                                PreviewOutcome(false, reason.ifBlank { "Preview session closed." })
                            }
                        )
                    }
                }
            }
        )

        val outcome = withTimeoutOrNull(14_000L) { done.await() }
            ?: PreviewOutcome(false, "Voice preview timed out.")

        // Let the tail of the short audio sample finish playing cleanly before closing
        if (outcome.succeeded) {
            var waited = 0
            while (player.isPlaying.value && waited < 4500) {
                delay(100)
                waited += 100
            }
            delay(250)
        }

        levelJob.cancel()
        onOrbLevel(0f)
        client.disconnect()
        player.stop()
        if (activeClient === client) activeClient = null
        if (activePlayer === player) activePlayer = null
        return outcome
    }

    fun cancel() {
        activeClient?.disconnect()
        activeClient = null
        activePlayer?.stop()
        activePlayer = null
        onOrbLevel(0f)
        _state.value = VoicePreviewState.Idle
    }
}
