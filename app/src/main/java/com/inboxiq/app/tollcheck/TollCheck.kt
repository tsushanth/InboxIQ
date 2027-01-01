package com.inboxiq.app.tollcheck

/**
 * What the check concluded. There is deliberately no "safe", "verified" or "real" value: the most positive outcome is
 * [OFFICIAL_DOMAIN_BUT_VERIFY], which still tells the user to open the site themselves.
 */
enum class TollVerdict {
    /** Wording and/or link match known toll-scam patterns (lookalike domain, shortener, pressure plus unknown link, ...). */
    LOOKS_LIKE_SCAM,
    /** Every link goes to a domain on our signed list, but a text alone never proves a debt. Open the site yourself. */
    OFFICIAL_DOMAIN_BUT_VERIFY,
    /** Not about tolls, parking or delivery fees, or no payment demand. */
    NOT_TOLL_RELATED,
    /** Toll/fee wording but we cannot tell: unknown domain or no link. Do not pay from the message. */
    UNVERIFIED,
}

enum class LinkKind {
    /** Host is, or is a subdomain of, a domain on the signed list. */
    OFFICIAL,
    /** Folds to an official domain after replacing look-alike characters (Unicode, full-width). */
    CONFUSABLE,
    /** Same name as an official domain with a different ending, or within a typo or two of it. */
    TYPO_OR_TLD_SWAP,
    /** Contains an operator name (or a near-spelling) inside a different domain. */
    BRAND_IN_DOMAIN,
    /** The official name appears only as a subdomain, path or query of someone else's host. */
    BRAND_IN_SUBDOMAIN_OR_PATH,
    /** "official.com@other.host": the part before the @ is decoration, the browser goes to the part after it. */
    USERINFO_TRICK,
    SHORTENER,
    IP_HOST,
    /** Host is written with non-ASCII letters or punycode (xn--). */
    NON_ASCII_HOST,
    UNKNOWN,
}

data class LinkAssessment(val url: ParsedUrl, val kind: LinkKind, val operatorId: String?, val note: String) {
    /** Kinds that, on their own, are strong evidence of impersonation. */
    val impersonation: Boolean get() = kind in IMPERSONATION
    companion object {
        val IMPERSONATION = setOf(
            LinkKind.CONFUSABLE, LinkKind.TYPO_OR_TLD_SWAP, LinkKind.BRAND_IN_DOMAIN, LinkKind.BRAND_IN_SUBDOMAIN_OR_PATH, LinkKind.USERINFO_TRICK,
        )
    }
}

data class TollCheckResult(
    val verdict: TollVerdict,
    /** Plain-language reasons. Never says a payment is safe. */
    val reasons: List<String>,
    /** The operator the message appears to claim or link to, if any. */
    val operatorId: String?,
    val links: List<LinkAssessment>,
    /** Taken from the signed list only, never from the message. Present only when [operatorId] is known and the verdict is not NOT_TOLL_RELATED. */
    val officialSiteToOpen: String?,
)
