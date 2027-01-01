package com.inboxiq.app.crash

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import com.inboxiq.app.BuildConfig
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * The on-device crash log and the user-initiated "Send crash report" email.
 *
 * Nothing here sends anything: the core app has no INTERNET permission. A crash is written, redacted (see [CrashLog]),
 * to filesDir/crash_reports/crash_log.txt. On the next start the app offers once to send it; sending opens the user's
 * own email app with the report in the editable body, addressed to [SUPPORT_EMAIL]. The user can read, change or
 * discard it there.
 */
object CrashReports {
    /**
     * Where crash reports go: the ScribeAI support address (owner decision 2026-12-18), the address the
     * kreativekoala.llc InboxIQ privacy paragraph names. Mail to it is routed by Cloudflare Email Routing.
     * This is not the Play listing contact address, which is unchanged.
     */
    const val SUPPORT_EMAIL = "support@scribeai.online"

    private const val DIR = "crash_reports"
    private const val LOG_FILE = "crash_log.txt"
    private const val PROMPT_FILE = "prompt_pending"
    /** Written by builds up to 0.6.5 (19), without redaction. Deleted on start, never offered for sending. */
    private val LEGACY_FILES = listOf("crash_log.txt", "crash_log.txt.old")

    private fun dir(context: Context) = File(context.filesDir, DIR)
    private fun logFile(context: Context) = File(dir(context), LOG_FILE)
    private fun promptFile(context: Context) = File(dir(context), PROMPT_FILE)

    fun install(app: Application) {
        runCatching { LEGACY_FILES.forEach { File(app.filesDir, it).delete() } }
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                record(app, thread.name, throwable)
            } catch (t: Throwable) {
                // Never let logging itself take down the crash handler.
                Log.e("CrashReports", "failed to write crash log")
            }
            previousHandler?.uncaughtException(thread, throwable)
        }
    }

    /** Adds one crash to the log and asks for the one-time prompt on the next start. */
    fun record(context: Context, threadName: String, throwable: Throwable, now: Date = Date()) {
        val time = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(now)
        val trace = StringWriter().also { throwable.printStackTrace(PrintWriter(it)) }.toString()
        val entry = CrashLog.entry(
            time = time,
            app = "InboxIQ ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) ${BuildConfig.FLAVOR} ${BuildConfig.BUILD_TYPE}",
            android = "${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})",
            device = "${Build.MANUFACTURER} ${Build.MODEL}",
            thread = threadName,
            stackTrace = trace,
        )
        val d = dir(context).apply { mkdirs() }
        val log = logFile(context)
        val updated = CrashLog.append(if (log.exists()) log.readText() else null, entry)
        val tmp = File(d, "$LOG_FILE.tmp")
        tmp.writeText(updated)
        if (!tmp.renameTo(log)) { log.writeText(updated); tmp.delete() }
        promptFile(context).writeText(time)
    }

    fun readLog(context: Context): String = logFile(context).takeIf { it.exists() }?.readText().orEmpty()

    /** How many crashes are saved; 0 hides the Settings entry. */
    fun count(context: Context): Int = CrashLog.entries(readLog(context)).size

    /**
     * True after a crash until the "closed unexpectedly" prompt has been shown once ([promptShown]), so it is never
     * shown twice for the same crash, and is not lost when the first start after the crash shows another screen.
     */
    fun promptPending(context: Context): Boolean = promptFile(context).exists() && count(context) > 0

    fun promptShown(context: Context) { promptFile(context).delete() }

    fun clear(context: Context) {
        logFile(context).delete()
        promptFile(context).delete()
    }

    fun subject(): String = "InboxIQ crash report, ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"

    /**
     * The email: only email apps answer ACTION_SENDTO with a mailto: address. The subject and the report go in the mailto: URI
     * (RFC 6068 `?subject=&body=`) because Gmail ignores EXTRA_SUBJECT / EXTRA_TEXT on ACTION_SENDTO (the 0.6.12 feedback
     * draft opened empty, InboxIQ #74). The extras stay for mail apps that read them instead. The log is capped at
     * [CrashLog.MAX_BYTES], so the encoded URI stays far below the binder transaction limit.
     */
    fun emailIntent(context: Context, intro: String): Intent {
        val body = CrashLog.emailBody(intro, readLog(context))
        return Intent(Intent.ACTION_SENDTO, Uri.parse(mailtoUri(subject(), body)))
            .putExtra(Intent.EXTRA_EMAIL, arrayOf(SUPPORT_EMAIL))
            .putExtra(Intent.EXTRA_SUBJECT, subject())
            .putExtra(Intent.EXTRA_TEXT, body)
    }

    /** mailto:support@...?subject=...&body=..., every part percent-encoded. */
    fun mailtoUri(subject: String, body: String): String =
        "mailto:" + Uri.encode(SUPPORT_EMAIL, "@") + "?subject=" + Uri.encode(subject) + "&body=" + Uri.encode(body)

    /**
     * Opens the user's email app with the report. False if it could not be opened (no email app, a work profile that
     * blocks it, or a non-Activity context): the caller then shows where to write instead of crashing or doing nothing.
     */
    fun openEmail(context: Context, intro: String): Boolean = try {
        val intent = emailIntent(context, intro)
        if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        true
    } catch (e: ActivityNotFoundException) {
        false
    } catch (e: RuntimeException) {
        false
    }
}
