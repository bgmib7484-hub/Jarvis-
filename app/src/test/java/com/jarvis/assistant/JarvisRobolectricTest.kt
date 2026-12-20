package com.jarvis.assistant

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.jarvis.assistant.data.JarvisUiState
import com.jarvis.assistant.data.KeyCipherProvider
import com.jarvis.assistant.data.SecureKeyStore
import com.jarvis.assistant.data.ThemeMode
import com.jarvis.assistant.ui.home.HomeScreen
import com.jarvis.assistant.ui.settings.SettingsScreen
import com.jarvis.assistant.ui.theme.JarvisTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class JarvisRobolectricTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `app name matches Jarvis`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("Jarvis", context.getString(R.string.app_name))
    }

    @Test
    fun `secure key store encrypts saves retrieves and clears api key`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val xorCipher = object : KeyCipherProvider {
            override fun encrypt(plain: ByteArray): Pair<ByteArray, ByteArray> {
                val iv = byteArrayOf(0x2A, 0x55, 0x11)
                val out = ByteArray(plain.size) { i -> (plain[i].toInt() xor iv[i % iv.size].toInt()).toByte() }
                return iv to out
            }

            override fun decrypt(iv: ByteArray, cipherText: ByteArray): ByteArray =
                ByteArray(cipherText.size) { i -> (cipherText[i].toInt() xor iv[i % iv.size].toInt()).toByte() }
        }
        val store = SecureKeyStore(context, cipherProvider = xorCipher)
        store.clearApiKey()
        assertFalse(store.hasApiKey())

        assertTrue(store.saveApiKey("AIzaSyTESTKEY0000111122223333"))
        assertTrue(store.hasApiKey())
        assertEquals("AIzaSyTESTKEY0000111122223333", store.getApiKey())
        assertTrue(store.getMaskedApiKey().startsWith("AIza"))
        assertTrue(store.getMaskedApiKey().endsWith("3333"))

        store.clearApiKey()
        assertFalse(store.hasApiKey())
    }

    @Test
    fun `home screen renders fibonacci orb and opens settings`() {
        var settingsOpened = false
        composeTestRule.mainClock.autoAdvance = false
        composeTestRule.setContent {
            JarvisTheme(themeMode = ThemeMode.BLACK) {
                HomeScreen(
                    uiState = JarvisUiState(onboardingCompleted = true),
                    orbAudioLevel = 0f,
                    onOrbClick = {},
                    onMicClick = {},
                    onStopClick = {},
                    onSettingsClick = { settingsOpened = true },
                    onCycleLanguage = {},
                    onConfirmAction = {},
                    onDenyAction = {},
                    onDismissOnboarding = {},
                    onStartSetupInSettings = {}
                )
            }
        }
        composeTestRule.mainClock.advanceTimeByFrame()
        composeTestRule.onNodeWithTag("fibonacci_orb").assertIsDisplayed()
        composeTestRule.onNodeWithTag("orb_state_label").assertIsDisplayed()
        composeTestRule.onNodeWithTag("open_settings_button").performClick()
        composeTestRule.mainClock.advanceTimeByFrame()
        assertTrue(settingsOpened)
    }

    @Test
    fun `settings screen shows exactly five required rows`() {
        composeTestRule.setContent {
            JarvisTheme(themeMode = ThemeMode.BLACK) {
                SettingsScreen(
                    uiState = JarvisUiState(onboardingCompleted = true),
                    onClose = {},
                    onSaveApiKey = { true },
                    onClearApiKey = {},
                    onTestConnection = {},
                    onSelectVoice = {},
                    onToggleWakeWord = {},
                    onDownloadWakeModel = {},
                    onCancelWakeDownload = {},
                    onDeleteWakeModel = {},
                    onSelectTheme = {},
                    onRequestMicPermission = {},
                    onRequestNotificationPermission = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_row_api_key").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_row_voice").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_row_wake_word").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_row_theme").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_row_phone_control").performScrollTo().assertIsDisplayed()
    }
}
