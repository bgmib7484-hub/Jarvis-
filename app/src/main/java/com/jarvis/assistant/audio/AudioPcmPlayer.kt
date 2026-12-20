package com.jarvis.assistant.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import com.jarvis.assistant.live.GeminiLiveConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Plays 24 kHz mono 16-bit little-endian PCM audio streamed from Gemini Live.
 * Supports immediate barge-in flush and exposes playback amplitude for the speaking orb pulse.
 */
class AudioPcmPlayer(
    private val sampleRate: Int = GeminiLiveConfig.OUTPUT_SAMPLE_RATE_HZ
) {
    private var audioTrack: AudioTrack? = null
    private var playbackJob: Job? = null
    private var queue: Channel<ByteArray>? = null

    private val _amplitude = MutableStateFlow(0f)
    val amplitude: StateFlow<Float> = _amplitude.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    @Volatile
    private var started = false

    fun start(scope: CoroutineScope) {
        if (started) return
        val minBuffer = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuffer <= 0) {
            Log.e(TAG, "Invalid AudioTrack buffer size")
            return
        }

        val track = try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(minBuffer * 2, sampleRate))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (e: Exception) {
            Log.e(TAG, "AudioTrack init failed: ${e.javaClass.simpleName}")
            return
        }

        if (track.state != AudioTrack.STATE_INITIALIZED) {
            track.release()
            return
        }

        val channel = Channel<ByteArray>(capacity = 128)
        queue = channel
        audioTrack = track
        started = true
        track.play()

        playbackJob = scope.launch(Dispatchers.IO) {
            for (chunk in channel) {
                if (!isActive || !started) break
                _isPlaying.value = true
                _amplitude.value = AudioPcmRecorder.computePcm16Rms(chunk, chunk.size)
                try {
                    var offset = 0
                    while (offset < chunk.size && started && isActive) {
                        val written = track.write(chunk, offset, chunk.size - offset)
                        if (written <= 0) break
                        offset += written
                    }
                } catch (_: Exception) {
                    break
                }
                if (channel.isEmpty) {
                    _amplitude.value = 0f
                    _isPlaying.value = false
                }
            }
            _amplitude.value = 0f
            _isPlaying.value = false
        }
    }

    fun enqueuePcm(bytes: ByteArray) {
        if (!started || bytes.isEmpty()) return
        queue?.trySend(bytes)
    }

    fun flush() {
        val ch = queue
        if (ch != null) {
            while (ch.tryReceive().isSuccess) {
                // Drain queued audio immediately on user interruption
            }
        }
        val track = audioTrack
        if (track != null && started) {
            try {
                track.pause()
                track.flush()
                track.play()
            } catch (_: Exception) {
            }
        }
        _amplitude.value = 0f
        _isPlaying.value = false
    }

    fun stop() {
        started = false
        queue?.close()
        queue = null
        playbackJob?.cancel()
        playbackJob = null
        val track = audioTrack
        audioTrack = null
        if (track != null) {
            try {
                track.pause()
                track.flush()
                track.stop()
            } catch (_: Exception) {
            }
            try {
                track.release()
            } catch (_: Exception) {
            }
        }
        _amplitude.value = 0f
        _isPlaying.value = false
    }

    companion object {
        private const val TAG = "AudioPcmPlayer"
    }
}
