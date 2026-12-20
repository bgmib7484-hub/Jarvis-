package com.jarvis.assistant.data

import android.content.Context
import android.content.SharedPreferences
import com.jarvis.assistant.live.GeminiLiveConfig

class JarvisPreferences(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var selectedVoice: VoiceOption
        get() = VoiceOption.fromName(prefs.getString(KEY_VOICE, VoiceOption.DEFAULT.voiceName))
            ?: VoiceOption.DEFAULT
        set(value) {
            prefs.edit().putString(KEY_VOICE, value.voiceName).apply()
        }

    var wakeWordEnabled: Boolean
        get() = prefs.getBoolean(KEY_WAKE_WORD_ENABLED, true)
        set(value) {
            prefs.edit().putBoolean(KEY_WAKE_WORD_ENABLED, value).apply()
        }

    var themeMode: ThemeMode
        get() = ThemeMode.fromKey(prefs.getString(KEY_THEME, ThemeMode.BLACK.storageKey))
        set(value) {
            prefs.edit().putString(KEY_THEME, value.storageKey).apply()
        }

    var languagePreference: LanguagePreference
        get() = LanguagePreference.fromKey(
            prefs.getString(KEY_LANGUAGE, LanguagePreference.AUTO.storageKey)
        )
        set(value) {
            prefs.edit().putString(KEY_LANGUAGE, value.storageKey).apply()
        }

    var userName: String
        get() = prefs.getString(KEY_USER_NAME, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_USER_NAME, value.trim().take(40)).apply()
        }

    var selectedModel: String
        get() = prefs.getString(KEY_MODEL, GeminiLiveConfig.DEFAULT_MODEL)
            ?.takeIf { it.isNotBlank() } ?: GeminiLiveConfig.DEFAULT_MODEL
        set(value) {
            prefs.edit().putString(KEY_MODEL, value.trim()).apply()
        }

    var onboardingCompleted: Boolean
        get() = prefs.getBoolean(KEY_ONBOARDING_DONE, false)
        set(value) {
            prefs.edit().putBoolean(KEY_ONBOARDING_DONE, value).apply()
        }

    companion object {
        private const val PREFS_NAME = "jarvis_preferences"
        private const val KEY_VOICE = "selected_voice"
        private const val KEY_WAKE_WORD_ENABLED = "wake_word_enabled"
        private const val KEY_THEME = "theme_mode"
        private const val KEY_LANGUAGE = "language_pref"
        private const val KEY_USER_NAME = "user_name"
        private const val KEY_MODEL = "live_model"
        private const val KEY_ONBOARDING_DONE = "onboarding_done"
    }
}
