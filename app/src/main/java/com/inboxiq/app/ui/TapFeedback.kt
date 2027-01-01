package com.inboxiq.app.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.core.app.ActivityCompat
import com.inboxiq.app.R

/**
 * One place for "a tap must never silently do nothing" (owner rule 2026-12-29): a guarded startActivity, the app-settings
 * routes used after a permanent permission denial, and a toast that shows above dialogs and sheets.
 *
 * InboxIQ has no network failure reporter (no INTERNET permission, and CrashReports is for real crashes only: recording a
 * handled case there would show the "closed unexpectedly" prompt), so unexpected cases are logged by class name only.
 */
object TapFeedback {
    private const val TAG = "TapFeedback"
    private const val PREFS = "tap_feedback"

    fun toast(context: Context, @StringRes res: Int, vararg args: Any) {
        runCatching { Toast.makeText(context, context.getString(res, *args), Toast.LENGTH_LONG).show() }
    }

    /** Starts [intent]; on any failure (no app for it, a locked-down profile) shows [failRes] and returns false. */
    fun startActivity(context: Context, intent: Intent, @StringRes failRes: Int): Boolean = try {
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        true
    } catch (e: Exception) {
        report("startActivity ${intent.action}", e)
        toast(context, failRes)
        false
    }

    /** The app's own page in Android Settings (permissions live there). */
    fun appSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))

    /** The app's notification settings, falling back to its app page on phones that lack the direct screen. */
    fun openNotificationSettings(context: Context, @StringRes failRes: Int): Boolean {
        val direct = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        return try {
            if (context !is Activity) direct.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(direct)
            true
        } catch (e: Exception) {
            startActivity(context, appSettingsIntent(context), failRes)
        }
    }

    fun findActivity(context: Context): Activity? {
        var c: Context? = context
        while (c is ContextWrapper) {
            if (c is Activity) return c
            c = c.baseContext
        }
        return null
    }

    /** Remember that the app has asked for [permission] at least once (the system never says so itself). */
    fun noteAsked(context: Context, permission: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("asked_$permission", true).apply()
    }

    /**
     * True when asking again would do nothing: we asked before, it is still denied, and Android no longer wants a
     * rationale (the user chose "Don't allow" twice or "Don't ask again"). The only way forward is the app's settings page.
     */
    fun permanentlyDenied(context: Context, permission: String): Boolean {
        val asked = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("asked_$permission", false)
        val activity = findActivity(context) ?: return false
        return permanentlyDenied(asked, ActivityCompat.shouldShowRequestPermissionRationale(activity, permission))
    }

    /**
     * A tap that needs [permission]: asks through [ask], or, once Android no longer shows the dialog, shows [settingsMessage]
     * and opens the app's settings page (asking again would do nothing, every time). Returns true when it asked.
     */
    fun askOrOpenSettings(context: Context, permission: String, @StringRes settingsMessage: Int, ask: () -> Unit): Boolean =
        if (permanentlyDenied(context, permission)) {
            toast(context, settingsMessage)
            startActivity(context, appSettingsIntent(context), R.string.tap_no_settings)
            false
        } else {
            noteAsked(context, permission)
            ask()
            true
        }

    /** Pure form of [permanentlyDenied], for tests. */
    fun permanentlyDenied(askedBefore: Boolean, showRationale: Boolean): Boolean = askedBefore && !showRationale

    fun report(where: String, e: Throwable) {
        runCatching { Log.w(TAG, "$where failed: ${e.javaClass.name}") }
    }
}
