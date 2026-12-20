package com.jarvis.assistant.wake

import android.content.Context
import android.util.Log
import com.jarvis.assistant.data.WakeModelState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.vosk.android.StorageService
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

/**
 * Manages the offline Vosk model (`vosk-model-small-en-us-0.15`).
 * - First checks app-private internal storage.
 * - Next checks assets/ (if bundled during a local Termux/CI build).
 * - Supports verified on-demand HTTPS download from Alpha Cephei with strict zip-slip protection.
 */
class VoskModelManager(
    private val context: Context
) {
    private val _state = MutableStateFlow<WakeModelState>(WakeModelState.Checking)
    val state: StateFlow<WakeModelState> = _state.asStateFlow()

    private var downloadJob: Job? = null

    private val modelDir: File
        get() = File(context.filesDir, MODEL_DIR_NAME)

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    fun refreshStatus() {
        val local = modelDir
        if (isValidVoskModelDir(local)) {
            _state.value = WakeModelState.Ready(local.absolutePath, source = "On device")
            return
        }
        val hasAsset = hasBundledAssetModel()
        if (hasAsset) {
            _state.value = WakeModelState.Unpacking
            StorageService.unpack(
                context,
                MODEL_DIR_NAME,
                MODEL_DIR_NAME,
                { unpackedModel ->
                    // Close temporary probe handle; VoskWakeWordEngine opens cleanly on demand
                    unpackedModel.close()
                    _state.value = WakeModelState.Ready(local.absolutePath, source = "Bundled asset")
                },
                { e ->
                    Log.w(TAG, "Asset unpack failed: ${e.javaClass.simpleName}")
                    _state.value = WakeModelState.Error("Failed to unpack bundled Vosk model.")
                }
            )
            return
        }
        _state.value = WakeModelState.NotInstalled
    }

    fun getReadyModelPath(): String? =
        (state.value as? WakeModelState.Ready)?.path?.takeIf { isValidVoskModelDir(File(it)) }
            ?: modelDir.takeIf { isValidVoskModelDir(it) }?.absolutePath

    fun startDownload(scope: CoroutineScope) {
        if (downloadJob?.isActive == true) return
        downloadJob = scope.launch(Dispatchers.IO) {
            val zipFile = File(context.cacheDir, "$MODEL_DIR_NAME.zip")
            val tempExtractDir = File(context.cacheDir, "${MODEL_DIR_NAME}_extract")
            try {
                _state.value = WakeModelState.Downloading(0, 0f, EXPECTED_TOTAL_MB)
                val request = Request.Builder().url(OFFICIAL_MODEL_URL).build()
                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("Download failed (HTTP ${response.code}).")
                    }
                    val body = response.body ?: throw IOException("Empty download response.")
                    val contentLength = body.contentLength()
                    val totalBytes = if (contentLength > 0) contentLength else (EXPECTED_TOTAL_MB * 1024 * 1024).toLong()
                    var downloaded = 0L
                    var lastPercent = -1

                    body.byteStream().use { input ->
                        FileOutputStream(zipFile).use { output ->
                            val buffer = ByteArray(16 * 1024)
                            while (isActive) {
                                val read = input.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                                downloaded += read
                                val percent = ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 99)
                                if (percent != lastPercent) {
                                    lastPercent = percent
                                    _state.value = WakeModelState.Downloading(
                                        percent = percent,
                                        downloadedMb = downloaded / (1024f * 1024f),
                                        totalMb = totalBytes / (1024f * 1024f)
                                    )
                                }
                            }
                        }
                    }
                }

                if (!isActive) return@launch
                _state.value = WakeModelState.Unpacking

                if (tempExtractDir.exists()) tempExtractDir.deleteRecursively()
                tempExtractDir.mkdirs()
                unzipSafely(zipFile, tempExtractDir)

                val extractedRoot = File(tempExtractDir, MODEL_DIR_NAME)
                val sourceDir = when {
                    isValidVoskModelDir(extractedRoot) -> extractedRoot
                    isValidVoskModelDir(tempExtractDir) -> tempExtractDir
                    else -> tempExtractDir.listFiles()
                        ?.firstOrNull { it.isDirectory && isValidVoskModelDir(it) }
                        ?: throw IOException("Downloaded archive does not contain a valid Vosk model.")
                }

                val target = modelDir
                if (target.exists()) target.deleteRecursively()
                if (!sourceDir.renameTo(target)) {
                    sourceDir.copyRecursively(target, overwrite = true)
                    tempExtractDir.deleteRecursively()
                }

                if (!isValidVoskModelDir(target)) {
                    throw IOException("Vosk model verification failed after unpack.")
                }

                withContext(Dispatchers.Main) {
                    _state.value = WakeModelState.Ready(target.absolutePath, source = "Downloaded")
                }
            } catch (_: CancellationException) {
                _state.value = WakeModelState.NotInstalled
            } catch (e: Exception) {
                Log.w(TAG, "Vosk download error: ${e.javaClass.simpleName}")
                _state.value = WakeModelState.Error(e.message ?: "Could not download wake model.")
            } finally {
                zipFile.delete()
                if (tempExtractDir.exists()) tempExtractDir.deleteRecursively()
            }
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
        downloadJob = null
        refreshStatus()
    }

    fun deleteModel() {
        cancelDownload()
        if (modelDir.exists()) modelDir.deleteRecursively()
        _state.value = WakeModelState.NotInstalled
    }

    private fun hasBundledAssetModel(): Boolean = runCatching {
        val entries = context.assets.list(MODEL_DIR_NAME) ?: emptyArray()
        entries.isNotEmpty()
    }.getOrDefault(false)

    private fun isValidVoskModelDir(dir: File): Boolean {
        if (!dir.exists() || !dir.isDirectory) return false
        val am = File(dir, "am")
        val conf = File(dir, "conf")
        return am.exists() && conf.exists()
    }

    private fun unzipSafely(zipFile: File, targetDir: File) {
        val canonicalTarget = targetDir.canonicalPath + File.separator
        ZipInputStream(BufferedInputStream(zipFile.inputStream())).use { zis ->
            val buffer = ByteArray(16 * 1024)
            var entry = zis.nextEntry
            while (entry != null) {
                val outFile = File(targetDir, entry.name)
                val canonicalOut = outFile.canonicalPath
                if (!canonicalOut.startsWith(canonicalTarget)) {
                    throw SecurityException("Blocked unsafe archive path entry.")
                }
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    FileOutputStream(outFile).use { fos ->
                        var read: Int
                        while (zis.read(buffer).also { read = it } != -1) {
                            fos.write(buffer, 0, read)
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
    }

    companion object {
        private const val TAG = "VoskModelManager"
        const val MODEL_DIR_NAME = "vosk-model-small-en-us-0.15"
        const val OFFICIAL_MODEL_URL =
            "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip"
        private const val EXPECTED_TOTAL_MB = 41.0f
    }
}
