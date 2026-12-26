package com.inboxiq.app.tollcheck

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Runs the whole labelled set through the detector and enforces the phase-0 gate:
 *   scam recall >= 95 percent (LOOKS_LIKE_SCAM or UNVERIFIED), no scam ever OFFICIAL_DOMAIN_BUT_VERIFY, and at most 2 percent of
 *   legitimate notices flagged LOOKS_LIKE_SCAM. The set is not tuned to pass; a miss fails this test and is reported as-is.
 * Writes build/reports/tollcheck/report.md.
 */
class TollLabelledSetTest {
    private val checker = TollChecker(TollTestData.signedList())
    private val rows = TollTestData.rows()

    private class Outcome(val row: TollTestData.Row, val r: TollCheckResult)

    private val outcomes: List<Outcome> by lazy { rows.map { Outcome(it, checker.check(it.text, it.sender)) } }

    private fun caught(o: Outcome) = o.r.verdict == TollVerdict.LOOKS_LIKE_SCAM || o.r.verdict == TollVerdict.UNVERIFIED

    private fun pct(n: Int, d: Int) = if (d == 0) "n/a" else "%.1f%%".format(100.0 * n / d)

    @Test fun `set meets the size and provenance requirements`() {
        val scams = rows.filter { it.isScam }
        val legit = rows.filter { !it.isScam }
        assertTrue("need at least 120 scam rows, have ${scams.size}", scams.size >= 120)
        assertTrue("need at least 40 legitimate rows, have ${legit.size}", legit.size >= 40)
        assertTrue(rows.all { it.provenance == "public" || it.provenance == "reconstructed" })
        assertTrue("public rows must cite a source", rows.filter { it.provenance == "public" }.all { it.source.startsWith("http") })
        assertEquals("ids are unique", rows.size, rows.map { it.id }.toSet().size)
        // no personal data: phone-like senders must be in the fictional ranges used by the generator
        val real = Regex("^\\+1\\d{3}5550\\d{3}$|^\\+447700900\\d{3}$|^\\+8210555\\d{4}$|^\\d{3,8}$|^SC-UNPUBLISHED$|@example\\.(com|org|net)$|^$")
        rows.forEach { assertTrue("${it.id} sender '${it.sender}' is not in a reserved/fictional range", real.containsMatchIn(it.sender)) }
    }

    @Test fun `scam recall and false positive gate with per-operator report`() {
        val scams = outcomes.filter { it.row.isScam }
        val legit = outcomes.filter { !it.row.isScam }
        val sb = StringBuilder()
        fun section(title: String, subset: (TollTestData.Row) -> Boolean) {
            val s = scams.filter { subset(it.row) }
            val l = legit.filter { subset(it.row) }
            val miss = s.count { !caught(it) }
            val asScam = s.count { it.r.verdict == TollVerdict.LOOKS_LIKE_SCAM }
            val fp = l.count { it.r.verdict == TollVerdict.LOOKS_LIKE_SCAM }
            val unv = l.count { it.r.verdict == TollVerdict.UNVERIFIED }
            sb.append("| $title | ${s.size} | ${s.size - miss} | ${pct(s.size - miss, s.size)} | ${pct(asScam, s.size)} | ${l.size} | $fp | ${pct(fp, l.size)} | $unv |\n")
        }
        sb.append("| slice | scam rows | caught | recall | LOOKS_LIKE_SCAM | legit rows | flagged scam | FP rate | legit UNVERIFIED |\n|---|---|---|---|---|---|---|---|---|\n")
        section("ALL") { true }
        section("generated set only (dev + heldout)") { it.split != "challenge" }
        section("challenge set only (hand-written, frozen before first run)") { it.split == "challenge" }
        section("generated dev split (30%, looked at while developing)") { it.split == "dev" }
        section("generated heldout split (70%, not looked at while tuning)") { it.split == "heldout" }
        for (op in listOf("EZPASS_NY", "SUNPASS", "FASTRAK", "TOLL_ROADS", "TXTAG", "OTHER_TOLL", "PARKING", "DELIVERY", "NONE")) section("operator $op") { it.operator == op }
        for (p in listOf("public", "reconstructed")) section("provenance $p") { it.provenance == p }
        sb.append("\nVerdict counts, scam rows: ")
        sb.append(TollVerdict.values().joinToString { v -> "$v=${scams.count { it.r.verdict == v }}" })
        sb.append("\nVerdict counts, legit rows: ")
        sb.append(TollVerdict.values().joinToString { v -> "$v=${legit.count { it.r.verdict == v }}" })
        sb.append("\n\n### Missed scams (not LOOKS_LIKE_SCAM / UNVERIFIED)\n")
        scams.filter { !caught(it) }.forEach { sb.append("- ${it.row.id} [${it.row.operator}] ${it.r.verdict} :: ${it.row.text.take(140)} :: ${it.row.techniques.joinToString("/")}\n") }
        sb.append("\n### Legitimate rows flagged LOOKS_LIKE_SCAM\n")
        legit.filter { it.r.verdict == TollVerdict.LOOKS_LIKE_SCAM }.forEach { sb.append("- ${it.row.id} :: ${it.row.text.take(140)} :: ${it.r.reasons.joinToString(" | ")}\n") }
        sb.append("\n### Scam rows that are only UNVERIFIED (caught, but not called scam)\n")
        scams.filter { it.r.verdict == TollVerdict.UNVERIFIED }.forEach { sb.append("- ${it.row.id} [${it.row.operator}] :: ${it.row.text.take(110)} :: ${it.row.techniques.joinToString("/")}\n") }
        sb.append("\n### Legitimate rows by verdict (non-OFFICIAL)\n")
        legit.filter { it.r.verdict != TollVerdict.OFFICIAL_DOMAIN_BUT_VERIFY }.forEach { sb.append("- ${it.row.id} [${it.row.operator}] ${it.r.verdict} :: ${it.row.text.take(100)}\n") }
        val dir = File("build/reports/tollcheck").also { it.mkdirs() }
        File(dir, "report.md").writeText(sb.toString())
        println("\n===== TOLLCHECK REPORT =====\n$sb")

        // Hard invariant: a scam must never be called OFFICIAL.
        val official = scams.filter { it.r.verdict == TollVerdict.OFFICIAL_DOMAIN_BUT_VERIFY }
        assertTrue("scam rows called OFFICIAL: ${official.map { it.row.id }}", official.isEmpty())
        val recall = scams.count { caught(it) }.toDouble() / scams.size
        val fpRate = legit.count { it.r.verdict == TollVerdict.LOOKS_LIKE_SCAM }.toDouble() / legit.size
        assertTrue("scam recall %.3f is below the 0.95 gate".format(recall), recall >= 0.95)
        assertTrue("legit false-positive rate %.3f is above the 0.02 gate".format(fpRate), fpRate <= 0.02)
        assertFalse(legit.isEmpty())
    }

    @Test fun `every lookalike scam is called LOOKS_LIKE_SCAM or UNVERIFIED and never OFFICIAL`() {
        val lookalike = outcomes.filter { it.row.isScam && it.row.techniques.any { t -> t in setOf("lookalike-domain", "unicode-lookalike", "punycode-host", "userinfo-trick", "brand-as-subdomain", "brand-in-path") } }
        assertTrue(lookalike.size > 80)
        assertTrue(lookalike.none { it.r.verdict == TollVerdict.OFFICIAL_DOMAIN_BUT_VERIFY })
    }
}
