package com.jarvis.assistant.wake

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import com.google.gson.JsonParser
import com.jarvis.assistant.live.GeminiLiveConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer

/**
 * Offline Vosk wake-word engine capturing 16 kHz mono 16-bit PCM.
 * - Uses finalized recognition results ONLY (never partial results).
 * - Matches exact wake phrases: "hey jarvis", "ok jarvis", "jarvis".
 * - Cleanly stops and releases AudioRecord and native Vosk handles.
 */
class VoskWakeWordEngine {
    private var model: Model? = null
    private var loadedModelPath: String? = null
    private var recognizer: Recognizer? = null
    private var audioRecord: AudioRecord? = null
    private var loopJob: Job? = null

    @Volatile
    private var running = false

    val isRunning: Boolean
        get() = running

    @SuppressLint("MissingPermission")
    fun start(
        scope: CoroutineScope,
        modelPath: String,
        onWakeDetected: (String) -> Unit,
        onError: (String) -> Unit
    ): Boolean {
        if (running) return true

        val sampleRate = GeminiLiveConfig.INPUT_SAMPLE_RATE_HZ
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf == AudioRecord.ERROR || minBuf == AudioRecord.ERROR_BAD_VALUE) {
            onError("Wake-word microphone buffer unavailable.")
            return false
        }

        try {
            LibVosk.setLogLevel(LogLevel.WARNINGS)
            if (model == null || loadedModelPath != modelPath) {
                model?.close()
                model = Model(modelPath)
                loadedModelPath = modelPath
            }
            val currentModel = model ?: return false
            recognizer = Recognizer(currentModel, sampleRate.toFloat(), GRAMMAR_JSON)
        } catch (e: UnsatisfiedLinkError) {
            Log.e(TAG, "Vosk native library unavailable: ${e.message}")
            onError("Offline wake-word engine is unavailable on this CPU architecture.")
            stop()
            return false
        } catch (e: Exception) {
            Log.e(TAG, "Vosk init failed: ${e.javaClass.simpleName}")
            onError("Could not load Vosk wake model.")
            stop()
            return false
        }

        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf * 2, 8192)
            )
        } catch (_: SecurityException) {
            onError("Microphone permission required for wake word.")
            stop()
            return false
        } catch (e: Exception) {
            Log.e(TAG, "Wake AudioRecord failed: ${e.javaClass.simpleName}")
            onError("Unable to access microphone for wake word.")
            stop()
            return false
        }

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            onError("Wake-word microphone failed to initialize.")
            stop()
            return false
        }

        audioRecord = record
        running = true
        try {
            record.startRecording()
        } catch (_: Exception) {
            onError("Could not start wake-word microphone.")
            stop()
            return false
        }

        val activeRecognizer = recognizer ?: return false
        loopJob = scope.launch(Dispatchers.IO) {
            val buffer = ByteArray(4096)
            while (isActive && running) {
                val read = try {
                    record.read(buffer, 0, buffer.size)
                } catch (_: Exception) {
                    break
                }
                if (read > 0 && running) {
                    val isFinal = try {
                        activeRecognizer.acceptWaveForm(buffer, read)
                    } catch (_: Exception) {
                        false
                    }
                    if (isFinal) {
                        val json = try {
                            activeRecognizer.result
                        } catch (_: Exception) {
                            ""
                        }
                        val matched = extractExactWakePhrase(json)
                        if (matched != null) {
                            Log.i(TAG, "Wake phrase detected")
                            running = false
                            onWakeDetected(matched)
                            break
                        }
                    }
                } else if (read == AudioRecord.ERROR_INVALID_OPERATION ||
                    read == AudioRecord.ERROR_DEAD_OBJECT
                ) {
                    onError("Wake-word audio stream interrupted.")
                    break
                }
            }
        }
        return true
    }

    /**
     * Stops microphone capture and frees AudioRecord immediately so Gemini Live can own the mic.
     * Keeps the loaded native Model cached for instant wake restart unless [releaseModel] is true.
     */
    fun stop(releaseModel: Boolean = false) {
        running = false
        loopJob?.cancel()
        loopJob = null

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

        recognizer?.let {
            try {
                it.close()
            } catch (_: Exception) {
            }
        }
        recognizer = null

        if (releaseModel) {
            model?.let {
                try {
                    it.close()
                } catch (_: Exception) {
                }
            }
            model = null
            loadedModelPath = null
        }
    }

    companion object {
        private const val TAG = "VoskWakeWordEngine"
        val WAKE_PHRASES = listOf("hey jarvis", "ok jarvis", "jarvis")
        const val GRAMMAR_JSON = """["hey jarvis", "ok jarvis", "jarvis", "[unk]"]"""

        /**
         * Parses a Vosk finalized JSON result and returns the exact matched wake phrase, or null.
         * Rejects "[unk]" and partial/noisy multi-word utterances that don't exactly match.
         */
        fun extractExactWakePhrase(finalResultJson: String): String? {
            if (finalResultJson.isBlank()) return null
            val text = runCatching {
                JsonParser.parseString(finalResultJson)
                    .asJsonObject
                    .get("text")
                    ?.asString
                    ?.trim()
                    ?.lowercase()
                    ?.replace(Regex("\\s+"), " ")
            }.getOrNull() ?: return null

            if (text.isEmpty() || text == "[unk]") return null
            return WAKE_PHRASES.firstOrNull { phrase -> text == phrase }
        }
    }
}
