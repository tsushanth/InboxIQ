package com.inboxiq.app.tollcheck

/** A link as written in a message. Nothing about it has been fetched. */
data class ParsedUrl(
    val raw: String,
    val hasScheme: Boolean,
    val scheme: String,
    val userInfo: String?,
    /** Host as written, lower-cased, trailing dot removed, port removed. May contain non-ASCII. */
    val host: String,
    val port: Int?,
    val path: String,
) {
    val hostAscii: String get() = DomainTools.toAscii(host)
    val hasUserInfo: Boolean get() = userInfo != null
    val isIp: Boolean get() = DomainTools.isIpHost(host)
    val isNonAscii: Boolean get() = DomainTools.hasNonAscii(host) || host.split('.').any { it.startsWith("xn--") }
    val isShortener: Boolean get() = DomainTools.registeredDomain(hostAscii) in DomainTools.shorteners
}

object UrlTools {
    private val tlds = (
        "com|net|org|io|co|me|ly|gl|to|gg|app|dev|info|biz|us|uk|gov|edu|top|xyz|click|icu|vip|cc|live|shop|buzz|help|cfd|sbs|cyou|rest|" +
            "monster|work|support|link|online|site|store|club|tk|ml|ga|cf|gq|ru|cn|in|ws|su|pw|bond|quest|zip|today|ltd|one|pro|page|cloud|" +
            "website|tech|fun|space|world|life|ca|au|nz|ie|de|fr|es|it|nl|br|mx|jp|kr|sg|hk|tv|fm|am|id|vn|ph|my|th|za|ng|ke|ae|tr|pk|bd|lk"
        )
    private val hostChars = "[\\p{L}\\p{N}\\u2010-\\u2015\\u2212\\uff0d\\-]"
    private val dotChars = "[.\\u3002\\uff0e\\uff61]"

    private val urlRegex = Regex(
        "(?:(?:https?|hxxps?|ftp)://|www\\.)[^\\s<>\"'`]+" +
            "|(?<![@\\p{L}\\p{N}._/-])(?:$hostChars+$dotChars)+(?:$tlds)(?![\\p{L}\\p{N}-])(?::\\d{1,5})?(?:[/?#][^\\s<>\"'`]*)?" +
            "|(?<![\\p{L}\\p{N}._/-])\\d{1,3}(?:\\.\\d{1,3}){3}(?::\\d{1,5})?(?:[/?#][^\\s<>\"'`]*)?",
        RegexOption.IGNORE_CASE,
    )

    /** Finds every link-looking string. Defanged forms ("hxxp", "[.]") are read as what they would be if clicked. */
    fun extract(text: String): List<ParsedUrl> {
        val cleaned = text.replace("[.]", ".").replace("(.)", ".").replace("[dot]", ".", ignoreCase = true)
        return urlRegex.findAll(cleaned).mapNotNull { parse(it.value) }.distinctBy { it.raw }.toList()
    }

    fun parse(rawIn: String): ParsedUrl? {
        var raw = rawIn.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '}', '\'', '"')
        if (raw.isEmpty()) return null
        var scheme = ""
        var rest = raw
        val m = Regex("^(?i)([a-z][a-z0-9+.-]*)://").find(raw)
        if (m != null) {
            scheme = m.groupValues[1].lowercase().replace("hxxp", "http")
            rest = raw.substring(m.value.length)
        }
        // WHATWG: for http(s) a backslash ends the authority just like '/'
        val authEnd = rest.indexOfFirst { it == '/' || it == '\\' || it == '?' || it == '#' }.let { if (it < 0) rest.length else it }
        val authority = rest.substring(0, authEnd)
        val path = rest.substring(authEnd).replace('\\', '/')
        val at = authority.lastIndexOf('@')
        val userInfo = if (at >= 0) authority.substring(0, at) else null
        var hostPort = if (at >= 0) authority.substring(at + 1) else authority
        var port: Int? = null
        val colon = hostPort.lastIndexOf(':')
        if (colon > 0 && !hostPort.startsWith("[")) {
            port = hostPort.substring(colon + 1).toIntOrNull()
            hostPort = hostPort.substring(0, colon)
        }
        val host = hostPort.lowercase().trimEnd('.').map { c -> if (c in "。．｡") '.' else c }.joinToString("")
        if (host.isEmpty() || !host.contains('.') && !host.startsWith("[")) return null
        return ParsedUrl(raw, scheme.isNotEmpty(), scheme, userInfo, host, port, path)
    }
}
