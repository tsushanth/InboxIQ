package com.inboxiq.app.voice

import android.content.Context
import android.net.ConnectivityManager
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import com.google.android.play.core.assetpacks.model.AssetPackErrorCode
import com.google.android.play.core.assetpacks.model.AssetPackStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/** Where the speech model is, as the voice-to-text dialog needs to show it. */
sealed interface VoiceModelState {
    data object NotDownloaded : VoiceModelState
    /** Asked for, nothing received yet. */
    data object Starting : VoiceModelState
    data class Downloading(val bytesDownloaded: Long, val totalBytes: Long) : VoiceModelState
    /** Downloaded; Google Play is putting the file in place. */
    data object Finishing : VoiceModelState
    data object WaitingForWifi : VoiceModelState
    data object NeedsConfirmation : VoiceModelState
    data class Failed(val reason: VoiceModelFailure) : VoiceModelState
    data object Ready : VoiceModelState
}

enum class VoiceModelFailure { OFFLINE, NO_SPACE, NOT_FROM_PLAY, OTHER }

/** One state report from Google Play, reduced to what is used here. [status] and [errorCode] are Play's constants. */
data class PackUpdate(
    val status: Int,
    val errorCode: Int = AssetPackErrorCode.NO_ERROR,
    val bytesDownloaded: Long = 0,
    val totalBytes: Long = 0,
)

/** The parts of Play Asset Delivery used for the voice model, so the logic can be tested without Google Play. */
interface VoicePackGateway {
    /** Folder holding the pack's assets, or null if the pack is not on the device. */
    fun assetsPath(): String?
    fun listen(onUpdate: (PackUpdate) -> Unit)
    fun fetch(onUpdate: (PackUpdate) -> Unit, onError: (errorCode: Int?) -> Unit)
    fun query(onUpdate: (PackUpdate) -> Unit)
    fun cancel()
    /** Shows Google Play's own dialog (mobile data, or a download Play wants confirmed). */
    fun showConfirmation(launcher: ActivityResultLauncher<IntentSenderRequest>): Boolean
}

/**
 * The English speech model used by voice-to-text. It ships as the on-demand asset pack `voice_model_pack`, so it is
 * downloaded by Google Play only when someone first uses voice-to-text, and InboxIQ needs no INTERNET permission.
 *
 * Versions up to 0.6.2 shipped the model inside the app and copied it to `files/models/` on first use. That copy
 * survives an update and is the same model, so people who already used voice-to-text download nothing.
 */
class VoiceModelStore(
    private val filesDir: File,
    private val gateway: VoicePackGateway,
    private val isOnline: () -> Boolean,
    private val installedFromPlay: () -> Boolean,
    private val expectedBytes: Long = MODEL_BYTES,
) {
    private val _state = MutableStateFlow<VoiceModelState>(VoiceModelState.NotDownloaded)
    val state: StateFlow<VoiceModelState> = _state.asStateFlow()

    private var listening = false
    /** Set by [cancel]: late progress or failure reports from the cancelled download are then ignored. */
    private var cancelled = false

    /** The model file ready to load, or null if it has to be downloaded first. */
    @Synchronized
    fun modelFile(): File? {
        val kept = File(filesDir, "models/$MODEL_FILE_NAME")
        if (kept.isFile) {
            if (kept.length() == expectedBytes) return kept
            kept.delete() // an older version was stopped half way through copying it
        }
        val dir = runCatching { gateway.assetsPath() }.getOrNull() ?: return null
        return File(dir, "models/$MODEL_FILE_NAME").takeIf { it.isFile && it.length() == expectedBytes }
    }

    /** A file the speech engine could not load. Only our own old copy is removed, so it can be downloaded again. */
    @Synchronized
    fun discardUnloadable(file: File) {
        if (file.parentFile == File(filesDir, "models")) {
            file.delete()
            _state.value = VoiceModelState.NotDownloaded
        }
    }

    /** Call when the dialog opens: clears an old failure and picks up a download that is already running. */
    @Synchronized
    fun refresh() {
        if (modelFile() != null) {
            _state.value = VoiceModelState.Ready
            return
        }
        if (_state.value is VoiceModelState.Failed || _state.value == VoiceModelState.Ready) {
            _state.value = VoiceModelState.NotDownloaded
        }
        if (cancelled) return
        runCatching {
            listen()
            gateway.query { update -> if (update.status in ACTIVE) apply(update) }
        }
    }

    @Synchronized
    fun download() {
        cancelled = false
        if (modelFile() != null) {
            _state.value = VoiceModelState.Ready
            return
        }
        if (!isOnline()) {
            _state.value = VoiceModelState.Failed(VoiceModelFailure.OFFLINE)
            return
        }
        _state.value = VoiceModelState.Starting
        runCatching {
            listen()
            gateway.fetch(onUpdate = ::apply, onError = ::fail)
        }.onFailure { fail(null) }
    }

    @Synchronized
    fun cancel() {
        cancelled = true
        runCatching { gateway.cancel() }
        _state.value = if (modelFile() != null) VoiceModelState.Ready else VoiceModelState.NotDownloaded
    }

    fun showConfirmation(launcher: ActivityResultLauncher<IntentSenderRequest>) {
        val shown = runCatching { gateway.showConfirmation(launcher) }.getOrDefault(false)
        // Nothing for Play to ask any more: ask for the download again, which reports where it stands.
        if (!shown) download()
    }

    private fun listen() {
        if (listening) return
        gateway.listen(::apply)
        listening = true
    }

    @Synchronized
    private fun apply(update: PackUpdate) {
        if (cancelled && update.status != AssetPackStatus.COMPLETED) return
        _state.value = when (update.status) {
            AssetPackStatus.PENDING -> VoiceModelState.Starting
            AssetPackStatus.DOWNLOADING -> VoiceModelState.Downloading(update.bytesDownloaded, update.totalBytes)
            AssetPackStatus.TRANSFERRING -> VoiceModelState.Finishing
            AssetPackStatus.WAITING_FOR_WIFI -> VoiceModelState.WaitingForWifi
            AssetPackStatus.REQUIRES_USER_CONFIRMATION -> VoiceModelState.NeedsConfirmation
            AssetPackStatus.COMPLETED ->
                if (modelFile() != null) VoiceModelState.Ready else VoiceModelState.Failed(VoiceModelFailure.OTHER)
            AssetPackStatus.FAILED -> VoiceModelState.Failed(reasonFor(update.errorCode))
            AssetPackStatus.CANCELED, AssetPackStatus.NOT_INSTALLED ->
                if (modelFile() != null) VoiceModelState.Ready else VoiceModelState.NotDownloaded
            else -> return
        }
    }

    @Synchronized
    private fun fail(errorCode: Int?) {
        if (cancelled) return
        _state.value = if (modelFile() != null) VoiceModelState.Ready else VoiceModelState.Failed(reasonFor(errorCode))
    }

    private fun reasonFor(errorCode: Int?): VoiceModelFailure = when (errorCode) {
        AssetPackErrorCode.NETWORK_ERROR -> VoiceModelFailure.OFFLINE
        AssetPackErrorCode.INSUFFICIENT_STORAGE -> VoiceModelFailure.NO_SPACE
        AssetPackErrorCode.APP_NOT_OWNED, AssetPackErrorCode.UNRECOGNIZED_INSTALLATION -> VoiceModelFailure.NOT_FROM_PLAY
        // Anything else on a copy that did not come from Play is, for the person holding it, the same problem.
        else -> if (installedFromPlay()) VoiceModelFailure.OTHER else VoiceModelFailure.NOT_FROM_PLAY
    }

    companion object {
        const val PACK_NAME = "voice_model_pack"
        const val MODEL_FILE_NAME = "ggml-tiny.en.bin"
        /** Exact size of the model in voice_model_pack; a test keeps the two together. */
        const val MODEL_BYTES = 77_704_715L

        private val ACTIVE = setOf(
            AssetPackStatus.PENDING, AssetPackStatus.DOWNLOADING, AssetPackStatus.TRANSFERRING,
            AssetPackStatus.WAITING_FOR_WIFI, AssetPackStatus.REQUIRES_USER_CONFIRMATION,
        )

        @Volatile private var instance: VoiceModelStore? = null

        fun get(context: Context): VoiceModelStore = instance ?: synchronized(this) {
            instance ?: create(context.applicationContext).also { instance = it }
        }

        private fun create(app: Context) = VoiceModelStore(
            filesDir = app.filesDir,
            gateway = PlayVoicePackGateway(app),
            // ACCESS_NETWORK_STATE is already in the merged manifest (WorkManager). If it ever goes, assume online
            // and let Google Play report the failure.
            isOnline = { runCatching { app.getSystemService(ConnectivityManager::class.java).activeNetwork != null }.getOrDefault(true) },
            installedFromPlay = { installerOf(app) == "com.android.vending" },
        )

        @Suppress("DEPRECATION")
        private fun installerOf(app: Context): String? = runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 30) app.packageManager.getInstallSourceInfo(app.packageName).installingPackageName
            else app.packageManager.getInstallerPackageName(app.packageName)
        }.getOrNull()
    }
}
