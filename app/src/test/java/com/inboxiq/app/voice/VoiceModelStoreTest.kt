package com.inboxiq.app.voice

import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import com.google.android.play.core.assetpacks.model.AssetPackErrorCode
import com.google.android.play.core.assetpacks.model.AssetPackStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class VoiceModelStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private val size = 16L

    private class FakeGateway : VoicePackGateway {
        var path: String? = null
        var listeners = 0
        var fetches = 0
        var cancels = 0
        var queryAnswer: PackUpdate? = null
        var confirmationShown = true
        var throwOnFetch = false
        lateinit var push: (PackUpdate) -> Unit
        var fail: ((Int?) -> Unit)? = null
        override fun assetsPath() = path
        override fun listen(onUpdate: (PackUpdate) -> Unit) { listeners++; push = onUpdate }
        override fun fetch(onUpdate: (PackUpdate) -> Unit, onError: (errorCode: Int?) -> Unit) {
            if (throwOnFetch) throw IllegalStateException("no Play")
            fetches++; fail = onError
        }
        override fun query(onUpdate: (PackUpdate) -> Unit) { queryAnswer?.let(onUpdate) }
        override fun cancel() { cancels++ }
        override fun showConfirmation(launcher: ActivityResultLauncher<IntentSenderRequest>) = confirmationShown
    }

    private val gateway = FakeGateway()
    private var online = true
    private var fromPlay = true

    private fun store() = VoiceModelStore(tmp.root, gateway, { online }, { fromPlay }, expectedBytes = size)

    private fun model(dir: File, bytes: Long = size): File =
        File(dir, "models/${VoiceModelStore.MODEL_FILE_NAME}").apply { parentFile!!.mkdirs(); writeBytes(ByteArray(bytes.toInt())) }

    /** What Google Play leaves behind when the pack is on the device. */
    private fun installPack() {
        val assets = tmp.newFolder("pack")
        model(assets)
        gateway.path = assets.path
    }

    private val launcher = object : ActivityResultLauncher<IntentSenderRequest>() {
        override fun launch(input: IntentSenderRequest, options: androidx.core.app.ActivityOptionsCompat?) = Unit
        override fun unregister() = Unit
        override val contract get() = throw UnsupportedOperationException()
    }

    @Test fun aFreshInstallHasNoModelAndDownloadsNothingByItself() {
        val s = store()
        assertNull(s.modelFile())
        s.refresh()
        assertEquals(VoiceModelState.NotDownloaded, s.state.value)
        assertEquals(0, gateway.fetches)
    }

    @Test fun anUpdateFromABundledModelVersionKeepsTheCopyAndDownloadsNothing() {
        val kept = model(tmp.root)
        val s = store()
        assertEquals(kept, s.modelFile())
        s.download()
        assertEquals(VoiceModelState.Ready, s.state.value)
        assertEquals(0, gateway.fetches)
    }

    @Test fun aHalfCopiedOldModelIsDeletedAndOfferedAgain() {
        val broken = model(tmp.root, size - 1)
        val s = store()
        assertNull(s.modelFile())
        assertFalse(broken.exists())
    }

    @Test fun downloadReportsProgressThenReady() {
        val s = store()
        s.download()
        assertEquals(VoiceModelState.Starting, s.state.value)
        assertEquals(1, gateway.fetches)
        gateway.push(PackUpdate(AssetPackStatus.DOWNLOADING, bytesDownloaded = 5, totalBytes = 10))
        assertEquals(VoiceModelState.Downloading(5, 10), s.state.value)
        gateway.push(PackUpdate(AssetPackStatus.TRANSFERRING))
        assertEquals(VoiceModelState.Finishing, s.state.value)
        installPack()
        gateway.push(PackUpdate(AssetPackStatus.COMPLETED))
        assertEquals(VoiceModelState.Ready, s.state.value)
        assertEquals(File(gateway.path, "models/ggml-tiny.en.bin"), s.modelFile())
        assertEquals(1, gateway.listeners)
    }

    @Test fun completedWithoutAUsableFileIsAFailureNotReady() {
        val s = store()
        s.download()
        gateway.path = tmp.newFolder("empty").path
        gateway.push(PackUpdate(AssetPackStatus.COMPLETED))
        assertEquals(VoiceModelState.Failed(VoiceModelFailure.OTHER), s.state.value)
    }

    @Test fun offlineFailsWithoutAskingPlayAndRetryWorksOnceOnline() {
        online = false
        val s = store()
        s.download()
        assertEquals(VoiceModelState.Failed(VoiceModelFailure.OFFLINE), s.state.value)
        assertEquals(0, gateway.fetches)
        online = true
        s.download()
        assertEquals(VoiceModelState.Starting, s.state.value)
        assertEquals(1, gateway.fetches)
    }

    @Test fun playErrorsMapToWhatThePersonCanDo() {
        val s = store()
        fun failure(code: Int?): VoiceModelFailure {
            s.download(); gateway.fail!!(code)
            return (s.state.value as VoiceModelState.Failed).reason
        }
        assertEquals(VoiceModelFailure.OFFLINE, failure(AssetPackErrorCode.NETWORK_ERROR))
        assertEquals(VoiceModelFailure.NO_SPACE, failure(AssetPackErrorCode.INSUFFICIENT_STORAGE))
        assertEquals(VoiceModelFailure.NOT_FROM_PLAY, failure(AssetPackErrorCode.APP_NOT_OWNED))
        assertEquals(VoiceModelFailure.OTHER, failure(AssetPackErrorCode.INTERNAL_ERROR))
        assertEquals(VoiceModelFailure.OTHER, failure(AssetPackErrorCode.APP_UNAVAILABLE))
        fromPlay = false
        assertEquals(VoiceModelFailure.NOT_FROM_PLAY, failure(AssetPackErrorCode.APP_UNAVAILABLE))
        assertEquals(VoiceModelFailure.NOT_FROM_PLAY, failure(AssetPackErrorCode.API_NOT_AVAILABLE))
        assertEquals(VoiceModelFailure.NOT_FROM_PLAY, failure(null))
        assertEquals(VoiceModelFailure.OFFLINE, failure(AssetPackErrorCode.NETWORK_ERROR))
    }

    @Test fun aFailureReportedByTheListenerIsShown() {
        val s = store()
        s.download()
        gateway.push(PackUpdate(AssetPackStatus.FAILED, errorCode = AssetPackErrorCode.INSUFFICIENT_STORAGE))
        assertEquals(VoiceModelState.Failed(VoiceModelFailure.NO_SPACE), s.state.value)
    }

    @Test fun missingPlayLibrarySupportNeverCrashes() {
        fromPlay = false
        gateway.throwOnFetch = true
        val s = store()
        s.download()
        assertEquals(VoiceModelState.Failed(VoiceModelFailure.NOT_FROM_PLAY), s.state.value)
    }

    @Test fun cancelStopsTheDownloadAndIgnoresLateReports() {
        val s = store()
        s.download()
        gateway.push(PackUpdate(AssetPackStatus.DOWNLOADING, bytesDownloaded = 5, totalBytes = 10))
        s.cancel()
        assertEquals(1, gateway.cancels)
        assertEquals(VoiceModelState.NotDownloaded, s.state.value)
        gateway.push(PackUpdate(AssetPackStatus.DOWNLOADING, bytesDownloaded = 6, totalBytes = 10))
        gateway.fail!!(AssetPackErrorCode.INTERNAL_ERROR)
        gateway.queryAnswer = PackUpdate(AssetPackStatus.DOWNLOADING, bytesDownloaded = 7, totalBytes = 10)
        s.refresh()
        assertEquals(VoiceModelState.NotDownloaded, s.state.value)
        s.download()
        assertEquals(VoiceModelState.Starting, s.state.value)
    }

    @Test fun aDownloadThatFinishedBeforeTheCancelArrivedIsUsed() {
        val s = store()
        s.download()
        s.cancel()
        installPack()
        gateway.push(PackUpdate(AssetPackStatus.COMPLETED))
        assertEquals(VoiceModelState.Ready, s.state.value)
    }

    @Test fun reopeningPicksUpARunningDownload() {
        gateway.queryAnswer = PackUpdate(AssetPackStatus.DOWNLOADING, bytesDownloaded = 2, totalBytes = 10)
        val s = store()
        s.refresh()
        assertEquals(VoiceModelState.Downloading(2, 10), s.state.value)
    }

    @Test fun reopeningAfterAFailureOffersTheDownloadAgain() {
        val s = store()
        s.download()
        gateway.fail!!(AssetPackErrorCode.NETWORK_ERROR)
        gateway.queryAnswer = PackUpdate(AssetPackStatus.NOT_INSTALLED)
        s.refresh()
        assertEquals(VoiceModelState.NotDownloaded, s.state.value)
    }

    @Test fun waitingForWifiAndConfirmationAreShownAndConfirmFallsBackToAskingAgain() {
        val s = store()
        s.download()
        gateway.push(PackUpdate(AssetPackStatus.WAITING_FOR_WIFI))
        assertEquals(VoiceModelState.WaitingForWifi, s.state.value)
        gateway.push(PackUpdate(AssetPackStatus.REQUIRES_USER_CONFIRMATION))
        assertEquals(VoiceModelState.NeedsConfirmation, s.state.value)
        s.showConfirmation(launcher)
        assertEquals(1, gateway.fetches)
        gateway.confirmationShown = false
        s.showConfirmation(launcher)
        assertEquals(2, gateway.fetches)
    }

    @Test fun onlyOurOwnOldCopyIsDiscardedWhenItWillNotLoad() {
        installPack()
        val s = store()
        val packed = s.modelFile()!!
        s.discardUnloadable(packed)
        assertTrue(packed.exists())
        val kept = model(tmp.root)
        s.discardUnloadable(kept)
        assertFalse(kept.exists())
    }
}
