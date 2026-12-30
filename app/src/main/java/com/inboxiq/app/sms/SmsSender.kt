package com.inboxiq.app.sms

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.telephony.SmsManager
import com.inboxiq.app.data.AppDatabase
import com.inboxiq.app.data.MessageEntity
import com.inboxiq.app.data.MessageLabel
import com.inboxiq.app.data.SendStatus

/** Outgoing-message path: persists the message, then hands off to SmsManager. */
object SmsSender {

    const val EXTRA_MESSAGE_ID = "message_id"
    const val EXTRA_PROVIDER_URI = "provider_uri"
    /** True when the user wrote this text (not an auto-reply): a confirmed send is the rating moment. */
    const val EXTRA_COUNTS_AS_REPLY = "counts_as_reply"

    /** A stored outgoing row that has not been handed to the radio yet. */
    internal data class Prepared(val id: Long, val address: String, val body: String, val timestamp: Long)

    /** Returns the id of the stored outgoing row (<= 0 when the insert was ignored). */
    suspend fun send(context: Context, rawAddress: String, body: String, countsAsReply: Boolean = true): Long =
        transmit(context, prepare(context, rawAddress, body), countsAsReply)

    /**
     * Step 1: persist the outgoing row as PENDING. Split from [transmit] so a scheduled send can claim its queue row
     * and record the outgoing message in one database transaction: if the process dies in between, the message is
     * either still queued or visible in the thread, never silently gone.
     */
    internal suspend fun prepare(context: Context, rawAddress: String, body: String): Prepared {
        val dao = AppDatabase.get(context).messageDao()
        // Same normalisation the history import applies, so the row we store and the provider row it
        // later re-reads share one (address, timestamp, body) key. Idempotent on already-normal numbers.
        val address = PhoneNumberNormalizer.normalize(context, rawAddress)
        val (id, timestamp) = insertUnique(
            dao,
            MessageEntity(
                threadId = 0,
                address = address,
                body = body,
                timestamp = System.currentTimeMillis(),
                isIncoming = false,
                label = MessageLabel.PERSONAL, // outgoing messages skip the triage pipeline
                sendStatus = SendStatus.PENDING,
            ),
        )
        return Prepared(id, address, body, timestamp)
    }

    /**
     * Inserts an outgoing row. Our rows are unique on (address, timestamp, body), so a second identical text in
     * the same millisecond (a scheduled send landing with a typed one, a double tap) would be ignored: the SMS
     * would still go out but never show in the thread. Move to the next free millisecond instead; the provider
     * row is written with the same stamp, so the import still recognises both as one.
     */
    internal suspend fun insertUnique(dao: com.inboxiq.app.data.MessageDao, message: MessageEntity): Pair<Long, Long> {
        var m = message
        repeat(MAX_TIMESTAMP_BUMPS) {
            val id = dao.insert(m)
            if (id != -1L) return id to m.timestamp
            m = m.copy(timestamp = m.timestamp + 1)
        }
        return dao.insert(m) to m.timestamp
    }

    private const val MAX_TIMESTAMP_BUMPS = 50

    /** Hands one text to SmsManager, on the SIM the conversation is on (dual-SIM; null keeps the phone's default SIM). */
    private suspend fun handToRadio(context: Context, address: String, body: String, pendingIntent: PendingIntent) {
        val smsManager = SendSubscription.manager(context, SendSubscription.forAddress(context, address))
        val parts = smsManager.divideMessage(body)
        if (parts.size > 1) {
            val sentIntents = ArrayList<PendingIntent>().apply { repeat(parts.size) { add(pendingIntent) } }
            smsManager.sendMultipartTextMessage(address, null, parts, sentIntents, null)
        } else {
            smsManager.sendTextMessage(address, null, body, pendingIntent, null)
        }
    }

    /** Test seam for the radio hand-off (Robolectric has no working SmsManager). Production: [handToRadio]. */
    @androidx.annotation.VisibleForTesting
    internal var radio: suspend (Context, String, String, PendingIntent) -> Unit = ::handToRadio

    /** What [resend] did. */
    enum class ResendResult {
        /** Handed to the radio again; the row is PENDING until the carrier answers (SmsSentReceiver: SENT or FAILED). */
        SENDING,
        /** The row is not FAILED any more (a resend is already out, or it went through): nothing sent. */
        NOT_FAILED,
        /** No such message (deleted meanwhile), or it is not a plain outgoing text. */
        GONE,
    }

    /**
     * Retry now on a failed plain text: sends the same row again through [transmit], so the bubble goes Failed -> Sending
     * -> Sent/Failed in place (no second bubble). [MessageDao.claimFailedForResend] is the double-send guard. The caller
     * checks the default-SMS role and the SIM first. A hand-off the radio refuses throws, as in [send], with the row FAILED.
     */
    suspend fun resend(context: Context, id: Long): ResendResult {
        val dao = AppDatabase.get(context).messageDao()
        val m = dao.getById(id) ?: return ResendResult.GONE
        if (m.isIncoming || m.imagePartUri != null) return ResendResult.GONE
        if (dao.claimFailedForResend(id) != 1) return ResendResult.NOT_FAILED
        // countsAsReply = false: a send that needed a retry is not a calm moment to ask for a rating.
        transmit(context, Prepared(id, m.address, m.body, m.timestamp), countsAsReply = false, resend = true)
        return ResendResult.SENDING
    }

    /** Step 2: hand a [prepare]d row to the radio. [resend] = the row was sent before and failed (see [resend]). */
    internal suspend fun transmit(context: Context, p: Prepared, countsAsReply: Boolean = true, resend: Boolean = false): Long {
        val (id, address, body, timestamp) = p
        val dao = AppDatabase.get(context).messageDao()
        val sync = OutgoingSmsSync.create(context)
        // A default SMS app owns the provider's outbox -> sent transition. Failure is queued, never fatal.
        val providerUri = when {
            id <= 0 -> null
            resend -> sync.beginResend(id, address, body, timestamp)
            else -> sync.begin(id, address, body, timestamp)
        }

        val sentIntent = Intent(context, SmsSentReceiver::class.java).apply {
            putExtra(EXTRA_MESSAGE_ID, id)
            putExtra(EXTRA_COUNTS_AS_REPLY, countsAsReply)
            providerUri?.let { putExtra(EXTRA_PROVIDER_URI, it) }
        }
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            id.toInt(),
            sentIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        try {
            radio(context, address, body, pendingIntent)
        } catch (e: Exception) {
            // Handing off to the radio failed outright: no result broadcast will ever come, so settle the
            // row (ours and the provider's outbox copy) as failed instead of leaving it pending forever.
            if (id > 0) {
                dao.updateSendStatus(id, SendStatus.FAILED)
                sync.finish(id, providerUri, ok = false, errorCode = SmsManager.RESULT_ERROR_GENERIC_FAILURE)
            }
            throw e
        }
        return id
    }
}
