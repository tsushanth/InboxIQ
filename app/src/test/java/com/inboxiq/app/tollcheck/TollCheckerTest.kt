package com.inboxiq.app.tollcheck

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TollCheckerTest {
    private val list = TollTestData.signedList()
    private val checker = TollChecker(list)
    private fun v(text: String, sender: String? = null) = checker.check(text, sender).verdict

    @Test fun `signed list parses and is explicitly unsigned in phase 0`() {
        assertEquals(1, list.schemaVersion)
        assertEquals(5, list.operators.size)
        assertFalse("phase 0 list must never claim to be signed", list.isSigned)
        assertEquals(listOf("EZPASS_NY", "SUNPASS", "FASTRAK", "TOLL_ROADS", "TXTAG"), list.operators.map { it.id })
        list.operators.forEach { assertTrue("${it.id} needs an official domain", it.officialDomains.isNotEmpty()) }
    }

    @Test fun `every listed domain and payment path is itself recognised as official`() {
        list.operators.forEach { op ->
            op.officialDomains.forEach { d ->
                val k = checker.assess(UrlTools.parse("https://${d.domain}/x")!!).kind
                assertEquals("${op.id} ${d.domain}", LinkKind.OFFICIAL, k)
            }
            op.paymentUrls.forEach { u ->
                assertEquals("${op.id} $u", LinkKind.OFFICIAL, checker.assess(UrlTools.parse(u)!!).kind)
            }
        }
    }

    @Test fun `exact official domain is the best outcome and still says verify`() {
        val r = checker.check("SunPass: Your prepaid balance is low. Add funds at sunpass.com or in the app.", "786727")
        assertEquals(TollVerdict.OFFICIAL_DOMAIN_BUT_VERIFY, r.verdict)
        assertEquals("SUNPASS", r.operatorId)
        assertTrue(r.reasons.any { it.contains("Open the site yourself") })
    }

    @Test fun `subdomain of an official domain matches, with case, port and trailing dot`() {
        assertEquals(TollVerdict.OFFICIAL_DOMAIN_BUT_VERIFY, v("The Toll Roads: statement ready https://SECURE.TheTollRoads.com/accounts/login"))
        assertEquals(TollVerdict.OFFICIAL_DOMAIN_BUT_VERIFY, v("The Toll Roads: statement ready https://secure.thetollroads.com:443/x"))
        assertEquals(TollVerdict.OFFICIAL_DOMAIN_BUT_VERIFY, v("FasTrak: balance low, add funds. https://www.bayareafastrak.org./en/routers/invoice.html"))
    }

    @Test fun `official name as a prefix of another host is not official`() {
        listOf(
            "SunPass: unpaid toll \$4.50, pay within 24 hours https://sunpass.com.fl-tollpay.example/pay",
            "SunPass: unpaid toll \$4.50, pay within 24 hours https://sunpass.com-pay.example/pay",
            "SunPass: unpaid toll \$4.50, pay within 24 hours https://login.sunpass.com.evil.example/pay",
        ).forEach { assertEquals(it, TollVerdict.LOOKS_LIKE_SCAM, v(it)) }
    }

    @Test fun `userinfo trick goes to the host after the at sign`() {
        val r = checker.check("E-ZPass NY: toll due. https://e-zpassny.com@pay-tolls.example/now")
        assertEquals(TollVerdict.LOOKS_LIKE_SCAM, r.verdict)
        assertEquals(LinkKind.USERINFO_TRICK, r.links.single().kind)
    }

    @Test fun `unicode and fullwidth look-alikes are never official`() {
        val cyr = "e-zpаssny.com"      // Cyrillic a
        val full = "ｓunpass.com"         // fullwidth s
        val dash = "e－zpassny.com"       // fullwidth hyphen
        for (h in listOf(cyr, full, dash)) {
            val r = checker.check("Pay your unpaid toll of \$6.99 today to avoid a fee: https://$h/pay")
            assertNotEquals(h, TollVerdict.OFFICIAL_DOMAIN_BUT_VERIFY, r.verdict)
            assertEquals(h, TollVerdict.LOOKS_LIKE_SCAM, r.verdict)
            assertTrue(h, r.links.single().kind == LinkKind.CONFUSABLE)
        }
    }

    @Test fun `punycode host written as xn is flagged`() {
        val r = checker.check("Unpaid toll \$3.20, pay now https://xn--e-zpassny-0qf.com/pay")
        assertEquals(TollVerdict.LOOKS_LIKE_SCAM, r.verdict)
    }

    @Test fun `typosquats and other endings of an official name are flagged`() {
        listOf("e-zpassnyy.com", "sunpaas.example", "sunpass.us", "txtagg.org", "bayareafastrack.org", "thetollr0ads.com", "txtag.com").forEach { host ->
            val r = checker.check("Final notice: unpaid toll \$9.40. Pay within 24 hours to avoid a \$50 fine https://$host/pay")
            assertTrue("$host -> ${r.verdict}", r.verdict == TollVerdict.LOOKS_LIKE_SCAM)
        }
    }

    @Test fun `shortener with toll payment demand is a scam signal`() {
        assertEquals(TollVerdict.LOOKS_LIKE_SCAM, v("Unpaid toll \$12.51. Pay within 12 hours or face a late fee https://bit.ly/3xQ9aZk"))
    }

    @Test fun `official domain with pressure from an unlisted sender is only unverified`() {
        val t = "SunPass: Unpaid toll \$12.40 on your account. Details at sunpass.com. To avoid a \$50 penalty call 1-855-555-0143 within 24 hours."
        assertEquals(TollVerdict.UNVERIFIED, v(t, "+12125550143"))
        assertEquals(TollVerdict.UNVERIFIED, v(t, null))
        assertEquals("SunPass says it never asks for payment by text, so even its own code does not lift this", TollVerdict.UNVERIFIED, v(t, "786727"))
    }

    @Test fun `account notice with penalty wording from the listed sender is not flagged`() {
        val t = "EZPNY: Your account is suspended because the replenishment payment failed. Update your card at e-zpassny.com to reinstate it."
        assertEquals(TollVerdict.OFFICIAL_DOMAIN_BUT_VERIFY, v(t, "39769"))
        assertEquals(TollVerdict.UNVERIFIED, v(t, "+12125550143"))
    }

    @Test fun `phone number and reply lures without links`() {
        assertEquals(TollVerdict.LOOKS_LIKE_SCAM, v("TxTag Collections: your toll account is delinquent (\$89.50). Call 1-855-555-0138 now to avoid legal action."))
        assertEquals(TollVerdict.LOOKS_LIKE_SCAM, v("E-ZPass: unpaid toll \$7.25 on your plate. Reply YES to receive your payment link and avoid a \$25 late fee."))
    }

    @Test fun `unlisted operator notices are unverified, not scam`() {
        assertEquals(TollVerdict.UNVERIFIED, v("NTTA: Your TollTag account balance is low. Log in at ntta.org to add funds."))
    }

    @Test fun `unrelated messages are not toll related`() {
        assertEquals(TollVerdict.NOT_TOLL_RELATED, v("Running late, see you at 7. Photos: https://photos.example.com/a"))
        assertEquals(TollVerdict.NOT_TOLL_RELATED, v("lol the toll on the bridge is crazy, got home an hour late"))
        assertEquals(TollVerdict.NOT_TOLL_RELATED, v("Your Chase card ending 4821 was used for \$42.17 at Shell.", "33789"))
        assertEquals(TollVerdict.NOT_TOLL_RELATED, v(""))
    }

    @Test fun `official site to open comes from the list, never from the message`() {
        val lure = "E-ZPass NY: unpaid toll \$6.99, pay within 24 hours https://e-zpassny-pay.example/pay"
        val r = checker.check(lure)
        assertEquals(TollVerdict.LOOKS_LIKE_SCAM, r.verdict)
        assertNotNull(r.officialSiteToOpen)
        assertTrue(list.operators.any { op -> r.officialSiteToOpen in op.paymentUrls })
        assertFalse(r.officialSiteToOpen!!.contains("example"))
        assertNull(checker.check("See you at lunch").officialSiteToOpen)
    }

    @Test fun `no reason text ever calls anything safe or real`() {
        val banned = Regex("\\b(safe|safely|legit\\w*|genuine|trusted|verified|guarantee\\w*|authentic|is real|secure to pay)\\b", RegexOption.IGNORE_CASE)
        TollTestData.rows().forEach { row ->
            val r = checker.check(row.text, row.sender)
            r.reasons.forEach { assertFalse("${row.id}: '$it'", banned.containsMatchIn(it)) }
        }
        assertEquals(
            setOf("LOOKS_LIKE_SCAM", "OFFICIAL_DOMAIN_BUT_VERIFY", "NOT_TOLL_RELATED", "UNVERIFIED"),
            TollVerdict.values().map { it.name }.toSet(),
        )
    }

    @Test fun `url extraction ignores prices, emails and abbreviations`() {
        val urls = UrlTools.extract("Pay \$12.51 now. Questions: customerservice@sunpass.com. See e.g. the U.S. rules, 10.5 miles. Visit sunpass.com.")
        assertEquals(listOf("sunpass.com"), urls.map { it.host })
    }

    @Test fun `defanged and backslash links are read as written`() {
        val r = UrlTools.extract("go to hxxps://pay-tolls[.]example/x now")
        assertEquals("pay-tolls.example", r.single().host)
        val b = UrlTools.parse("https://e-zpassny.com\\@evil.example/p")
        assertEquals("e-zpassny.com", b!!.host)
    }

    @Test fun `edit distance counts a swap as one`() {
        assertEquals(1, DomainTools.editDistance("sunpass", "sunpsas"))
        assertEquals(2, DomainTools.editDistance("txtag", "txtgaa"))
    }
}
