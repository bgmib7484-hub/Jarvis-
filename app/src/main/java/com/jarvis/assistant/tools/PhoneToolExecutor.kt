package com.jarvis.assistant.tools

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import com.google.gson.JsonObject
import com.jarvis.assistant.data.PendingConfirmation
import com.jarvis.assistant.data.VoiceOption
import kotlinx.coroutines.delay
import java.util.UUID

/**
 * Executes all 16 Jarvis phone control tools using real Android APIs and Intents.
 * Never fabricates success — always returns structured status/retryable/message payloads.
 */
class PhoneToolExecutor(
    private val context: Context,
    private val onRequestConfirmation: suspend (PendingConfirmation) -> Boolean,
    private val onSwitchVoice: suspend (VoiceOption) -> Result<String>,
    private val onTaskDone: (String) -> Unit
) {

    suspend fun execute(name: String, args: JsonObject): JsonObject {
        return when (name) {
            "inspect_screen" -> handleInspectScreen()
            "tap" -> handleTap(args)
            "type_text" -> handleTypeText(args)
            "scroll" -> handleScroll(args)
            "press_key" -> handlePressKey(args)
            "wait" -> handleWait(args)
            "open_app" -> handleOpenApp(args)
            "open_url" -> handleOpenUrl(args)
            "media_control" -> handleMediaControl(args)
            "set_volume" -> handleSetVolume(args)
            "set_flashlight" -> handleSetFlashlight(args)
            "set_alarm" -> handleSetAlarm(args)
            "set_timer" -> handleSetTimer(args)
            "call_contact" -> handleCallContact(args)
            "set_voice" -> handleSetVoice(args)
            "task_done" -> handleTaskDone(args)
            else -> errorResult("Unknown tool requested: $name")
        }
    }

    private fun handleInspectScreen(): JsonObject {
        val service = JarvisAccessibilityService.instance.value
            ?: return errorResult(
                "Phone Control (AccessibilityService) is not enabled. Ask the user to turn it on in Settings > Phone Control."
            )
        return when (val res = service.inspectScreen()) {
            is ScreenActionResult.Success -> okResult(res.snapshotSummary ?: res.message)
            is ScreenActionResult.Error -> errorResult(res.reason, res.retryable)
        }
    }

    private suspend fun handleTap(args: JsonObject): JsonObject {
        val service = JarvisAccessibilityService.instance.value
            ?: return errorResult("AccessibilityService is not enabled.")
        val number = args.getInt("number") ?: return errorResult("Missing element number.")
        val label = args.getString("label") ?: return errorResult("Missing exact element label.")
        val longPress = args.getString("mode")?.equals("long_press", ignoreCase = true) == true
        val modelConfirmed = args.getBoolean("user_confirmed") ?: false

        if (SafetyPolicy.requiresTapConfirmation(label) && !modelConfirmed) {
            val approved = onRequestConfirmation(
                PendingConfirmation(
                    id = UUID.randomUUID().toString(),
                    title = "Confirm Screen Action",
                    detail = "Jarvis wants to ${if (longPress) "long-press" else "tap"} \"$label\" (#$number).",
                    target = label
                )
            )
            if (!approved) {
                return errorResult("User cancelled tapping \"$label\".")
            }
        }

        return when (val res = service.tapElement(number, label, longPress)) {
            is ScreenActionResult.Success -> okResult(res.message)
            is ScreenActionResult.Error -> errorResult(res.reason, res.retryable)
        }
    }

    private fun handleTypeText(args: JsonObject): JsonObject {
        val service = JarvisAccessibilityService.instance.value
            ?: return errorResult("AccessibilityService is not enabled.")
        val number = args.getInt("number") ?: return errorResult("Missing field number.")
        val label = args.getString("label") ?: return errorResult("Missing exact field label.")
        val text = args.getString("text") ?: return errorResult("Missing text to enter.")
        val submit = args.getBoolean("submit") ?: false
        val clearFirst = args.getBoolean("clear_first") ?: false

        return when (val res = service.typeText(number, label, text, submit, clearFirst)) {
            is ScreenActionResult.Success -> okResult(res.message)
            is ScreenActionResult.Error -> errorResult(res.reason, res.retryable)
        }
    }

    private fun handleScroll(args: JsonObject): JsonObject {
        val service = JarvisAccessibilityService.instance.value
            ?: return errorResult("AccessibilityService is not enabled.")
        val direction = args.getString("direction") ?: return errorResult("Missing scroll direction.")
        val amount = args.getString("amount") ?: "medium"
        return when (val res = service.scrollScreen(direction, amount)) {
            is ScreenActionResult.Success -> okResult(res.message)
            is ScreenActionResult.Error -> errorResult(res.reason, res.retryable)
        }
    }

    private fun handlePressKey(args: JsonObject): JsonObject {
        val service = JarvisAccessibilityService.instance.value
            ?: return errorResult("AccessibilityService is not enabled.")
        val key = args.getString("key") ?: return errorResult("Missing key name.")
        return when (val res = service.pressGlobalKey(key)) {
            is ScreenActionResult.Success -> okResult(res.message)
            is ScreenActionResult.Error -> errorResult(res.reason, res.retryable)
        }
    }

    private suspend fun handleWait(args: JsonObject): JsonObject {
        val ms = (args.getInt("ms") ?: 500).coerceIn(100, 5000)
        delay(ms.toLong())
        return okResult("Waited ${ms}ms.")
    }

    private fun handleOpenApp(args: JsonObject): JsonObject {
        val appName = args.getString("app_name")?.trim().orEmpty()
        if (appName.isEmpty()) return errorResult("Missing app name.")
        if (SafetyPolicy.isBlockedAppName(appName)) {
            return errorResult("Blocked for safety: Jarvis will not open banking, payment, wallet, authenticator, or password-manager apps.")
        }

        val pm = context.packageManager
        val launchIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val candidates = pm.queryIntentActivities(launchIntent, 0)
        val exact = candidates.firstOrNull {
            it.loadLabel(pm).toString().equals(appName, ignoreCase = true)
        }
        val partial = exact ?: candidates.firstOrNull {
            it.loadLabel(pm).toString().contains(appName, ignoreCase = true)
        } ?: return errorResult("Could not find an installed app named \"$appName\".")

        val pkg = partial.activityInfo.packageName
        val label = partial.loadLabel(pm).toString()
        if (SafetyPolicy.isBlockedPackage(pkg, label)) {
            return errorResult("Blocked for safety: $label is a protected financial or credential app.")
        }

        val intent = pm.getLaunchIntentForPackage(pkg)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } ?: return errorResult("$label does not expose a launchable screen.")

        return runCatching {
            context.startActivity(intent)
            okResult("Opened $label.")
        }.getOrElse { e ->
            errorResult("Failed to open $label: ${e.javaClass.simpleName}")
        }
    }

    private fun handleOpenUrl(args: JsonObject): JsonObject {
        val rawUrl = args.getString("url")?.trim().orEmpty()
        if (!SafetyPolicy.isSafeWebUrl(rawUrl)) {
            return errorResult("Blocked unsafe URL. Only valid http:// and https:// URLs are allowed.")
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(rawUrl)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            okResult("Opened $rawUrl in the browser.")
        }.getOrElse { e ->
            errorResult("Could not open URL: ${e.javaClass.simpleName}")
        }
    }

    private fun handleMediaControl(args: JsonObject): JsonObject {
        val action = args.getString("action")?.trim()?.lowercase().orEmpty()
        val keyCode = when (action) {
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "toggle" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "stop" -> KeyEvent.KEYCODE_MEDIA_STOP
            else -> return errorResult("Unsupported media action: $action")
        }
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return errorResult("Audio service unavailable.")
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        return okResult("Sent media control: $action.")
    }

    private fun handleSetVolume(args: JsonObject): JsonObject {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return errorResult("Audio service unavailable.")
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val percent = args.getInt("percent")
        val direction = args.getString("direction")?.trim()?.lowercase()

        return when {
            percent != null -> {
                val clamped = percent.coerceIn(0, 100)
                val target = kotlin.math.round((clamped / 100f) * max).toInt().coerceIn(0, max)
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
                val actualPercent = ((audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100f) / max).toInt()
                okResult("Set media volume to $actualPercent%.")
            }
            direction == "up" -> {
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0)
                val actualPercent = ((audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100f) / max).toInt()
                okResult("Increased media volume to $actualPercent%.")
            }
            direction == "down" -> {
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0)
                val actualPercent = ((audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100f) / max).toInt()
                okResult("Lowered media volume to $actualPercent%.")
            }
            direction == "mute" -> {
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
                okResult("Muted media volume.")
            }
            else -> errorResult("Provide either percent (0-100) or direction (up/down/mute).")
        }
    }

    private fun handleSetFlashlight(args: JsonObject): JsonObject {
        val on = args.getBoolean("on") ?: return errorResult("Missing flashlight boolean 'on'.")
        val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: return errorResult("Camera service unavailable on this device.")
        val torchCameraId = runCatching {
            cameraManager.cameraIdList.firstOrNull { id ->
                val chars = cameraManager.getCameraCharacteristics(id)
                val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                val isBack = chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
                hasFlash && isBack
            } ?: cameraManager.cameraIdList.firstOrNull { id ->
                cameraManager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        }.getOrNull() ?: return errorResult("This device does not have a flashlight.")

        return runCatching {
            cameraManager.setTorchMode(torchCameraId, on)
            okResult("Flashlight turned ${if (on) "on" else "off"}.")
        }.getOrElse { e ->
            errorResult("Failed to switch flashlight: ${e.javaClass.simpleName}")
        }
    }

    private fun handleSetAlarm(args: JsonObject): JsonObject {
        val hour = args.getInt("hour") ?: return errorResult("Missing alarm hour (0-23).")
        val minute = args.getInt("minute") ?: return errorResult("Missing alarm minute (0-59).")
        if (hour !in 0..23 || minute !in 0..59) {
            return errorResult("Invalid alarm time. Hour must be 0-23 and minute 0-59.")
        }
        val label = args.getString("label")?.take(60)
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            if (!label.isNullOrBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (intent.resolveActivity(context.packageManager) == null) {
            return errorResult("No Clock app is available to set alarms.")
        }
        return runCatching {
            context.startActivity(intent)
            val timeStr = String.format("%02d:%02d", hour, minute)
            okResult("Alarm requested for $timeStr${if (!label.isNullOrBlank()) " ($label)" else ""}.")
        }.getOrElse { e ->
            errorResult("Could not set alarm: ${e.javaClass.simpleName}")
        }
    }

    private fun handleSetTimer(args: JsonObject): JsonObject {
        val seconds = args.getInt("seconds") ?: return errorResult("Missing timer seconds.")
        if (seconds <= 0 || seconds > 86_400) {
            return errorResult("Timer seconds must be between 1 and 86400.")
        }
        val label = args.getString("label")?.take(60)
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            if (!label.isNullOrBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (intent.resolveActivity(context.packageManager) == null) {
            return errorResult("No Clock app is available to start timers.")
        }
        return runCatching {
            context.startActivity(intent)
            okResult("Started timer for $seconds seconds${if (!label.isNullOrBlank()) " ($label)" else ""}.")
        }.getOrElse { e ->
            errorResult("Could not start timer: ${e.javaClass.simpleName}")
        }
    }

    private suspend fun handleCallContact(args: JsonObject): JsonObject {
        val name = args.getString("name")?.trim().orEmpty()
        if (name.isEmpty()) return errorResult("Missing contact name.")
        val modelConfirmed = args.getBoolean("user_confirmed") ?: false

        val hasContacts = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasContacts) {
            return errorResult("Contacts permission is required to look up $name. Ask the user to grant it or dial manually.")
        }

        val resolved = lookupContactPhone(name)
            ?: return errorResult("Could not find a phone number for \"$name\" in contacts.")

        val (displayName, phoneNumber) = resolved
        if (!modelConfirmed) {
            val approved = onRequestConfirmation(
                PendingConfirmation(
                    id = UUID.randomUUID().toString(),
                    title = "Confirm Phone Call",
                    detail = "Call $displayName ($phoneNumber)?",
                    target = displayName,
                    actionLabel = "Call"
                )
            )
            if (!approved) {
                return errorResult("Call to $displayName was cancelled by the user.")
            }
        }

        val hasCallPhone = ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) ==
            PackageManager.PERMISSION_GRANTED
        val intent = Intent(
            if (hasCallPhone) Intent.ACTION_CALL else Intent.ACTION_DIAL,
            Uri.parse("tel:${Uri.encode(phoneNumber)}")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        return runCatching {
            context.startActivity(intent)
            if (hasCallPhone) {
                okResult("Calling $displayName.")
            } else {
                okResult("Opened the dialer for $displayName (grant Phone permission for direct calling).")
            }
        }.getOrElse { e ->
            errorResult("Failed to initiate call: ${e.javaClass.simpleName}")
        }
    }

    private fun lookupContactPhone(queryName: String): Pair<String, String>? {
        val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        val selection = "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?"
        val selectionArgs = arrayOf("%$queryName%")
        return runCatching {
            context.contentResolver.query(uri, projection, selection, selectionArgs, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val display = cursor.getString(0) ?: queryName
                    val number = cursor.getString(1)?.trim().orEmpty()
                    if (number.isNotEmpty()) display to number else null
                } else {
                    null
                }
            }
        }.getOrNull()
    }

    private suspend fun handleSetVoice(args: JsonObject): JsonObject {
        val requested = args.getString("name")?.trim().orEmpty()
        val voice = VoiceOption.fromName(requested)
            ?: return errorResult(
                "Unsupported voice \"$requested\". Valid voices: ${VoiceOption.entries.joinToString(", ") { it.voiceName }}."
            )
        return onSwitchVoice(voice).fold(
            onSuccess = { msg -> okResult(msg) },
            onFailure = { e -> errorResult(e.message ?: "Failed to activate voice ${voice.voiceName}.") }
        )
    }

    private fun handleTaskDone(args: JsonObject): JsonObject {
        val summary = args.getString("summary")?.trim().orEmpty().ifEmpty { "Task completed." }
        onTaskDone(summary)
        return okResult(summary)
    }

    private fun okResult(message: String): JsonObject = JsonObject().apply {
        addProperty("status", "ok")
        addProperty("retryable", false)
        addProperty("message", message)
    }

    private fun errorResult(message: String, retryable: Boolean = false): JsonObject = JsonObject().apply {
        addProperty("status", "error")
        addProperty("retryable", retryable)
        addProperty("message", message)
    }

    private fun JsonObject.getString(key: String): String? =
        runCatching { get(key)?.takeIf { it.isJsonPrimitive }?.asString }.getOrNull()

    private fun JsonObject.getInt(key: String): Int? =
        runCatching { get(key)?.takeIf { it.isJsonPrimitive }?.asInt }.getOrNull()

    private fun JsonObject.getBoolean(key: String): Boolean? =
        runCatching { get(key)?.takeIf { it.isJsonPrimitive }?.asBoolean }.getOrNull()
}
