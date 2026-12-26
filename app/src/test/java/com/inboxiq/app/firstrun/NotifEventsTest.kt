package com.inboxiq.app.firstrun

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class NotifEventsTest {
    @Test fun permissionAnswerMapsToItsStep() {
        assertEquals(FunnelStep.NOTIF_PERMISSION_GRANTED, NotifEvents.permissionStep(true))
        assertEquals(FunnelStep.NOTIF_PERMISSION_DENIED, NotifEvents.permissionStep(false))
    }

    /** Both of InboxIQ's own notifications mark their tap intent, and both posting paths count the notice. */
    @Test fun bothNotificationsAreCounted() {
        val f = listOf(File("src/main/java/com/inboxiq/app/sms/MessageNotifier.kt"), File("app/src/main/java/com/inboxiq/app/sms/MessageNotifier.kt")).first { it.isFile }
        val src = f.readText()
        assertEquals(2, Regex("EXTRA_FROM_NOTIFICATION, true").findAll(src).count())
        assertEquals(2, Regex("NotifEvents\\.shown\\(context\\)").findAll(src).count())
    }

    /** Events stay in the local log: nothing in the hooks talks to the network. */
    @Test fun hooksAreLocalOnly() {
        val f = listOf(File("src/main/java/com/inboxiq/app/firstrun/FunnelLog.kt"), File("app/src/main/java/com/inboxiq/app/firstrun/FunnelLog.kt")).first { it.isFile }
        val src = f.readText()
        assertFalse(src.contains("java.net") || src.contains("okhttp") || src.contains("HttpURLConnection"))
        assertTrue(src.contains("NOTIF_OPENED"))
    }
}
