package com.jarvis.assistant.live

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jarvis.assistant.data.VoiceOption
import com.jarvis.assistant.tools.ToolDeclarations

data class LiveFunctionCall(
    val id: String,
    val name: String,
    val args: JsonObject
)

sealed class IncomingLiveEvent {
    data object SetupComplete : IncomingLiveEvent()
    data class AudioChunk(val pcmBytes: ByteArray) : IncomingLiveEvent() {
        override fun equals(other: Any?): Boolean = other is AudioChunk && pcmBytes.contentEquals(other.pcmBytes)
        override fun hashCode(): Int = pcmBytes.contentHashCode()
    }
    data class OutputText(val text: String) : IncomingLiveEvent()
    data class InputTranscript(val text: String) : IncomingLiveEvent()
    data class OutputTranscript(val text: String) : IncomingLiveEvent()
    data class ToolCallBatch(val calls: List<LiveFunctionCall>) : IncomingLiveEvent()
    data class ToolCallCancelled(val ids: List<String>) : IncomingLiveEvent()
    data object Interrupted : IncomingLiveEvent()
    data object TurnComplete : IncomingLiveEvent()
    data class GoAway(val timeLeft: String?) : IncomingLiveEvent()
    data class ServerError(val code: Int?, val message: String) : IncomingLiveEvent()
    data object Ignored : IncomingLiveEvent()
}

object LiveProtocolCodec {
    private val gson = Gson()

    fun buildSetupMessage(
        model: String,
        voice: VoiceOption,
        systemInstruction: String,
        includeTools: Boolean = true
    ): String {
        val prebuiltVoice = JsonObject().apply {
            addProperty("voiceName", voice.voiceName)
        }
        val voiceConfig = JsonObject().apply {
            add("prebuiltVoiceConfig", prebuiltVoice)
        }
        val speechConfig = JsonObject().apply {
            add("voiceConfig", voiceConfig)
        }
        val generationConfig = JsonObject().apply {
            add("responseModalities", JsonArray().apply { add("AUDIO") })
            add("speechConfig", speechConfig)
        }
        val sysInstruction = JsonObject().apply {
            add(
                "parts",
                JsonArray().apply {
                    add(JsonObject().apply { addProperty("text", systemInstruction) })
                }
            )
        }
        val setup = JsonObject().apply {
            addProperty("model", GeminiLiveConfig.normalizeModelResource(model))
            add("generationConfig", generationConfig)
            add("systemInstruction", sysInstruction)
            add("inputAudioTranscription", JsonObject())
            add("outputAudioTranscription", JsonObject())
            if (includeTools) {
                add(
                    "tools",
                    JsonArray().apply {
                        add(
                            JsonObject().apply {
                                add("functionDeclarations", ToolDeclarations.buildAllDeclarations())
                            }
                        )
                    }
                )
            }
        }
        return gson.toJson(JsonObject().apply { add("setup", setup) })
    }

    fun buildRealtimeAudioMessage(base64Pcm16k: String): String {
        val chunk = JsonObject().apply {
            addProperty("mimeType", GeminiLiveConfig.INPUT_PCM_MIME)
            addProperty("data", base64Pcm16k)
        }
        val realtimeInput = JsonObject().apply {
            add("mediaChunks", JsonArray().apply { add(chunk) })
        }
        return gson.toJson(JsonObject().apply { add("realtimeInput", realtimeInput) })
    }

    fun buildClientTextMessage(text: String, turnComplete: Boolean = true): String {
        val turn = JsonObject().apply {
            addProperty("role", "user")
            add(
                "parts",
                JsonArray().apply {
                    add(JsonObject().apply { addProperty("text", text) })
                }
            )
        }
        val clientContent = JsonObject().apply {
            add("turns", JsonArray().apply { add(turn) })
            addProperty("turnComplete", turnComplete)
        }
        return gson.toJson(JsonObject().apply { add("clientContent", clientContent) })
    }

    fun buildToolResponseMessage(
        callId: String,
        functionName: String,
        responsePayload: JsonObject
    ): String {
        // Never send an empty response object
        val safeResponse = if (responsePayload.size() == 0) {
            JsonObject().apply {
                addProperty("status", "error")
                addProperty("retryable", false)
                addProperty("message", "Tool returned no structured payload.")
            }
        } else {
            responsePayload
        }

        val fnResp = JsonObject().apply {
            addProperty("id", callId)
            addProperty("name", functionName)
            add("response", safeResponse)
        }
        val toolResponse = JsonObject().apply {
            add("functionResponses", JsonArray().apply { add(fnResp) })
        }
        return gson.toJson(JsonObject().apply { add("toolResponse", toolResponse) })
    }

    fun parseIncoming(rawJson: String): List<IncomingLiveEvent> {
        val root = runCatching { JsonParser.parseString(rawJson) }.getOrNull()?.asJsonObjectOrNull()
            ?: return listOf(IncomingLiveEvent.Ignored)

        val events = mutableListOf<IncomingLiveEvent>()

        if (root.has("error")) {
            val errObj = root.get("error").asJsonObjectOrNull()
            val code = errObj?.get("code")?.asIntOrNull()
            val msg = errObj?.get("message")?.asStringOrNull() ?: "Live API error"
            events.add(IncomingLiveEvent.ServerError(code, msg))
            return events
        }

        if (root.has("setupComplete") || root.has("setup_complete")) {
            events.add(IncomingLiveEvent.SetupComplete)
        }

        if (root.has("goAway") || root.has("go_away")) {
            val goAway = root.getObj("goAway", "go_away")
            events.add(IncomingLiveEvent.GoAway(goAway?.getStr("timeLeft", "time_left")))
        }

        val toolCall = root.getObj("toolCall", "tool_call")
        if (toolCall != null) {
            val fnArray = toolCall.getArr("functionCalls", "function_calls")
            if (fnArray != null && fnArray.size() > 0) {
                val calls = fnArray.mapNotNull { elem ->
                    val obj = elem.asJsonObjectOrNull() ?: return@mapNotNull null
                    val id = obj.get("id")?.asStringOrNull().orEmpty()
                    val name = obj.get("name")?.asStringOrNull() ?: return@mapNotNull null
                    val args = obj.get("args")?.asJsonObjectOrNull() ?: JsonObject()
                    LiveFunctionCall(id = id, name = name, args = args)
                }
                if (calls.isNotEmpty()) {
                    events.add(IncomingLiveEvent.ToolCallBatch(calls))
                }
            }
        }

        val toolCancel = root.getObj("toolCallCancellation", "tool_call_cancellation")
        if (toolCancel != null) {
            val ids = toolCancel.get("ids")?.asJsonArrayOrNull()
                ?.mapNotNull { it.asStringOrNull() }
                .orEmpty()
            if (ids.isNotEmpty()) {
                events.add(IncomingLiveEvent.ToolCallCancelled(ids))
            }
        }

        val serverContent = root.getObj("serverContent", "server_content")
        if (serverContent != null) {
            if (serverContent.get("interrupted")?.asBooleanOrNull() == true) {
                events.add(IncomingLiveEvent.Interrupted)
            }

            serverContent.getObj("inputTranscription", "input_transcription")
                ?.get("text")?.asStringOrNull()
                ?.takeIf { it.isNotBlank() }
                ?.let { events.add(IncomingLiveEvent.InputTranscript(it)) }

            serverContent.getObj("outputTranscription", "output_transcription")
                ?.get("text")?.asStringOrNull()
                ?.takeIf { it.isNotBlank() }
                ?.let { events.add(IncomingLiveEvent.OutputTranscript(it)) }

            val modelTurn = serverContent.getObj("modelTurn", "model_turn")
            val parts = modelTurn?.get("parts")?.asJsonArrayOrNull()
            if (parts != null) {
                for (elem in parts) {
                    val part = elem.asJsonObjectOrNull() ?: continue
                    val inlineData = part.getObj("inlineData", "inline_data")
                    if (inlineData != null) {
                        val mime = inlineData.getStr("mimeType", "mime_type").orEmpty()
                        val data = inlineData.get("data")?.asStringOrNull()
                        if (!data.isNullOrEmpty() && mime.startsWith("audio/")) {
                            val bytes = decodeBase64(data)
                            if (bytes.isNotEmpty()) {
                                events.add(IncomingLiveEvent.AudioChunk(bytes))
                            }
                        }
                    }
                    part.get("text")?.asStringOrNull()
                        ?.takeIf { it.isNotBlank() }
                        ?.let { events.add(IncomingLiveEvent.OutputText(it)) }
                }
            }

            if (serverContent.getBool("turnComplete", "turn_complete") == true) {
                events.add(IncomingLiveEvent.TurnComplete)
            }
        }

        return if (events.isEmpty()) listOf(IncomingLiveEvent.Ignored) else events
    }

    private fun decodeBase64(data: String): ByteArray =
        try {
            java.util.Base64.getDecoder().decode(data)
        } catch (_: Exception) {
            try {
                android.util.Base64.decode(data, android.util.Base64.DEFAULT)
            } catch (_: Exception) {
                ByteArray(0)
            }
        }

    fun encodeBase64(data: ByteArray): String =
        java.util.Base64.getEncoder().encodeToString(data)

    private fun JsonElement?.asJsonObjectOrNull(): JsonObject? =
        if (this != null && this.isJsonObject) this.asJsonObject else null

    private fun JsonElement?.asJsonArrayOrNull(): JsonArray? =
        if (this != null && this.isJsonArray) this.asJsonArray else null

    private fun JsonElement?.asStringOrNull(): String? =
        if (this != null && this.isJsonPrimitive) this.asString else null

    private fun JsonElement?.asIntOrNull(): Int? =
        runCatching { if (this != null && this.isJsonPrimitive) this.asInt else null }.getOrNull()

    private fun JsonElement?.asBooleanOrNull(): Boolean? =
        runCatching { if (this != null && this.isJsonPrimitive) this.asBoolean else null }.getOrNull()

    private fun JsonObject.getObj(primary: String, fallback: String): JsonObject? =
        get(primary).asJsonObjectOrNull() ?: get(fallback).asJsonObjectOrNull()

    private fun JsonObject.getArr(primary: String, fallback: String): JsonArray? =
        get(primary).asJsonArrayOrNull() ?: get(fallback).asJsonArrayOrNull()

    private fun JsonObject.getStr(primary: String, fallback: String): String? =
        get(primary).asStringOrNull() ?: get(fallback).asStringOrNull()

    private fun JsonObject.getBool(primary: String, fallback: String): Boolean? =
        get(primary).asBooleanOrNull() ?: get(fallback).asBooleanOrNull()
}
