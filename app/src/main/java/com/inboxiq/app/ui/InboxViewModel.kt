package com.inboxiq.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import android.net.Uri
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.inboxiq.app.R
import com.inboxiq.app.data.AppDatabase
import com.inboxiq.app.data.BackupFormatException
import com.inboxiq.app.data.BackupManager
import com.inboxiq.app.inbox.MuteDuration
import com.inboxiq.app.sms.ScheduledSend
import com.inboxiq.app.sms.SendPreferences
import com.inboxiq.app.sms.SmsSender
import kotlinx.coroutines.delay
import com.inboxiq.app.data.ContactResolver
import com.inboxiq.app.data.MessageEntity
import com.inboxiq.app.data.ThreadActions
import com.inboxiq.app.inbox.InboxLogic
import com.inboxiq.app.inbox.SearchLogic
import com.inboxiq.app.inbox.ThreadRow
import com.inboxiq.app.sms.MmsImageStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface Screen {
    data object Inbox : Screen
    data class Thread(val address: String) : Screen
    data object Settings : Screen
    data object Blocked : Screen
    data object AutoReply : Screen
    data object AutoReplyLog : Screen
    data class NewConversation(val forwardBody: String? = null) : Screen
    data class Media(val address: String) : Screen
    data class Viewer(val address: String, val startMessageId: Long) : Screen
    data class Onboarding(val firstRun: Boolean) : Screen
    data object SetupLog : Screen
}

/** Data for the inbox: joined rows, resolved contact names, blocked numbers, search. */
class InboxViewModel(app: Application) : AndroidViewModel(app) {
    private val db = AppDatabase.get(app)
    val actions = ThreadActions(db, { MmsImageStore.deleteAll(app, it) }, tombstones = com.inboxiq.app.sms.ImportTombstones(app),
        readSync = com.inboxiq.app.sms.ProviderReadSync.create(app))

    // Bumped by [retryLoad] to subscribe to the database again after a failed load.
    private val reload = MutableStateFlow(0)
    private val _loadFailed = MutableStateFlow(false)

    /**
     * true when reading the inbox from the database failed. The screen then says "couldn't load" with Retry, which is not
     * the same as an empty inbox. A failure used to escape [stateIn] and crash the app.
     */
    val loadFailed: StateFlow<Boolean> = _loadFailed

    /** null until the first database emission, so the screen can show a loading state instead of "empty". */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val rows: StateFlow<List<ThreadRow>?> = reload.flatMapLatest {
        InboxLoad.guarded(
            combine(
                db.messageDao().observeThreadList(),
                db.threadStateDao().observeAll(),
            ) { threads, states -> InboxLogic.join(threads, states) },
            onFailed = { e -> TapFeedback.report("inbox_load", e); _loadFailed.value = true },
            onLoaded = { _loadFailed.value = false },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The inbox's Retry after a failed load: shows loading again and re-reads the database. */
    fun retryLoad() {
        _loadFailed.value = false
        reload.value++
    }

    val blocked: StateFlow<List<String>> = db.blockedNumberDao().observeBlockedAddresses()
        .catch { e -> TapFeedback.report("blocked_load", e); emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _names = MutableStateFlow<Map<String, String?>>(emptyMap())

    /** address -> saved contact name (null when none). Resolved off the main thread, once per address. */
    val names: StateFlow<Map<String, String?>> = _names

    init {
        viewModelScope.launch {
            rows.collect { list ->
                val missing = list.orEmpty().map { it.address }.filter { it !in _names.value }
                if (missing.isNotEmpty()) {
                    val resolved = withContext(Dispatchers.IO) {
                        missing.associateWith { ContactResolver.displayNameFor(getApplication(), it) }
                    }
                    _names.value = _names.value + resolved
                }
            }
        }
    }

    fun search(query: String): Flow<List<MessageEntity>> =
        if (query.isBlank()) flowOf(emptyList()) else db.messageDao().searchMessagesLiteral(SearchLogic.escapeLike(query.trim()))

    /**
     * Runs a tap's work. A failure (a database error, a provider that refuses) used to crash the app or vanish; now it
     * says so in the snackbar every screen shows.
     */
    fun launch(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                TapFeedback.report("action", e)
                say(app.getString(R.string.tap_error_generic))
            }
        }
    }

    /** One-line message in the shared snackbar; [actionLabel] + [onAction] add a button. */
    fun say(text: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
        viewModelScope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val r = snackbar.showSnackbar(text, actionLabel = actionLabel, duration = if (actionLabel != null) SnackbarDuration.Long else SnackbarDuration.Short)
            if (r == SnackbarResult.ActionPerformed) onAction?.invoke()
        }
    }

    fun threadState(address: String) = db.threadStateDao().observe(address)
    fun threadMedia(address: String) = db.messageDao().observeThreadMedia(address)
    fun thread(address: String) = db.messageDao().observeThread(address)
    fun scheduled(address: String) = db.scheduledMessageDao().observeForThread(address)

    // ---------------- navigation + one-off UI state (survives rotation) ----------------

    var screen: Screen by mutableStateOf(Screen.Inbox)
    val snackbar = SnackbarHostState()
    var backupStatus: String? by mutableStateOf(null)

    /** Application context for text shown from here (snackbars, backup status); the screens hold no Activity reference. */
    private val app: Application get() = getApplication()
    private val undo: String get() = app.getString(R.string.common_undo)

    /** Recent texts the user sent, to learn their phrasing for reply chips. Read-only, derived on the fly, never stored. */
    suspend fun recentSent(): List<String> = db.replyHistoryDao().recentSentBodies(300)
    suspend fun bodyOf(id: Long): String? = db.messageDao().getById(id)?.body

    suspend fun draftFor(address: String): String = db.threadStateDao().get(address)?.draft.orEmpty()
    val blockedEntries = db.blockedNumberDao().observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // ---------------- actions with undo ----------------

    fun deleteThreads(addresses: Set<String>) {
        launch {
            val snapshots = addresses.map { actions.delete(it) }
            val text = app.resources.getQuantityString(R.plurals.snack_conversations_deleted, snapshots.size, snapshots.size)
            snackbar.currentSnackbarData?.dismiss()
            val result = snackbar.showSnackbar(text, actionLabel = undo, duration = SnackbarDuration.Long)
            if (result == SnackbarResult.ActionPerformed) snapshots.forEach { actions.restore(it) }
            else snapshots.forEach { actions.commitDelete(it) }
        }
    }

    fun deleteMessage(id: Long) {
        launch {
            val removed = actions.deleteMessage(id) ?: return@launch
            snackbar.currentSnackbarData?.dismiss()
            val result = snackbar.showSnackbar(app.getString(R.string.snack_message_deleted), actionLabel = undo, duration = SnackbarDuration.Long)
            if (result == SnackbarResult.ActionPerformed) actions.restoreMessage(removed) else actions.commitMessageDelete(removed)
        }
    }

    fun archive(addresses: Set<String>, archived: Boolean) {
        launch {
            addresses.forEach { actions.setArchived(it, archived) }
            snackbar.currentSnackbarData?.dismiss()
            val text = app.resources.getQuantityString(if (archived) R.plurals.snack_conversations_archived else R.plurals.snack_conversations_unarchived, addresses.size, addresses.size)
            val result = snackbar.showSnackbar(text, actionLabel = undo, duration = SnackbarDuration.Short)
            if (result == SnackbarResult.ActionPerformed) addresses.forEach { actions.setArchived(it, !archived) }
        }
    }

    /** Pin or unpin, and say so (a snackbar is announced by screen readers; the pin icon alone is not a confirmation). */
    fun pin(addresses: Set<String>, pinned: Boolean) {
        launch {
            addresses.forEach { actions.setPinned(it, pinned) }
            snackbar.currentSnackbarData?.dismiss()
            val text = app.resources.getQuantityString(if (pinned) R.plurals.snack_conversations_pinned else R.plurals.snack_conversations_unpinned, addresses.size, addresses.size)
            val result = snackbar.showSnackbar(text, actionLabel = undo, duration = SnackbarDuration.Short)
            if (result == SnackbarResult.ActionPerformed) addresses.forEach { actions.setPinned(it, !pinned) }
        }
    }

    fun mute(addresses: Set<String>, choice: MuteDuration?) {
        launch {
            val until = choice?.until(System.currentTimeMillis())
            addresses.forEach { actions.setMutedUntil(it, until) }
        }
    }

    /**
     * Sends a text now, or after the user's undo window. Pictures always go straight out. A hand-off the radio refuses
     * (no SIM, airplane mode, no SMS permission, an invalid number) used to crash the app: the row is already marked
     * failed by SmsSender, so here it is only said.
     */
    fun sendText(address: String, body: String) {
        val app = getApplication<Application>()
        viewModelScope.launch {
            try {
                val secs = SendPreferences.undoSeconds(app)
                if (secs <= 0) { SmsSender.send(app, address, body); return@launch }
                val id = ScheduledSend.schedule(app, address, body, System.currentTimeMillis() + secs * 1_000L, isUndoWindow = true)
                delay(secs * 1_000L)
                ScheduledSend.dispatch(app, id)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                TapFeedback.report("send", e)
                // Not the default SMS app: the thread screen already said why (tap_send_not_default).
                if (com.inboxiq.app.sms.DefaultSmsRole.isDefault(app)) say(app.getString(R.string.tap_send_failed))
            }
        }
    }

    /**
     * "Retry now" under a failed message. A plain text is sent again through the normal send path (SmsSender.resend: same
     * row, Failed -> Sending -> carrier's answer, guarded against a double send). When InboxIQ cannot send (not the default
     * SMS app, no SIM) it keeps explaining how to send it again and offers to copy it. Pictures are handed to the radio again.
     */
    fun retryMessage(id: Long, copy: (String) -> Unit) {
        launch {
            val msg = db.messageDao().getById(id)
            when {
                msg == null -> say(app.getString(R.string.tap_error_generic))
                msg.imagePartUri == null -> retryText(msg, copy)
                com.inboxiq.app.sms.MmsSender.retry(app, msg) -> say(app.getString(R.string.tap_mms_retrying))
                else -> say(app.getString(R.string.tap_mms_retry_failed))
            }
        }
    }

    private suspend fun retryText(msg: MessageEntity, copy: (String) -> Unit) {
        val action = com.inboxiq.app.sms.TextRetry.decide(
            isDefaultSmsApp = com.inboxiq.app.sms.DefaultSmsRole.isDefault(app),
            simReady = com.inboxiq.app.sms.TextRetry.simReady(app),
        )
        if (action == com.inboxiq.app.sms.TextRetry.Action.EXPLAIN) {
            say(app.getString(R.string.tap_sms_retry_manual), app.getString(R.string.ui_copy_text)) { copy(msg.body) }
            return
        }
        val result = try {
            SmsSender.resend(app, msg.id)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // The radio refused the hand-off (SmsSender marked the row failed again).
            TapFeedback.report("resend", e)
            say(app.getString(R.string.tap_send_failed))
            return
        }
        when (result) {
            SmsSender.ResendResult.SENDING -> say(app.getString(R.string.tap_sms_resending))
            SmsSender.ResendResult.NOT_FAILED -> say(app.getString(R.string.tap_sms_already_sending))
            SmsSender.ResendResult.GONE -> say(app.getString(R.string.tap_error_generic))
        }
    }

    fun cancelScheduled(id: Long, restoreInto: ((String) -> Unit)? = null) {
        viewModelScope.launch {
            val row = db.scheduledMessageDao().get(id)
            if (ScheduledSend.cancel(getApplication(), id) && row != null) restoreInto?.invoke(row.body)
        }
    }

    fun schedule(address: String, body: String, at: Long) {
        launch { ScheduledSend.schedule(getApplication(), address, body, at, isUndoWindow = false) }
    }

    /** Blocking a number changes nothing in the list, so say it happened and where to undo it. */
    fun block(addresses: Set<String>) {
        launch {
            addresses.forEach { actions.setBlocked(it, true) }
            say(app.getString(R.string.tap_numbers_blocked))
        }
    }

    // ---------------- backup ----------------

    fun exportTo(uri: Uri) {
        val app = getApplication<Application>()
        viewModelScope.launch {
            backupStatus = app.getString(R.string.backup_saving)
            backupStatus = try {
                val n = withContext(Dispatchers.IO) {
                    app.contentResolver.openOutputStream(uri, "wt")!!.use { BackupManager(db).export(it) }
                }
                app.resources.getQuantityString(R.plurals.backup_saved, n, n)
            } catch (e: Exception) {
                app.getString(R.string.backup_save_failed)
            }
        }
    }

    fun importFrom(uri: Uri) {
        val app = getApplication<Application>()
        viewModelScope.launch {
            backupStatus = app.getString(R.string.backup_restoring)
            backupStatus = try {
                val r = withContext(Dispatchers.IO) {
                    app.contentResolver.openInputStream(uri)!!.use { BackupManager(db).import(it) }
                }
                if (r.alreadyPresent > 0) app.resources.getQuantityString(R.plurals.backup_restored_with_existing, r.added, r.added, r.alreadyPresent)
                else app.resources.getQuantityString(R.plurals.backup_restored, r.added, r.added)
            } catch (e: BackupFormatException) {
                app.getString(e.messageRes)
            } catch (e: Exception) {
                app.getString(R.string.backup_read_failed)
            }
            // The text under the Restore button can be off-screen: also say it where every screen shows it.
            backupStatus?.let {
                snackbar.currentSnackbarData?.dismiss()
                snackbar.showSnackbar(it, duration = SnackbarDuration.Short)
            }
        }
    }
}
