package com.inboxiq.app.ui

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.inboxiq.app.R
import com.inboxiq.app.voice.VoiceModelFailure
import com.inboxiq.app.voice.VoiceModelState
import com.inboxiq.app.voice.VoiceModelStore
import kotlinx.coroutines.delay

/** How long a download may report nothing new before the dialog suggests checking the connection. */
internal const val VOICE_MODEL_STALL_MS = 20_000L

/** Shown when voice-to-text is used before its model is on the phone. */
@Composable
internal fun VoiceModelDialogHost(store: VoiceModelStore, onDismiss: () -> Unit) {
    val state by store.state.collectAsState()
    val confirm = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { store.refresh() }
    LaunchedEffect(store) { store.refresh() }
    VoiceModelDialog(
        state = state,
        onDownload = store::download,
        onCancelDownload = store::cancel,
        onConfirm = { store.showConfirmation(confirm) },
        onDismiss = onDismiss,
    )
}

/** Closing the dialog never stops a download; only "Cancel download" does. */
@Composable
internal fun VoiceModelDialog(
    state: VoiceModelState,
    onDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val title = when (state) {
        VoiceModelState.NotDownloaded -> R.string.voice_model_offer_title
        VoiceModelState.Ready -> R.string.voice_model_ready_title
        is VoiceModelState.Failed -> R.string.voice_model_failed_title
        else -> R.string.voice_model_progress_title
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = { VoiceModelDialogBody(state) },
        confirmButton = {
            when (state) {
                VoiceModelState.NotDownloaded -> TextButton(onClick = onDownload) { Text(stringResource(R.string.voice_model_download)) }
                VoiceModelState.Ready -> TextButton(onClick = onDismiss) { Text(stringResource(R.string.ui_close)) }
                is VoiceModelState.Failed -> TextButton(onClick = onDownload) { Text(stringResource(R.string.ui_try_again)) }
                VoiceModelState.WaitingForWifi -> TextButton(onClick = onConfirm) { Text(stringResource(R.string.voice_model_use_mobile)) }
                VoiceModelState.NeedsConfirmation -> TextButton(onClick = onConfirm) { Text(stringResource(R.string.newconv_continue)) }
                else -> TextButton(onClick = onDismiss) { Text(stringResource(R.string.voice_model_hide)) }
            }
        },
        dismissButton = when (state) {
            VoiceModelState.Ready -> null
            VoiceModelState.NotDownloaded -> {
                { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ui_cancel)) } }
            }
            is VoiceModelState.Failed -> {
                { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ui_close)) } }
            }
            else -> {
                { TextButton(onClick = onCancelDownload) { Text(stringResource(R.string.voice_model_cancel)) } }
            }
        },
    )
}

@Composable
private fun VoiceModelDialogBody(state: VoiceModelState) {
    var stalled by remember { mutableStateOf(false) }
    // Restarts whenever Play reports something new, so it only fires when nothing moves.
    LaunchedEffect(state) {
        stalled = false
        if (state == VoiceModelState.Starting || state is VoiceModelState.Downloading) {
            delay(VOICE_MODEL_STALL_MS)
            stalled = true
        }
    }
    val context = LocalContext.current
    Column(Modifier.verticalScroll(rememberScrollState())) {
        when (state) {
            VoiceModelState.NotDownloaded -> Text(stringResource(R.string.voice_model_offer_body))
            VoiceModelState.Starting, VoiceModelState.Finishing -> {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.voice_model_waiting_play))
            }
            is VoiceModelState.Downloading -> {
                val fraction = if (state.totalBytes > 0) (state.bytesDownloaded.toFloat() / state.totalBytes).coerceIn(0f, 1f) else 0f
                LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(12.dp))
                Text(
                    if (state.totalBytes > 0) {
                        stringResource(R.string.voice_model_progress, (fraction * 100).toInt(), Formatter.formatShortFileSize(context, state.totalBytes))
                    } else stringResource(R.string.voice_model_waiting_play),
                )
            }
            VoiceModelState.WaitingForWifi -> Text(stringResource(R.string.voice_model_wifi))
            VoiceModelState.NeedsConfirmation -> Text(stringResource(R.string.voice_model_confirm))
            VoiceModelState.Ready -> Text(stringResource(R.string.voice_hold_to_record_description))
            is VoiceModelState.Failed -> Text(
                stringResource(
                    when (state.reason) {
                        VoiceModelFailure.OFFLINE -> R.string.voice_model_error_offline
                        VoiceModelFailure.NO_SPACE -> R.string.voice_model_error_space
                        VoiceModelFailure.NOT_FROM_PLAY -> R.string.voice_model_error_not_play
                        VoiceModelFailure.OTHER -> R.string.voice_model_error_other
                    },
                ),
            )
        }
        if (stalled) {
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.voice_model_stalled), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
