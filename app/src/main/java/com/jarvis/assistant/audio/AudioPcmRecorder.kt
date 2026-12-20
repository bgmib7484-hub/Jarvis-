package com.jarvis.assistant.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.util.Log
import com.jarvis.assistant.live.GeminiLiveConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.sqrt

/**
 * Captures 16 kHz mono 16-bit little-endian PCM microphone audio for Gemini Live.
 * Emits raw PCM byte chunks (~40ms frames) and a normalized RMS amplitude level (0..1).
 */
class AudioPcmRecorder(
    private val sampleRate: Int = GeminiLiveConfig.INPUT_SAMPLE_RATE_HZ
) {
    private var audioRecord: AudioRecord? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var captureJob: Job? = null

    private val _amplitude = MutableStateFlow(0f)
    val amplitude: StateFlow<Float> = _amplitude.asStateFlow()

    @Volatile
    private var running = false

    @SuppressLint("MissingPermission")
    fun start(
        scope: CoroutineScope,
        onChunk: (ByteArray) -> Unit,
        onError: (String) -> Unit
    ): Boolean {
        if (running) return true
        val minBuffer = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuffer == AudioRecord.ERROR || minBuffer == AudioRecord.ERROR_BAD_VALUE) {
            onError("Microphone buffer configuration failed.")
            return false
        }

        val chunkBytes = (sampleRate * 2 * 40) / 1000 // 40ms frame = 1280 bytes at 16kHz
        val recordBufferSize = maxOf(minBuffer * 2, chunkBytes * 4)

        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                recordBufferSize
            )
        } catch (e: SecurityException) {
            onError("Microphone permission was denied.")
            return false
        } catch (e: Exception) {
            Log.e(TAG, "AudioRecord creation failed: ${e.javaClass.simpleName}")
            onError("Unable to open microphone.")
            return false
        }

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            onError("Microphone failed to initialize.")
            return false
        }

        try {
            if (AcousticEchoCanceler.isAvailable()) {
                echoCanceler = AcousticEchoCanceler.create(record.audioSessionId)?.apply {
                    enabled = true
                }
            }
            if (NoiseSuppressor.isAvailable()) {
                noiseSuppressor = NoiseSuppressor.create(record.audioSessionId)?.apply {
                    enabled = true
                }
            }
        } catch (_: Exception) {
            // Optional DSP effects may be unavailable on some devices
        }

        audioRecord = record
        running = true
        try {
            record.startRecording()
        } catch (e: Exception) {
            stop()
            onError("Could not start microphone capture.")
            return false
        }

        captureJob = scope.launch(Dispatchers.IO) {
            val buffer = ByteArray(chunkBytes)
            while (isActive && running) {
                val read = try {
                    record.read(buffer, 0, buffer.size)
                } catch (_: Exception) {
                    break
                }
                if (read > 0) {
                    val frame = if (read == buffer.size) buffer.copyOf() else buffer.copyOf(read)
                    _amplitude.value = computePcm16Rms(frame, read)
                    onChunk(frame)
                } else if (read == AudioRecord.ERROR_INVALID_OPERATION ||
                    read == AudioRecord.ERROR_DEAD_OBJECT
                ) {
                    onError("Microphone stream interrupted.")
                    break
                }
            }
            _amplitude.value = 0f
        }
        return true
    }

    fun stop() {
        running = false
        captureJob?.cancel()
        captureJob = null
        try {
            echoCanceler?.release()
        } catch (_: Exception) {
        }
        echoCanceler = null
        try {
            noiseSuppressor?.release()
        } catch (_: Exception) {
        }
        noiseSuppressor = null
        val record = audioRecord
        audioRecord = null
        if (record != null) {
            try {
                if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    record.stop()
                }
            } catch (_: Exception) {
            }
            try {
                record.release()
            } catch (_: Exception) {
            }
        }
        _amplitude.value = 0f
    }

    companion object {
        private const val TAG = "AudioPcmRecorder"

        fun computePcm16Rms(bytes: ByteArray, length: Int): Float {
            val sampleCount = length / 2
            if (sampleCount <= 0) return 0f
            var sumSq = 0.0
            var i = 0
            while (i + 1 < length) {
                val low = bytes[i].toInt() and 0xFF
                val high = bytes[i + 1].toInt()
                val sample = ((high shl 8) or low).toShort().toDouble() / 32768.0
                sumSq += sample * sample
                i += 2
            }
            val rms = sqrt(sumSq / sampleCount).toFloat()
            return (rms * 4.5f).coerceIn(0f, 1f)
        }
    }
}
