package com.inboxiq.app.mcp

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.assertIsEnabled
import com.inboxiq.app.R
import com.inboxiq.app.ui.theme.InboxTheme
import com.inboxiq.app.ui.theme.ThemeMode
import com.inboxiq.app.ui.theme.ThemeSettings
import com.kreativekoala.badstate.testing.BadState
import com.kreativekoala.badstate.testing.BadStateMatrix
import com.kreativekoala.badstate.testing.BadStateSubject
import com.kreativekoala.badstate.testing.Failures
import com.kreativekoala.badstate.testing.Visible
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

/**
 * Bug-prevention plan item 7 on the relay build's "Connect to Claude" section, the only part of InboxIQ that talks to a
 * server or has a sign-in (phone verification by voice-call code). The real CloudConnectSection, RelayLinkController and
 * HttpRelayLinkClient run; only OkHttp is faked (an interceptor answers instead of the network).
 *
 * The TidyMail lesson applies here as "the code expired / the relay refused this phone's key": the section must offer a new
 * verification ("Verify with a code"), not leave the user with nothing that can work. Before this change it showed only the
 * notice and the switch.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w411dp-h891dp-xxhdpi")
class RelayBadStatesTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val app get() = rule.activity.application
    private var current by mutableStateOf<RelayLinkController?>(null)
    private val starts = mutableListOf<Request>()
    /** How far the controller's clock runs behind the real one (the screen's cool-down countdown uses the real clock). */
    private var shift = 0L

    /** What the relay answers: (path, is-start) -> response, or throws IOException for "offline". */
    private var answer: (Request) -> Response = { ok(it) }

    private fun respond(req: Request, code: Int, body: String) = Response.Builder()
        .request(req).protocol(Protocol.HTTP_1_1).code(code).message("x").body(body.toResponseBody()).build()

    private fun ok(req: Request) =
        if (req.url.encodedPath.endsWith("/start")) respond(req, 200, """{"challenge_id":"c1","expires_in":300}""")
        else respond(req, 200, "{}")

    private val http = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
        val req = chain.request()
        if (req.url.encodedPath.endsWith("/start")) starts += req
        answer(req)
    }).build()

    @Before fun setUp() {
        rule.setContent {
            InboxTheme(ThemeSettings(mode = ThemeMode.LIGHT)) {
                Column { current?.let { c -> key(c) { CloudConnectSection(controllerFor = { c }) } } }
            }
        }
    }

    /**
     * A fresh controller on the real client. [clockShiftMs] runs its clock behind, so a code sent now has its resend
     * cool-down already over on screen (as when a 5-minute code expires after the 1-minute cool-down).
     */
    private fun fresh(clockShiftMs: Long = 0) {
        RelayConfig.disable(app)
        RelayConfig.setPhoneNumber(app, "+14155550123")
        RelayConfig.recordConsent(app)
        starts.clear()
        shift = clockShiftMs
        answer = { ok(it) }
        current = RelayLinkController(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main),
            client = HttpRelayLinkClient(client = http, baseUrl = "https://relay.invalid"),
            store = ContextLinkStore(app),
            now = { System.currentTimeMillis() - shift },
        )
        rule.waitForIdle()
    }

    /** Waits for the network reply: it comes back on an IO thread and resumes on the (paused Robolectric) main looper. */
    private fun settle() {
        try {
            rule.waitUntil(5_000) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                current?.state?.value?.phase != LinkPhase.WORKING
            }
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("still working after 5 s: state=${current?.state?.value}, start calls=${starts.size}", e)
        }
        rule.waitForIdle()
    }

    private fun toggle() { rule.onNode(isToggleable()).performClick(); settle() }

    private fun requestCode() {
        toggle()
        assertEquals(LinkPhase.AWAITING_CODE, current!!.state.value.phase)
    }

    private fun confirmCode() {
        rule.onNode(hasSetTextAction() and hasContentDescription(app.getString(R.string.relay_code_label))).performTextInput("123456")
        rule.onNodeWithText(app.getString(R.string.relay_code_confirm)).performClick()
        settle()
    }

    private fun texts(m: SemanticsMatcher) = rule.onAllNodes(m, useUnmergedTree = false).fetchSemanticsNodes()
        .map { n -> n.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty() }

    /** The notice line (a polite live region), the enabled buttons as its actions, and a spinner if one shows. */
    private fun visible(): List<Visible> {
        val buttons = texts(
            SemanticsMatcher("enabled button") {
                it.config.getOrNull(SemanticsProperties.Role) == Role.Button && it.config.contains(SemanticsActions.OnClick) &&
                    !it.config.contains(SemanticsProperties.Disabled)
            },
        )
        val notices = texts(SemanticsMatcher("notice") { it.config.contains(SemanticsProperties.LiveRegion) })
        val out = mutableListOf<Visible>()
        notices.forEach { out += Visible.Message(it, buttons) }
        if (notices.isEmpty()) out += Visible.Screen("controls: ${buttons.joinToString()}")
        if (rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).fetchSemanticsNodes().isNotEmpty()) {
            out += Visible.Screen("spinner")
        }
        return out
    }

    @Test fun `offline, server error and cancel on the verify step`() {
        BadStateMatrix {
            object : BadStateSubject {
                lateinit var state: BadState
                override fun arrange(state: BadState): Boolean {
                    this.state = state
                    when (state) {
                        BadState.OFFLINE -> { fresh(); answer = { throw Failures.offline() as IOException } }
                        BadState.ERROR -> { fresh(); answer = { respond(it, 500, "internal error") } }
                        BadState.CANCELLED -> { fresh(clockShiftMs = 0); requestCode() }
                        else -> return false
                    }
                    return true
                }
                override fun act() {
                    if (state == BadState.CANCELLED) {
                        rule.onNodeWithText(app.getString(R.string.relay_code_cancel)).performClick(); settle()
                    } else toggle()
                }
                override fun visible() = this@RelayBadStatesTest.visible()
            }
        }.assertAll(BadState.OFFLINE, BadState.ERROR, BadState.CANCELLED)
    }

    @Test fun `an expired code offers a new verification, and it works`() {
        fresh(clockShiftMs = RelayLinkController.RESEND_COOLDOWN_MS + 5_000)
        requestCode()
        answer = { req -> if (req.url.encodedPath.endsWith("/start")) ok(req) else respond(req, 400, """{"error":"otp_expired"}""") }
        confirmCode()
        assertExpiredOffersVerify(app.getString(R.string.relay_notice_code_expired))
    }

    @Test fun `a refused key (401) offers a new verification, not only the switch`() {
        fresh(clockShiftMs = RelayLinkController.RESEND_COOLDOWN_MS + 5_000)
        requestCode()
        answer = { req -> if (req.url.encodedPath.endsWith("/start")) ok(req) else respond(req, 401, "{}") }
        confirmCode()
        assertExpiredOffersVerify(app.getString(R.string.relay_status_reconnect_needed))
    }

    private fun assertExpiredOffersVerify(notice: String) {
        val seen = visible()
        val msg = seen.filterIsInstance<Visible.Message>().single()
        assertEquals(notice, msg.text)
        val verify = app.getString(R.string.relay_verify_action)
        assertTrue("expired: must offer \"$verify\", offered ${msg.actions}", verify in msg.actions)
        assertTrue(seen.none { BadStateMatrix.rawText(it) != null })
        val before = starts.size
        answer = { ok(it) }
        shift = 0 // time has passed: the cool-down is over for the controller too
        rule.onNodeWithText(verify).assertIsEnabled().performClick()
        settle()
        assertEquals("Verify placed a new call", before + 1, starts.size)
        assertEquals(LinkPhase.AWAITING_CODE, current!!.state.value.phase)
    }

    @Test fun `switching on again inside the resend cool-down says how long to wait`() {
        fresh()
        requestCode()
        rule.onNodeWithText(app.getString(R.string.relay_code_cancel)).performClick(); settle()
        val before = visible()
        toggle()
        val added = visible().filter { it !in before }
        assertEquals("no second call inside the cool-down", 1, starts.size)
        val msg = added.filterIsInstance<Visible.Message>().singleOrNull()
        assertTrue("the tap must say something, saw $added", msg != null && Regex("\\d+ s").containsMatchIn(msg.text))
        assertEquals(LinkNotice.WAIT_BEFORE_REQUEST, current!!.state.value.notice)
    }
}
