package com.inboxiq.app.sms

import android.content.Context

/**
 * Settings > "Message notifications" (owner 2026-12-25). Off = no notification for incoming texts; every message is still
 * received and saved. Delivery-fix notices and Android's own per-channel settings are not affected. On by default.
 */
object NotificationPreferences {
    private const val PREFS = "inboxiq_prefs"
    private const val KEY = "message_notifications_on"

    fun messagesOn(context: Context): Boolean = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, true)

    fun setMessagesOn(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, on).apply()
    }

    /** Pure rule: post for an incoming text only when the switch is on and the conversation is not muted. */
    fun shouldNotify(switchOn: Boolean, muted: Boolean): Boolean = switchOn && !muted
}
