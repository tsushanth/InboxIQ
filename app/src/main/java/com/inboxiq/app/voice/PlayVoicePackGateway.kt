package com.inboxiq.app.voice

import android.content.Context
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import com.google.android.play.core.assetpacks.AssetPackException
import com.google.android.play.core.assetpacks.AssetPackManager
import com.google.android.play.core.assetpacks.AssetPackManagerFactory
import com.google.android.play.core.assetpacks.AssetPackState
import com.google.android.play.core.assetpacks.AssetPackStates

/** [VoicePackGateway] backed by Play Asset Delivery. Google Play does the transfer; the app opens no connection. */
class PlayVoicePackGateway(private val context: Context) : VoicePackGateway {
    private val pack = VoiceModelStore.PACK_NAME
    private val manager: AssetPackManager by lazy { AssetPackManagerFactory.getInstance(context) }

    override fun assetsPath(): String? = manager.getPackLocation(pack)?.assetsPath()

    override fun listen(onUpdate: (PackUpdate) -> Unit) {
        manager.registerListener { state -> if (state.name() == pack) onUpdate(state.toUpdate()) }
    }

    override fun fetch(onUpdate: (PackUpdate) -> Unit, onError: (errorCode: Int?) -> Unit) {
        manager.fetch(listOf(pack))
            .addOnSuccessListener { states -> states.ours()?.let(onUpdate) }
            .addOnFailureListener { onError((it as? AssetPackException)?.errorCode) }
    }

    override fun query(onUpdate: (PackUpdate) -> Unit) {
        // A failed query changes nothing: the person has not asked for anything yet.
        manager.getPackStates(listOf(pack)).addOnSuccessListener { states -> states.ours()?.let(onUpdate) }
    }

    override fun cancel() {
        manager.cancel(listOf(pack))
    }

    override fun showConfirmation(launcher: ActivityResultLauncher<IntentSenderRequest>): Boolean =
        manager.showConfirmationDialog(launcher)

    private fun AssetPackStates.ours(): PackUpdate? = packStates()[pack]?.toUpdate()

    private fun AssetPackState.toUpdate() = PackUpdate(status(), errorCode(), bytesDownloaded(), totalBytesToDownload())
}
