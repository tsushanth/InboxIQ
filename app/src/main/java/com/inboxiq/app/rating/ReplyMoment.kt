package com.inboxiq.app.rating

import android.app.Activity
import android.content.Context
import android.util.Log
import com.kreativekoala.ratingkit.RatingKit

/**
 * The rating moment: a text or picture the user wrote that the carrier CONFIRMED as sent (SmsSentReceiver /
 * MmsStatusReceiver result OK). Auto-replies do not count. The moment is persisted by RatingKit.recordSuccess (it survives
 * the process dying), and the Play review card is offered on the next calm screen (the inbox) through askIfPending.
 *
 * The same moment is a success for "Enjoying InboxIQ?" (RatingKit-Android :enjoy). The library owns its eligibility, with no
 * app-side override: only in a session where a success was recorded, from the first one, at most once per session, 14 days
 * after Yes, 3 after No, next session after a dismissal. It is offered on the inbox after the review card had its turn and
 * never in a session where the card was requested; its answer never decides whether the card shows.
 *
 * InboxIQ has no INTERNET permission, so nothing here is measured or sent anywhere; there is one local log line per moment.
 */
object ReplyMoment {
    private const val TAG = "InboxIQRating"
    private const val PREFS = "inboxiq_rating"
    private const val K_LAST_MESSAGE_ID = "last_moment_message_id"

    /** A multipart text calls back once per part: one confirmed message is one moment. */
    internal fun isNewMoment(lastMessageId: Long, messageId: Long): Boolean = messageId > 0 && messageId != lastMessageId

    /** Called from the send-result receivers when the carrier accepted message [messageId]. Any thread. */
    fun onConfirmedSend(context: Context, messageId: Long) {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        synchronized(this) {
            if (!isNewMoment(p.getLong(K_LAST_MESSAGE_ID, 0L), messageId)) return
            p.edit().putLong(K_LAST_MESSAGE_ID, messageId).commit()
        }
        RatingKit.recordSuccess(context)
        com.kreativekoala.enjoy.Enjoy.recordSuccess(context, action = "message_sent")
        // Also the calm moment for Play's in-app update dialog: it only marks it; the next inbox visit may use it.
        com.kreativekoala.update.InAppUpdate.noteCalmMoment()
        Log.d(TAG, "rating moment: confirmed send $messageId")
    }

    /** The inbox is visible and calm: offer the review card if a confirmed send is waiting. Main thread. */
    fun onCalmScreen(activity: Activity) {
        RatingKit.askIfPending(activity)
    }
}
