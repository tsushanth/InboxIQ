package com.inboxiq.app.geometry

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import com.inboxiq.app.classify.ClassifierTier
import com.inboxiq.app.data.ThreadStateEntity
import com.inboxiq.app.ui.FirstRunUi
import com.inboxiq.app.ui.Fixtures
import com.inboxiq.app.ui.InboxCallbacks
import com.inboxiq.app.ui.InboxScreen
import com.inboxiq.app.ui.NewConversationScreen
import com.inboxiq.app.ui.OnboardingScreen
import com.inboxiq.app.ui.SettingsCallbacks
import com.inboxiq.app.ui.SettingsScreen
import com.inboxiq.app.ui.ThreadCallbacks
import com.inboxiq.app.ui.ThreadScreen
import com.inboxiq.app.ui.theme.InboxTheme
import com.inboxiq.app.ui.theme.ThemeSettings
import com.kreativekoala.screengeometry.ScreenGeometryTest

/**
 * Bug-prevention plan item 6: InboxIQ's key screens rendered under real system-bar geometry (RatingKit-Android
 * :screengeometry). Each class runs three renders: S22 48 dp 3-button bar, gesture navigation insets, and dark + German +
 * 1.3x font on the small S22 screen. A test fails when a tappable element or text sits under a status / navigation bar,
 * or text is clipped. PNG + report per render under app/build/outputs/screen-geometry/<screen>/.
 *
 * The theme follows the system (ThemeSettings() = SYSTEM), so the dark profile really renders the dark scheme.
 * InboxIQ has no paywall (the app is free), so there is no paywall screen to check.
 */
@Composable
private fun AppFrame(content: @Composable () -> Unit) {
    InboxTheme(ThemeSettings()) { Surface(color = MaterialTheme.colorScheme.background) { content() } }
}

/** Inbox list with conversations, labels and unread badges (the screen most people see most). */
class InboxListGeometryTest : ScreenGeometryTest() {
    override val screenName = "inbox-list"
    @Composable override fun Screen() = AppFrame {
        InboxScreen(rows = Fixtures.rows(), names = Fixtures.names, isDefaultHandler = true, callbacks = InboxCallbacks(), now = Fixtures.NOW)
    }
}

/** Inbox before InboxIQ is the default SMS app: the "set as default" banner, the notifications card and the empty state. */
class InboxNotDefaultGeometryTest : ScreenGeometryTest() {
    override val screenName = "inbox-not-default"
    @Composable override fun Screen() = AppFrame {
        InboxScreen(
            rows = emptyList(), names = emptyMap(), isDefaultHandler = false, callbacks = InboxCallbacks(), now = Fixtures.NOW,
            firstRun = FirstRunUi(notificationsOff = true, notificationsOpensSettings = true),
        )
    }
}

/** Inbox whose load failed: "Couldn't load your messages" with Retry. */
class InboxLoadFailedGeometryTest : ScreenGeometryTest() {
    override val screenName = "inbox-load-failed"
    @Composable override fun Screen() = AppFrame {
        InboxScreen(rows = null, names = emptyMap(), isDefaultHandler = true, callbacks = InboxCallbacks(), now = Fixtures.NOW, loadFailed = true)
    }
}

/** Conversation (thread detail) with a reply draft in the composer: the send box must clear the 3-button bar. */
class ThreadReplyDraftGeometryTest : ScreenGeometryTest() {
    override val screenName = "thread-reply-draft"
    @Composable override fun Screen() = AppFrame {
        ThreadScreen(
            "+15550101", "Avery Park", Fixtures.thread(), ThreadCallbacks(), voiceEnabled = false, now = Fixtures.NOW,
            initialDraft = "Running ten minutes late, see you at the cafe",
            state = ThreadStateEntity("+15550101", draft = "Running ten minutes late, see you at the cafe"),
        )
    }
}

/** A one-time-code conversation: the "Copy code" chip is the main tap. */
class ThreadCodeGeometryTest : ScreenGeometryTest() {
    override val screenName = "thread-code"
    @Composable override fun Screen() = AppFrame {
        ThreadScreen("+15550104", null, Fixtures.codeThread(), ThreadCallbacks(), voiceEnabled = false, now = Fixtures.NOW)
    }
}

/** Compose a new message: number field, contact picker and Start button. */
class NewConversationGeometryTest : ScreenGeometryTest() {
    override val screenName = "new-conversation"
    @Composable override fun Screen() = AppFrame {
        NewConversationScreen(onBack = {}, onPickContact = {}, onStart = {})
    }
}

/** Settings (this app has no account: settings is where the default-app, backup, feedback and crash rows live). */
class SettingsGeometryTest : ScreenGeometryTest() {
    override val screenName = "settings"
    @Composable override fun Screen() = AppFrame {
        SettingsScreen(
            ClassifierTier.DEFAULT, ThemeSettings(), 0, 2, null, SettingsCallbacks(), showCloudSections = false,
            autoReplyEnabled = false, isDefault = false, previousAppName = "Messages", canOpenPreviousApp = true, crashCount = 1,
        )
    }
}

/** First-run introduction with the "Choose InboxIQ as default" button at the bottom. */
class OnboardingGeometryTest : ScreenGeometryTest() {
    override val screenName = "onboarding"
    @Composable override fun Screen() = AppFrame {
        OnboardingScreen(isDefault = false, onChooseDefault = {}, onSkip = {}, declined = true, previousAppName = "Messages")
    }
}
