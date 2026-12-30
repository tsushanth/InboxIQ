package com.inboxiq.app.ui

import android.app.Application
import android.app.role.RoleManager
import android.content.Context
import android.os.Looper
import android.telephony.TelephonyManager
import androidx.test.core.app.ApplicationProvider
import com.inboxiq.app.R
import com.inboxiq.app.data.AppDatabase
import com.inboxiq.app.data.MessageEntity
import com.inboxiq.app.data.SendStatus
import com.inboxiq.app.sms.SmsSender
import com.inboxiq.app.sms.SmsSentReceiver
import com.inboxiq.app.sms.TextRetry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Retry now on a failed text resends it through the normal send path (unresponsive-tap audit 2026-12-29, InboxIQ #39):
 * the same row goes Failed -> Pending -> the carrier's answer, a double tap sends once, and without the default SMS role
 * or a SIM the explanation with Copy text stays.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class RetryResendTest {
    // Robolectric has no working SmsManager (see ScheduledDispatchTest): record what reaches the radio instead.
    private val realRadio = SmsSender.radio
    private val sent = java.util.Collections.synchronizedList(mutableListOf<Pair<String, String>>())

    private val app: Application = ApplicationProvider.getApplicationContext()
    private lateinit var vm: InboxViewModel
    private val dao get() = AppDatabase.get(app).messageDao()

    @Before fun setUp() {
        sent.clear()
        SmsSender.radio = { _, address, body, _ -> sent += address to body }
        clearDb()
        vm = InboxViewModel(app)
    }

    @After fun tearDown() {
        SmsSender.radio = realRadio
        clearDb()
    }

    private fun clearDb() {
        val db = AppDatabase.get(app)
        Thread { db.clearAllTables() }.apply { start(); join() }
    }

    private fun <T> io(block: suspend () -> T): T {
        var out: Result<T>? = null
        Thread { out = runCatching { runBlocking { block() } } }.apply { start(); join() }
        return out!!.getOrThrow()
    }

    private fun waitFor(done: () -> Boolean) {
        repeat(150) {
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return
            Thread.sleep(20)
        }
    }

    private fun snackbarText(): String? = vm.snackbar.currentSnackbarData?.visuals?.message
    private fun dismiss() { vm.snackbar.currentSnackbarData?.dismiss(); shadowOf(Looper.getMainLooper()).idle() }

    private fun failedText(body: String = "running late") = io {
        dao.insert(MessageEntity(threadId = 0, address = "+15550100", body = body, timestamp = 1_000, isIncoming = false, sendStatus = SendStatus.FAILED))
    }

    private fun makeDefault() = shadowOf(app.getSystemService(RoleManager::class.java)).addHeldRole(RoleManager.ROLE_SMS)

    private fun simState(state: Int) {
        val tm = shadowOf(app.getSystemService(TelephonyManager::class.java))
        tm.setPhoneCount(1)
        tm.setSimState(0, state)
    }


    @Test fun `decision - resend only as the default SMS app with a SIM`() {
        assertEquals(TextRetry.Action.RESEND, TextRetry.decide(isDefaultSmsApp = true, simReady = true))
        assertEquals(TextRetry.Action.EXPLAIN, TextRetry.decide(isDefaultSmsApp = false, simReady = true))
        assertEquals(TextRetry.Action.EXPLAIN, TextRetry.decide(isDefaultSmsApp = true, simReady = false))
        assertEquals(TextRetry.Action.EXPLAIN, TextRetry.decide(isDefaultSmsApp = false, simReady = false))
    }

    @Test fun `retry resends the same text and the row follows the carrier's answer`() {
        makeDefault(); simState(TelephonyManager.SIM_STATE_READY)
        val id = failedText()
        vm.retryMessage(id) { }
        waitFor { snackbarText() != null }
        assertEquals(app.getString(R.string.tap_sms_resending), snackbarText())
        assertEquals(SendStatus.PENDING, io { dao.getById(id) }!!.sendStatus)
        assertEquals(listOf("+15550100" to "running late"), sent.toList())
        assertEquals(1, io { dao.count() }) // the same bubble, not a second one

        // Carrier confirms: SENT. (A failure would make it FAILED again, with Retry back.)
        assertEquals(true, io { SmsSentReceiver.settle(dao, id, ok = true) })
        assertEquals(SendStatus.SENT, io { dao.getById(id) }!!.sendStatus)
    }

    @Test fun `a second tap while the resend is out sends nothing more`() {
        makeDefault(); simState(TelephonyManager.SIM_STATE_READY)
        val id = failedText()
        vm.retryMessage(id) { }
        waitFor { snackbarText() != null }
        assertEquals(1, sent.size)
        dismiss()

        vm.retryMessage(id) { }
        waitFor { snackbarText() != null }
        assertEquals(app.getString(R.string.tap_sms_already_sending), snackbarText())
        assertEquals(1, sent.size) // still one hand-off
    }

    @Test fun `a radio that refuses the resend leaves it Failed with Retry and says so`() {
        makeDefault(); simState(TelephonyManager.SIM_STATE_READY)
        SmsSender.radio = { _, _, _, _ -> throw IllegalStateException("radio off") }
        val id = failedText()
        vm.retryMessage(id) { }
        waitFor { snackbarText() != null }
        assertEquals(app.getString(R.string.tap_send_failed), snackbarText())
        assertEquals(SendStatus.FAILED, io { dao.getById(id) }!!.sendStatus)
    }

    @Test fun `the database claim lets exactly one resend through`() {
        val id = failedText()
        assertEquals(1, io { dao.claimFailedForResend(id) })
        assertEquals(0, io { dao.claimFailedForResend(id) })
        val incoming = io { dao.insert(MessageEntity(threadId = 0, address = "+15550100", body = "hi", timestamp = 2_000, isIncoming = true, sendStatus = SendStatus.FAILED)) }
        assertEquals(0, io { dao.claimFailedForResend(incoming) })
    }

    @Test fun `not the default SMS app keeps the explanation and sends nothing`() {
        simState(TelephonyManager.SIM_STATE_READY)
        val id = failedText()
        var copied: String? = null
        vm.retryMessage(id) { copied = it }
        waitFor { snackbarText() != null }
        assertEquals(app.getString(R.string.tap_sms_retry_manual), snackbarText())
        assertEquals(0, sent.size)
        assertEquals(SendStatus.FAILED, io { dao.getById(id) }!!.sendStatus)
        vm.snackbar.currentSnackbarData!!.performAction()
        waitFor { copied != null }
        assertEquals("running late", copied)
    }

    @Test fun `no SIM keeps the explanation and sends nothing`() {
        makeDefault(); simState(TelephonyManager.SIM_STATE_ABSENT)
        val id = failedText()
        vm.retryMessage(id) { }
        waitFor { snackbarText() != null }
        assertEquals(app.getString(R.string.tap_sms_retry_manual), snackbarText())
        assertEquals(0, sent.size)
        assertEquals(SendStatus.FAILED, io { dao.getById(id) }!!.sendStatus)
    }
}
