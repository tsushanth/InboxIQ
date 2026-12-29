package com.inboxiq.app.rating

import com.inboxiq.app.firstrun.FunnelStep
import com.inboxiq.app.firstrun.updateEventStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Play's in-app update dialog in offline mode: no flag fetch, no What's new card, calm moment = confirmed send, home = inbox. */
class InAppUpdateWiringTest {
    private fun src(path: String) = java.io.File(path).readText()

    @Test fun `offline mode, events stay on the phone`() {
        val app = src("src/main/java/com/inboxiq/app/InboxIqApp.kt")
        assertTrue(app.contains("remoteFlag = false"))
        assertTrue(app.contains("whatsNew = false"))
        assertTrue(!app.contains("flagUrl"))
    }

    @Test fun `calm moment is the confirmed send, home is the inbox, leaving the inbox cancels`() {
        val moment = src("src/main/java/com/inboxiq/app/rating/ReplyMoment.kt")
        assertTrue(moment.indexOf("Enjoy.recordSuccess") < moment.indexOf("InAppUpdate.noteCalmMoment()"))
        val main = src("src/main/java/com/inboxiq/app/ui/MainActivity.kt")
        assertTrue(main.indexOf("ReplyMoment.onCalmScreen(this@MainActivity)") < main.indexOf("InAppUpdate.onHomeResumed(this@MainActivity)"))
        assertTrue(main.contains("onDispose { com.kreativekoala.update.InAppUpdate.onHomeLeft() }"))
    }

    @Test fun `update events map to local funnel steps`() {
        assertEquals(FunnelStep.UPDATE_PROMPT_SHOWN, updateEventStep("update_prompt_shown"))
        assertEquals(FunnelStep.UPDATE_ACCEPTED, updateEventStep("update_accepted"))
        assertEquals(FunnelStep.UPDATE_DISMISSED, updateEventStep("update_dismissed"))
        assertEquals(FunnelStep.UPDATE_INSTALLED, updateEventStep("update_installed"))
        assertNull(updateEventStep("whats_new_shown"))
    }
}
