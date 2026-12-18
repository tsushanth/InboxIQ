package com.inboxiq.app.tollcheck

import com.inboxiq.app.classify.SenderProfile
import com.inboxiq.app.classify.SpamScorer
import com.inboxiq.app.classify.ThreadContext
import com.inboxiq.app.classify.TriageEngine
import com.inboxiq.app.data.MessageLabel
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Runs InboxIQ's existing classifier on the same labelled set, for comparison with [TollChecker]:
 *  - rules only (TriageEngine.rulesOnly), and
 *  - the full on-device pipeline: rules blended with the bundled int8 bert-tiny spam model.
 * The model cannot run on the JVM (onnxruntime-android), so its probabilities were computed offline with the same ONNX file and the
 * repo's tokenizer port (scripts/classification/score_spam_model.py logic) and are read from spam_probs_q8.tsv, the same technique the
 * existing ClassificationEvalTest uses. The model was trained on a 2005 UK SMS spam set (docs/CLASSIFICATION.md).
 * Nothing is asserted about the numbers; they are written to build/reports/tollcheck/existing-classifier.md.
 */
class ExistingClassifierComparisonTest {
    private fun sha1(t: String) = MessageDigest.getInstance("SHA-1").digest(t.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private val probs: Map<String, Float> =
        ExistingClassifierComparisonTest::class.java.classLoader!!.getResourceAsStream("tollcheck/spam_probs_q8.tsv")!!
            .bufferedReader().readLines().filter { it.isNotBlank() }.associate { it.substringBefore('\t') to it.substringAfter('\t').toFloat() }

    private val scorer = SpamScorer { text -> probs[sha1(text)] ?: error("no cached model score for: $text") }

    private fun pct(n: Int, d: Int) = if (d == 0) "n/a" else "%.1f%%".format(100.0 * n / d)

    @Test fun `report how the existing classifier does on the same set`() {
        val rows = TollTestData.rows()
        class R(val row: TollTestData.Row, val rules: MessageLabel, val full: MessageLabel, val modelSpam: Float)
        val results = rows.map {
            val sender = SenderProfile.of(it.sender)
            R(
                it,
                TriageEngine.rulesOnly(it.text, sender).label,
                TriageEngine.classify(ThreadContext(it.sender, listOf(it.text), 0), scorer).label,
                probs.getValue(sha1(it.text)),
            )
        }
        val sb = StringBuilder("Existing classifier on the same ${rows.size} rows\n\n")
        sb.append("| slice | scam rows | rules: SCAM | rules: SCAM or SPAM | full pipeline: SCAM | full: SCAM or SPAM | model alone P(spam)>=0.5 | legit rows | rules flag SCAM | full flag SCAM | full flag SCAM or SPAM |\n|---|---|---|---|---|---|---|---|---|---|---|\n")
        fun slice(name: String, pick: (TollTestData.Row) -> Boolean) {
            val s = results.filter { it.row.isScam && pick(it.row) }
            val l = results.filter { !it.row.isScam && pick(it.row) }
            fun flagged(r: R, label: MessageLabel, lenient: Boolean) = label == MessageLabel.SCAM || (lenient && label == MessageLabel.SPAM)
            sb.append(
                "| $name | ${s.size} | ${pct(s.count { flagged(it, it.rules, false) }, s.size)} | ${pct(s.count { flagged(it, it.rules, true) }, s.size)} | " +
                    "${pct(s.count { flagged(it, it.full, false) }, s.size)} | ${pct(s.count { flagged(it, it.full, true) }, s.size)} | ${pct(s.count { it.modelSpam >= 0.5f }, s.size)} | " +
                    "${l.size} | ${l.count { it.rules == MessageLabel.SCAM }} | ${l.count { it.full == MessageLabel.SCAM }} | ${l.count { it.full == MessageLabel.SCAM || it.full == MessageLabel.SPAM }} |\n",
            )
        }
        slice("ALL") { true }
        slice("generated set") { it.split != "challenge" }
        slice("challenge set") { it.split == "challenge" }
        for (op in listOf("EZPASS_NY", "SUNPASS", "FASTRAK", "TOLL_ROADS", "TXTAG", "OTHER_TOLL", "PARKING", "DELIVERY")) slice("operator $op") { it.operator == op }
        sb.append("\nFull pipeline labels, scam rows: " + MessageLabel.values().joinToString { l -> "$l=${results.count { it.row.isScam && it.full == l }}" })
        sb.append("\nFull pipeline labels, legit rows: " + MessageLabel.values().joinToString { l -> "$l=${results.count { !it.row.isScam && it.full == l }}" })
        sb.append("\n\nLegit rows the full pipeline labels SCAM or SPAM:\n")
        results.filter { !it.row.isScam && (it.full == MessageLabel.SCAM || it.full == MessageLabel.SPAM) }.forEach { sb.append("- ${it.row.id} ${it.full}: ${it.row.text.take(110)}\n") }
        sb.append("\nScam rows the full pipeline does NOT label SCAM (first 40):\n")
        results.filter { it.row.isScam && it.full != MessageLabel.SCAM }.take(40).forEach { sb.append("- ${it.row.id} ${it.full}: ${it.row.text.take(100)}\n") }
        File("build/reports/tollcheck").mkdirs()
        File("build/reports/tollcheck/existing-classifier.md").writeText(sb.toString())
        println("\n===== EXISTING CLASSIFIER =====\n$sb")
        assertTrue(rows.isNotEmpty())
    }
}
