package com.kreativekoala.usersignal

import android.content.Context

// No-op stand-in with the part of the real UserSignalKit API that InboxIQ uses. See usersignal-stub/build.gradle.kts.
// Every prompt is denied, so the app's "Send feedback" row falls back to a plain email draft.

enum class FormFamily(val wire: String) { PULSE("pulse"), FRICTION("friction"), INTENT("intent"), RETURN("return"), EXIT("exit") }

enum class QuestionType { FACES, CHIPS }

enum class FieldMode { OFF, OPTIONAL }

data class Localized(val byLocale: Map<String, String> = emptyMap()) {
    fun resolve(locale: String, defaultLocale: String = "en"): String? = byLocale[locale] ?: byLocale[defaultLocale] ?: byLocale["en"]

    companion object {
        fun en(text: String) = Localized(mapOf("en" to text))
    }
}

data class Option(val id: String, val label: Localized = Localized())

data class Question(val id: String, val type: QuestionType, val prompt: Localized = Localized(), val options: List<Option> = emptyList())

data class FormConfig(
    val id: String,
    val family: FormFamily,
    val triggers: Set<String>,
    val questions: List<Question>,
    val enabled: Boolean = true,
    val maxShows: Int = 1,
    val note: FieldMode = FieldMode.OPTIONAL,
)

data class SignalConfig(
    val app: String,
    val forms: List<FormConfig> = emptyList(),
    val ctxKeys: List<String> = emptyList(),
    val sendSigId: Boolean = true,
    val noteAllowed: Boolean = true,
) {
    val errors: List<String> get() = emptyList()
}

data class DeviceInfo(val appVersion: String? = null, val osSdk: Int? = null, val locale: String? = null)

data class Answer(val face: Int? = null, val chips: List<String> = emptyList(), val note: String? = null, val contact: String? = null)

data class PromptContext(val step: String? = null, val ctx: Map<String, String> = emptyMap())

data class Submission(val app: String, val formId: String, val chips: List<String>, val appVersion: String?)

sealed class Payload {
    data class AnswerPayload(val submission: Submission) : Payload()
}

sealed class TransportResult {
    object Success : TransportResult()
    data class Retry(val retryAfterMs: Long? = null, val reason: String = "") : TransportResult()
    data class Drop(val reason: String) : TransportResult()
}

interface Transport {
    val enabled: Boolean
    fun send(payload: Payload): TransportResult
}

enum class BusyReason { RECORDING, PLAYING, TYPING, PAYING, PERMISSION_DIALOG, PLAY_RATING }

fun interface HostState {
    fun busyReasons(): Set<BusyReason>
}

enum class Origin { AUTOMATIC, USER_ACTION, USER_REQUESTED }

enum class DenyReason { NOT_CONFIGURED }

sealed class AnswerResult {
    object Ignored : AnswerResult()
}

interface PromptHandle {
    val form: FormConfig
    fun answer(answer: Answer, keepOnPhone: Boolean = false): AnswerResult
    fun dismiss()
    fun dontAskAgain()
    fun ignore()
}

sealed class PromptResult {
    data class Granted(val handle: PromptHandle) : PromptResult()
    data class Denied(val reason: DenyReason, val busy: Set<BusyReason> = emptySet()) : PromptResult()
}

data class FlushResult(val sent: Int = 0)

interface Signals {
    fun requestPrompt(
        trigger: String,
        origin: Origin = Origin.AUTOMATIC,
        family: FormFamily? = null,
        context: PromptContext = PromptContext(),
    ): PromptResult
    fun onSessionStart()
    fun flush(): FlushResult
}

class SignalStores private constructor() {
    companion object {
        fun inMemory() = SignalStores()
        internal fun create() = SignalStores()
    }
}

object AndroidSignalStores {
    @Suppress("UNUSED_PARAMETER")
    fun create(context: Context, prefsName: String = "usersignal_prefs"): SignalStores = SignalStores.create()
}

@Suppress("unused")
class SignalEngine(
    private val config: SignalConfig,
    private val stores: SignalStores,
    private val transport: Transport,
    private val host: HostState = HostState { emptySet() },
    private val device: DeviceInfo = DeviceInfo(),
) : Signals {
    override fun requestPrompt(trigger: String, origin: Origin, family: FormFamily?, context: PromptContext): PromptResult =
        PromptResult.Denied(DenyReason.NOT_CONFIGURED)
    override fun onSessionStart() {}
    override fun flush(): FlushResult = FlushResult()
}
