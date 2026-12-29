package com.inboxiq.app

import android.app.Application
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.inboxiq.app.worker.AutoHealWorker
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

class InboxIqApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Redacted local crash log; sent only if the user chooses to email it (see CrashReports). First, so a crash in the
        // rest of start-up is caught too.
        com.inboxiq.app.crash.CrashReports.install(this)

        // Once a day, retries any MMS sends still stuck after both local
        // strategies failed (see AutoHealWorker) — purely local, recovers
        // transient failures like a brief loss of signal.
        val autoHeal = PeriodicWorkRequestBuilder<AutoHealWorker>(1, TimeUnit.DAYS).build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            "auto_heal_mms",
            ExistingPeriodicWorkPolicy.KEEP,
            autoHeal,
        )

        // An announced MMS whose download failed (no data at that moment, a carrier hiccup) must not stay a
        // placeholder forever: look for undownloaded ones on every start, and every few hours when online.
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            runCatching {
                if (com.inboxiq.app.sms.DefaultSmsRole.isDefault(this@InboxIqApp)) com.inboxiq.app.sms.MmsDownloadScheduler.healPending(this@InboxIqApp)
            }
        }
        com.inboxiq.app.sms.MmsDownloadScheduler.ensurePeriodic(this)

        // Drops automatic retries queued by builds that could mark a delivered picture message as failed (once).
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            runCatching { com.inboxiq.app.sms.LegacyAutoHeal.clearOnce(this@InboxIqApp) }
        }

        // Writes to the Android SMS provider that failed earlier (see ProviderWrites): retry them.
        com.inboxiq.app.sms.ProviderWriteScheduler.enqueueIfPending(this)

        // Every notification channel exists from the first start, so Android's notification settings list them all
        // (creating one again is a no-op that keeps the user's choices).
        com.inboxiq.app.sms.MessageNotifier.ensureAllChannels(this)

        // After an upgrade that changed the classifier, re-sort old conversations once (see ClassifyMessagesWorker.PIPELINE_VERSION).
        com.inboxiq.app.worker.ClassifyMessagesWorker.enqueueIfRefreshPending(this)

        // Rating moment = a confirmed send (rating/ReplyMoment.kt). 1 moment, from day 1.
        com.kreativekoala.ratingkit.RatingKit.init(
            this,
            appId = "inboxiq",
            config = com.kreativekoala.ratingkit.RatingPolicy.Config(minMoments = 1, minDaysSinceFirstOpen = 1),
        )
        // "Enjoying InboxIQ?" No shows five one-tap reasons, an optional "What happened?" box and Send (RatingKit-Android :enjoy).
        // The app has no INTERNET permission: Send opens the person's own mail app with the reasons and text in the draft's
        // subject and body (mailto: URI, EmailSink); nothing is sent by us. The picked reasons are kept on the phone at the tap.
        com.kreativekoala.enjoy.Enjoy.init(
            this,
            com.kreativekoala.enjoy.Enjoy.Config(appName = "InboxIQ", sink = com.kreativekoala.enjoy.EmailSink(com.inboxiq.app.crash.CrashReports.SUPPORT_EMAIL)),
        )
        // Google Play's own in-app update dialog (RatingKit-Android :update), offline mode (owner Yes 2026-12-29): no flag
        // fetch, no What's new card, no network call from the module (Play's API talks to the Play Store app), no permission.
        // Always on, with the module's quiet-moment rules: after a confirmed send (ReplyMoment), back on the inbox.
        // Events go to the local FunnelLog (debug builds only, never leaves the phone) and logcat.
        com.kreativekoala.update.InAppUpdate.init(
            this,
            com.kreativekoala.update.InAppUpdate.Config(
                remoteFlag = false,
                whatsNew = false,
                analytics = { name, params ->
                    android.util.Log.i("UpdateEvents", "$name $params")
                    com.inboxiq.app.firstrun.updateEventStep(name)?.let { com.inboxiq.app.firstrun.FunnelLog(this).record(it) }
                },
            ),
        )
        com.inboxiq.app.feature.RelayFeatures.instance.onAppStart(this)
    }
}

