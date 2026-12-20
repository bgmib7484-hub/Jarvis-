package com.jarvis.assistant.audio

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class MicClient {
    NONE,
    WAKE_WORD,
    GEMINI_LIVE
}

/**
 * Enforces a single active microphone owner across Vosk wake word and Gemini Live capture.
 * Prevents AudioRecord contention and guarantees clean release ordering during handoffs.
 */
class MicrophoneOwner {
    private val mutex = Mutex()
    private val _currentOwner = MutableStateFlow(MicClient.NONE)
    val currentOwner: StateFlow<MicClient> = _currentOwner.asStateFlow()

    suspend fun acquire(
        client: MicClient,
        onReleasePrevious: suspend (MicClient) -> Unit = {}
    ): Boolean = mutex.withLock {
        val prev = _currentOwner.value
        if (prev == client) return@withLock true
        if (prev != MicClient.NONE) {
            onReleasePrevious(prev)
        }
        _currentOwner.value = client
        true
    }

    suspend fun release(client: MicClient) = mutex.withLock {
        if (_currentOwner.value == client) {
            _currentOwner.value = MicClient.NONE
        }
    }

    suspend fun forceClear() = mutex.withLock {
        _currentOwner.value = MicClient.NONE
    }
}
