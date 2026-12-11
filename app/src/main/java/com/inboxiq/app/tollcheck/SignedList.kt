package com.inboxiq.app.tollcheck

/** One official domain of a toll operator. [role] is primary, redirect_alias, operational_billing or informational. */
data class OfficialDomain(val domain: String, val role: String, val status: String)

/** A sender short code. [confirmedByOperator] is false when it is only reported by news coverage. */
data class SenderCode(val code: String, val confirmedByOperator: Boolean)

data class TollOperator(
    val id: String,
    val displayName: String,
    val homeState: String,
    val brandTokens: List<String>,
    val officialDomains: List<OfficialDomain>,
    /** Where the user is taken to open the official site. Always taken from this list, never from a message. */
    val paymentUrls: List<String>,
    val androidPackages: List<String>,
    val senderCodes: List<SenderCode>,
    /** never | limited | unknown: does the operator say it asks for payment by text? */
    val paymentRequestByText: String,
)

/**
 * The signed operator list (schema in docs/TOLLCHECK_PHASE0.md and toll_operators.json). In phase 0 the signature block is a
 * placeholder, so [isSigned] is always false and nothing may ship this list until a real signing key and verification exist.
 */
class SignedList(
    val schemaVersion: Int,
    val listVersion: String,
    val signatureStatus: String,
    val operators: List<TollOperator>,
) {
    val isSigned: Boolean get() = signatureStatus == "SIGNED"

    companion object {
        const val SUPPORTED_SCHEMA = 1

        @Suppress("UNCHECKED_CAST")
        fun parse(json: String): SignedList {
            val root = MiniJson.parse(json) as? Map<String, Any?> ?: throw IllegalArgumentException("List must be a JSON object")
            val schema = (root["schemaVersion"] as? Double)?.toInt() ?: throw IllegalArgumentException("schemaVersion missing")
            require(schema == SUPPORTED_SCHEMA) { "Unsupported schemaVersion $schema" }
            val sig = root["signature"] as? Map<String, Any?> ?: emptyMap()
            val ops = (root["operators"] as? List<Any?> ?: throw IllegalArgumentException("operators missing")).map { o ->
                val m = o as Map<String, Any?>
                fun strs(key: String) = (m[key] as? List<Any?>).orEmpty().map { it.toString() }
                fun maps(key: String) = (m[key] as? List<Any?>).orEmpty().map { it as Map<String, Any?> }
                TollOperator(
                    id = m["id"] as String,
                    displayName = m["displayName"] as String,
                    homeState = m["homeState"] as? String ?: "",
                    brandTokens = strs("brandTokens"),
                    officialDomains = maps("officialDomains").map {
                        OfficialDomain((it["domain"] as String).lowercase(), it["role"] as? String ?: "", it["status"] as? String ?: "")
                    },
                    paymentUrls = maps("paymentPaths").mapNotNull { it["url"] as? String },
                    androidPackages = maps("androidApps").mapNotNull { it["package"] as? String },
                    senderCodes = maps("senderShortCodes").map { SenderCode(it["code"] as String, it["confirmedByOperator"] == true) },
                    paymentRequestByText = ((m["textPolicy"] as? Map<String, Any?>)?.get("paymentRequestByText") as? String) ?: "unknown",
                )
            }
            return SignedList(schema, root["listVersion"] as? String ?: "", sig["status"] as? String ?: "MISSING", ops)
        }
    }
}
