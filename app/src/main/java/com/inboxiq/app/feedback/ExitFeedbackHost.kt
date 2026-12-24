package com.inboxiq.app.feedback

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.inboxiq.app.R
import com.kreativekoala.usersignal.Answer

/**
 * Draws the pending "Send feedback" question, if any: chips, Send, Not now and Don't ask again. Every outcome is recorded
 * at the tap (the handle call) and [ExitFeedback.finished] closes the dialog and delivers at once. Put it once at the root
 * of the main Activity's content. Draws nothing when no question is pending.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExitFeedbackHost() {
    val handle by ExitFeedback.pending.collectAsState()
    val h = handle ?: return
    val shown = h.form.questions.firstOrNull()?.options?.map { it.id }?.toSet() ?: return
    var chosen by remember(h) { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { h.dismiss(); ExitFeedback.finished(h) },
        title = { Text(stringResource(R.string.feedback_question)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExitFeedback.NOT_WORKING_REASONS.filter { it.id in shown }.forEach { r ->
                        FilterChip(selected = chosen == r.id, onClick = { chosen = r.id }, label = { Text(stringResource(r.labelRes)) })
                    }
                }
                Text(
                    stringResource(R.string.feedback_row_body),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(enabled = chosen != null, onClick = {
                chosen?.let { h.answer(Answer(chips = listOf(it))) }
                ExitFeedback.finished(h)
            }) { Text(stringResource(R.string.crash_prompt_send)) }
        },
        dismissButton = {
            Column {
                TextButton(onClick = { h.dismiss(); ExitFeedback.finished(h) }) { Text(stringResource(R.string.crash_prompt_not_now)) }
                TextButton(onClick = { h.dontAskAgain(); ExitFeedback.finished(h) }) { Text(stringResource(R.string.feedback_never)) }
            }
        },
    )
}
