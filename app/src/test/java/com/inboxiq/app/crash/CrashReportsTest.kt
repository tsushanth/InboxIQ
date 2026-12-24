package com.inboxiq.app.crash

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** The on-device crash file, the one-time prompt and the email the user can send (CrashReports). */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class CrashReportsTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before fun setUp() = CrashReports.clear(context)
    @After fun tearDown() = CrashReports.clear(context)

    private fun crash(msg: String) = CrashReports.record(context, "main", IllegalStateException(msg))

    @Test fun `a crash is saved redacted, with the app and device header`() {
        crash("reply to +18136000258 \"See you at the station at noon\" failed for me@example.com")
        val log = CrashReports.readLog(context)
        assertEquals(1, CrashReports.count(context))
        assertTrue(log.contains("App: InboxIQ "))
        assertTrue(log.contains("Android: "))
        assertTrue(log.contains("Device: "))
        assertTrue(log.contains("java.lang.IllegalStateException: reply to [number] [text] failed for [email]"))
        assertFalse(log.contains("8136000258"))
        assertFalse(log.contains("station"))
        assertFalse(log.contains("example.com"))
    }

    @Test fun `the prompt is offered once per crash`() {
        assertFalse(CrashReports.promptPending(context))
        crash("boom")
        assertTrue(CrashReports.promptPending(context))
        assertTrue(CrashReports.promptPending(context)) // still pending until it has actually been shown
        CrashReports.promptShown(context)
        assertFalse(CrashReports.promptPending(context))
        assertEquals(1, CrashReports.count(context)) // the log stays for Settings
    }

    @Test fun `the log rotates to the newest five crashes`() {
        repeat(7) { crash("boom $it") }
        assertEquals(CrashLog.MAX_ENTRIES, CrashReports.count(context))
        assertFalse(CrashReports.readLog(context).contains("boom 0"))
        assertTrue(CrashReports.readLog(context).contains("boom 6"))
    }

    @Test fun `clear removes the log and the pending prompt`() {
        crash("boom")
        CrashReports.clear(context)
        assertEquals(0, CrashReports.count(context))
        assertFalse(CrashReports.promptPending(context))
    }

    @Test fun `old unredacted logs from earlier versions are deleted at start`() {
        val legacy = File(context.filesDir, "crash_log.txt").apply { writeText("---- old ---- +18136000258") }
        val legacyOld = File(context.filesDir, "crash_log.txt.old").apply { writeText("old") }
        val before = Thread.getDefaultUncaughtExceptionHandler()
        try {
            CrashReports.install(ApplicationProvider.getApplicationContext())
            assertFalse(legacy.exists())
            assertFalse(legacyOld.exists())
            assertEquals(0, CrashReports.count(context))
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
    }

    @Test fun `the email goes to the support address only through an email app, with the report in the editable body`() {
        crash("boom")
        val i = CrashReports.emailIntent(context, "INTRO")
        assertEquals(Intent.ACTION_SENDTO, i.action)
        assertEquals("mailto", i.data?.scheme)
        // The ScribeAI support address, the one the kreativekoala.llc privacy paragraph names (owner decision 2026-12-18).
        assertEquals("support@scribeai.online", CrashReports.SUPPORT_EMAIL)
        assertArrayEquals(arrayOf(CrashReports.SUPPORT_EMAIL), i.getStringArrayExtra(Intent.EXTRA_EMAIL))
        assertTrue(i.getStringExtra(Intent.EXTRA_SUBJECT)!!.startsWith("InboxIQ crash report, "))
        val body = i.getStringExtra(Intent.EXTRA_TEXT)!!
        assertTrue(body.startsWith("INTRO\n\n"))
        assertTrue(body.contains("java.lang.IllegalStateException: boom"))
        // No attachment and no URI grant: the user sees and can edit everything that would be sent.
        assertEquals(null, i.clipData)
        assertEquals(0, i.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    @Test fun `the subject and the report are in the mailto URI, because Gmail ignores the extras`() {
        crash("boom & bust")
        val i = CrashReports.emailIntent(context, "INTRO")
        val uri = i.data!!
        assertEquals("support@scribeai.online", uri.schemeSpecificPart.substringBefore('?'))
        val raw = uri.toString()
        assertTrue(raw, raw.startsWith("mailto:support@scribeai.online?subject=InboxIQ%20crash%20report%2C%20"))
        assertTrue("& in the text is encoded, never a parameter break", raw.contains("boom%20%26%20bust"))
        assertEquals(1, Regex("&body=").findAll(raw).count())
        // The decoded URI parts equal the extras exactly.
        val q = uri.schemeSpecificPart.substringAfter('?')
        assertEquals(i.getStringExtra(Intent.EXTRA_SUBJECT), q.substringAfter("subject=").substringBefore("&body="))
        assertEquals(i.getStringExtra(Intent.EXTRA_TEXT), q.substringAfter("&body="))
    }
}
