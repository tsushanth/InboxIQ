package com.inboxiq.app.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.inboxiq.app.R
import com.inboxiq.app.data.AppDatabase
import com.inboxiq.app.data.MessageEntity
import com.inboxiq.app.data.SendStatus
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/**
 * Taps that used to do nothing (or crash) must now say something: the unresponsive-tap audit, 2026-12-29.
 * Uses the production AppDatabase (as MmsSyncUpsertTest does), cleared off the main thread around each test.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class TapFeedbackTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private lateinit var vm: InboxViewModel

    @Before fun setUp() {
        clearDb()
        vm = InboxViewModel(app)
    }

    @After fun tearDown() = clearDb()

    private fun clearDb() {
        val db = AppDatabase.get(app)
        Thread { db.clearAllTables() }.apply { start(); join() }
    }

    /** Lets Room's background work and the main looper run until [done] or ~3 s pass. */
    private fun waitFor(done: () -> Boolean) {
        repeat(150) {
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return
            Thread.sleep(20)
        }
    }

    private fun snackbarText(): String? = vm.snackbar.currentSnackbarData?.visuals?.message
    private fun snackbarAction(): String? = vm.snackbar.currentSnackbarData?.visuals?.actionLabel

    private fun insert(m: MessageEntity): Long {
        var id = 0L
        Thread { id = runBlocking { AppDatabase.get(app).messageDao().insert(m) } }.apply { start(); join() }
        return id
    }

    @Test fun `an action that throws shows a message instead of crashing`() {
        vm.launch { throw IllegalStateException("database is locked") }
        waitFor { snackbarText() != null }
        assertEquals(app.getString(R.string.tap_error_generic), snackbarText())
    }

    @Test fun `retry on a failed text explains how to resend and offers to copy it`() {
        val id = insert(
            MessageEntity(threadId = 0, address = "+15550100", body = "running late", timestamp = 1_000, isIncoming = false, sendStatus = SendStatus.FAILED),
        )
        var copied: String? = null
        vm.retryMessage(id) { copied = it }
        waitFor { snackbarText() != null }
        assertEquals(app.getString(R.string.tap_sms_retry_manual), snackbarText())
        assertEquals(app.getString(R.string.ui_copy_text), snackbarAction())
        vm.snackbar.currentSnackbarData!!.performAction()
        waitFor { copied != null }
        assertEquals("running late", copied)
    }

    @Test fun `retry on a message that no longer exists says it did not work`() {
        // Empty content: the message was deleted (or the thread cleared) between drawing the button and the tap.
        vm.retryMessage(424242L) { }
        waitFor { snackbarText() != null }
        assertEquals(app.getString(R.string.tap_error_generic), snackbarText())
    }

    @Test fun `retry on a picture whose file is gone says the resend failed`() {
        val id = insert(
            MessageEntity(
                threadId = 0, address = "+15550100", body = "", timestamp = 2_000, isIncoming = false,
                sendStatus = SendStatus.FAILED, imagePartUri = "content://com.inboxiq.app.fileprovider/mms_images/missing.jpg",
            ),
        )
        vm.retryMessage(id) { }
        waitFor { snackbarText() != null }
        assertEquals(app.getString(R.string.tap_mms_retry_failed), snackbarText())
    }

    @Test fun `blocking from the inbox says it happened and where to undo it`() {
        vm.block(setOf("+15550100"))
        waitFor { snackbarText() != null }
        assertEquals(app.getString(R.string.tap_numbers_blocked), snackbarText())
        var blocked = false
        Thread { blocked = runBlocking { AppDatabase.get(app).blockedNumberDao().isBlocked("+15550100") } }.apply { start(); join() }
        assertTrue(blocked)
    }

    @Test fun `startActivity with no app for the intent shows a message and returns false`() {
        shadowOf(app).checkActivities(true)
        val ok = TapFeedback.startActivity(app, Intent(Intent.ACTION_VIEW, Uri.parse("nothing-handles-this://x")), R.string.tap_share_failed)
        assertFalse(ok)
        assertEquals(app.getString(R.string.tap_share_failed), ShadowToast.getTextOfLatestToast())
    }

    @Test fun `sharing a photo whose file is gone shows a message`() {
        shareImage(app, "content://com.inboxiq.app.fileprovider/mms_images/missing.jpg")
        assertNotNull(ShadowToast.getLatestToast())
        assertEquals(app.getString(R.string.tap_share_failed), ShadowToast.getTextOfLatestToast())
    }

    @Test fun `permission is permanently denied only after we asked and Android stopped wanting a rationale`() {
        assertFalse("never asked: the dialog will still show", TapFeedback.permanentlyDenied(askedBefore = false, showRationale = false))
        assertFalse("denied once: asking again shows the dialog", TapFeedback.permanentlyDenied(askedBefore = true, showRationale = true))
        assertTrue("denied for good: only Settings helps", TapFeedback.permanentlyDenied(askedBefore = true, showRationale = false))
    }
}
