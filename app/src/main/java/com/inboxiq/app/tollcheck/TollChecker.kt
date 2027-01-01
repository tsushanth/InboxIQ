package com.inboxiq.app.tollcheck

/**
 * Phase 0 "Is this real?" check for unpaid-toll style texts. Pure Kotlin, on device, no network, no model.
 *
 * Rules it follows (docs/TOLLCHECK_PHASE0.md):
 *  - Links are only read, never opened or fetched.
 *  - Official means "on our signed list", nothing else. Look-alike characters are never folded INTO an official match.
 *  - The most positive verdict is [TollVerdict.OFFICIAL_DOMAIN_BUT_VERIFY]; no verdict says a payment is safe.
 *  - The site to open comes from the list, never from the message.
 */
class TollChecker(private val list: SignedList) {
    private data class OfficialEntry(val domain: String, val role: String, val op: TollOperator)

    private val officialEntries: List<OfficialEntry> = list.operators.flatMap { op -> op.officialDomains.map { OfficialEntry(it.domain, it.role, op) } }
    private val nameChecked: List<OfficialEntry> = officialEntries.filter { it.role != "informational" }
    private val brandTokens: List<Pair<String, TollOperator>> =
        list.operators.flatMap { op -> op.brandTokens.map { DomainTools.typoSkeleton(it) to op } }.filter { it.first.length >= 4 }

    fun check(text: String, senderAddress: String? = null): TollCheckResult {
        val sig = MessageSignals.read(text)
        val sender = SenderInfo.of(senderAddress)
        val links = UrlTools.extract(text).map { assess(it) }
        val claimed = claimedOperator(text, links)
        val reasons = ArrayList<String>()

        fun result(v: TollVerdict, op: TollOperator? = claimed): TollCheckResult {
            val site = if (v == TollVerdict.NOT_TOLL_RELATED) null else op?.paymentUrls?.firstOrNull()
            return TollCheckResult(v, reasons.toList(), op?.id, links, site)
        }

        val impersonation = links.filter { it.impersonation }
        val oddHosts = links.filter { it.kind == LinkKind.SHORTENER || it.kind == LinkKind.IP_HOST || it.kind == LinkKind.NON_ASCII_HOST }
        val unknown = links.filter { it.kind == LinkKind.UNKNOWN }
        val officialLinks = links.filter { it.kind == LinkKind.OFFICIAL }
        val senderCodeMatches = claimedOrLinked(officialLinks, claimed)?.senderCodes?.any { it.code == sender.digits && sender.kind == TollSenderKind.SHORT_CODE } == true

        // 1. A link that imitates an official domain is decisive, whatever the wording.
        if (impersonation.isNotEmpty()) {
            impersonation.forEach { reasons.add(it.note) }
            reasons.add("Do not open this link. Real toll agencies are reached by typing their own address or using their own app.")
            addSenderReasons(reasons, sender, claimed)
            return result(TollVerdict.LOOKS_LIKE_SCAM, impersonation.firstNotNullOfOrNull { op(it.operatorId) } ?: claimed)
        }

        // 2. Shortened, numeric or non-ASCII links on a payment demand hide where they lead.
        if (oddHosts.isNotEmpty()) {
            if (sig.topic && sig.demandScore >= 2) {
                oddHosts.forEach { reasons.add(it.note) }
                addSignalReasons(reasons, sig)
                reasons.add("A real toll bill does not need to hide its address.")
                return result(TollVerdict.LOOKS_LIKE_SCAM)
            }
            if (sig.tollTopic) {
                oddHosts.forEach { reasons.add(it.note) }
                reasons.add("The text mentions tolls but we cannot see where the link leads.")
                return result(TollVerdict.UNVERIFIED)
            }
        }

        // 3. Links to domains we do not know.
        if (unknown.isNotEmpty()) {
            val lureDomain = unknown.any { l -> DomainTools.lureWords.any { DomainTools.registeredLabel(l.url.hostAscii).contains(it) } }
            val oddSender = sender.kind in setOf(TollSenderKind.NON_US_NUMBER, TollSenderKind.EMAIL_GATEWAY, TollSenderKind.UNKNOWN)
            val regionOff = regionMismatch(claimed, sig)
            val score = sig.demandScore + (if (lureDomain) 1 else 0) + (if (regionOff) 1 else 0) + (if (oddSender && sig.topic) 1 else 0)
            if (sig.topic && sig.pressure && score >= 3) {
                unknown.forEach { reasons.add(it.note) }
                addSignalReasons(reasons, sig)
                if (lureDomain) reasons.add("The web address is built from payment words (toll, bill, invoice, parking...), which is typical of throwaway pages.")
                if (regionOff) reasons.add(regionNote(claimed, sig))
                addSenderReasons(reasons, sender, claimed)
                return result(TollVerdict.LOOKS_LIKE_SCAM)
            }
            if (sig.tollTopic || (sig.topic && sig.demandsAction)) {
                unknown.forEach { reasons.add(it.note) }
                reasons.add("This looks like a toll or fee notice, but we cannot match the sender or the link to an operator on our list.")
                reasons.add("Do not pay from this message. Check your account on the operator's own site or app.")
                return result(TollVerdict.UNVERIFIED)
            }
            reasons.add("No toll or fee demand found in this message.")
            return result(TollVerdict.NOT_TOLL_RELATED, null)
        }

        // 4. Every link is on the signed list.
        if (officialLinks.isNotEmpty()) {
            val op = claimedOrLinked(officialLinks, claimed)
            officialLinks.forEach { reasons.add(it.note) }
            val neverByText = op?.paymentRequestByText == "never"
            if (sig.pressure && (!senderCodeMatches || neverByText)) {
                reasons.add("The text uses deadline or penalty wording" + if (senderCodeMatches) "." else ", and the sender is not one ${op?.displayName ?: "the operator"} publishes.")
                if (neverByText) reasons.add("${op?.displayName} says it does not ask for payment by text.")
                reasons.add("Do not pay from this message. Open the operator's site yourself and check your account.")
                return result(TollVerdict.UNVERIFIED, op)
            }
            if (sig.pressure && senderCodeMatches) reasons.add("The sender matches a code ${op?.displayName ?: "the operator"} lists for its texts.")
            reasons.add("A text alone never proves you owe a toll. Open the site yourself (type the address or use the official app) and look at your account before paying anything.")
            return result(TollVerdict.OFFICIAL_DOMAIN_BUT_VERIFY, op)
        }

        // 5. No links at all.
        if (sig.topic && (sig.claimsDebt || sig.payDemand || sig.replyTrick || (sig.phoneNumberInText && sig.demandsAction))) {
            addSignalReasons(reasons, sig)
            if (sig.replyTrick) reasons.add("Asking you to reply so a link 'activates' is a known way to get past spam filters.")
            if (sig.phoneNumberInText) reasons.add("It asks you to call a number from the text. Use the number on the operator's own website or on your transponder paperwork instead.")
            addSenderReasons(reasons, sender, claimed)
            if (sig.pressure && sig.demandScore >= 3) return result(TollVerdict.LOOKS_LIKE_SCAM)
            reasons.add("Do not pay or call from this message.")
            return result(TollVerdict.UNVERIFIED)
        }
        reasons.add("No toll or fee demand found in this message.")
        return result(TollVerdict.NOT_TOLL_RELATED, null)
    }

    // ---- links ----

    internal fun assess(u: ParsedUrl): LinkAssessment {
        val shown = u.host
        if (u.hasUserInfo) {
            val ui = u.userInfo.orEmpty()
            val named = officialEntries.firstOrNull { ui.lowercase().contains(it.domain) || DomainTools.typoSkeleton(ui).contains(DomainTools.typoSkeleton(it.domain.substringBefore('.'))) }
            return LinkAssessment(u, LinkKind.USERINFO_TRICK, named?.op?.id,
                "The link puts a name before an @ sign (\"${u.userInfo}@$shown\"). Browsers ignore that part and go to $shown, so it is a way to make a link look official.")
        }
        if (u.isShortener) return LinkAssessment(u, LinkKind.SHORTENER, null, "The link is shortened ($shown), so the real destination is hidden.")
        if (u.isIp) return LinkAssessment(u, LinkKind.IP_HOST, null, "The link goes to a bare number ($shown) instead of a named website. Toll agencies use their own names.")

        val nonAscii = u.isNonAscii
        if (nonAscii) {
            val sk = DomainTools.skeleton(u.host)
            val hit = officialEntries.firstOrNull { sk == it.domain || sk.endsWith(".${it.domain}") }
            return if (hit != null) {
                LinkAssessment(u, LinkKind.CONFUSABLE, hit.op.id,
                    "The link is written with look-alike characters (${u.hostAscii}) to imitate ${hit.domain}, a ${hit.op.displayName} domain.")
            } else {
                LinkAssessment(u, LinkKind.NON_ASCII_HOST, brandOperator(sk)?.id, "The link uses unusual characters in its web address ($shown), a common way to imitate a known site.")
            }
        }

        // Official match: ASCII host equal to, or a subdomain of, a listed domain. Plain-looking ports only.
        val official = officialEntries.firstOrNull { u.host == it.domain || u.host.endsWith(".${it.domain}") }
        if (official != null && (u.port == null || u.port == 80 || u.port == 443)) {
            return LinkAssessment(u, LinkKind.OFFICIAL, official.op.id,
                "The link goes to ${u.host}, which is on our list of ${official.op.displayName} official domains.")
        }

        val registered = DomainTools.registeredDomain(u.host)
        val core = DomainTools.registeredLabel(u.host)
        val coreSk = DomainTools.typoSkeleton(core)
        val subPart = u.host.removeSuffix(registered).trimEnd('.')
        val subSk = DomainTools.typoSkeleton(subPart)
        val tail = (u.path).lowercase()

        // Official name appearing only as subdomain / path of another host
        officialEntries.firstOrNull { subPart.isNotEmpty() && (subPart.contains(it.domain) || subPart.contains(it.domain.substringBefore('.'))) }?.let {
            return LinkAssessment(u, LinkKind.BRAND_IN_SUBDOMAIN_OR_PATH, it.op.id,
                "The address contains \"${it.domain.substringBefore('.')}\" only as a prefix of a different site (the real site here is $registered).")
        }
        brandTokens.firstOrNull { subPart.isNotEmpty() && subSk.contains(it.first) }?.let {
            return LinkAssessment(u, LinkKind.BRAND_IN_SUBDOMAIN_OR_PATH, it.second.id,
                "The address uses ${it.second.displayName}'s name as a prefix of a different site (the real site here is $registered).")
        }
        officialEntries.firstOrNull { tail.contains(it.domain) }?.let {
            return LinkAssessment(u, LinkKind.BRAND_IN_SUBDOMAIN_OR_PATH, it.op.id,
                "The official name ${it.domain} appears only in the path of the link; the site itself is $registered.")
        }
        brandTokens.firstOrNull { it.first.length >= 5 && DomainTools.typoSkeleton(tail).contains(it.first) }?.let {
            return LinkAssessment(u, LinkKind.BRAND_IN_SUBDOMAIN_OR_PATH, it.second.id,
                "${it.second.displayName}'s name appears only in the path of the link; the site itself is $registered.")
        }

        // Same name, other ending, or a typo or two away
        nameChecked.forEach { e ->
            val offLabel = e.domain.substringBefore('.')
            val offSk = DomainTools.typoSkeleton(offLabel)
            if (registered != DomainTools.registeredDomain(e.domain)) {
                val max = if (offSk.length <= 6) 1 else 2
                if (coreSk == offSk || (offSk.length >= 5 && DomainTools.editDistance(coreSk, offSk) <= max)) {
                    return LinkAssessment(u, LinkKind.TYPO_OR_TLD_SWAP, e.op.id,
                        "The web address ($registered) is almost the same as ${DomainTools.registeredDomain(e.domain)}, a ${e.op.displayName} domain, but it is not that site.")
                }
            }
        }
        brandTokens.firstOrNull { DomainTools.containsFuzzy(coreSk, it.first) }?.let {
            return LinkAssessment(u, LinkKind.BRAND_IN_DOMAIN, it.second.id,
                "The web address ($registered) uses ${it.second.displayName}'s name but is not one of its domains.")
        }

        val oddTld = DomainTools.tld(u.host) in DomainTools.oddTlds
        val note = "The link goes to $registered, which is not on our list of toll operators' domains" +
            (if (oddTld) " and uses a .${DomainTools.tld(u.host)} ending that is common for throwaway sites." else ".")
        return LinkAssessment(u, LinkKind.UNKNOWN, null, note)
    }

    // ---- operator, region, sender, wording ----

    private fun op(id: String?): TollOperator? = list.operators.firstOrNull { it.id == id }

    private fun brandOperator(skeletonHost: String): TollOperator? {
        val s = DomainTools.typoSkeleton(skeletonHost)
        return brandTokens.firstOrNull { s.contains(it.first) }?.second
    }

    private fun claimedOperator(text: String, links: List<LinkAssessment>): TollOperator? {
        links.firstOrNull { it.operatorId != null }?.let { return op(it.operatorId) }
        val flat = DomainTools.typoSkeleton(text.replace(" ", ""))
        return brandTokens.firstOrNull { flat.contains(it.first) }?.second
    }

    private fun claimedOrLinked(official: List<LinkAssessment>, claimed: TollOperator?): TollOperator? =
        official.firstNotNullOfOrNull { op(it.operatorId) } ?: claimed

    private fun regionMismatch(op: TollOperator?, sig: MessageSignals): Boolean =
        op != null && op.homeState.isNotEmpty() && sig.mentionedStates.isNotEmpty() && op.homeState !in sig.mentionedStates

    private fun regionNote(op: TollOperator?, sig: MessageSignals) =
        "The text names ${sig.mentionedStates.sorted().joinToString("/")} but ${op?.displayName ?: "the operator it claims"} serves ${op?.homeState}."

    private fun addSenderReasons(r: MutableList<String>, s: SenderInfo, op: TollOperator?) {
        val codes = op?.senderCodes.orEmpty()
        when (s.kind) {
            TollSenderKind.EMAIL_GATEWAY -> r.add("It came from an email-to-text gateway, not a number a toll agency uses.")
            TollSenderKind.NON_US_NUMBER -> r.add("It came from a non-US phone number.")
            TollSenderKind.UNKNOWN -> r.add("The sender is hidden or missing.")
            TollSenderKind.US_NUMBER ->
                if (codes.isNotEmpty()) r.add("It came from an ordinary phone number; ${op?.displayName} lists ${codes.joinToString { it.code }} for its texts.")
            else -> Unit
        }
    }

    private fun addSignalReasons(r: MutableList<String>, s: MessageSignals) {
        if (s.claimsDebt) r.add("It claims you owe an unpaid toll or fee, which a text cannot establish.")
        if (s.urgency) r.add("It sets a deadline or uses urgent wording.")
        if (s.threat) r.add("It threatens a penalty, suspension or other consequence.")
        if (s.hasAmount && s.demandsAction) r.add("It names a small amount to pay, a pattern used so people do not question it.")
    }
}
