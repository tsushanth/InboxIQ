package com.inboxiq.app.feedback

import android.content.Intent
import com.kreativekoala.usersignal.Answer
import com.kreativekoala.usersignal.FieldMode
import com.kreativekoala.usersignal.FormFamily
import com.kreativekoala.usersignal.Origin
import com.kreativekoala.usersignal.Payload
import com.kreativekoala.usersignal.PromptContext
import com.kreativekoala.usersignal.PromptResult
import com.kreativekoala.usersignal.SignalStores
import com.kreativekoala.usersignal.Transport
import com.kreativekoala.usersignal.TransportResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Needs the real UserSignalKit module (the usersignal stub never grants a question). */
@RunWith(RobolectricTestRunner::class)
class ExitFeedbackTest {
    private class Capture : Transport {
        val sent = ArrayList<Payload>()
        override val enabled = true
        override fun send(payload: Payload): TransportResult { sent.add(payload); return TransportResult.Success }
    }

    @Test fun configIsValidAndSendsNoIdNoTextNoContext() {
        val c = ExitFeedback.config()
        assertEquals(emptyList<String>(), c.errors)
        assertEquals("inboxiq", c.app)
        assertFalse(c.sendSigId)
        assertFalse(c.noteAllowed)
        assertTrue(c.ctxKeys.isEmpty())
        val form = c.forms.single()
        assertEquals(ExitFeedback.FORM_SETTINGS, form.id)
        assertEquals(FormFamily.EXIT, form.family)
        assertEquals(setOf(ExitFeedback.TRIGGER_SETTINGS), form.triggers)
        assertEquals(FieldMode.OFF, form.note)
        assertEquals(ExitFeedback.NOT_WORKING_REASONS.map { it.id }, form.questions.single().options.map { it.id })
    }

    @Test fun settingsRowOpensEvenAfterDontAskAgainAndAnswersBecomeADraftText() {
        val t = Capture()
        val s = ExitFeedback.create(SignalStores.inMemory(), t)
        s.onSessionStart()
        val r = s.requestPrompt(ExitFeedback.TRIGGER_SETTINGS, Origin.USER_REQUESTED, FormFamily.EXIT, PromptContext())
        assertTrue(r is PromptResult.Granted)
        (r as PromptResult.Granted).handle.dontAskAgain()
        val again = s.requestPrompt(ExitFeedback.TRIGGER_SETTINGS, Origin.USER_REQUESTED, FormFamily.EXIT, PromptContext())
        assertTrue(again is PromptResult.Granted)
        (again as PromptResult.Granted).handle.answer(Answer(chips = listOf("sorting")))
        s.flush()
        val answer = t.sent.filterIsInstance<Payload.AnswerPayload>().single().submission
        assertEquals(ExitFeedback.FORM_SETTINGS, answer.formId)
        assertEquals(listOf("sorting"), answer.chips)
        assertNull(answer.sigId)
        assertNull(answer.note)
    }

    @Test fun dismissedQuestionStillOpensFromTheRow() {
        val s = ExitFeedback.create(SignalStores.inMemory(), Capture())
        s.onSessionStart()
        (s.requestPrompt(ExitFeedback.TRIGGER_SETTINGS, Origin.USER_REQUESTED, FormFamily.EXIT, PromptContext()) as PromptResult.Granted).handle.dismiss()
        assertTrue(s.requestPrompt(ExitFeedback.TRIGGER_SETTINGS, Origin.USER_REQUESTED, FormFamily.EXIT, PromptContext()) is PromptResult.Granted)
    }

    @Test fun emailTextAndDraftIntent() {
        val text = ExitFeedback.emailText(ExitFeedback.FORM_SETTINGS, listOf("sending"), "0.6.11")!!
        assertEquals("What is not working for you?\nSending or receiving texts\n\n--\nInboxIQ 0.6.11", text)
        assertNull(ExitFeedback.emailText(ExitFeedback.FORM_SETTINGS, emptyList(), "1"))
        assertNull(ExitFeedback.emailText("nope", listOf("sending"), "1"))
        val i = ExitFeedback.draftIntent(text)
        assertEquals(Intent.ACTION_SENDTO, i.action)
        // Gmail reads only the URI on ACTION_SENDTO: the subject and the answer must be in it, encoded.
        assertEquals(
            "mailto:support@kreativekoala.llc?subject=InboxIQ%20feedback&body=" +
                "What%20is%20not%20working%20for%20you%3F%0ASending%20or%20receiving%20texts%0A%0A--%0AInboxIQ%200.6.11",
            i.dataString,
        )
        assertEquals("support@kreativekoala.llc", i.data!!.schemeSpecificPart.substringBefore('?'))
        assertEquals(text, i.getStringExtra(Intent.EXTRA_TEXT))
        assertEquals(ExitFeedback.SUBJECT, i.getStringExtra(Intent.EXTRA_SUBJECT))
        val plain = ExitFeedback.draftIntent(null)
        assertEquals("mailto:support@kreativekoala.llc?subject=InboxIQ%20feedback", plain.dataString)
        assertNull(plain.getStringExtra(Intent.EXTRA_TEXT))
        assertEquals("0.6.11+debug", ExitFeedback.versionLabel("0.6.11", true))
        assertEquals("0.6.11", ExitFeedback.versionLabel("0.6.11", false))
    }
}
