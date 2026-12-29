package com.inboxiq.app.firstrun

import android.content.Context
import android.content.SharedPreferences

/** The steps between "installed" and "trusts it as the default SMS app". */
enum class FunnelStep(val label: String) {
    ONBOARDING_SHOWN("Intro screen shown"),
    ROLE_REQUESTED("Tapped Choose as default"),
    ROLE_DECLINED("Android dialog closed without switching"),
    ROLE_GRANTED("Became the default SMS app"),
    IMPORT_STARTED("History copy started"),
    IMPORT_FINISHED("History copy finished"),
    FIRST_LOOK_SHOWN("First-look card shown"),
    FIRST_LOOK_DISMISSED("First-look card dismissed"),
    NOTIFICATIONS_CARD_SHOWN("Notifications-off card shown"),
    NOTIFICATIONS_ON("Notifications turned on"),
    SWITCH_BACK_OPENED("Opened Android default apps settings"),
    // Notification events (owner 2026-12-25: notif_shown / notif_opened / notif_permission). Same local-only log: the core app
    // has no INTERNET permission, so these never leave the phone, and release builds record nothing (see FunnelLog).
    NOTIF_SHOWN("Notification shown"), // i18n-ok: debug-only setup log label
    NOTIF_OPENED("Notification opened"), // i18n-ok: debug-only setup log label
    NOTIF_PERMISSION_GRANTED("Notification permission allowed"), // i18n-ok: debug-only setup log label
    NOTIF_PERMISSION_DENIED("Notification permission refused"), // i18n-ok: debug-only setup log label
    NOTIF_SETTING_ON("Message notifications switched on"), // i18n-ok: debug-only setup log label
    NOTIF_SETTING_OFF("Message notifications switched off"), // i18n-ok: debug-only setup log label
    // Google Play's in-app update dialog (RatingKit-Android :update, offline mode; see InboxIqApp). Same local-only log.
    UPDATE_PROMPT_SHOWN("Play update dialog shown"), // i18n-ok: debug-only setup log label
    UPDATE_ACCEPTED("Play update accepted"), // i18n-ok: debug-only setup log label
    UPDATE_DISMISSED("Play update dismissed"), // i18n-ok: debug-only setup log label
    UPDATE_INSTALLED("Play update installed"), // i18n-ok: debug-only setup log label
}

/** InAppUpdate event name -> local funnel step; null for names the offline mode never sends. */
fun updateEventStep(name: String): FunnelStep? = when (name) {
    "update_prompt_shown" -> FunnelStep.UPDATE_PROMPT_SHOWN
    "update_accepted" -> FunnelStep.UPDATE_ACCEPTED
    "update_dismissed" -> FunnelStep.UPDATE_DISMISSED
    "update_installed" -> FunnelStep.UPDATE_INSTALLED
    else -> null
}

/** Notification event hooks (notif_shown / notif_opened / notif_permission), recorded in the local [FunnelLog]. */
object NotifEvents {
    /** Extra on the tap intents of InboxIQ's own notifications; MainActivity counts it once and removes it. */
    const val EXTRA_FROM_NOTIFICATION = "com.inboxiq.app.EXTRA_FROM_NOTIFICATION"

    fun shown(context: Context) = FunnelLog(context).record(FunnelStep.NOTIF_SHOWN)

    fun permission(context: Context, granted: Boolean) =
        FunnelLog(context).record(permissionStep(granted))

    fun setting(context: Context, enabled: Boolean) =
        FunnelLog(context).record(if (enabled) FunnelStep.NOTIF_SETTING_ON else FunnelStep.NOTIF_SETTING_OFF)

    fun permissionStep(granted: Boolean) = if (granted) FunnelStep.NOTIF_PERMISSION_GRANTED else FunnelStep.NOTIF_PERMISSION_DENIED

    /** True (and recorded once) when [intent] is a tap on one of our notifications. */
    fun openedFrom(context: Context, intent: android.content.Intent?): Boolean {
        if (intent?.getBooleanExtra(EXTRA_FROM_NOTIFICATION, false) != true) return false
        intent.removeExtra(EXTRA_FROM_NOTIFICATION)
        FunnelLog(context).record(FunnelStep.NOTIF_OPENED)
        return true
    }
}

data class FunnelEntry(val step: FunnelStep, val count: Int, val firstAt: Long, val lastAt: Long)

/**
 * Local counters for the first-run funnel, for whoever is testing a build on their own phone. Step name,
 * how many times and when; never message content, numbers, names or anything about contacts. There is no
 * network code here and the core app has no INTERNET permission, so nothing can leave the phone.
 *
 * Recording is OFF in release builds ([enabled] defaults to BuildConfig.DEBUG): the release app keeps no
 * such log at all, which keeps its "no analytics" statement literally true. The viewer lives in debug
 * builds only (Settings, Setup log).
 */
class FunnelLog(
    private val prefs: SharedPreferences,
    private val enabled: Boolean = com.inboxiq.app.BuildConfig.DEBUG,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    constructor(context: Context) : this(context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE))

    val isEnabled: Boolean get() = enabled

    fun record(step: FunnelStep) {
        if (!enabled) return
        val now = clock()
        val k = step.name
        prefs.edit()
            .putInt("$k.n", prefs.getInt("$k.n", 0) + 1)
            .apply { if (!prefs.contains("$k.first")) putLong("$k.first", now) }
            .putLong("$k.last", now)
            .apply()
    }

    /** Every step in funnel order, including the ones never reached (count 0). */
    fun snapshot(): List<FunnelEntry> = FunnelStep.entries.map { s ->
        FunnelEntry(s, prefs.getInt("${s.name}.n", 0), prefs.getLong("${s.name}.first", 0), prefs.getLong("${s.name}.last", 0))
    }

    fun clear() { prefs.edit().clear().apply() }

    companion object { const val FILE = "inboxiq_funnel" }
}
