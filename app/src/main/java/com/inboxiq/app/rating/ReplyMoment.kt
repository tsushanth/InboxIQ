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
 * "Enjoying InboxIQ?" never comes before the review card: it is allowed only once the card has been asked on this install.
 *
 * InboxIQ has no INTERNET permission, so nothing here is measured or sent anywhere; there is one local log line per moment.
 */
object ReplyMoment {
    private const val TAG = "InboxIQRating"
    private const val PREFS = "inboxiq_rating"
    private const val K_LAST_MESSAGE_ID = "last_moment_message_id"
    private const val K_CARD_ASKED = "card_asked"
    // RatingKit's own store: an install asked by an earlier version already counts as "card asked".
    private const val RATINGKIT_PREFS = "ratingkit_prefs"
    private const val RATINGKIT_ATTEMPTS = "attempts"

    /** A multipart text calls back once per part: one confirmed message is one moment. */
    internal fun isNewMoment(lastMessageId: Long, messageId: Long): Boolean = messageId > 0 && messageId != lastMessageId

    /** Enjoy may show only after the review card was asked at least once on this install. */
    internal fun enjoyAllowed(cardAsked: Boolean, ratingKitAttempts: Int): Boolean = cardAsked || ratingKitAttempts > 0

    /** Called from the send-result receivers when the carrier accepted message [messageId]. Any thread. */
    fun onConfirmedSend(context: Context, messageId: Long) {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        synchronized(this) {
            if (!isNewMoment(p.getLong(K_LAST_MESSAGE_ID, 0L), messageId)) return
            p.edit().putLong(K_LAST_MESSAGE_ID, messageId).commit()
        }
        RatingKit.recordSuccess(context)
        com.kreativekoala.enjoy.Enjoy.recordSuccess(context)
        Log.d(TAG, "rating moment: confirmed send $messageId")
    }

    /** The inbox is visible and calm: offer the review card if a confirmed send is waiting. Main thread. */
    fun onCalmScreen(activity: Activity) {
        RatingKit.askIfPending(activity)
        if (RatingKit.askedThisSession()) {
            activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(K_CARD_ASKED, true).apply()
        }
    }

    fun enjoyAllowed(context: Context): Boolean {
        val asked = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(K_CARD_ASKED, false)
        val attempts = context.getSharedPreferences(RATINGKIT_PREFS, Context.MODE_PRIVATE).getInt(RATINGKIT_ATTEMPTS, 0)
        return enjoyAllowed(asked, attempts)
    }
}
