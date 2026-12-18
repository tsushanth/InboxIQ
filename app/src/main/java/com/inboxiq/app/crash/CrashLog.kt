package com.inboxiq.app.crash

/**
 * Pure text handling for the local crash log: redaction of anything that could be message content, and the
 * size/count limits. No Android types, so it is covered by plain JVM tests (CrashLogTest).
 *
 * Privacy model: the log never leaves the phone by itself (the core app has no INTERNET permission). The only way out
 * is the user tapping "Send crash report", which opens their own email app with the text in the body, where they can
 * read and edit it before sending. Even so, exception messages can carry a text's body, a phone number, an email
 * address or a link, so everything that is not a code location is redacted before it is written to disk.
 */
object CrashLog {
    /** Crashes kept; older ones are dropped first. */
    const val MAX_ENTRIES = 5
    /** Whole-file cap (UTF-8 bytes). Small enough to go in an email body. */
    const val MAX_BYTES = 40_000
    /** Cap for one crash entry (characters), so a single entry always fits in [MAX_BYTES]. */
    const val MAX_ENTRY_CHARS = 7_000
    /** Longest non-frame line kept (exception message lines); the rest is cut, since it may be free text. */
    const val MAX_MESSAGE_LINE = 200

    const val ENTRY_MARKER = "==== crash "

    private val frameLine = Regex("""^\s*at [\w$.<>\[\]/-]+\([\w$.: <>-]*\)\s*$""")
    private val moreLine = Regex("""^\s*\.\.\. \d+ (more|common frames omitted)\s*$""")
    private val email = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)*\.[A-Za-z]{2,}""")
    private val url = Regex("""(?i)\b(?:https?://|www\.)\S+""")
    // Text in quotes: "...", '...', “...”, ‘...’, «...», of 12 or more characters.
    private val quoted = Regex(""""[^"\n]{12,}"|'[^'\n]{12,}'|“[^”\n]{12,}”|‘[^’\n]{12,}’|«[^»\n]{12,}»""")
    // Phone numbers, codes, card and account numbers: any run holding 4 or more digits, separators allowed.
    private val number = Regex("""\+?\d(?:[\d \-().]*\d){3,}""")

    /** Redacts one line of a stack trace. Code locations ("at a.b.C.m(C.kt:12)") are kept as they are. */
    fun redactLine(line: String): String {
        if (frameLine.matches(line) || moreLine.matches(line)) return line
        var s = line
        s = email.replace(s, "[email]")
        s = url.replace(s, "[link]")
        s = quoted.replace(s, "[text]")
        s = number.replace(s, "[number]")
        if (s.length > MAX_MESSAGE_LINE) s = s.take(MAX_MESSAGE_LINE) + " [cut]"
        return s
    }

    fun redact(text: String): String = text.lineSequence().joinToString("\n") { redactLine(it) }

    /**
     * One crash entry: header facts (none of them personal) and the redacted, size-capped stack trace.
     * [time] is an ISO-8601 UTC timestamp.
     */
    fun entry(time: String, app: String, android: String, device: String, thread: String, stackTrace: String): String {
        val head = buildString {
            append(ENTRY_MARKER).append(time).append(" ====\n")
            append("App: ").append(app).append('\n')
            append("Android: ").append(android).append('\n')
            append("Device: ").append(device).append('\n')
            append("Thread: ").append(redactLine(thread)).append('\n')
        }
        var trace = redact(stackTrace.trimEnd())
        val room = MAX_ENTRY_CHARS - head.length - 40
        if (trace.length > room) trace = trace.take(room).substringBeforeLast('\n') + "\n[trace shortened]"
        return head + trace + "\n"
    }

    /** Splits a log file into its entries, oldest first. Text before the first marker is dropped. */
    fun entries(log: String): List<String> {
        if (log.isBlank()) return emptyList()
        val out = ArrayList<String>()
        var start = log.indexOf(ENTRY_MARKER)
        while (start >= 0) {
            val next = log.indexOf("\n$ENTRY_MARKER", start + 1)
            val end = if (next < 0) log.length else next + 1
            out += log.substring(start, end).trimEnd() + "\n"
            start = if (next < 0) -1 else next + 1
        }
        return out
    }

    /** The log after adding [entry]: at most [MAX_ENTRIES] entries and [MAX_BYTES] bytes, newest kept. */
    fun append(existing: String?, entry: String): String {
        val all = ArrayList(entries(existing.orEmpty()))
        all += if (entry.length > MAX_ENTRY_CHARS) entry.take(MAX_ENTRY_CHARS) + "\n[trace shortened]\n" else entry
        while (all.size > MAX_ENTRIES) all.removeAt(0)
        while (all.size > 1 && all.sumOf { it.toByteArray(Charsets.UTF_8).size } > MAX_BYTES) all.removeAt(0)
        return all.joinToString("")
    }

    /** The email body: the user's (translated) intro, then the log, newest crash first. */
    fun emailBody(intro: String, log: String): String =
        intro.trimEnd() + "\n\n" + entries(log).asReversed().joinToString("\n")
}
