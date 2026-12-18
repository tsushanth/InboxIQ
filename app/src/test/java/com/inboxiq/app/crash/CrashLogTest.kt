package com.inboxiq.app.crash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Redaction and rotation of the local crash log (CrashLog). */
class CrashLogTest {

    private fun entry(n: Int, trace: String = "java.lang.RuntimeException: boom\n\tat a.B.c(B.kt:1)") =
        CrashLog.entry("2026-12-18T10:00:0${n % 10}Z", "InboxIQ 0.6.6 (20) core release", "14 (SDK 34)", "Google Pixel 7", "main", "$trace #$n")

    // ---------------- redaction ----------------

    @Test fun `email addresses are removed`() {
        val out = CrashLog.redactLine("java.lang.IllegalStateException: no thread for alex.doe+inbox@mail.example.co.uk today")
        assertFalse(out.contains("alex"))
        assertFalse(out.contains("example"))
        assertTrue(out.contains("[email]"))
    }

    @Test fun `phone numbers in any format are removed`() {
        for (n in listOf("+18136000258", "+1 813-600-0258", "(813) 600-0258", "813.600.0258", "07700 900123")) {
            val out = CrashLog.redactLine("java.lang.IllegalArgumentException: bad address $n")
            assertFalse("$n kept in: $out", out.contains("0258") || out.contains("900123"))
            assertTrue(out.contains("[number]"))
        }
    }

    @Test fun `codes and other runs of four or more digits are removed`() {
        val out = CrashLog.redactLine("Caused by: java.lang.Exception: your code is 482913 and pin 1234")
        assertFalse(out.contains("482913"))
        assertFalse(out.contains("1234"))
    }

    @Test fun `long quoted text is removed, short quoted text kept`() {
        val out = CrashLog.redactLine("""java.lang.IllegalStateException: body "Are we still on for dinner at 7?" in 'Mom' “Running late, see you soon” «Hola, ¿qué tal hoy?»""")
        assertFalse(out.contains("dinner"))
        assertFalse(out.contains("Running late"))
        assertFalse(out.contains("Hola"))
        assertTrue(out.contains("'Mom'"))
        assertEquals(3, Regex("""\[text]""").findAll(out).count())
    }

    @Test fun `links are removed`() {
        val out = CrashLog.redactLine("java.io.IOException: cannot open https://usps-redelivery.top/pay?x=1 or www.example.com/a")
        assertFalse(out.contains("usps"))
        assertFalse(out.contains("example.com"))
        assertEquals(2, Regex("""\[link]""").findAll(out).count())
    }

    @Test fun `long message lines are cut`() {
        val out = CrashLog.redactLine("java.lang.IllegalStateException: " + "word ".repeat(200))
        assertTrue(out.length <= CrashLog.MAX_MESSAGE_LINE + 10)
        assertTrue(out.endsWith("[cut]"))
    }

    @Test fun `stack frames are kept exactly, line numbers included`() {
        val frames = listOf(
            "\tat com.inboxiq.app.sms.MmsSender.send(MmsSender.kt:1234)",
            "\tat com.inboxiq.app.InboxIqApp\$onCreate\$1.invokeSuspend(InboxIqApp.kt:36)",
            "\tat java.lang.reflect.Method.invoke(Native Method)",
            "\tat com.foo.Bar\$\$ExternalSyntheticLambda0.run(D8\$\$SyntheticClass:0)",
            "\tat java.base/java.lang.Thread.run(Thread.java:1583)",
            "\t... 12 more",
        )
        for (f in frames) assertEquals(f, CrashLog.redactLine(f))
    }

    @Test fun `a real stack trace keeps its shape and loses the personal parts`() {
        val e = RuntimeException("send to +1 813 600 0258 failed", IllegalStateException("text \"Call me when you land please\" from a@b.io"))
        val trace = java.io.StringWriter().also { e.printStackTrace(java.io.PrintWriter(it)) }.toString()
        val out = CrashLog.redact(trace)
        assertTrue(out.startsWith("java.lang.RuntimeException: send to [number] failed"))
        assertTrue(out.contains("Caused by: java.lang.IllegalStateException: text [text] from [email]"))
        assertTrue(out.contains("\tat com.inboxiq.app.crash.CrashLogTest"))
        assertFalse(out.contains("0258"))
        assertFalse(out.contains("land please"))
    }

    @Test fun `the thread name is redacted too, the header facts kept`() {
        val e = CrashLog.entry("2026-12-18T10:00:00Z", "InboxIQ 0.6.6 (20) core release", "14 (SDK 34)", "Google Pixel 7", "send-+18136000258", "x")
        assertTrue(e.startsWith("${CrashLog.ENTRY_MARKER}2026-12-18T10:00:00Z ====\n"))
        assertTrue(e.contains("App: InboxIQ 0.6.6 (20) core release\n"))
        assertTrue(e.contains("Android: 14 (SDK 34)\n"))
        assertTrue(e.contains("Device: Google Pixel 7\n"))
        assertTrue(e.contains("Thread: send-[number]\n"))
    }

    // ---------------- size and rotation ----------------

    @Test fun `one huge trace is shortened to the entry cap`() {
        val huge = "java.lang.StackOverflowError\n" + (1..5000).joinToString("\n") { "\tat a.B.c(B.kt:$it)" }
        val e = CrashLog.entry("2026-12-18T10:00:00Z", "a", "b", "c", "main", huge)
        assertTrue(e.length <= CrashLog.MAX_ENTRY_CHARS)
        assertTrue(e.contains("[trace shortened]"))
    }

    @Test fun `only the newest five crashes are kept`() {
        var log: String? = null
        for (i in 1..8) log = CrashLog.append(log, entry(i))
        val entries = CrashLog.entries(log!!)
        assertEquals(CrashLog.MAX_ENTRIES, entries.size)
        assertTrue(entries.first().contains("#4"))
        assertTrue(entries.last().contains("#8"))
    }

    @Test fun `the file stays under the byte cap, dropping the oldest first`() {
        // Two bytes per character in UTF-8: five of these (about 60 kB) cannot all fit in 40 kB.
        fun wide(n: Int) = "${CrashLog.ENTRY_MARKER}2026-12-18T10:00:0${n}Z ====\n#$n " + "é".repeat(6_000) + "\n"
        var log: String? = null
        for (i in 1..5) log = CrashLog.append(log, wide(i))
        assertTrue(log!!.toByteArray(Charsets.UTF_8).size <= CrashLog.MAX_BYTES)
        val entries = CrashLog.entries(log)
        assertEquals(3, entries.size)
        assertTrue(entries.first().contains("#3"))
        assertTrue(entries.last().contains("#5"))
    }

    @Test fun `entries split back exactly as appended`() {
        val a = entry(1); val b = entry(2)
        val log = CrashLog.append(CrashLog.append(null, a), b)
        assertEquals(listOf(a, b), CrashLog.entries(log))
        assertEquals(emptyList<String>(), CrashLog.entries(""))
        assertEquals(emptyList<String>(), CrashLog.entries("stray text with no marker"))
    }

    @Test fun `the email body has the intro first and the newest crash first`() {
        val log = CrashLog.append(CrashLog.append(null, entry(1)), entry(2))
        val body = CrashLog.emailBody("What were you doing?", log)
        assertTrue(body.startsWith("What were you doing?\n\n${CrashLog.ENTRY_MARKER}"))
        assertTrue(body.indexOf("#2") < body.indexOf("#1"))
    }
}
