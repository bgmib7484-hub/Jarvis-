package com.jarvis.assistant.live

import com.jarvis.assistant.data.VoiceOption

/**
 * Single source of truth for Gemini Live API configuration and model selection.
 *
 * Preferred model is configurable in one constant (`DEFAULT_MODEL`).
 * Fallback models are only attempted if the server explicitly rejects a model name
 * as unsupported or not found, and the actual connected model is surfaced to the user.
 */
object GeminiLiveConfig {
    const val DEFAULT_MODEL = "gemini-3.8-live"

    val FALLBACK_MODELS: List<String> = listOf(
        "gemini-live-1",
        "gemini-4-live"
    )

    const val WEBSOCKET_ENDPOINT_BASE =
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"

    const val INPUT_SAMPLE_RATE_HZ = 16000
    const val OUTPUT_SAMPLE_RATE_HZ = 24000
    const val INPUT_PCM_MIME = "audio/pcm;rate=16000"

    const val CONNECT_TIMEOUT_SECONDS = 15L
    const val SETUP_TIMEOUT_MS = 12_000L
    const val MAX_RECONNECT_ATTEMPTS = 3

    val SUPPORTED_VOICES: List<VoiceOption> = VoiceOption.entries

    fun normalizeModelResource(model: String): String {
        val clean = model.trim()
        return if (clean.startsWith("models/")) clean else "models/$clean"
    }

    fun buildWebSocketUrl(apiKey: String): String =
        "$WEBSOCKET_ENDPOINT_BASE?key=${java.net.URLEncoder.encode(apiKey.trim(), "UTF-8")}"

    fun candidateModels(preferred: String): List<String> {
        val list = mutableListOf<String>()
        val cleanPreferred = preferred.trim().ifEmpty { DEFAULT_MODEL }
        list.add(cleanPreferred)
        for (fallback in FALLBACK_MODELS) {
            if (list.none { it.equals(fallback, ignoreCase = true) }) {
                list.add(fallback)
            }
        }
        return list
    }

    fun isVoiceAvailableForModel(voice: VoiceOption): Boolean =
        SUPPORTED_VOICES.contains(voice)
}
