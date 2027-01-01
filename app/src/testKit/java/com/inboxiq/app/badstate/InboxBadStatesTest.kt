package com.inboxiq.app.badstate

import android.Manifest
import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import com.inboxiq.app.R
import com.inboxiq.app.ui.Fixtures
import com.inboxiq.app.ui.InboxCallbacks
import com.inboxiq.app.ui.InboxScreen
import com.inboxiq.app.ui.NewConversationScreen
import com.inboxiq.app.ui.theme.InboxTheme
import com.inboxiq.app.ui.theme.ThemeMode
import com.inboxiq.app.ui.theme.ThemeSettings
import com.kreativekoala.badstate.testing.BadState
import com.kreativekoala.badstate.testing.BadStateMatrix
import com.kreativekoala.badstate.testing.BadStateSubject
import com.kreativekoala.badstate.testing.RobolectricBadStates
import com.kreativekoala.badstate.testing.Visible
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Bug-prevention plan item 7 on the inbox and compose screens (RatingKit-Android :badstate-testing).
 *
 * InboxIQ's core build has no network, no account and no sign-in: every message comes from the phone's own SMS store.
 * So OFFLINE and SESSION_EXPIRED have no counterpart on these screens (they are covered on the relay build's
 * "Connect to Claude" section, RelayBadStatesTest); the states that do exist here are run.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w411dp-h891dp-xxhdpi")
class InboxBadStatesTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun reset() = RobolectricBadStates.reset()

    private enum class Load { LOADING, EMPTY, FAILED }

    /** The inbox load finishing: genuinely empty must read differently from "couldn't read your messages". */
    @Test fun `inbox load - empty and error look different and the error is not raw`() {
        var load by mutableStateOf(Load.LOADING)
        rule.setContent {
            InboxTheme(ThemeSettings(mode = ThemeMode.LIGHT)) {
                InboxScreen(
                    rows = if (load == Load.EMPTY) emptyList() else null, names = emptyMap(), isDefaultHandler = true,
                    callbacks = InboxCallbacks(), now = Fixtures.NOW, loadFailed = load == Load.FAILED,
                )
            }
        }
        val runs = BadStateMatrix {
            object : BadStateSubject {
                var target = Load.LOADING
                override fun arrange(state: BadState): Boolean {
                    target = when (state) {
                        BadState.EMPTY -> Load.EMPTY
                        BadState.ERROR -> Load.FAILED
                        else -> return false
                    }
                    load = Load.LOADING
                    rule.waitForIdle()
                    return true
                }
                override fun act() { load = target; rule.waitForIdle() }
                override fun visible() = rule.visibleOnScreen()
            }
        }.assertAll(BadState.EMPTY, BadState.ERROR)
        val error = runs.single { it.state == BadState.ERROR }.added.map { BadStateMatrix.textOf(it) }
        val couldnt = rule.activity.getString(R.string.inbox_load_failed_title)
        assertTrue("ERROR must say \"$couldnt\", saw $error", couldnt in error)
    }

    /** Backing out of the contact picker is not a failure: no message, the typed number stays. */
    @Test fun `new message - cancelling the contact picker shows no failure and keeps the number`() {
        rule.setContent {
            InboxTheme(ThemeSettings(mode = ThemeMode.LIGHT)) {
                NewConversationScreen(onBack = {}, onPickContact = { done -> done(null) }, onStart = {})
            }
        }
        rule.onNode(hasSetTextAction()).performTextInput("5550101")
        val pick = rule.activity.getString(R.string.ui_pick_from_contacts)
        BadStateMatrix {
            object : BadStateSubject {
                override fun arrange(state: BadState) = state == BadState.CANCELLED
                override fun act() { rule.onNodeWithContentDescription(pick).performClick(); rule.waitForIdle() }
                override fun visible(): List<Visible> = rule.visibleOnScreen()
            }
        }.assertAll(BadState.CANCELLED)
        rule.onNode(hasSetTextAction()).assertTextContains("5550101")
    }

    /** The notifications card after Android stopped showing the dialog: its button must lead to Settings, not ask again. */
    @Test fun `notifications refused for good - the card offers notification settings`() {
        rule.setContent {
            InboxTheme(ThemeSettings(mode = ThemeMode.LIGHT)) {
                InboxScreen(
                    rows = emptyList(), names = emptyMap(), isDefaultHandler = true, now = Fixtures.NOW,
                    callbacks = InboxCallbacks(onEnableNotifications = {
                        // MainActivity.onNotificationsCardAction: after one ask (Android 13+) the button opens settings.
                        when (com.inboxiq.app.firstrun.NotificationNudge.action(33, asked = true)) {
                            com.inboxiq.app.firstrun.NotificationNudge.Action.ASK -> Unit
                            com.inboxiq.app.firstrun.NotificationNudge.Action.OPEN_SETTINGS ->
                                com.inboxiq.app.ui.TapFeedback.openNotificationSettings(rule.activity, R.string.tap_no_settings)
                        }
                    }),
                    firstRun = com.inboxiq.app.ui.FirstRunUi(notificationsOff = true, notificationsOpensSettings = true),
                )
            }
        }
        val label = rule.activity.getString(R.string.notif_open_settings)
        BadStateMatrix {
            object : BadStateSubject {
                override fun arrange(state: BadState): Boolean {
                    if (state != BadState.PERMISSION_DENIED_FOREVER) return false
                    RobolectricBadStates.denyForever(Manifest.permission.POST_NOTIFICATIONS)
                    return true
                }
                override fun act() { rule.onNodeWithText(label).performClick(); rule.waitForIdle() }
                override fun visible(): List<Visible> = rule.visibleOnScreen()
            }
        }.assertAll(BadState.PERMISSION_DENIED_FOREVER)
        assertEquals(com.inboxiq.app.firstrun.NotificationNudge.Action.OPEN_SETTINGS,
            com.inboxiq.app.firstrun.NotificationNudge.action(33, asked = true))
    }
}
