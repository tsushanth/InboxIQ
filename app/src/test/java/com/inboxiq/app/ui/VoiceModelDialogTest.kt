package com.inboxiq.app.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.inboxiq.app.R
import com.inboxiq.app.ui.theme.InboxTheme
import com.inboxiq.app.voice.VoiceModelFailure
import com.inboxiq.app.voice.VoiceModelState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The voice model dialog in each state: what it says and which buttons do what. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, qualifiers = "w411dp-h891dp-xxhdpi")
class VoiceModelDialogTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val state = mutableStateOf<VoiceModelState>(VoiceModelState.NotDownloaded)
    private val calls = mutableListOf<String>()

    private fun show() = rule.setContent {
        InboxTheme {
            VoiceModelDialog(
                state = state.value,
                onDownload = { calls += "download" },
                onCancelDownload = { calls += "cancel" },
                onConfirm = { calls += "confirm" },
                onDismiss = { calls += "dismiss" },
            )
        }
    }

    private fun text(id: Int, vararg args: Any) = rule.activity.getString(id, *args)
    private fun tap(id: Int) = rule.onNodeWithText(text(id)).performClick()
    private fun sees(id: Int) = rule.onNodeWithText(text(id)).assertIsDisplayed()
    private fun become(next: VoiceModelState) { state.value = next; rule.waitForIdle() }

    @Test fun offerSaysSizeAndSourceAndDownloadsOnlyWhenAsked() {
        show()
        sees(R.string.voice_model_offer_body)
        assertEquals(emptyList<String>(), calls)
        tap(R.string.voice_model_download)
        tap(R.string.ui_cancel)
        assertEquals(listOf("download", "dismiss"), calls)
    }

    @Test fun progressCanBeHiddenOrCancelled() {
        state.value = VoiceModelState.Downloading(39_000_000, 78_000_000)
        show()
        rule.onNodeWithText("50%", substring = true).assertIsDisplayed()
        tap(R.string.voice_model_hide)
        tap(R.string.voice_model_cancel)
        assertEquals(listOf("dismiss", "cancel"), calls)
    }

    @Test fun aStalledDownloadSaysSo() {
        state.value = VoiceModelState.Starting
        rule.mainClock.autoAdvance = false
        show()
        rule.mainClock.advanceTimeBy(VOICE_MODEL_STALL_MS - 1_000)
        rule.onNodeWithText(text(R.string.voice_model_stalled)).assertDoesNotExist()
        rule.mainClock.advanceTimeBy(2_000)
        sees(R.string.voice_model_stalled)
    }

    @Test fun waitingForWifiAndConfirmationHaveAWayForward() {
        state.value = VoiceModelState.WaitingForWifi
        show()
        tap(R.string.voice_model_use_mobile)
        become(VoiceModelState.NeedsConfirmation)
        tap(R.string.newconv_continue)
        assertEquals(listOf("confirm", "confirm"), calls)
    }

    @Test fun eachFailureHasItsOwnMessageAndARetry() {
        state.value = VoiceModelState.Failed(VoiceModelFailure.OFFLINE)
        show()
        sees(R.string.voice_model_error_offline)
        tap(R.string.ui_try_again)
        become(VoiceModelState.Failed(VoiceModelFailure.NO_SPACE))
        sees(R.string.voice_model_error_space)
        become(VoiceModelState.Failed(VoiceModelFailure.NOT_FROM_PLAY))
        sees(R.string.voice_model_error_not_play)
        become(VoiceModelState.Failed(VoiceModelFailure.OTHER))
        sees(R.string.voice_model_error_other)
        tap(R.string.ui_close)
        assertEquals(listOf("download", "dismiss"), calls)
    }

    @Test fun readyTellsHowToRecord() {
        state.value = VoiceModelState.Ready
        show()
        sees(R.string.voice_model_ready_title)
        sees(R.string.voice_hold_to_record_description)
        tap(R.string.ui_close)
        assertEquals(listOf("dismiss"), calls)
    }
}
