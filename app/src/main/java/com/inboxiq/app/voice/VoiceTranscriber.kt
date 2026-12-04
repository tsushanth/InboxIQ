package com.inboxiq.app.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import com.inboxiq.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Voice memo -> text, entirely on-device via whisper.cpp (see app/src/main/cpp/).
 * The model (ggml-tiny.en, about 78 MB, English only, the smallest and fastest variant) is not part of the install:
 * Google Play delivers it as an on-demand asset pack the first time voice-to-text is used (see [VoiceModelStore]).
 * InboxIQ opens no network connection anywhere in this path.
 */
class VoiceTranscriber private constructor(private val context: Context) {

    private val whisper = WhisperLib()
    private val recorder = AudioRecorder()
    @Volatile private var initialized = false

    sealed interface Result {
        data class Success(val text: String) : Result
        data class Failure(@StringRes val reasonRes: Int) : Result
    }

    fun hasRecordPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun startRecording(): Boolean {
        if (!hasRecordPermission()) return false
        return recorder.start()
    }

    fun cancelRecording() = recorder.cancel()

    suspend fun stopAndTranscribe(): Result = withContext(Dispatchers.Default) {
        val samples = recorder.stopAndGetSamples()
        if (samples.isEmpty()) return@withContext Result.Failure(R.string.voice_error_no_audio)

        if (!initialized) {
            val ready = ensureModelLoaded()
            if (!ready) return@withContext Result.Failure(R.string.voice_error_model)
        }

        val segments = try {
            whisper.transcribe(samples, language = "en")
        } catch (e: Exception) {
            return@withContext Result.Failure(R.string.voice_error_failed)
        }

        val text = segments.joinToString(" ") { it.text }.trim()
        if (text.isEmpty()) Result.Failure(R.string.voice_error_no_speech) else Result.Success(text)
    }

    private suspend fun ensureModelLoaded(): Boolean = withContext(Dispatchers.IO) {
        val store = VoiceModelStore.get(context)
        val modelFile = store.modelFile() ?: return@withContext false
        val ok = whisper.initialize(modelFile.absolutePath)
        if (!ok) store.discardUnloadable(modelFile)
        initialized = ok
        ok
    }

    companion object {
        @Volatile private var instance: VoiceTranscriber? = null

        fun getInstance(context: Context): VoiceTranscriber =
            instance ?: synchronized(this) {
                instance ?: VoiceTranscriber(context.applicationContext).also { instance = it }
            }
    }
}
