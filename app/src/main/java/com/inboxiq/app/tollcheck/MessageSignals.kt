package com.inboxiq.app.tollcheck

/** Wording signals read from a message. Pure regex; no model, no network. */
data class MessageSignals(
    val tollTopic: Boolean,
    val parkingTopic: Boolean,
    val deliveryTopic: Boolean,
    val claimsDebt: Boolean,
    val payDemand: Boolean,
    val urgency: Boolean,
    val threat: Boolean,
    val hasAmount: Boolean,
    val clickOrReplyPrompt: Boolean,
    val replyTrick: Boolean,
    val phoneNumberInText: Boolean,
    val mentionedStates: Set<String>,
) {
    val topic: Boolean get() = tollTopic || parkingTopic || deliveryTopic
    /** Pressure wording: a deadline or a consequence. */
    val pressure: Boolean get() = urgency || threat
    /** How many independent kinds of payment-demand wording are present (0..7). */
    val demandScore: Int get() = listOf(claimsDebt, payDemand, urgency, threat, hasAmount, clickOrReplyPrompt, replyTrick).count { it }
    /** Something asks the reader to pay or settle, not just informs. */
    val demandsAction: Boolean get() = claimsDebt || payDemand || replyTrick || threat

    companion object {
        private val I = RegexOption.IGNORE_CASE
        private val toll = Regex("\\b(toll\\w*|e-?z-?pass|sun-?pass|fast?-?t?rac?k|tx-?tag|turnpike|pike-?pass|peach ?pass|i-?pass|ez ?tag|ntta|hctra|zip ?cash|pay by plate|transponder|congestion (pricing|relief))\\b", I)
        private val parking = Regex("\\b(parking|citation|meter(ed)?|towing|towed)\\b", I)
        private val delivery = Regex("\\b(package|parcel|delivery|shipment|redeliver\\w*|customs|postage|courier|usps|ups|fedex|dhl)\\b", I)
        private val debt = Regex("\\b(outstanding|unpaid|overdue|past due|delinquent|owes?|owed|evasion|violation|unsettled|not received payment|balance (due|of))\\b", I)
        private val pay = Regex("\\b(pay|settle|clear the (outstanding )?balance|make (a )?payment|resolve)\\b", I)
        private val urgent = Regex(
            "\\b(immediately|right away|asap|urgent|final notice|last warning|final warning|act now|deadline|" +
                "within \\d+ (hours?|days?|business days)|(12|24|48|72) hours|\\d+ business days|" +
                "pay\\b[^.]{0,30}\\btoday|settle it today|today to avoid|by \\d{1,2}/\\d{1,2}|by (jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]* \\d)",
            I,
        )
        private val threatRx = Regex(
            "\\b(late fees?|penalt(y|ies)|fines?|suspen(d|ded|sion)|licen[sc]e|registration|dmv|court|summons|collections?|legal action|" +
                "towing|additional fees?|further fees?|heavy fines?|civil|reported to|hold)\\b",
            I,
        )
        private val amount = Regex("\\$\\s?\\d[\\d,]*(\\.\\d{2})?")
        private val click = Regex("\\b(click|tap|visit|follow (the|this) link|copy the link|open it again|activate the link)\\b", I)
        private val reply = Regex("\\b(reply|respond)( with)? (y|yes|1)\\b|\\breply y\\b|\\bthen exit the text\\b", I)
        private val phone = Regex("(\\+?1[-. ]?)?\\(?\\d{3}\\)?[-. ]\\d{3}[-. ]\\d{4}")
        private val statesLower = mapOf(
            "NY" to listOf("new york"), "FL" to listOf("florida"), "CA" to listOf("california"), "TX" to listOf("texas"),
            "GA" to listOf("georgia"), "IL" to listOf("illinois"), "OH" to listOf("ohio"), "NJ" to listOf("new jersey"),
            "MA" to listOf("massachusetts"), "PA" to listOf("pennsylvania"), "CO" to listOf("colorado"), "WA" to listOf("washington state"),
        )
        private val stateAbbrev = Regex("\\b(NY|FL|CA|TX|GA|IL|OH|NJ|MA|PA|CO)\\b") // case-sensitive on purpose

        fun read(text: String): MessageSignals {
            val lower = text.lowercase()
            val states = HashSet<String>()
            statesLower.forEach { (abbr, names) -> if (names.any { lower.contains(it) }) states.add(abbr) }
            stateAbbrev.findAll(text).forEach { states.add(it.value) }
            return MessageSignals(
                tollTopic = toll.containsMatchIn(text),
                parkingTopic = parking.containsMatchIn(text),
                deliveryTopic = delivery.containsMatchIn(text),
                claimsDebt = debt.containsMatchIn(text),
                payDemand = pay.containsMatchIn(text),
                urgency = urgent.containsMatchIn(text),
                threat = threatRx.containsMatchIn(text),
                hasAmount = amount.containsMatchIn(text),
                clickOrReplyPrompt = click.containsMatchIn(text),
                replyTrick = reply.containsMatchIn(text),
                phoneNumberInText = phone.containsMatchIn(text),
                mentionedStates = states,
            )
        }
    }
}

/** What kind of sender a message came from. Codes are compared as digits only. */
enum class TollSenderKind { SHORT_CODE, US_NUMBER, NON_US_NUMBER, EMAIL_GATEWAY, ALPHA_ID, UNKNOWN }

data class SenderInfo(val kind: TollSenderKind, val digits: String) {
    companion object {
        fun of(address: String?): SenderInfo {
            val a = address?.trim().orEmpty()
            if (a.isEmpty()) return SenderInfo(TollSenderKind.UNKNOWN, "")
            if (a.contains('@')) return SenderInfo(TollSenderKind.EMAIL_GATEWAY, "")
            val digits = a.filter { it.isDigit() }
            val hasLetters = a.any { it.isLetter() }
            if (hasLetters) return SenderInfo(TollSenderKind.ALPHA_ID, "")
            if (a.startsWith("+") && !a.startsWith("+1")) return SenderInfo(TollSenderKind.NON_US_NUMBER, digits)
            if (digits.length in 3..8) return SenderInfo(TollSenderKind.SHORT_CODE, digits)
            if (digits.length == 10 || (digits.length == 11 && digits.startsWith("1"))) return SenderInfo(TollSenderKind.US_NUMBER, digits)
            return SenderInfo(TollSenderKind.UNKNOWN, digits)
        }
    }
}
