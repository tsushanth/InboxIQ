package com.inboxiq.app.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import androidx.compose.ui.res.stringResource
import com.inboxiq.app.BuildConfig
import com.inboxiq.app.R
import com.inboxiq.app.crash.CrashReports
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.inboxiq.app.classify.ClassifierTierPreference
import com.inboxiq.app.data.MessageLabel
import com.inboxiq.app.sms.DefaultSmsRole
import com.inboxiq.app.sms.MmsSender
import com.inboxiq.app.sms.ScheduledSend
import com.inboxiq.app.sms.SendPreferences
import com.inboxiq.app.sms.ImportStatusHolder
import com.inboxiq.app.sms.ImportTrigger
import com.inboxiq.app.sms.RoleWatcher
import com.inboxiq.app.firstrun.DefaultAppHelper
import com.inboxiq.app.firstrun.FirstLook
import com.inboxiq.app.firstrun.FirstRunPrefs
import com.inboxiq.app.firstrun.FunnelLog
import com.inboxiq.app.firstrun.FunnelStep
import com.inboxiq.app.firstrun.NotificationNudge
import com.inboxiq.app.autoreply.AutoReplyConfig
import com.inboxiq.app.autoreply.AutoReplyConfirmation
import com.inboxiq.app.autoreply.AutoReplyLogEntry
import com.inboxiq.app.autoreply.AutoReplyStore
import com.inboxiq.app.autoreply.AutoResponder
import com.inboxiq.app.ui.theme.InboxTheme
import com.inboxiq.app.ui.theme.ThemePreferences
import com.inboxiq.app.ui.theme.ThemeSettings
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {

    companion object {
        const val EXTRA_THREAD_ADDRESS = "com.inboxiq.app.EXTRA_THREAD_ADDRESS"
        private const val ROLE_POLL_MS = 3_000L
    }

    private val vm: InboxViewModel by viewModels()
    private var isDefault by mutableStateOf(false)
    private var theme by mutableStateOf(ThemeSettings())
    private var undoSeconds by mutableStateOf(0)
    /** Bumped on every resume, so the inbox re-offers a waiting review card after the app comes back to the front. */
    private var resumeTick by mutableStateOf(0)

    private val requestRole = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        refreshDefault()
        if (isDefault) {
            roleDeclined = false
            markOnboarded()
            if (vm.screen is Screen.Onboarding) vm.screen = Screen.Inbox
        } else {
            roleDeclined = true
            funnel.record(FunnelStep.ROLE_DECLINED)
            // After "Don't ask again" Android answers at once without showing anything, so the button looked dead.
            vm.say(getString(R.string.tap_role_not_granted), getString(R.string.ui_settings)) { openDefaultAppsSettings() }
        }
        roleWatcher.check(force = true)
    }

    private val requestNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        com.inboxiq.app.firstrun.NotifEvents.permission(this, granted)
        refreshNotifications()
    }

    private var onContactPicked: ((String?) -> Unit)? = null
    private val pickContact = registerForActivityResult(ActivityResultContracts.PickContact()) { uri ->
        if (uri == null) return@registerForActivityResult // the user backed out: nothing to say
        val number = try { resolvePickedContactNumber(this, uri) } catch (e: Exception) { TapFeedback.report("contact", e); null }
        if (number == null) TapFeedback.toast(this, R.string.tap_contact_no_number)
        else onContactPicked?.invoke(number)
    }

    private var onImagePicked: ((Uri?) -> Unit)? = null
    private val pickImage = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> onImagePicked?.invoke(uri) }

    private val createBackup = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri -> uri?.let(vm::exportTo) }
    private val openBackup = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::importFrom) }

    private fun addressFromIntent(intent: Intent?): String? {
        intent?.getStringExtra(EXTRA_THREAD_ADDRESS)?.let { return it }
        return intent?.data?.takeIf { it.scheme == "inboxiq" }?.lastPathSegment
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        com.inboxiq.app.firstrun.NotifEvents.openedFrom(this, intent)
        addressFromIntent(intent)?.let { vm.screen = Screen.Thread(it) }
    }

    private var autoCfg by mutableStateOf(AutoReplyConfig())
    private var autoLog by mutableStateOf(emptyList<AutoReplyLogEntry>())
    private fun autoStore() = AutoReplyStore(
        getSharedPreferences(AutoReplyStore.FILE, MODE_PRIVATE),
        { c -> AutoReplyConfirmation.text(this, c) },
    )
    private fun refreshAuto() { val s = autoStore(); autoCfg = s.config(); autoLog = s.log() }

    private fun refreshDefault() {
        val now = DefaultSmsRole.isDefault(this) || com.inboxiq.app.demo.DemoHooks.shownAsDefault(this)
        // A real change seen while running is a funnel step; finding the role already held at launch is not.
        val transition = roleSampled && now && !wasDefault
        val heldAtLaunch = !roleSampled && now
        roleSampled = true
        wasDefault = now
        isDefault = now
        if (transition) funnel.record(FunnelStep.ROLE_GRANTED)
        if (transition || heldAtLaunch) {
            // No-op for installs that predate the first-look card (see FirstRunPrefs.noteLaunch).
            firstRun.onRoleGranted()
            firstLookPending = firstRun.firstLookPending
            refreshNotifications()
        }
    }

    private fun refreshNotifications() {
        notificationsOn = androidx.core.app.NotificationManagerCompat.from(this).areNotificationsEnabled()
        if (notificationsOn && funnelNotifCardSeen) {
            funnelNotifCardSeen = false
            funnel.record(FunnelStep.NOTIFICATIONS_ON)
        }
    }

    /** The one place the system role dialog is launched from (intro screen, inbox banner, empty state, Settings). */
    private fun requestDefaultRole() {
        funnel.record(FunnelStep.ROLE_REQUESTED)
        DefaultAppHelper.rememberPrevious(this, firstRun)
        try {
            requestRole.launch(DefaultSmsRole.requestIntent(this))
        } catch (e: Exception) {
            // A phone without the system "change SMS app" screen: Default apps settings is the only way there.
            TapFeedback.report("role request", e)
            openDefaultAppsSettings()
        }
    }

    private fun openDefaultAppsSettings() {
        TapFeedback.startActivity(this, DefaultAppHelper.defaultAppsIntent(this), R.string.tap_no_settings)
    }

    private fun onNotificationsCardAction() {
        when (NotificationNudge.action(android.os.Build.VERSION.SDK_INT, firstRun.notificationsAsked)) {
            NotificationNudge.Action.ASK -> {
                firstRun.notificationsAsked = true
                requestNotifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
            NotificationNudge.Action.OPEN_SETTINGS -> TapFeedback.openNotificationSettings(this, R.string.tap_no_settings)
        }
    }

    /** Starts the history import whenever we are the default SMS app, however that came about (see ImportTrigger). */
    private val roleWatcher = RoleWatcher(
        isDefault = { DefaultSmsRole.isDefault(this) },
        onDefault = { ImportTrigger.ensure(applicationContext) },
    )
    private val firstRun by lazy { FirstRunPrefs(this) }
    private val funnel by lazy { FunnelLog(this) }
    private var wasDefault = false
    private var roleSampled = false
    private var roleDeclined by mutableStateOf(false)
    private var notificationsOn by mutableStateOf(true)
    private var funnelNotifCardSeen = false
    private var firstLookPending by mutableStateOf(false)
    private fun markOnboarded() { firstRun.onboardingDone = true }

    // ---- crash reports (CrashReports): nothing is sent unless the user sends it from their own email app ----
    private var crashCount by mutableStateOf(0)
    /** The one-time "closed unexpectedly" prompt on the first start after a crash. */
    private var crashPrompt by mutableStateOf(false)
    /** Back from the email app: offer to clear the log. */
    private var crashAskClear by mutableStateOf(false)
    private var crashEmailOpened = false

    private fun refreshCrashes() { crashCount = CrashReports.count(this) }

    private fun sendCrashReport() {
        if (CrashReports.openEmail(this, getString(R.string.crash_email_intro))) {
            crashEmailOpened = true
        } else {
            vm.launch { vm.snackbar.showSnackbar(getString(R.string.crash_no_email_app, CrashReports.SUPPORT_EMAIL)) }
        }
    }

    private fun clearCrashLog() {
        CrashReports.clear(this)
        refreshCrashes()
        vm.launch { vm.snackbar.showSnackbar(getString(R.string.crash_cleared)) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        com.kreativekoala.ratingkit.RatingKit.trackAppOpen(this)

        theme = ThemePreferences.get(this)
        refreshAuto()
        undoSeconds = SendPreferences.undoSeconds(this)
        // Before the first role sample: decides once whether this is an install that predates the first-look card.
        firstRun.noteLaunch(alreadyDefault = DefaultSmsRole.isDefault(this) || com.inboxiq.app.demo.DemoHooks.shownAsDefault(this))
        refreshDefault()
        // Debug builds only: `adb shell am start -n com.inboxiq.app/.ui.MainActivity --ez debug_crash true` crashes on
        // purpose, with personal-looking text in the message, to check the crash prompt and the redaction by hand.
        if (BuildConfig.DEBUG && intent?.getBooleanExtra("debug_crash", false) == true) {
            throw IllegalStateException(
                "Debug test crash: message from alex.doe@example.com (+1 813-600-0258) said \"Are we still on for dinner at 7 tonight?\" " +
                    "code 482913, link https://example.com/track?id=99",
            )
        }
        // Debuggable test builds only (never a Play build): stands in for a carrier-confirmed send on a test phone without a SIM.
        //   adb shell am start -n <package>/com.inboxiq.app.ui.MainActivity --el debug_confirmed_send <id>
        if ((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            intent?.getLongExtra("debug_confirmed_send", 0L)?.takeIf { it > 0 }?.let { com.inboxiq.app.rating.ReplyMoment.onConfirmedSend(this, it) }
        }
        refreshCrashes()
        if (savedInstanceState == null) {
            com.inboxiq.app.firstrun.NotifEvents.openedFrom(this, intent)
            crashPrompt = CrashReports.promptPending(this)
            // Existing users already chose InboxIQ as default; only brand-new installs see the introduction.
            if (isDefault) markOnboarded()
            if (!firstRun.onboardingDone) {
                vm.screen = Screen.Onboarding(firstRun = true)
                funnel.record(FunnelStep.ONBOARDING_SHOWN)
            }
            addressFromIntent(intent)?.let { vm.screen = Screen.Thread(it) }
        }

        lifecycleScope.launch { ScheduledSend.reenqueueAll(applicationContext) }

        lifecycle.addObserver(LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) {
                refreshDefault(); refreshNotifications(); refreshCrashes()
                resumeTick++
                if (crashEmailOpened) { crashEmailOpened = false; if (crashCount > 0) crashAskClear = true }
            }
            // Back from Settings or a system dialog: the default may have changed while we were away.
            if (e == Lifecycle.Event.ON_START) roleWatcher.check(force = true)
        })
        // The role can also change under us while visible (split-screen, a dialog over the app).
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    delay(ROLE_POLL_MS)
                    refreshDefault()
                    roleWatcher.check(force = false)
                }
            }
        }

        setContent {
            InboxTheme(theme) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    AppRoot()
                }
            }
        }
    }

    @Composable
    private fun AppRoot() {
        val screen = vm.screen
        val rows by vm.rows.collectAsState()
        val loadFailed by vm.loadFailed.collectAsState()
        val names by vm.names.collectAsState()
        val blocked by vm.blocked.collectAsState()
        val importStatus by ImportStatusHolder.status.collectAsState()

        // Funnel: copy started / finished (debug builds only; see FunnelLog).
        var importWasRunning by remember { mutableStateOf(false) }
        LaunchedEffect(importStatus.running, importStatus.error) {
            if (importStatus.running && !importWasRunning) funnel.record(FunnelStep.IMPORT_STARTED)
            if (!importStatus.running && importWasRunning && importStatus.error == null) funnel.record(FunnelStep.IMPORT_FINISHED)
            importWasRunning = importStatus.running
        }
        val firstRunUi = run {
            val summary = if (firstLookPending) FirstLook.summarize(rows.orEmpty()) else com.inboxiq.app.firstrun.FirstLookSummary(0, emptyList())
            val showFirstLook = FirstLook.shouldShow(firstLookPending, isDefault, importStatus.running, summary)
            val showNotif = NotificationNudge.shouldShow(isDefault, notificationsOn)
            FirstRunUi(
                firstLookSummary = if (showFirstLook) summary.sentence(this@MainActivity) else null,
                notificationsOff = showNotif,
                notificationsOpensSettings = NotificationNudge.action(android.os.Build.VERSION.SDK_INT, firstRun.notificationsAsked) == NotificationNudge.Action.OPEN_SETTINGS,
            )
        }
        LaunchedEffect(firstRunUi.firstLookSummary != null) { if (firstRunUi.firstLookSummary != null) funnel.record(FunnelStep.FIRST_LOOK_SHOWN) }
        LaunchedEffect(firstRunUi.notificationsOff) {
            if (firstRunUi.notificationsOff) { funnelNotifCardSeen = true; funnel.record(FunnelStep.NOTIFICATIONS_CARD_SHOWN) }
        }

        // Rating moment: a send the carrier confirmed (rating/ReplyMoment.kt, persisted by RatingKit). Offer the review card
        // only on the inbox, never while the user is still typing or reading a thread. Enjoying? comes after the card has
        // had its turn and never in a session where the card was requested; the library owns the rest of its eligibility.
        LaunchedEffect(screen, resumeTick) {
            if (screen == Screen.Inbox) {
                kotlinx.coroutines.delay(1_500)
                if (!hasWindowFocus() || vm.screen != Screen.Inbox) return@LaunchedEffect
                com.inboxiq.app.rating.ReplyMoment.onCalmScreen(this@MainActivity)
                // Play's in-app update dialog: only after a confirmed send (InAppUpdate.noteCalmMoment in ReplyMoment), and
                // never in a session where the review card or Enjoying? appeared (the module checks RatingKit).
                com.kreativekoala.update.InAppUpdate.onHomeResumed(this@MainActivity)
                kotlinx.coroutines.delay(2_500)
                if (hasWindowFocus() && vm.screen == Screen.Inbox && !com.kreativekoala.ratingkit.RatingKit.askedThisSession()) {
                    com.kreativekoala.enjoy.Enjoy.maybeShow(this@MainActivity, "after_reply")
                }
            }
        }

        // Leaving the inbox for another screen (no activity pause) cancels this visit's pending Play update prompt.
        if (screen == Screen.Inbox) {
            androidx.compose.runtime.DisposableEffect(Unit) { onDispose { com.kreativekoala.update.InAppUpdate.onHomeLeft() } }
        }

        BackHandler(enabled = screen != Screen.Inbox) {
            vm.screen = when (screen) {
                is Screen.Viewer -> Screen.Media(screen.address)
                is Screen.Media -> Screen.Thread(screen.address)
                is Screen.Blocked -> Screen.Settings
                is Screen.AutoReply -> Screen.Settings
                is Screen.AutoReplyLog -> Screen.AutoReply
                is Screen.SetupLog -> Screen.Settings
                is Screen.Onboarding -> if (screen.firstRun) Screen.Inbox else Screen.Settings
                else -> Screen.Inbox
            }
        }

        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val twoPane = maxWidth >= 840.dp
                val inboxCallbacks = remember { inboxCallbacks() }

                when {
                    screen is Screen.Inbox || (screen is Screen.Thread && twoPane) -> {
                        val activeAddress = (screen as? Screen.Thread)?.address
                        if (twoPane) {
                            Row(Modifier.fillMaxSize()) {
                                InboxScreen(
                                    rows = rows, names = names, isDefaultHandler = isDefault, callbacks = inboxCallbacks,
                                    search = vm::search, activeAddress = activeAddress, twoPane = true, importStatus = importStatus, firstRun = firstRunUi,
                                    loadFailed = loadFailed, onRetryLoad = vm::retryLoad,
                                    modifier = Modifier.width(380.dp).fillMaxHeight(),
                                )
                                Box(Modifier.weight(1f).fillMaxHeight()) {
                                    if (activeAddress != null) ThreadHost(activeAddress, showBack = false)
                                    else EmptyDetailPane()
                                }
                            }
                        } else {
                            InboxScreen(rows, names, isDefault, inboxCallbacks, search = vm::search, importStatus = importStatus, firstRun = firstRunUi,
                                loadFailed = loadFailed, onRetryLoad = vm::retryLoad)
                        }
                    }
                    screen is Screen.Thread -> ThreadHost(screen.address, showBack = true)
                    screen is Screen.Settings -> SettingsScreen(
                        selectedTier = remember { ClassifierTierPreference.get(this@MainActivity) },
                        theme = theme,
                        undoSeconds = undoSeconds,
                        blockedCount = blocked.size,
                        backupStatus = vm.backupStatus,
                        autoReplyEnabled = if (AutoResponder.buildEnabled()) autoCfg.enabled else null,
                        callbacks = SettingsCallbacks(
                            onOpenAutoReply = { refreshAuto(); vm.screen = Screen.AutoReply },
                            onBack = { vm.screen = Screen.Inbox },
                            onSelectTier = { ClassifierTierPreference.set(this@MainActivity, it) },
                            onTheme = { theme = it; ThemePreferences.set(this@MainActivity, it) },
                            onUndoSeconds = { undoSeconds = it; SendPreferences.setUndoSeconds(this@MainActivity, it) },
                            onOpenBlocked = { vm.screen = Screen.Blocked },
                            onExport = {
                                launchPicker { createBackup.launch("inboxiq-backup-" + SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) + ".json") }
                            },
                            onImport = { launchPicker { openBackup.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) } },
                            onShowIntro = { vm.screen = Screen.Onboarding(firstRun = false) },
                            onOpenDefaultSettings = {
                                funnel.record(FunnelStep.SWITCH_BACK_OPENED)
                                openDefaultAppsSettings()
                            },
                            onOpenPreviousApp = {
                                val launch = DefaultAppHelper.previousLaunchIntent(this@MainActivity, firstRun)
                                if (launch == null) TapFeedback.toast(this@MainActivity, R.string.tap_app_unavailable)
                                else TapFeedback.startActivity(this@MainActivity, launch, R.string.tap_app_unavailable)
                            },
                            onMakeDefault = { requestDefaultRole() },
                            onOpenSetupLog = { vm.screen = Screen.SetupLog },
                            onSendCrashReport = { sendCrashReport() },
                            onClearCrashLog = { clearCrashLog() },
                            onSendFeedback = { com.inboxiq.app.feedback.ExitFeedback.onSettingsFeedback(this@MainActivity) },
                        ),
                        isDefault = isDefault,
                        previousAppName = remember(isDefault) { DefaultAppHelper.previousLabel(this@MainActivity, firstRun) },
                        canOpenPreviousApp = remember(isDefault) { DefaultAppHelper.previousLaunchIntent(this@MainActivity, firstRun) != null },
                        showSetupLog = funnel.isEnabled,
                        crashCount = crashCount,
                    )
                    screen is Screen.AutoReply && AutoResponder.buildEnabled() -> AutoReplyScreen(
                        config = autoCfg, isDefaultSms = isDefault, sentCount = autoLog.size,
                        callbacks = AutoReplyCallbacks(
                            onBack = { vm.screen = Screen.Settings },
                            onSave = { autoStore().save(it); refreshAuto() },
                            onEnable = { text -> autoStore().enable(text); refreshAuto() },
                            onDisable = { autoStore().disable(); refreshAuto() },
                            onOpenLog = { refreshAuto(); vm.screen = Screen.AutoReplyLog },
                        ),
                    )
                    screen is Screen.AutoReplyLog && AutoResponder.buildEnabled() -> AutoReplyLogScreen(
                        entries = autoLog, enabled = autoCfg.enabled, nameOf = { names[it] }, bodyOf = { vm.bodyOf(it) },
                        onTurnOff = { autoStore().disable(); refreshAuto() },
                        onClear = { autoStore().clearLog(); refreshAuto() },
                        onBack = { vm.screen = Screen.AutoReply },
                    )
                    screen is Screen.SetupLog -> {
                        var entries by remember { mutableStateOf(funnel.snapshot()) }
                        SetupLogScreen(entries, onClear = { funnel.clear(); entries = funnel.snapshot() }, onBack = { vm.screen = Screen.Settings })
                    }
                    screen is Screen.Blocked -> {
                        val entries by vm.blockedEntries.collectAsState()
                        BlockedNumbersScreen(entries, { names[it] }, onUnblock = { a -> vm.launch { vm.actions.setBlocked(a, false) } }, onBack = { vm.screen = Screen.Settings })
                    }
                    screen is Screen.NewConversation -> NewConversationScreen(
                        onBack = { vm.screen = Screen.Inbox },
                        onPickContact = { callback -> onContactPicked = callback; pickContact.launch(null) },
                        onStart = { typed ->
                            // The typed number must take the same route as a picked contact: an un-normalized address
                            // ("8136000258") would key a thread that the platform provider's own "+18136000258" copy of
                            // the same conversation then duplicates (confirmed live with a picture message).
                            val address = newConversationAddress(applicationContext, typed)
                            val fwd = screen.forwardBody
                            vm.launch {
                                if (fwd != null) vm.actions.saveDraft(address, fwd)
                                vm.screen = Screen.Thread(address)
                            }
                        },
                        forwardingText = screen.forwardBody,
                    )
                    screen is Screen.Media -> {
                        val media by vm.threadMedia(screen.address).collectAsState(initial = emptyList())
                        MediaGalleryScreen(
                            title = names[screen.address] ?: screen.address, images = media,
                            onBack = { vm.screen = Screen.Thread(screen.address) },
                            onOpen = { i -> vm.screen = Screen.Viewer(screen.address, media[i].id) },
                        )
                    }
                    screen is Screen.Viewer -> {
                        val loaded by vm.threadMedia(screen.address).collectAsState(initial = null)
                        val media = loaded.orEmpty()
                        val start = media.indexOfFirst { it.id == screen.startMessageId }.coerceAtLeast(0)
                        // Every photo gone (deleted meanwhile): back to the gallery, which says there are none, not a blank screen.
                        LaunchedEffect(loaded) { if (loaded?.isEmpty() == true) vm.screen = Screen.Media(screen.address) }
                        if (media.isNotEmpty()) key(screen.startMessageId) {
                            ImageViewerScreen(media, start, onClose = { vm.screen = Screen.Media(screen.address) })
                        }
                    }
                    screen is Screen.Onboarding -> OnboardingScreen(
                        isDefault = isDefault,
                        firstRun = screen.firstRun,
                        previousAppName = remember { DefaultAppHelper.previousLabel(this@MainActivity, firstRun) },
                        declined = roleDeclined,
                        onChooseDefault = { requestDefaultRole() },
                        onSkip = {
                            markOnboarded()
                            vm.screen = if (screen.firstRun) Screen.Inbox else Screen.Settings
                        },
                    )
                }

                val showCrashPrompt = crashPrompt && screen !is Screen.Onboarding
                LaunchedEffect(showCrashPrompt) { if (showCrashPrompt) CrashReports.promptShown(this@MainActivity) }
                if (showCrashPrompt) {
                    AlertDialog(
                        onDismissRequest = { crashPrompt = false },
                        title = { Text(stringResource(R.string.crash_prompt_title)) },
                        text = { Text(stringResource(R.string.crash_prompt_body)) },
                        confirmButton = { TextButton(onClick = { crashPrompt = false; sendCrashReport() }) { Text(stringResource(R.string.crash_prompt_send)) } },
                        dismissButton = { TextButton(onClick = { crashPrompt = false }) { Text(stringResource(R.string.crash_prompt_not_now)) } },
                    )
                }
                if (crashAskClear) {
                    AlertDialog(
                        onDismissRequest = { crashAskClear = false },
                        title = { Text(stringResource(R.string.crash_after_send_title)) },
                        text = { Text(stringResource(R.string.crash_after_send_body)) },
                        confirmButton = { TextButton(onClick = { crashAskClear = false; clearCrashLog() }) { Text(stringResource(R.string.crash_clear)) } },
                        dismissButton = { TextButton(onClick = { crashAskClear = false }) { Text(stringResource(R.string.crash_keep)) } },
                    )
                }

                com.inboxiq.app.feedback.ExitFeedbackHost()

                SnackbarHost(
                    vm.snackbar,
                    modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 80.dp),
                )
            }
        }
    }

    @Composable
    private fun EmptyDetailPane() {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), contentAlignment = Alignment.Center) {
            StateMessage(Icons.Filled.Forum, stringResource(R.string.pane_pick_conversation_title), stringResource(R.string.pane_pick_conversation_body))
        }
    }

    private fun inboxCallbacks() = InboxCallbacks(
        onOpenThread = { vm.screen = Screen.Thread(it) },
        onOpenSettings = { vm.screen = Screen.Settings },
        onNewConversation = { vm.screen = Screen.NewConversation() },
        onRequestDefault = { requestDefaultRole() },
        onShowIntro = { vm.screen = Screen.Onboarding(firstRun = false) },
        onEnableNotifications = { onNotificationsCardAction() },
        onDismissFirstLook = { firstRun.dismissFirstLook(); firstLookPending = false; funnel.record(FunnelStep.FIRST_LOOK_DISMISSED) },
        onRetryImport = { ImportTrigger.retry(applicationContext) },
        onPin = { addrs, pin -> vm.pin(addrs, pin) },
        onArchive = { addrs, archived -> vm.archive(addrs, archived) },
        onMute = { addrs, choice -> vm.mute(addrs, choice) },
        onMarkRead = { addrs -> vm.launch { addrs.forEach { vm.actions.markRead(it) } } },
        onMarkAllRead = { vm.launch { vm.actions.markAllRead() } },
        onDelete = { addrs -> vm.deleteThreads(addrs) },
        onBlock = { addrs -> vm.block(addrs) },
        onCorrectLabel = { a, l -> vm.launch { vm.actions.correctLabel(a, l) } },
        onReportSpam = { a, block -> vm.launch { vm.actions.reportSpam(a, block) } },
    )

    @Composable
    private fun ThreadHost(address: String, showBack: Boolean) = key(address) {
        val names by vm.names.collectAsState()
        val messages by vm.thread(address).collectAsState(initial = emptyList())
        val state by vm.threadState(address).collectAsState(initial = null)
        val scheduled by vm.scheduled(address).collectAsState(initial = emptyList())
        val blocked by vm.blocked.collectAsState()
        val draft by produceState<String?>(null, address) { value = vm.draftFor(address) }
        val displayName = names[address]
        val recentSent by produceState(emptyList<String>(), address) { value = runCatching { vm.recentSent() }.getOrDefault(emptyList()) }
        val autoIds = remember(messages.size, autoLog) { if (AutoResponder.buildEnabled()) autoStore().sentIds() else emptySet() }

        LaunchedEffect(address, messages.count { !it.isRead }) {
            vm.actions.markRead(address)
            com.inboxiq.app.sms.MessageNotifier.cancel(applicationContext, address)
        }

        val cb = remember(address) {
            ThreadCallbacks(
                onBack = { vm.screen = Screen.Inbox },
                onSend = { body, imageUri ->
                    if (imageUri != null) vm.launch { MmsSender.send(applicationContext, address, body, imageUri) }
                    else vm.sendText(address, body)
                    // Not the default SMS app: the send fails (the bubble says Failed), so say why and offer the fix.
                    if (!isDefault) vm.say(getString(R.string.tap_send_not_default), getString(R.string.ui_choose_inboxiq_as_default)) { requestDefaultRole() }
                },
                onPickImage = { callback -> onImagePicked = callback; pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                onDeleteConversation = { vm.screen = Screen.Inbox; vm.deleteThreads(setOf(address)) },
                onDeleteMessage = { vm.deleteMessage(it) },
                onRetryNow = { id -> vm.retryMessage(id) { body -> copyToClipboard(this@MainActivity, getString(R.string.clip_label_message), body) } },
                onToggleBlock = { vm.launch { vm.actions.setBlocked(address, address !in vm.blocked.value) } },
                onPin = { pin -> vm.pin(setOf(address), pin) },
                onArchive = { archived -> vm.archive(setOf(address), archived); if (archived) vm.screen = Screen.Inbox },
                onMute = { vm.mute(setOf(address), it) },
                onCorrectLabel = { l -> vm.launch { vm.actions.correctLabel(address, l) } },
                onReportSpam = { block -> vm.launch { vm.actions.reportSpam(address, block) } },
                onDraftChange = { text -> vm.launch { vm.actions.saveDraft(address, text) } },
                onForward = { body -> vm.screen = Screen.NewConversation(forwardBody = body) },
                onOpenMedia = { vm.screen = Screen.Media(address) },
                onOpenImage = { id -> vm.screen = Screen.Viewer(address, id) },
                onSchedule = { body, at -> vm.schedule(address, body, at) },
                onUndoSend = { id -> vm.cancelScheduled(id) },
                onCancelScheduled = { id -> vm.cancelScheduled(id) },
            )
        }
        val loadedDraft = draft
        if (loadedDraft != null) {
            ThreadScreen(
                address = address,
                displayName = displayName,
                messages = messages,
                callbacks = cb,
                state = state,
                scheduled = scheduled,
                isBlocked = address in blocked,
                labelConfidence = messages.lastOrNull { it.isIncoming }?.labelConfidence ?: 0f,
                showBack = showBack,
                initialDraft = loadedDraft,
                recentSent = recentSent,
                isKnownContact = displayName != null,
                autoSentIds = autoIds,
            )
        }
    }

    /** A system picker (backup save / restore) can be missing or disabled; say so instead of crashing. */
    private fun launchPicker(launch: () -> Unit) {
        try { launch() } catch (e: Exception) {
            TapFeedback.report("picker", e)
            TapFeedback.toast(this, R.string.tap_no_file_picker)
        }
    }

}

private fun resolvePickedContactNumber(context: android.content.Context, contactUri: Uri): String? {
    val raw = context.contentResolver.query(contactUri, null, null, null, null)?.use { cursor ->
        if (!cursor.moveToFirst()) return@use null
        val contactId = cursor.getString(cursor.getColumnIndexOrThrow(android.provider.ContactsContract.Contacts._ID))
        val hasPhone = cursor.getInt(cursor.getColumnIndexOrThrow(android.provider.ContactsContract.Contacts.HAS_PHONE_NUMBER))
        if (hasPhone == 0) return@use null
        context.contentResolver.query(
            android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER),
            "${android.provider.ContactsContract.CommonDataKinds.Phone.CONTACT_ID} = ?",
            arrayOf(contactId),
            null,
        )?.use { phoneCursor ->
            if (phoneCursor.moveToFirst()) phoneCursor.getString(phoneCursor.getColumnIndexOrThrow(android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER)) else null
        }
    }
    // Contacts entries are often saved without a country code, but the platform's SMS/MMS provider always
    // normalizes to E.164. An un-normalized address would silently start a second, disconnected thread
    // for the same person (confirmed live), so normalize here.
    return raw?.let { com.inboxiq.app.sms.PhoneNumberNormalizer.normalize(context, it) }
}
