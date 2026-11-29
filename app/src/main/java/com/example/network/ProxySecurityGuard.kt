package com.example.network

import com.example.model.GatewayConfig
import java.net.InetAddress
import java.net.URI
import java.security.MessageDigest
import java.util.Base64

/**
 * Centralized security validation and hardening primitives for RelayGate's proxy and DoH engines:
 * - Constant-time credential verification (eliminates timing side-channels and rejects blank passwords)
 * - HTTP request-line & header sanitization (prevents CRLF injection and header-flooding DoS)
 * - Self-proxy recursion protection (blocks loopback/self-LAN amplification loops)
 * - Custom DoH endpoint validation (enforces HTTPS and blocks loopback/link-local/metadata targets)
 */
object ProxySecurityGuard {

    const val MAX_HTTP_HEADERS = 64

    private val HTTP_METHOD_REGEX = Regex("^[A-Z]{1,16}$")
    private val INTERFACE_NAME_REGEX = Regex("^[a-zA-Z0-9._-]{1,15}$")

    fun isValidPort(port: Int): Boolean = port in 1..65535

    fun isValidUnprivilegedPort(port: Int): Boolean = port in 1024..65535

    fun isValidNetworkInterfaceName(name: String?): Boolean =
        !name.isNullOrBlank() && INTERFACE_NAME_REGEX.matches(name)

    private fun parseIpv4Packed(ip: String?): Long {
        if (ip == null) return -1L
        var start = 0
        var end = ip.length
        while (start < end && ip[start] <= ' ') start++
        while (end > start && ip[end - 1] <= ' ') end--
        if (end - start < 7 || end - start > 15) return -1L

        var packed = 0L
        var octet = 0
        var digits = 0
        var dots = 0
        var i = start
        while (i < end) {
            val ch = ip[i]
            if (ch in '0'..'9') {
                octet = octet * 10 + (ch - '0')
                digits++
                if (digits > 3 || octet > 255) return -1L
            } else if (ch == '.') {
                if (digits == 0 || dots >= 3) return -1L
                packed = (packed shl 8) or octet.toLong()
                octet = 0
                digits = 0
                dots++
            } else {
                return -1L
            }
            i++
        }
        if (dots != 3 || digits == 0) return -1L
        return (packed shl 8) or octet.toLong()
    }

    fun isValidIpv4Literal(ip: String?): Boolean = parseIpv4Packed(ip) >= 0L

    /**
     * Validates that [ip] is a strict RFC 1918 private LAN IPv4 address:
     * - 10.0.0.0/8
     * - 172.16.0.0/12
     * - 192.168.0.0/16 (includes Wi-Fi Direct 192.168.49.x and Android Hotspot 192.168.x.x)
     */
    fun isPrivateLanIpv4(ip: String?): Boolean {
        val packed = parseIpv4Packed(ip)
        if (packed < 0L) return false
        val a = ((packed ushr 24) and 0xFFL).toInt()
        val b = ((packed ushr 16) and 0xFFL).toInt()
        return when {
            a == 10 -> true
            a == 172 && b in 16..31 -> true
            a == 192 && b == 168 -> true
            else -> false
        }
    }

    /**
     * Escapes special delimiter characters for Android/ZXing Wi-Fi Join QR payloads (`WIFI:T:WPA;...`).
     */
    fun escapeWifiQrValue(value: String): String {
        val sb = StringBuilder(value.length + 8)
        for (ch in value) {
            if (ch == '\\' || ch == ';' || ch == ',' || ch == ':' || ch == '"') {
                sb.append('\\')
            }
            sb.append(ch)
        }
        return sb.toString()
    }

    fun buildWifiJoinQrPayload(ssid: String, passphrase: String): String {
        val safeSsid = escapeWifiQrValue(ssid)
        val safePass = escapeWifiQrValue(passphrase)
        return "WIFI:T:WPA;S:$safeSsid;P:$safePass;;"
    }

    fun isValidHttpMethod(method: String): Boolean = HTTP_METHOD_REGEX.matches(method)

    fun isValidHttpVersion(version: String): Boolean =
        version == "HTTP/1.1" || version == "HTTP/1.0"

    fun hasControlChars(value: String): Boolean {
        for (ch in value) {
            if (ch == '\r' || ch == '\n' || ch == '\u0000' || (ch.code < 0x20 && ch != '\t')) {
                return true
            }
        }
        return false
    }

    /**
     * Constant-time username & password comparison using MessageDigest.isEqual.
     * Rejects blank configured passwords when authentication is enabled.
     */
    fun verifyCredentialsConstantTime(
        expectedUsername: String,
        expectedPassword: String,
        providedUsername: String,
        providedPassword: String
    ): Boolean {
        if (expectedPassword.isEmpty()) return false
        val userMatch = MessageDigest.isEqual(
            expectedUsername.toByteArray(Charsets.UTF_8),
            providedUsername.toByteArray(Charsets.UTF_8)
        )
        val passMatch = MessageDigest.isEqual(
            expectedPassword.toByteArray(Charsets.UTF_8),
            providedPassword.toByteArray(Charsets.UTF_8)
        )
        return userMatch && passMatch
    }

    /**
     * Parses an HTTP Proxy-Authorization Basic header and validates credentials in constant time.
     */
    fun verifyBasicAuthHeader(
        headerValue: String?,
        expectedUsername: String,
        expectedPassword: String
    ): Boolean {
        if (expectedPassword.isEmpty()) return false
        if (headerValue.isNullOrBlank() || !headerValue.startsWith("Basic ", ignoreCase = true)) {
            return false
        }
        val encoded = headerValue.substring(6).trim()
        if (encoded.isEmpty() || encoded.length > 1024) return false
        val decoded = runCatching {
            String(Base64.getDecoder().decode(encoded), Charsets.UTF_8)
        }.getOrNull() ?: return false
        val colon = decoded.indexOf(':')
        if (colon < 0) return false
        val user = decoded.substring(0, colon)
        val pass = decoded.substring(colon + 1)
        return verifyCredentialsConstantTime(expectedUsername, expectedPassword, user, pass)
    }

    /**
     * Detects whether a client-requested target host:port points back to RelayGate's own bound
     * proxy or DNS listener ports, preventing infinite self-proxy recursion loops.
     */
    fun isSelfProxyTarget(
        targetHost: String,
        targetPort: Int,
        config: GatewayConfig,
        localLanIp: String? = null
    ): Boolean {
        val isOwnPort = (config.httpEnabled && targetPort == config.httpPort) ||
            (config.socksEnabled && targetPort == config.socksPort) ||
            (config.dnsEnabled && targetPort == config.dnsPort)
        if (!isOwnPort) return false

        val normalizedHost = targetHost.trim().lowercase().removePrefix("[").removeSuffix("]")
        if (normalizedHost.isEmpty()) return true
        if (normalizedHost == "localhost" ||
            normalizedHost == "127.0.0.1" ||
            normalizedHost == "::1" ||
            normalizedHost == "0:0:0:0:0:0:0:1" ||
            normalizedHost == "0.0.0.0" ||
            normalizedHost == "::" ||
            normalizedHost.startsWith("127.")
        ) {
            return true
        }
        if (!localLanIp.isNullOrBlank() && normalizedHost == localLanIp.trim().lowercase()) {
            return true
        }
        val configuredBind = config.bindAddress.trim().lowercase()
        if (configuredBind.isNotEmpty() && configuredBind != "0.0.0.0" && normalizedHost == configuredBind) {
            return true
        }
        return false
    }

    /**
     * Validates a DoH endpoint URL:
     * - Must be a valid HTTPS URL (<= 512 chars) with no control characters, non-empty host, and no embedded credentials
     * - Rejects loopback, link-local (including 169.254.169.254 metadata), RFC 1918 / site-local private IPs, and unspecified hosts
     * Returns null if valid, or a descriptive error reason if rejected.
     */
    fun validateDohEndpointUrl(rawUrl: String): String? {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) {
            return "Enter an HTTPS DoH endpoint URL"
        }
        if (trimmed.length > 512) {
            return "DoH endpoint URL is too long (max 512 characters)"
        }
        if (hasControlChars(trimmed) || trimmed.any { it.isWhitespace() }) {
            return "DoH endpoint URL cannot contain spaces or control characters"
        }
        if (!trimmed.startsWith("https://", ignoreCase = true)) {
            return "DoH endpoint must use HTTPS"
        }
        val uri = runCatching { URI(trimmed) }.getOrNull()
            ?: return "Malformed DoH endpoint URL"
        if (!uri.scheme.equals("https", ignoreCase = true)) {
            return "DoH endpoint must use HTTPS"
        }
        if (!uri.userInfo.isNullOrEmpty()) {
            return "DoH endpoint URL must not include embedded credentials"
        }
        if (uri.port != -1 && uri.port !in 1..65535) {
            return "DoH endpoint URL contains an invalid port"
        }
        val host = uri.host?.trim()?.lowercase()?.removePrefix("[")?.removeSuffix("]")
            ?: return "DoH endpoint URL is missing a valid host"
        if (host.isEmpty() || host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local")) {
            return "DoH endpoint cannot target loopback or local hostnames"
        }
        if (isDisallowedDohIpLiteral(host)) {
            return "DoH endpoint cannot target loopback, private LAN, link-local, or unspecified addresses"
        }
        return null
    }

    /**
     * Checks whether a resolved [InetAddress] is unsafe for an external DoH upstream endpoint.
     */
    fun isDisallowedDohAddress(addr: InetAddress): Boolean {
        val bytes = addr.address
        val isIpv6UniqueLocal = bytes.size == 16 && ((bytes[0].toInt() and 0xFE) == 0xFC)
        return addr.isLoopbackAddress ||
            addr.isLinkLocalAddress ||
            addr.isAnyLocalAddress ||
            addr.isMulticastAddress ||
            addr.isSiteLocalAddress ||
            isIpv6UniqueLocal
    }

    /**
     * Parses and validates an optional comma/space-separated list of public IPv4 bootstrap addresses
     * for a custom DoH provider. Returns (validIps, errorOrNull).
     */
    fun parseAndValidateDohBootstrapIps(raw: String): Pair<List<String>, String?> {
        val cleaned = raw.trim()
        if (cleaned.isEmpty()) return emptyList<String>() to null
        val tokens = cleaned.split(Regex("[,\\s]+")).map { it.trim() }.filter { it.isNotEmpty() }
        if (tokens.size > 4) {
            return emptyList<String>() to "Specify up to 4 bootstrap IPv4 addresses"
        }
        val validated = mutableListOf<String>()
        for (token in tokens) {
            if (!isValidIpv4Literal(token)) {
                return emptyList<String>() to "Invalid bootstrap IPv4 address: $token"
            }
            val addr = runCatching { InetAddress.getByName(token) }.getOrNull()
                ?: return emptyList<String>() to "Invalid bootstrap IPv4 address: $token"
            if (isDisallowedDohAddress(addr)) {
                return emptyList<String>() to "Bootstrap IP must be a public address: $token"
            }
            if (token !in validated) {
                validated.add(token)
            }
        }
        return validated to null
    }

    /**
     * Sanitizes a user-provided DoH provider display name for safe storage and UI rendering.
     */
    fun sanitizeDohProviderName(raw: String): String {
        return raw.replace("|", " ")
            .replace(Regex("[\\r\\n\\t\\u0000-\\u001F]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(40)
    }

    private fun isDisallowedDohIpLiteral(host: String): Boolean {
        // Quick literal checks for IPv4 / IPv6 without triggering network DNS lookup
        val isV4 = isValidIpv4Literal(host)
        if (isV4) {
            if (isPrivateLanIpv4(host)) return true
            val addr = runCatching { InetAddress.getByName(host) }.getOrNull() ?: return true
            return isDisallowedDohAddress(addr)
        }
        if (host.contains(':')) {
            val addr = runCatching { InetAddress.getByName(host) }.getOrNull() ?: return true
            return isDisallowedDohAddress(addr)
        }
        return false
    }

    /**
     * Escapes a string for safe inclusion inside a JSON string literal.
     */
    fun escapeJsonString(value: String): String {
        val sb = StringBuilder(value.length + 8)
        for (ch in value) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        sb.append(String.format("\\u%04x", ch.code))
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        return sb.toString()
    }

    /**
     * Escapes text safely for HTML and XML output (onboarding portal & .mobileconfig profiles).
     */
    fun escapeHtmlOrXml(value: String): String {
        val sb = StringBuilder(value.length + 12)
        for (ch in value) {
            when (ch) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&#39;")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }
}
