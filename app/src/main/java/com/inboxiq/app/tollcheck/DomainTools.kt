package com.inboxiq.app.tollcheck

import java.net.IDN
import java.text.Normalizer

/** Pure string helpers for host comparison. Nothing here resolves, fetches or opens anything. */
internal object DomainTools {
    private val multiPartSuffixes = setOf(
        "co.uk", "org.uk", "gov.uk", "com.au", "gov.au", "co.nz", "co.in", "co.jp", "com.br", "com.mx", "co.za", "com.sg", "com.cn", "com.hk",
    )

    val shorteners = setOf(
        "bit.ly", "bitly.com", "tinyurl.com", "t.co", "goo.gl", "is.gd", "ow.ly", "cutt.ly", "rb.gy", "shorturl.at", "tiny.cc", "rebrand.ly",
        "buff.ly", "t.ly", "bit.do", "v.gd", "s.id", "lnkd.in", "qr.ae", "tr.im", "clck.ru", "u.to", "1url.com", "soo.gd", "short.io",
        "dlvr.it", "adf.ly", "x.co", "gg.gg", "cli.re", "zpr.io", "t2m.io", "snip.ly", "mcaf.ee", "tr.ee", "shorte.st", "bl.ink", "linktr.ee",
    )

    /** TLDs that carry a disproportionate share of throwaway phishing domains. A hint only; never decisive alone. */
    val oddTlds = setOf(
        "top", "xyz", "click", "icu", "vip", "cc", "live", "shop", "buzz", "help", "cfd", "sbs", "cyou", "rest", "monster", "work", "support",
        "tk", "ml", "ga", "cf", "gq", "ws", "su", "pw", "bond", "quest", "zip", "info", "link", "site", "online", "club", "today", "ltd", "one",
    )

    /** Words that make a throwaway domain look like a payment page. */
    val lureWords = listOf("toll", "parking", "citation", "violation", "invoice", "bill", "parcel", "redeliver", "customs", "postal", "fine", "ticket")

    /** Registered domain: last two labels, or three under a known two-part suffix. IP-literals are returned whole. */
    fun registeredDomain(host: String): String {
        val labels = host.split('.').filter { it.isNotEmpty() }
        if (labels.size <= 2) return labels.joinToString(".")
        val lastTwo = labels.takeLast(2).joinToString(".")
        return if (lastTwo in multiPartSuffixes) labels.takeLast(3).joinToString(".") else lastTwo
    }

    fun tld(host: String): String = host.substringAfterLast('.')

    /** The part of the registered domain before the public suffix ("e-zpassny" for e-zpassny.com, "foo" for foo.co.uk). */
    fun registeredLabel(host: String): String = registeredDomain(host).substringBefore('.')

    fun isIpHost(host: String): Boolean {
        if (Regex("^\\d{1,3}(\\.\\d{1,3}){3}$").matches(host)) return true
        if (Regex("^\\d{6,10}$").matches(host)) return true // decimal-integer IPv4
        if (Regex("^0x[0-9a-f]+$", RegexOption.IGNORE_CASE).matches(host)) return true // hex IPv4
        return host.startsWith("[")
    }

    fun hasNonAscii(s: String): Boolean = s.any { it.code > 127 }

    /** Punycode form of a host, or the host unchanged if it cannot be converted. */
    fun toAscii(host: String): String = try { IDN.toASCII(host, IDN.ALLOW_UNASSIGNED).lowercase() } catch (e: Exception) { host.lowercase() }

    private val confusables: Map<Char, Char> = buildMap {
        // Cyrillic look-alikes (a e o p c y x s i j h d q w k m h b l)
        put('\u0430', 'a'); put('\u0435', 'e'); put('\u043e', 'o'); put('\u0440', 'p'); put('\u0441', 'c'); put('\u0443', 'y')
        put('\u0445', 'x'); put('\u0455', 's'); put('\u0456', 'i'); put('\u0458', 'j'); put('\u04bb', 'h'); put('\u0501', 'd')
        put('\u051b', 'q'); put('\u051d', 'w'); put('\u043a', 'k'); put('\u043c', 'm'); put('\u043d', 'h'); put('\u0432', 'b')
        put('\u04cf', 'l'); put('\u0442', 't')
        // Greek look-alikes
        put('\u03bf', 'o'); put('\u03b1', 'a'); put('\u03bd', 'v'); put('\u03c5', 'u'); put('\u03c1', 'p'); put('\u03c4', 't')
        put('\u03b9', 'i'); put('\u03ba', 'k'); put('\u03b5', 'e'); put('\u03b3', 'y')
        // dashes and dots that look like '-' and '.'
        for (c in "\u2010\u2011\u2012\u2013\u2014\u2015\u2212\uff0d\u2043\ufe63") put(c, '-')
        for (c in "\u3002\uff0e\uff61\u2024") put(c, '.')
        put('\u0131', 'i') // dotless i
    }

    /**
     * Lower-case, strip accents and fold look-alike letters (Cyrillic, Greek, full-width) to ASCII. Used ONLY to detect that a
     * host imitates an official one; the folded text is never used to decide a host is official.
     */
    fun skeleton(host: String): String {
        val nfd = Normalizer.normalize(host, Normalizer.Form.NFKD)
        val sb = StringBuilder()
        for (ch in nfd.lowercase()) {
            val type = Character.getType(ch)
            // accents, and invisible format characters (zero-width space/joiner, soft hyphen) used to split a name
            if (type == Character.NON_SPACING_MARK.toInt() || type == Character.FORMAT.toInt()) continue
            sb.append(confusables[ch] ?: ch)
        }
        return sb.toString()
    }

    /** Digit/letter swaps and multi-letter tricks folded for typo comparison ("ezpa55ny" -> "ezpassny", "rn" -> "m"). */
    fun typoSkeleton(label: String): String {
        val s = skeleton(label).replace("-", "").replace("_", "")
        val sb = StringBuilder()
        for (ch in s) {
            sb.append(
                when (ch) { '0' -> 'o'; '1' -> 'l'; '3' -> 'e'; '4' -> 'a'; '5' -> 's'; '7' -> 't'; '$' -> 's'; else -> ch },
            )
        }
        return sb.toString().replace("vv", "w").replace("rn", "m")
    }

    /** Optimal-string-alignment distance (insert, delete, substitute, adjacent swap). */
    fun editDistance(a: String, b: String): Int {
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) for (j in 1..b.length) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            var v = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost)
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) v = minOf(v, d[i - 2][j - 2] + 1)
            d[i][j] = v
        }
        return d[a.length][b.length]
    }

    /** True if some window of [haystack] is within one edit of [token]. Exact substring only when the token is short. */
    fun containsFuzzy(haystack: String, token: String): Boolean {
        if (token.isEmpty()) return false
        if (haystack.contains(token)) return true
        if (token.length < 6) return false
        for (len in (token.length - 1)..(token.length + 1)) {
            if (len > haystack.length) continue
            for (start in 0..(haystack.length - len)) {
                if (editDistance(haystack.substring(start, start + len), token) <= 1) return true
            }
        }
        return false
    }
}
