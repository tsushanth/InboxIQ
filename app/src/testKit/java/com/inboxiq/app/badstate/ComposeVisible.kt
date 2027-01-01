package com.inboxiq.app.badstate

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import com.kreativekoala.badstate.testing.RobolectricBadStates
import com.kreativekoala.badstate.testing.Visible

/** Every text on screen, as the user reads it (unmerged tree, so each label counts once). */
internal fun ComposeContentTestRule.screenTexts(): List<String> =
    onAllNodes(SemanticsMatcher("has text") { it.config.contains(SemanticsProperties.Text) }, useUnmergedTree = true)
        .fetchSemanticsNodes(atLeastOneRootRequired = false)
        .flatMap { n -> n.config[SemanticsProperties.Text].map { it.text } }

/** What a compose screen shows: each text as a screen state, plus toasts and started activities (Robolectric). */
internal fun ComposeContentTestRule.visibleOnScreen(): List<Visible> =
    screenTexts().map { Visible.Screen(it) } + RobolectricBadStates.seen()
