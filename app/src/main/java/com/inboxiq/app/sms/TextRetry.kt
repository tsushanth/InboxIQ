package com.inboxiq.app.sms

import android.content.Context
import android.os.Build
import android.telephony.TelephonyManager

/**
 * Retry now on a failed plain text (unresponsive-tap audit 2026-12-29): resend it when InboxIQ can send at all, otherwise
 * keep explaining how to send it again (Copy text). Only a default SMS app may send, and nothing goes out without a SIM.
 */
object TextRetry {
    enum class Action { RESEND, EXPLAIN }

    fun decide(isDefaultSmsApp: Boolean, simReady: Boolean): Action =
        if (isDefaultSmsApp && simReady) Action.RESEND else Action.EXPLAIN

    /** True when any SIM slot is ready. Needs no permission. If the phone will not say, assume yes and let the radio answer. */
    fun simReady(context: Context): Boolean = try {
        val tm = context.getSystemService(TelephonyManager::class.java)
        when {
            tm == null -> true
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O -> {
                @Suppress("DEPRECATION") val slots = tm.phoneCount.coerceAtLeast(1)
                (0 until slots).any { tm.getSimState(it) == TelephonyManager.SIM_STATE_READY }
            }
            else -> tm.simState == TelephonyManager.SIM_STATE_READY
        }
    } catch (_: Exception) { true }
}
