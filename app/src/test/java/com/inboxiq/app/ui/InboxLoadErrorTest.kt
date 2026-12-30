package com.inboxiq.app.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.inboxiq.app.ui.theme.InboxTheme
import com.inboxiq.app.ui.theme.ThemeMode
import com.inboxiq.app.ui.theme.ThemeSettings
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The inbox list failing to load must say "couldn't load" with Retry, not crash and not look like an empty inbox
 * (unresponsive-tap audit 2026-12-29, row #27).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, qualifiers = "w411dp-h891dp-xxhdpi")
class InboxLoadErrorTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun `a database flow that throws ends quietly and reports the failure`() = runBlocking {
        var failed: Throwable? = null
        var loaded = 0
        val source = flow { emit(1); throw IllegalStateException("database disk image is malformed") }
        val out = InboxLoad.guarded(source, onFailed = { failed = it }, onLoaded = { loaded++ }).toList()
        assertEquals(listOf(1), out)
        assertEquals(1, loaded)
        assertTrue(failed is IllegalStateException)
    }

    @Test fun `a healthy flow never reports a failure`() = runBlocking {
        var failed = false
        var loaded = 0
        val out = InboxLoad.guarded(flowOf("a", "b"), onFailed = { failed = true }, onLoaded = { loaded++ }).toList()
        assertEquals(listOf("a", "b"), out)
        assertEquals(2, loaded)
        assertFalse(failed)
    }

    @Test fun `the inbox shows couldn't load with a working Retry, distinct from empty`() {
        var retries = 0
        rule.setContent {
            InboxTheme(ThemeSettings(mode = ThemeMode.LIGHT)) {
                InboxScreen(
                    rows = null, names = emptyMap(), isDefaultHandler = true, callbacks = InboxCallbacks(),
                    now = Fixtures.NOW, loadFailed = true, onRetryLoad = { retries++ },
                )
            }
        }
        rule.onNodeWithText("Couldn't load your messages").assertIsDisplayed()
        rule.onNodeWithText("Opening your messages", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Retry").performClick()
        assertEquals(1, retries)
    }

    @Test fun `an empty inbox does not show the load error`() {
        rule.setContent {
            InboxTheme(ThemeSettings(mode = ThemeMode.LIGHT)) {
                InboxScreen(rows = emptyList(), names = emptyMap(), isDefaultHandler = true, callbacks = InboxCallbacks(), now = Fixtures.NOW)
            }
        }
        rule.onNodeWithText("Couldn't load your messages").assertDoesNotExist()
    }
}
