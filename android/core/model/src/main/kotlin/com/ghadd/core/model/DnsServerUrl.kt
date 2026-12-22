package com.ghadd.core.model

import java.net.IDN

/** Why a DNS server address was refused (decision 0048). */
enum class DnsServerUrlProblem {
    EMPTY,

    /** Another protocol than `https://`. Plain DNS and plain HTTP would send lookups unencrypted. */
    NOT_HTTPS,
    BAD_HOST,
    BAD_PORT,

    /** No path after the host, such as `/dns-query`. */
    NO_PATH,

    /** Spaces, a user name, a query or a fragment, or an address that is too long. */
    INVALID,
}

/** The result of [DnsServerUrl.check]. */
sealed interface DnsServerUrlCheck {
    data class Valid(
        val server: DnsServerUrl,
    ) : DnsServerUrlCheck

    data class Invalid(
        val problem: DnsServerUrlProblem,
    ) : DnsServerUrlCheck
}

/**
 * A DNS-over-HTTPS address the user chose (decision 0048): `https://host[:port]/path`. [host] is a
 * name or an IP literal, without brackets. [url] is the normal form that is stored. An address with
 * no protocol gets `https://`. Checking it never does a network lookup.
 */
data class DnsServerUrl(
    val url: String,
    val host: String,
) {
    companion object {
        const val MAX_LENGTH = 512

        /** RFC 8484 URI templates end with this. Providers often list them in that form. */
        private const val TEMPLATE_SUFFIX = "{?dns}"
        private const val SCHEME = "https://"

        /** A protocol the user typed, such as `http://` or `tls://`. Not a port (`name:8443`) and not an IPv6 address. */
        private val PROTOCOL = Regex("^[A-Za-z][A-Za-z0-9+-]*:(?![0-9:])")
        private const val DEFAULT_PORT = 443
        private const val MAX_PORT = 65_535
        private const val MAX_HOST = 253
        private const val MAX_LABEL = 63

        fun check(input: String): DnsServerUrlCheck {
            val typed = input.trim().removeSuffix(TEMPLATE_SUFFIX)
            if (typed.isEmpty()) return invalid(DnsServerUrlProblem.EMPTY)
            val text = if (PROTOCOL.containsMatchIn(typed)) typed else SCHEME + typed
            if (!text.startsWith(SCHEME, ignoreCase = true)) return invalid(DnsServerUrlProblem.NOT_HTTPS)
            if (text.length > MAX_LENGTH || text.any { it.isWhitespace() || it in "?#@\\" }) {
                return invalid(DnsServerUrlProblem.INVALID)
            }
            val rest = text.substring(SCHEME.length)
            val slash = rest.indexOf('/')
            val authority = if (slash < 0) rest else rest.substring(0, slash)
            val path = if (slash < 0) "" else rest.substring(slash)
            val (rawHost, rawPort) = splitAuthority(authority) ?: return invalid(DnsServerUrlProblem.BAD_HOST)
            val port = rawPort?.let(::portOf)
            if (rawPort != null && port == null) return invalid(DnsServerUrlProblem.BAD_PORT)
            val host = normalHost(rawHost) ?: return invalid(DnsServerUrlProblem.BAD_HOST)
            if (path.length < 2) return invalid(DnsServerUrlProblem.NO_PATH)
            if (!validPath(path)) return invalid(DnsServerUrlProblem.INVALID)
            val shownHost = if (':' in host) "[$host]" else host
            val shownPort = if (port == null || port == DEFAULT_PORT) "" else ":$port"
            return DnsServerUrlCheck.Valid(DnsServerUrl("$SCHEME$shownHost$shownPort$path", host))
        }

        /** The stored [url] parsed again, or null when it is no longer valid. */
        fun parse(url: String?): DnsServerUrl? = url?.let { (check(it) as? DnsServerUrlCheck.Valid)?.server }

        private fun invalid(problem: DnsServerUrlProblem) = DnsServerUrlCheck.Invalid(problem)

        private fun portOf(text: String): Int? = text.toIntOrNull()?.takeIf { text.all(Char::isDigit) && it in 1..MAX_PORT }

        /** Host and port text. An IPv6 literal must be in brackets. */
        private fun splitAuthority(authority: String): Pair<String, String?>? {
            if (authority.startsWith("[")) {
                val end = authority.indexOf(']')
                if (end < 0 || ':' !in authority.substring(0, end)) return null
                val after = authority.substring(end + 1)
                val port = if (after.isEmpty()) null else after.removePrefix(":").takeIf { after.startsWith(":") } ?: return null
                return authority.substring(1, end) to port
            }
            val colon = authority.indexOf(':')
            if (colon < 0) return authority to null
            if (authority.indexOf(':', colon + 1) >= 0) return null
            return authority.substring(0, colon) to authority.substring(colon + 1)
        }

        /** Lower-case name, IPv4 or IPv6 literal, or null. Names in other scripts become their ASCII form. */
        private fun normalHost(raw: String): String? {
            if (raw.isEmpty()) return null
            if (':' in raw) return raw.lowercase().takeIf(::ipv6Literal)
            if (ipv4Literal(raw)) return raw
            val ascii =
                try {
                    IDN.toASCII(raw.removeSuffix("."), IDN.USE_STD3_ASCII_RULES).lowercase()
                } catch (_: IllegalArgumentException) {
                    return null
                }
            if (ascii.isEmpty() || ascii.length > MAX_HOST) return null
            val labels = ascii.split('.')
            if (labels.any { it.isEmpty() || it.length > MAX_LABEL || it.startsWith('-') || it.endsWith('-') }) return null
            // All digits in the last label is a broken IPv4 address, not a name.
            if (labels.last().all(Char::isDigit)) return null
            return ascii
        }

        private fun ipv4Literal(text: String): Boolean {
            val parts = text.split('.')
            return parts.size == 4 && parts.all { it.length in 1..3 && it.all(Char::isDigit) && it.toInt() <= 255 }
        }

        private fun ipv6Literal(text: String): Boolean {
            if (text.count { it == ':' } < 2) return false
            if (!text.all { it.isDigit() || it in 'a'..'f' || it == ':' || it == '.' }) return false
            val groups = text.split("::")
            if (groups.size > 2) return false
            val parts = groups.flatMap { it.split(':') }.filter { it.isNotEmpty() }
            val tailIpv4 = parts.lastOrNull()?.contains('.') == true
            if (tailIpv4 && !ipv4Literal(parts.last())) return false
            val hex = if (tailIpv4) parts.dropLast(1) else parts
            if (hex.any { it.length > 4 || '.' in it }) return false
            val count = hex.size + if (tailIpv4) 2 else 0
            return if (groups.size == 2) count < 8 else count == 8
        }

        /** RFC 3986 path characters, with `%` only before two hex digits. */
        private fun validPath(path: String): Boolean {
            var i = 0
            while (i < path.length) {
                val c = path[i]
                when {
                    c == '%' -> {
                        if (i + 2 >= path.length || !path[i + 1].isHex() || !path[i + 2].isHex()) return false
                        i += 2
                    }
                    c.isLetterOrDigit() && c.code < 128 -> Unit
                    c in "-._~!$&'()*+,;=:/" -> Unit
                    else -> return false
                }
                i++
            }
            return true
        }

        private fun Char.isHex(): Boolean = isDigit() || lowercaseChar() in 'a'..'f'
    }
}
