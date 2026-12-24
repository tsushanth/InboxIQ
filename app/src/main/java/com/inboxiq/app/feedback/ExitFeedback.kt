package com.inboxiq.app.feedback

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.inboxiq.app.BuildConfig
import com.inboxiq.app.R
import com.kreativekoala.usersignal.AndroidSignalStores
import com.kreativekoala.usersignal.DeviceInfo
import com.kreativekoala.usersignal.FieldMode
import com.kreativekoala.usersignal.FormConfig
import com.kreativekoala.usersignal.FormFamily
import com.kreativekoala.usersignal.HostState
import com.kreativekoala.usersignal.Localized
import com.kreativekoala.usersignal.Option
import com.kreativekoala.usersignal.Origin
import com.kreativekoala.usersignal.Payload
import com.kreativekoala.usersignal.PromptContext
import com.kreativekoala.usersignal.PromptHandle
import com.kreativekoala.usersignal.PromptResult
import com.kreativekoala.usersignal.Question
import com.kreativekoala.usersignal.QuestionType
import com.kreativekoala.usersignal.SignalConfig
import com.kreativekoala.usersignal.SignalEngine
import com.kreativekoala.usersignal.SignalStores
import com.kreativekoala.usersignal.Signals
import com.kreativekoala.usersignal.Transport
import com.kreativekoala.usersignal.TransportResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * "What is not working for you?" from the Settings "Send feedback" row (UserSignalKit, same pattern as LaneReady).
 *
 * InboxIQ has no INTERNET permission and must never get one, so the app sends nothing: a chosen answer opens the person's
 * own mail app with a draft to support (like the crash report and the Enjoying question's EmailSink), and they decide
 * whether to send it. The kit's shown/answered/dismissed counters stay on the phone. No note field and no free text
 * (noteAllowed = false): the draft itself is where the person can add anything.
 *
 * Only the user-requested row asks; there is no automatic question. When the question is not granted (Android 7, the
 * usersignal stub in a plain clone, any kit error) the row opens a plain email draft instead, so email stays reachable.
 */
object ExitFeedback {
    const val APP_ID = "inboxiq"
    const val TRIGGER_SETTINGS = "settings_feedback"
    const val FORM_SETTINGS = "exit_settings"
    const val QUESTION_NOT_WORKING = "not_working"
    /** Same address as the Enjoying question's "Email us for a reply" and LaneReady's feedback draft. */
    const val FEEDBACK_EMAIL = "support@kreativekoala.llc"
    const val SUBJECT = "InboxIQ feedback" // i18n-ok: email subject read by support, not UI

    /** Option id to its English label (the mail draft is read by support in English) and its on-screen string. */
    data class Reason(val id: String, val english: String, val labelRes: Int)

    val NOT_WORKING_REASONS: List<Reason> = listOf(
        Reason("broken", "Something does not work", R.string.feedback_opt_broken), // i18n-ok: email text
        Reason("sorting", "Messages are sorted wrong", R.string.feedback_opt_sorting), // i18n-ok: email text
        Reason("sending", "Sending or receiving texts", R.string.feedback_opt_sending), // i18n-ok: email text
        Reason("missing_feature", "Something is missing", R.string.feedback_opt_missing), // i18n-ok: email text
        Reason("other", "Something else", R.string.feedback_opt_other), // i18n-ok: email text
    )

    fun config(): SignalConfig = SignalConfig(
        app = APP_ID,
        forms = listOf(
            FormConfig(
                id = FORM_SETTINGS, family = FormFamily.EXIT, triggers = setOf(TRIGGER_SETTINGS),
                questions = listOf(
                    Question(
                        id = QUESTION_NOT_WORKING, type = QuestionType.CHIPS,
                        prompt = Localized.en("What is not working for you?"), // i18n-ok: email text
                        options = NOT_WORKING_REASONS.map { Option(it.id, Localized.en(it.english)) },
                    ),
                ),
                maxShows = 3, note = FieldMode.OFF,
            ),
        ),
        ctxKeys = emptyList(),
        sendSigId = false,
        noteAllowed = false,
    )

    private val _pending = MutableStateFlow<PromptHandle?>(null)
    val pending: StateFlow<PromptHandle?> = _pending.asStateFlow()

    @Volatile private var signals: Signals? = null

    /** For tests: build the engine over any stores and transport. Never busy: the only trigger is user-requested. */
    fun create(stores: SignalStores, transport: Transport, device: DeviceInfo = DeviceInfo()): Signals =
        SignalEngine(config = config(), stores = stores, transport = transport, host = HostState { emptySet() }, device = device)

    /** "1.2.3" in release, "1.2.3+debug" in debug builds, so test answers are easy to tell apart. */
    fun versionLabel(versionName: String, debug: Boolean): String = if (debug) "$versionName+debug" else versionName

    private fun engine(context: Context): Signals? {
        signals?.let { return it }
        if (Build.VERSION.SDK_INT < 26) return null
        return synchronized(this) {
            signals ?: try {
                create(
                    stores = AndroidSignalStores.create(context.applicationContext, "exit_feedback_signals"),
                    transport = EmailTransport(context.applicationContext),
                    device = DeviceInfo(
                        appVersion = versionLabel(BuildConfig.VERSION_NAME, BuildConfig.DEBUG),
                        osSdk = Build.VERSION.SDK_INT,
                        locale = java.util.Locale.getDefault().toLanguageTag(),
                    ),
                ).also {
                    it.onSessionStart()
                    signals = it
                }
            } catch (_: Throwable) {
                null
            }
        }
    }

    /** The user tapped "Send feedback": the question, or a plain email draft when it cannot be asked. */
    fun onSettingsFeedback(context: Context) {
        val e = engine(context)
        val r = try {
            e?.requestPrompt(TRIGGER_SETTINGS, Origin.USER_REQUESTED, FormFamily.EXIT, PromptContext())
        } catch (_: Throwable) {
            null
        }
        if (r is PromptResult.Granted) {
            _pending.value?.ignore()
            _pending.value = r.handle
        } else {
            openDraft(context.applicationContext, null)
        }
    }

    /** Call right after the handle's answer / dismiss / dontAskAgain: closes the dialog and delivers at once. */
    fun finished(handle: PromptHandle) {
        if (_pending.value === handle) _pending.value = null
        val e = signals ?: return
        Thread { try { e.flush() } catch (_: Throwable) {} }.apply { isDaemon = true }.start()
    }

    /** Mail draft text for a chosen answer, or null when there is nothing to send. Pure, for tests. */
    fun emailText(formId: String, chips: List<String>, versionLabel: String): String? {
        val form = config().forms.firstOrNull { it.id == formId } ?: return null
        val q = form.questions.firstOrNull() ?: return null
        val labels = chips.mapNotNull { id -> q.options.firstOrNull { it.id == id }?.label?.resolve("en") }
        if (labels.isEmpty()) return null
        return "${q.prompt.resolve("en")}\n${labels.joinToString(", ")}\n\n--\nInboxIQ $versionLabel" // i18n-ok: email text
    }

    /**
     * The draft: only email apps answer ACTION_SENDTO with a mailto: address. The subject and the answer go in the mailto: URI
     * (RFC 6068 `?subject=&body=`) because Gmail ignores EXTRA_SUBJECT / EXTRA_TEXT on ACTION_SENDTO (seen on the Pixel 9 Pro
     * test of 0.6.12: the draft opened empty). The extras stay for mail apps that read them instead. Same as Enjoy's ReplyEmail.
     */
    fun draftIntent(text: String?): Intent =
        Intent(Intent.ACTION_SENDTO, Uri.parse(mailtoUri(text))).apply {
            putExtra(Intent.EXTRA_EMAIL, arrayOf(FEEDBACK_EMAIL))
            putExtra(Intent.EXTRA_SUBJECT, SUBJECT)
            if (text != null) putExtra(Intent.EXTRA_TEXT, text)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    /** mailto:support@...?subject=InboxIQ%20feedback[&body=...], every part percent-encoded. Pure, for tests. */
    fun mailtoUri(text: String?): String =
        "mailto:" + Uri.encode(FEEDBACK_EMAIL, "@") + "?subject=" + Uri.encode(SUBJECT) +
            (if (text != null) "&body=" + Uri.encode(text) else "")

    private fun openDraft(context: Context, text: String?) {
        Handler(Looper.getMainLooper()).post {
            try {
                context.startActivity(draftIntent(text))
            } catch (_: Throwable) {
                try {
                    Toast.makeText(context, context.getString(R.string.crash_no_email_app, FEEDBACK_EMAIL), Toast.LENGTH_LONG).show()
                } catch (_: Throwable) {}
            }
        }
    }

    /** No network: an answer becomes a draft in the person's mail app; counters are dropped (they never leave the phone). */
    private class EmailTransport(private val context: Context) : Transport {
        override val enabled = true
        override fun send(payload: Payload): TransportResult {
            val s = (payload as? Payload.AnswerPayload)?.submission ?: return TransportResult.Success
            val text = emailText(s.formId, s.chips, s.appVersion ?: "") ?: return TransportResult.Success
            openDraft(context, text)
            return TransportResult.Success
        }
    }
}
