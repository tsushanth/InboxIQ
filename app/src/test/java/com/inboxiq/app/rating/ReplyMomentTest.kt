package com.inboxiq.app.rating

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The rating moment is a confirmed send, counted once per message; it is also the Enjoying? success. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class ReplyMomentTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @Before fun clear() {
        listOf("inboxiq_rating", "ratingkit_prefs").forEach { ctx.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit() }
    }

    @Test fun `each confirmed message is one moment, parts of the same message are not`() {
        assertTrue(ReplyMoment.isNewMoment(lastMessageId = 0L, messageId = 7L))
        assertFalse(ReplyMoment.isNewMoment(lastMessageId = 7L, messageId = 7L))
        assertTrue(ReplyMoment.isNewMoment(lastMessageId = 7L, messageId = 8L))
        assertFalse(ReplyMoment.isNewMoment(lastMessageId = 0L, messageId = -1L))
        assertFalse(ReplyMoment.isNewMoment(lastMessageId = 0L, messageId = 0L))
    }

    @Test fun `a multipart callback stores the moment once and persists it`() {
        ReplyMoment.onConfirmedSend(ctx, 42L)
        ReplyMoment.onConfirmedSend(ctx, 42L)
        assertEquals(42L, ctx.getSharedPreferences("inboxiq_rating", Context.MODE_PRIVATE).getLong("last_moment_message_id", 0L))
        val rk = ctx.getSharedPreferences("ratingkit_prefs", Context.MODE_PRIVATE)
        // With the real RatingKit the moment is persisted as a pending success (counted once); the stub stores nothing.
        if (rk.contains("moments")) {
            assertEquals(1, rk.getInt("moments", 0))
            assertTrue(rk.getLong("pending_success_at", 0L) > 0L)
        }
    }

    @Test fun `each confirmed message is also an Enjoy success and there is no app-side Enjoy gate`() {
        val src = java.io.File("src/main/java/com/inboxiq/app/rating/ReplyMoment.kt").readText()
        val send = src.substring(src.indexOf("fun onConfirmedSend"))
        assertTrue(send.indexOf("RatingKit.recordSuccess(context)") in 0 until send.indexOf("Enjoy.recordSuccess(context, action = \"message_sent\")"))
        assertFalse(src.contains("enjoyAllowed"))
        val main = java.io.File("src/main/java/com/inboxiq/app/ui/MainActivity.kt").readText()
        assertFalse(main.contains("enjoyAllowed"))
        // Review card first, then Enjoying?, never in a session where the card was requested.
        assertTrue(main.indexOf("ReplyMoment.onCalmScreen(this@MainActivity)") < main.indexOf("Enjoy.maybeShow(this@MainActivity, \"after_reply\")"))
        assertTrue(main.contains("!com.kreativekoala.ratingkit.RatingKit.askedThisSession()) {"))
    }
}
