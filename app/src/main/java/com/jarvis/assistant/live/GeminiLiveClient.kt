package com.jarvis.assistant.live

import android.util.Log
import com.google.gson.JsonObject
import com.jarvis.assistant.data.ConnectionTestState
import com.jarvis.assistant.data.VoiceOption
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Bidirectional Gemini Live API WebSocket client built on OkHttp.
 * Handles text and binary frames, setup handshake, timeouts, auth/HTTP errors,
 * model fallback, tool responses, and clean session teardown.
 *
 * Security: API keys are never logged in exceptions, headers, or Logcat output.
 */
class GeminiLiveClient(
    private val okHttpClient: OkHttpClient = defaultHttpClient()
) {
    private var webSocket: WebSocket? = null
    private val isClosed = AtomicBoolean(true)

    @Volatile
    private var setupReady = false

    @Volatile
    var connectedModel: String? = null
        private set

    interface Listener {
        fun onConnected(model: String)
        fun onEvent(event: IncomingLiveEvent)
        fun onFailure(errorMessage: String, isAuthError: Boolean, isModelError: Boolean)
        fun onClosed(code: Int, reason: String)
    }

    fun connect(
        apiKey: String,
        model: String,
        voice: VoiceOption,
        systemInstruction: String,
        includeTools: Boolean = true,
        listener: Listener
    ) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            listener.onFailure("No Gemini API key configured.", isAuthError = true, isModelError = false)
            return
        }

        disconnect()
        isClosed.set(false)
        setupReady = false
        connectedModel = model

        val request = Request.Builder()
            .url(GeminiLiveConfig.buildWebSocketUrl(cleanKey))
            .build()

        val setupJson = LiveProtocolCodec.buildSetupMessage(
            model = model,
            voice = voice,
            systemInstruction = systemInstruction,
            includeTools = includeTools
        )

        webSocket = okHttpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                Log.i(TAG, "WebSocket opened (HTTP ${response.code})")
                val sent = webSocket.send(setupJson)
                if (!sent && !isClosed.get()) {
                    listener.onFailure("Failed to send Live API setup message.", false, false)
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handleRawPayload(text, model, listener)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                handleRawPayload(bytes.utf8(), model, listener)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(NORMAL_CLOSE_CODE, "client ack")
                if (!isClosed.getAndSet(true)) {
                    val safeReason = sanitizeErrorText(reason)
                    if (!setupReady && code != NORMAL_CLOSE_CODE) {
                        val isAuth = looksLikeAuthError(safeReason)
                        val isModel = looksLikeModelError(safeReason)
                        listener.onFailure(
                            safeReason.ifBlank { "Live session closed (code $code)." },
                            isAuthError = isAuth,
                            isModelError = isModel
                        )
                    } else {
                        listener.onClosed(code, safeReason)
                    }
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (!isClosed.getAndSet(true)) {
                    listener.onClosed(code, sanitizeErrorText(reason))
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (isClosed.getAndSet(true)) return
                val httpCode = response?.code
                val msg = when {
                    httpCode == 401 || httpCode == 403 ->
                        "Authentication failed (HTTP $httpCode). Check your Gemini API key."
                    httpCode == 404 ->
                        "Model not found or unavailable (HTTP 404)."
                    httpCode != null ->
                        "Live API HTTP error ($httpCode): ${sanitizeErrorText(response.message)}"
                    else ->
                        sanitizeErrorText(t.message ?: "WebSocket connection failed (${t.javaClass.simpleName}).")
                }
                Log.w(TAG, "WebSocket failure: HTTP=${httpCode ?: "none"} ${t.javaClass.simpleName}")
                listener.onFailure(
                    errorMessage = msg,
                    isAuthError = httpCode == 401 || httpCode == 403 || looksLikeAuthError(msg),
                    isModelError = httpCode == 404 || looksLikeModelError(msg)
                )
            }
        })
    }

    private fun handleRawPayload(text: String, model: String, listener: Listener) {
        if (isClosed.get()) return
        val events = LiveProtocolCodec.parseIncoming(text)
        for (event in events) {
            if (event is IncomingLiveEvent.SetupComplete && !setupReady) {
                setupReady = true
                listener.onConnected(model)
            }
            if (event is IncomingLiveEvent.ServerError) {
                val safeMsg = sanitizeErrorText(event.message)
                listener.onFailure(
                    errorMessage = safeMsg,
                    isAuthError = looksLikeAuthError(safeMsg),
                    isModelError = looksLikeModelError(safeMsg)
                )
                return
            }
            listener.onEvent(event)
        }
    }

    fun sendPcmAudio(pcm16kBytes: ByteArray): Boolean {
        if (!setupReady || isClosed.get()) return false
        val ws = webSocket ?: return false
        val encoded = LiveProtocolCodec.encodeBase64(pcm16kBytes)
        return ws.send(LiveProtocolCodec.buildRealtimeAudioMessage(encoded))
    }

    fun sendClientText(text: String, turnComplete: Boolean = true): Boolean {
        if (!setupReady || isClosed.get()) return false
        val ws = webSocket ?: return false
        return ws.send(LiveProtocolCodec.buildClientTextMessage(text, turnComplete))
    }

    fun sendToolResponse(callId: String, functionName: String, response: JsonObject): Boolean {
        if (isClosed.get()) return false
        val ws = webSocket ?: return false
        return ws.send(LiveProtocolCodec.buildToolResponseMessage(callId, functionName, response))
    }

    fun disconnect() {
        setupReady = false
        if (!isClosed.getAndSet(true)) {
            try {
                webSocket?.close(NORMAL_CLOSE_CODE, "Session ended")
            } catch (_: Exception) {
            }
        }
        webSocket = null
        connectedModel = null
    }

    /**
     * Performs a real Gemini Live WebSocket handshake test with timeout and model fallback.
     * Returns latency and the actual model that accepted setup.
     */
    suspend fun testConnection(
        apiKey: String,
        preferredModel: String,
        voice: VoiceOption
    ): ConnectionTestState {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            return ConnectionTestState.Failure("Please enter a Gemini API key first.")
        }

        val candidates = GeminiLiveConfig.candidateModels(preferredModel)
        var lastError = "Connection timed out."

        for (candidate in candidates) {
            val startMs = System.currentTimeMillis()
            val deferred = CompletableDeferred<ConnectionTestState>()
            val probeClient = GeminiLiveClient(okHttpClient)

            probeClient.connect(
                apiKey = cleanKey,
                model = candidate,
                voice = voice,
                systemInstruction = "Respond briefly.",
                includeTools = false,
                listener = object : Listener {
                    override fun onConnected(model: String) {
                        val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                        deferred.complete(ConnectionTestState.Success(model = model, latencyMs = elapsed))
                    }

                    override fun onEvent(event: IncomingLiveEvent) = Unit

                    override fun onFailure(errorMessage: String, isAuthError: Boolean, isModelError: Boolean) {
                        if (!deferred.isCompleted) {
                            val tag = when {
                                isAuthError -> AUTH_PREFIX
                                isModelError -> MODEL_PREFIX
                                else -> ""
                            }
                            deferred.complete(ConnectionTestState.Failure(tag + errorMessage))
                        }
                    }

                    override fun onClosed(code: Int, reason: String) {
                        if (!deferred.isCompleted) {
                            deferred.complete(
                                ConnectionTestState.Failure(reason.ifBlank { "Closed before handshake (code $code)." })
                            )
                        }
                    }
                }
            )

            val result = withTimeoutOrNull(GeminiLiveConfig.SETUP_TIMEOUT_MS) {
                deferred.await()
            } ?: ConnectionTestState.Failure("Connection timed out after ${GeminiLiveConfig.SETUP_TIMEOUT_MS / 1000}s.")

            probeClient.disconnect()

            when (result) {
                is ConnectionTestState.Success -> return result
                is ConnectionTestState.Failure -> {
                    val isAuth = result.reason.startsWith(AUTH_PREFIX)
                    val isModel = result.reason.startsWith(MODEL_PREFIX)
                    lastError = result.reason.removePrefix(AUTH_PREFIX).removePrefix(MODEL_PREFIX)
                    if (isAuth) return ConnectionTestState.Failure(lastError)
                    if (!isModel) return ConnectionTestState.Failure(lastError)
                    // Only try fallback model when the server explicitly rejects the model name
                }
                else -> Unit
            }
        }

        return ConnectionTestState.Failure(lastError)
    }

    companion object {
        private const val TAG = "GeminiLiveClient"
        private const val NORMAL_CLOSE_CODE = 1000
        private const val AUTH_PREFIX = "[AUTH]"
        private const val MODEL_PREFIX = "[MODEL]"

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(GeminiLiveConfig.CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.SECONDS) // Required for persistent WebSocket streams
            .writeTimeout(15, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()

        fun looksLikeAuthError(msg: String): Boolean {
            val lower = msg.lowercase()
            return lower.contains("api key") ||
                lower.contains("unauthenticated") ||
                lower.contains("permission denied") ||
                lower.contains("invalid_argument") && lower.contains("key") ||
                lower.contains("unauthorized")
        }

        fun looksLikeModelError(msg: String): Boolean {
            val lower = msg.lowercase()
            return lower.contains("model") && (
                lower.contains("not found") ||
                    lower.contains("not supported") ||
                    lower.contains("does not exist") ||
                    lower.contains("invalid")
                )
        }

        fun sanitizeErrorText(raw: String): String =
            raw.replace(Regex("AIza[0-9A-Za-z_\\-]{20,}"), "[REDACTED]")
                .replace(Regex("key=[^&\\s]+"), "key=[REDACTED]")
                .trim()
                .take(260)
    }
}
