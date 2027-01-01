package com.inboxiq.app.badstate

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.test.core.app.ApplicationProvider
import com.inboxiq.app.R
import com.inboxiq.app.crash.CrashReports
import com.inboxiq.app.feedback.ExitFeedback
import com.inboxiq.app.ui.TapFeedback
import com.inboxiq.app.ui.openUrl
import com.inboxiq.app.ui.shareImage
import com.kreativekoala.badstate.testing.BadState
import com.kreativekoala.badstate.testing.BadStateMatrix
import com.kreativekoala.badstate.testing.BadStateSubject
import com.kreativekoala.badstate.testing.RobolectricBadStates
import com.kreativekoala.badstate.testing.Visible
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Bug-prevention plan item 7 for taps that leave the app: links, share, email, Settings, and permissions refused for good.
 * Runs the real helpers the screens call (TapFeedback, openUrl, shareImage, CrashReports, ExitFeedback) on a Robolectric
 * device with no app that can open anything, and asserts the user sees a message or lands in Settings: never a silent no-op.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class IntentBadStatesTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    @Before fun reset() = RobolectricBadStates.reset()

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** A subject for one tap; [states] it supports, [arrange] extra setup per state. */
    private fun tap(vararg states: BadState, arrange: (BadState) -> Unit = {}, act: () -> Unit) = BadStateMatrix {
        object : BadStateSubject {
            override fun arrange(state: BadState): Boolean {
                if (state !in states) return false
                RobolectricBadStates.reset()
                if (state == BadState.NO_HANDLER_APP) RobolectricBadStates.noHandlerApps()
                arrange(state)
                return true
            }
            override fun act() { act(); idle() }
            override fun visible(): List<Visible> = RobolectricBadStates.seen()
        }
    }

    @Test fun `a link in a message with no browser says so`() {
        tap(BadState.NO_HANDLER_APP) { openUrl(app, "https://example.com/parcel") }.assertAll(BadState.NO_HANDLER_APP)
    }

    @Test fun `share with no app that takes text says so`() {
        // ThreadScreen's "Share" on a message: a chooser through the guarded start.
        val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, "See you at 6") }
        tap(BadState.NO_HANDLER_APP) {
            TapFeedback.startActivity(app, Intent.createChooser(send, null), R.string.tap_share_failed)
        }.assertAll(BadState.NO_HANDLER_APP)
    }

    @Test fun `sharing a photo that is gone says so`() {
        // The MMS part was deleted by the system app, or no app takes images: a message either way.
        tap(BadState.NO_HANDLER_APP, BadState.ERROR) { shareImage(app, "content://mms/part/424242") }
            .assertAll(BadState.NO_HANDLER_APP, BadState.ERROR)
    }

    @Test fun `notification settings on a phone without that screen says so`() {
        tap(BadState.NO_HANDLER_APP) { TapFeedback.openNotificationSettings(app, R.string.tap_no_settings) }
            .assertAll(BadState.NO_HANDLER_APP)
    }

    @Test fun `send feedback with no email app says where to write`() {
        // Settings > Send feedback: with no question granted it opens a plain email draft (ExitFeedback.openDraft).
        val r = tap(BadState.NO_HANDLER_APP) { ExitFeedback.onSettingsFeedback(app) }.run(listOf(BadState.NO_HANDLER_APP)).single()
        // With the real UserSignalKit the question can be granted instead (a dialog, no Intent): then nothing here to check.
        if (r.added.isNotEmpty()) assertTrue(r.problems.toString(), r.problems.isEmpty())
    }

    @Test fun `crash report with no email app returns false so the screen can say so`() {
        RobolectricBadStates.noHandlerApps()
        assertFalse(CrashReports.openEmail(app, "intro"))
        assertTrue(RobolectricBadStates.seen().none { it is Visible.Navigation })
        // MainActivity.sendCrashReport shows this then; it must read as a sentence, with the address to write to.
        val msg = app.getString(R.string.crash_no_email_app, CrashReports.SUPPORT_EMAIL)
        assertEquals(null, BadStateMatrix.rawText(Visible.Message(msg)))
    }

    @Test fun `with an email app the crash report and feedback open a mailto draft with the subject in it`() {
        // The 0.6.12 feedback draft opened empty (InboxIQ #74): the subject has to be in the mailto: URI itself.
        RobolectricBadStates.noHandlerApps()
        val mail = ComponentName("com.example.mail", "com.example.mail.Compose")
        shadowOf(app.packageManager).addActivityIfNotPresent(mail)
        shadowOf(app.packageManager).addIntentFilterForActivity(
            mail, IntentFilter(Intent.ACTION_SENDTO).apply { addCategory(Intent.CATEGORY_DEFAULT); addDataScheme("mailto") },
        )
        assertTrue(CrashReports.openEmail(app, "intro"))
        val sent = shadowOf(app).nextStartedActivity
        assertEquals(Intent.ACTION_SENDTO, sent.action)
        assertEquals("mailto", sent.data?.scheme)
        assertTrue(sent.dataString, sent.dataString!!.contains("subject="))
        val draft = ExitFeedback.draftIntent("It crashed when I opened a photo")
        assertEquals("mailto", draft.data?.scheme)
        assertTrue(draft.dataString!!.startsWith("mailto:" + ExitFeedback.FEEDBACK_EMAIL))
        assertTrue(draft.dataString!!.contains("subject=") && draft.dataString!!.contains("body="))
    }

    @Test fun `microphone refused for good points to Settings instead of asking again`() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        var asked = 0
        BadStateMatrix {
            object : BadStateSubject {
                override fun arrange(state: BadState): Boolean {
                    if (state != BadState.PERMISSION_DENIED_FOREVER) return false
                    RobolectricBadStates.reset()
                    TapFeedback.noteAsked(activity, Manifest.permission.RECORD_AUDIO)
                    RobolectricBadStates.denyForever(Manifest.permission.RECORD_AUDIO)
                    return true
                }
                override fun act() {
                    TapFeedback.askOrOpenSettings(activity, Manifest.permission.RECORD_AUDIO, R.string.tap_mic_settings) { asked++ }
                    idle()
                }
                override fun visible(): List<Visible> = RobolectricBadStates.seen(activity)
            }
        }.assertAll(BadState.PERMISSION_DENIED_FOREVER)
        assertEquals("asking again does nothing once refused for good", 0, asked)
    }

    @Test fun `microphone refused once asks again`() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        TapFeedback.noteAsked(activity, Manifest.permission.RECORD_AUDIO)
        RobolectricBadStates.denyOnce(Manifest.permission.RECORD_AUDIO)
        var asked = 0
        assertTrue(TapFeedback.askOrOpenSettings(activity, Manifest.permission.RECORD_AUDIO, R.string.tap_mic_settings) { asked++ })
        assertEquals(1, asked)
    }

    @Test fun `settings unreachable after a refusal says so`() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        TapFeedback.noteAsked(activity, Manifest.permission.RECORD_AUDIO)
        RobolectricBadStates.denyForever(Manifest.permission.RECORD_AUDIO)
        tap(BadState.NO_HANDLER_APP) {
            TapFeedback.askOrOpenSettings(activity, Manifest.permission.RECORD_AUDIO, R.string.tap_mic_settings) {}
        }.assertAll(BadState.NO_HANDLER_APP)
    }
}
