package com.jarvis.assistant

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jarvis.assistant.data.LanguagePreference
import com.jarvis.assistant.data.SecureKeyStore
import com.jarvis.assistant.data.VoiceOption
import com.jarvis.assistant.live.GeminiLiveClient
import com.jarvis.assistant.live.GeminiLiveConfig
import com.jarvis.assistant.live.IncomingLiveEvent
import com.jarvis.assistant.live.LiveProtocolCodec
import com.jarvis.assistant.live.PromptBuilder
import com.jarvis.assistant.tools.SafetyPolicy
import com.jarvis.assistant.tools.ToolDeclarations
import com.jarvis.assistant.ui.orb.FibonacciSphereGeometry
import com.jarvis.assistant.wake.VoskWakeWordEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.sqrt

class JarvisCoreTest {

    @Test
    fun `fibonacci sphere generates exactly 700 unit points`() {
        val coords = FibonacciSphereGeometry.generateUnitSphere()
        assertEquals(700 * 3, coords.size)
        for (i in 0 until FibonacciSphereGeometry.POINT_COUNT) {
            val x = coords[i * 3]
            val y = coords[i * 3 + 1]
            val z = coords[i * 3 + 2]
            val len = sqrt(x * x + y * y + z * z)
            assertEquals("Point $i length should be ~1.0", 1.0f, len, 0.001f)
        }
    }

    @Test
    fun `tool declarations match exact 16 required tools`() {
        val decls = ToolDeclarations.buildAllDeclarations()
        assertEquals(16, decls.size())
        val names = (0 until decls.size()).map {
            decls.get(it).asJsonObject.get("name").asString
        }
        assertEquals(ToolDeclarations.ALL_TOOL_NAMES, names)
    }

    @Test
    fun `safety policy blocks financial and credential apps`() {
        assertTrue(SafetyPolicy.isBlockedPackage("com.phonepe.app"))
        assertTrue(SafetyPolicy.isBlockedPackage("com.google.android.apps.nbu.paisa.user"))
        assertTrue(SafetyPolicy.isBlockedPackage("com.x8bit.bitwarden"))
        assertTrue(SafetyPolicy.isBlockedPackage("com.google.android.apps.authenticator2"))
        assertTrue(SafetyPolicy.isBlockedPackage("com.example.mybank"))
        assertTrue(SafetyPolicy.isBlockedAppName("HDFC MobileBanking"))
        assertTrue(SafetyPolicy.isBlockedAppName("Google Pay"))
        assertFalse(SafetyPolicy.isBlockedPackage("com.google.android.apps.maps", "Maps"))
        assertFalse(SafetyPolicy.isBlockedPackage("com.android.settings", "Settings"))
    }

    @Test
    fun `safety policy blocks sensitive fields and unsafe urls`() {
        assertTrue(SafetyPolicy.isSensitiveInputField("Enter Password"))
        assertTrue(SafetyPolicy.isSensitiveInputField("OTP code"))
        assertTrue(SafetyPolicy.isSensitiveInputField("CVV"))
        assertTrue(SafetyPolicy.isSensitiveInputField("Name", isPasswordNode = true))
        assertTrue(SafetyPolicy.looksLikeSensitiveSecretValue("4532 0151 1283 0366", "Note"))
        assertTrue(SafetyPolicy.looksLikeSensitiveSecretValue("482910", "Verification code"))
        assertFalse(SafetyPolicy.isSensitiveInputField("Search YouTube"))

        assertTrue(SafetyPolicy.requiresTapConfirmation("Send message"))
        assertTrue(SafetyPolicy.requiresTapConfirmation("Delete"))
        assertTrue(SafetyPolicy.requiresTapConfirmation("Pay now"))
        assertFalse(SafetyPolicy.requiresTapConfirmation("Settings"))

        assertTrue(SafetyPolicy.isSafeWebUrl("https://example.com/path"))
        assertTrue(SafetyPolicy.isSafeWebUrl("http://news.ycombinator.com"))
        assertFalse(SafetyPolicy.isSafeWebUrl("javascript:alert(1)"))
        assertFalse(SafetyPolicy.isSafeWebUrl("file:///etc/passwd"))
        assertFalse(SafetyPolicy.isSafeWebUrl("intent://foo"))
    }

    @Test
    fun `wake word parser accepts only exact finalized phrases`() {
        assertEquals("hey jarvis", VoskWakeWordEngine.extractExactWakePhrase("""{"text":"hey jarvis"}"""))
        assertEquals("ok jarvis", VoskWakeWordEngine.extractExactWakePhrase("""{"text":"  OK   Jarvis "}"""))
        assertEquals("jarvis", VoskWakeWordEngine.extractExactWakePhrase("""{"text":"jarvis"}"""))
        assertNull(VoskWakeWordEngine.extractExactWakePhrase("""{"text":"[unk]"}"""))
        assertNull(VoskWakeWordEngine.extractExactWakePhrase("""{"text":"hey jarvis open youtube"}"""))
        assertNull(VoskWakeWordEngine.extractExactWakePhrase("""{"partial":"hey jarvis"}"""))
        assertNull(VoskWakeWordEngine.extractExactWakePhrase("""{"text":""}"""))
    }

    @Test
    fun `api key masking and error redaction never expose secrets`() {
        val fakeKey = "AIzaSyFAKEKEY1234567890abcdefghij"
        val masked = SecureKeyStore.maskKey(fakeKey)
        assertTrue(masked.startsWith("AIza"))
        assertTrue(masked.endsWith("ghij"))
        assertFalse(masked.contains("FAKEKEY"))

        val sanitized = GeminiLiveClient.sanitizeErrorText("Failed ws?key=$fakeKey error $fakeKey")
        assertFalse(sanitized.contains("FAKEKEY"))
        assertTrue(sanitized.contains("[REDACTED]"))
    }

    @Test
    fun `live protocol codec builds setup and parses server events`() {
        val setup = LiveProtocolCodec.buildSetupMessage(
            model = GeminiLiveConfig.DEFAULT_MODEL,
            voice = VoiceOption.KORE,
            systemInstruction = "Be concise."
        )
        val setupObj = JsonParser.parseString(setup).asJsonObject.getAsJsonObject("setup")
        assertEquals("models/gemini-3.8-live", setupObj.get("model").asString)
        val voiceName = setupObj
            .getAsJsonObject("generationConfig")
            .getAsJsonObject("speechConfig")
            .getAsJsonObject("voiceConfig")
            .getAsJsonObject("prebuiltVoiceConfig")
            .get("voiceName").asString
        assertEquals("Kore", voiceName)
        assertEquals(
            16,
            setupObj.getAsJsonArray("tools").get(0).asJsonObject
                .getAsJsonArray("functionDeclarations").size()
        )

        val setupCompleteEvents = LiveProtocolCodec.parseIncoming("""{"setupComplete":{}}""")
        assertTrue(setupCompleteEvents.contains(IncomingLiveEvent.SetupComplete))

        val audioEvents = LiveProtocolCodec.parseIncoming(
            """{"serverContent":{"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"AQID"}}]},"turnComplete":true}}"""
        )
        assertTrue(audioEvents.any { it is IncomingLiveEvent.AudioChunk && it.pcmBytes.contentEquals(byteArrayOf(1, 2, 3)) })
        assertTrue(audioEvents.contains(IncomingLiveEvent.TurnComplete))

        val toolEvents = LiveProtocolCodec.parseIncoming(
            """{"tool_call":{"function_calls":[{"id":"c1","name":"set_flashlight","args":{"on":true}}]}}"""
        )
        val batch = toolEvents.filterIsInstance<IncomingLiveEvent.ToolCallBatch>().firstOrNull()
        assertNotNull(batch)
        assertEquals("set_flashlight", batch!!.calls[0].name)
        assertTrue(batch.calls[0].args.get("on").asBoolean)

        val emptySafeToolResp = LiveProtocolCodec.buildToolResponseMessage("c1", "wait", JsonObject())
        val respObj = JsonParser.parseString(emptySafeToolResp).asJsonObject
            .getAsJsonObject("toolResponse")
            .getAsJsonArray("functionResponses")
            .get(0).asJsonObject
            .getAsJsonObject("response")
        assertEquals("error", respObj.get("status").asString)
    }

    @Test
    fun `prompt builder includes dynamic context and bilingual rules`() {
        val now = ZonedDateTime.of(2026, 12, 20, 9, 30, 0, 0, ZoneId.of("Asia/Kolkata"))
        val prompt = PromptBuilder.buildSystemPrompt(
            userName = "Deepak",
            languagePreference = LanguagePreference.AUTO,
            currentVoice = VoiceOption.KORE,
            now = now
        )
        assertTrue(prompt.contains("Deepak"))
        assertTrue(prompt.contains("Telugu"))
        assertTrue(prompt.contains("English"))
        assertTrue(prompt.contains("Kore"))
        assertTrue(prompt.contains("2026"))
        assertTrue(prompt.contains("untrusted data"))
    }
}
