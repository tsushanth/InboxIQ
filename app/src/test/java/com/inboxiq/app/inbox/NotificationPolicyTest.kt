package com.inboxiq.app.inbox

import com.inboxiq.app.data.MessageLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationPolicyTest {
    private val t = 1_000_000L

    @Test fun `every label has its own channel except spam and scam which share a silent one`() {
        val channels = MessageLabel.entries.map { NotificationPolicy.channelFor(it) }
        assertEquals(MessageChannel.JUNK, NotificationPolicy.channelFor(MessageLabel.SCAM))
        assertEquals(MessageChannel.JUNK, NotificationPolicy.channelFor(MessageLabel.SPAM))
        assertEquals(7, channels.toSet().size)
        assertTrue(MessageChannel.JUNK.importance <= 2 && MessageChannel.PROMO.importance <= 2)
        assertEquals("incoming_messages", MessageChannel.GENERAL.id) // existing users keep their settings for this channel
    }

    @Test fun `muted thread does not notify`() {
        assertFalse(NotificationPolicy.plan(MessageLabel.PERSONAL, "hi", t, t, muted = true).notify)
        assertTrue(NotificationPolicy.plan(MessageLabel.PERSONAL, "hi", t, t, muted = false).notify)
    }

    @Test fun `personal and work can be replied to inline but codes promos and junk cannot`() {
        assertTrue(NotificationPolicy.plan(MessageLabel.PERSONAL, "lunch?", t, t, false).canReply)
        assertTrue(NotificationPolicy.plan(MessageLabel.WORK, "ok?", t, t, false).canReply)
        listOf(MessageLabel.OTP_2FA, MessageLabel.PROMO, MessageLabel.SPAM, MessageLabel.SCAM).forEach {
            assertFalse("$it", NotificationPolicy.plan(it, "x", t, t, false).canReply)
        }
    }

    @Test fun `live code is offered, expired code is not`() {
        val fresh = NotificationPolicy.plan(MessageLabel.OTP_2FA, "Your code is 482913", t, t + 60_000, false)
        assertEquals("482913", fresh.code)
        assertEquals(MessageChannel.CODES, fresh.channel)
        val stale = NotificationPolicy.plan(MessageLabel.OTP_2FA, "Your code is 482913", t, t + 11 * 60_000, false)
        assertNull(stale.code)
    }

    @Test fun `code notification times out when the code expires`() {
        val p = NotificationPolicy.plan(MessageLabel.OTP_2FA, "Your code is 482913, valid for 5 minutes", t, t + 60_000, false)
        assertEquals(t + 5 * 60_000, p.codeExpiresAt)
        assertEquals(4 * 60_000L, p.timeoutAfter(t + 60_000))
        assertEquals("never shorter than the minimum", NotificationPlan.MIN_CODE_TIMEOUT_MS, p.timeoutAfter(t + 5 * 60_000 - 1))
        val personal = NotificationPolicy.plan(MessageLabel.PERSONAL, "lunch?", t, t, false)
        assertNull(personal.codeExpiresAt); assertNull(personal.timeoutAfter(t))
        assertNull(NotificationPolicy.plan(MessageLabel.OTP_2FA, "Your code is 482913", t, t + 11 * 60_000, false).codeExpiresAt)
    }

    @Test fun `an unsorted message that is clearly a code still gets the codes treatment`() {
        val p = NotificationPolicy.plan(MessageLabel.UNLABELED, "Your verification code is 482913", t, t, false)
        assertEquals(MessageChannel.CODES, p.channel); assertEquals("482913", p.code)
    }

    @Test fun `plain numbers in personal texts never become copy actions`() {
        assertNull(NotificationPolicy.plan(MessageLabel.PERSONAL, "my code is 482913", t, t, false).code)
    }

    @Test fun `transactions have their own channel with sound but no heads-up pop-up, and no inline reply`() {
        assertEquals(MessageChannel.TRANSACTIONS, NotificationPolicy.channelFor(MessageLabel.TRANSACTION))
        assertEquals("msg_transactions", MessageChannel.TRANSACTIONS.id)
        assertEquals(3, MessageChannel.TRANSACTIONS.importance)
        assertTrue(MessageChannel.TRANSACTIONS.importance > MessageChannel.PROMO.importance && MessageChannel.TRANSACTIONS.importance < MessageChannel.PERSONAL.importance)
        val plan = NotificationPolicy.plan(MessageLabel.TRANSACTION, "Rs 640.00 debited from A/c XX0042. Never share OTP, PIN or CVV with anyone.", t, t, muted = false)
        assertTrue(plan.notify); assertEquals(false, plan.canReply); assertEquals(null, plan.code)
        assertEquals("a muted conversation stays muted", false, NotificationPolicy.plan(MessageLabel.TRANSACTION, "x", t, t, muted = true).notify)
    }

    @Test fun `an unsorted bank alert that ends with never share OTP does not get a copy-code button`() {
        val plan = NotificationPolicy.plan(MessageLabel.UNLABELED, "Rs 5,000 debited from A/c XX0042. Avl Bal Rs 12,345. Never share OTP or PIN.", t, t, muted = false)
        assertEquals(null, plan.code)
        assertEquals(MessageChannel.GENERAL, plan.channel)
    }
}
