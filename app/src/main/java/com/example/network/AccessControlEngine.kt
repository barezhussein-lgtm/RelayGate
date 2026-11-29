package com.example.network

import com.example.model.AccessAddressType
import com.example.model.AccessControlMode
import com.example.model.AccessControlRule
import com.example.model.AccessListType
import com.example.model.GatewayConfig

data class AccessDecision(
    val allowed: Boolean,
    val reason: String
)

data class ValidatedAddress(
    val normalized: String,
    val type: AccessAddressType
)

/**
 * Unified IP / CIDR / MAC Blacklist & Whitelist policy engine enforced across
 * HTTP/HTTPS, SOCKS5, and Private DNS (DoH) bridges.
 */
object AccessControlEngine {

    private val macRegex = Regex("^([0-9A-Fa-f]{2}[:-]){5}([0-9A-Fa-f]{2})$")
    private val ipv4Regex = Regex("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})(/(\\d{1,2}))?$")

    private val DECISION_DISABLED = AccessDecision(allowed = true, reason = "Access control disabled")
    private val DECISION_NOT_BLACKLISTED = AccessDecision(allowed = true, reason = "Allowed (not blacklisted)")
    private val DECISION_HOST_LOCAL = AccessDecision(allowed = true, reason = "Host local probe allowed")

    private class CompiledCidrRule(
        val networkMasked: Int,
        val mask: Int,
        val rule: AccessControlRule
    )

    private class CompiledListBucket(
        val exactIps: HashMap<String, AccessControlRule>,
        val cidrs: List<CompiledCidrRule>,
        val macs: HashMap<String, AccessControlRule>
    ) {
        val isEmpty: Boolean get() = exactIps.isEmpty() && cidrs.isEmpty() && macs.isEmpty()

        fun findMatch(cleanIp: String, cleanMac: String?): AccessControlRule? {
            if (isEmpty) return null
            if (exactIps.isNotEmpty()) {
                exactIps[cleanIp]?.let { return it }
            }
            if (cidrs.isNotEmpty()) {
                val clientBits = ipv4ToInt(cleanIp)
                if (clientBits != null) {
                    for (i in 0 until cidrs.size) {
                        val cidr = cidrs[i]
                        if ((clientBits and cidr.mask) == cidr.networkMasked) {
                            return cidr.rule
                        }
                    }
                }
            }
            if (cleanMac != null && macs.isNotEmpty()) {
                macs[cleanMac]?.let { return it }
            }
            return null
        }
    }

    private class CompiledRulesCache(
        val rulesRef: List<AccessControlRule>,
        val blacklist: CompiledListBucket,
        val whitelist: CompiledListBucket
    )

    @Volatile
    private var compiledCache: CompiledRulesCache? = null

    private fun getCompiledIndex(rules: List<AccessControlRule>): CompiledRulesCache {
        val cached = compiledCache
        if (cached != null && cached.rulesRef === rules) {
            return cached
        }
        val blExact = HashMap<String, AccessControlRule>()
        val blCidrs = ArrayList<CompiledCidrRule>()
        val blMacs = HashMap<String, AccessControlRule>()
        val wlExact = HashMap<String, AccessControlRule>()
        val wlCidrs = ArrayList<CompiledCidrRule>()
        val wlMacs = HashMap<String, AccessControlRule>()

        for (i in 0 until rules.size) {
            val rule = rules[i]
            val targetExact = if (rule.listType == AccessListType.BLACKLIST) blExact else wlExact
            val targetCidrs = if (rule.listType == AccessListType.BLACKLIST) blCidrs else wlCidrs
            val targetMacs = if (rule.listType == AccessListType.BLACKLIST) blMacs else wlMacs

            when (rule.addressType) {
                AccessAddressType.IP -> {
                    val clean = rule.address.trim().lowercase()
                    val slash = clean.indexOf('/')
                    if (slash > 0) {
                        val networkPart = clean.substring(0, slash)
                        val prefixLen = clean.substring(slash + 1).toIntOrNull()
                        val networkBits = if (prefixLen != null && prefixLen in 0..32) ipv4ToInt(networkPart) else null
                        if (prefixLen != null && networkBits != null) {
                            val mask = if (prefixLen == 0) 0 else (-1 shl (32 - prefixLen))
                            targetCidrs.add(CompiledCidrRule(networkBits and mask, mask, rule))
                        } else {
                            targetExact.putIfAbsent(clean, rule)
                        }
                    } else if (clean.isNotEmpty()) {
                        targetExact.putIfAbsent(clean, rule)
                    }
                }
                AccessAddressType.MAC -> {
                    val ruleMac = normalizeMac(rule.address)
                    if (ruleMac != null) {
                        targetMacs.putIfAbsent(ruleMac, rule)
                    }
                }
            }
        }

        val built = CompiledRulesCache(
            rulesRef = rules,
            blacklist = CompiledListBucket(blExact, blCidrs, blMacs),
            whitelist = CompiledListBucket(wlExact, wlCidrs, wlMacs)
        )
        compiledCache = built
        return built
    }

    fun normalizeMac(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.length != 17) return null
        val out = CharArray(17)
        for (i in 0 until 17) {
            val ch = trimmed[i]
            if (i % 3 == 2) {
                if (ch != ':' && ch != '-') return null
                out[i] = ':'
            } else {
                val upper = when (ch) {
                    in '0'..'9', in 'A'..'F' -> ch
                    in 'a'..'f' -> (ch.code - 32).toChar()
                    else -> return null
                }
                out[i] = upper
            }
        }
        return String(out)
    }

    /**
     * Parses and validates an IPv4 address, IPv4 CIDR subnet (e.g. 192.168.43.0/24),
     * IPv6 literal, or 6-octet MAC address (AA:BB:CC:DD:EE:FF or AA-BB-CC-DD-EE-FF).
     */
    fun parseAndValidateAddress(raw: String): ValidatedAddress? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null

        // 1. Check MAC address first
        normalizeMac(trimmed)?.let { normalizedMac ->
            return ValidatedAddress(normalizedMac, AccessAddressType.MAC)
        }

        // 2. Check IPv4 or IPv4/CIDR
        val ipv4Match = ipv4Regex.matchEntire(trimmed)
        if (ipv4Match != null) {
            val octets = (1..4).mapNotNull { ipv4Match.groupValues[it].toIntOrNull() }
            if (octets.size == 4 && octets.all { it in 0..255 }) {
                val cidrStr = ipv4Match.groupValues[6]
                if (cidrStr.isEmpty()) {
                    return ValidatedAddress(octets.joinToString("."), AccessAddressType.IP)
                }
                val prefix = cidrStr.toIntOrNull()
                if (prefix != null && prefix in 0..32) {
                    return ValidatedAddress("${octets.joinToString(".")}/$prefix", AccessAddressType.IP)
                }
            }
            return null
        }

        // 3. Check IPv6 literal
        if (trimmed.contains(':') && trimmed.all { it in "0123456789abcdefABCDEF:." }) {
            return ValidatedAddress(trimmed.lowercase(), AccessAddressType.IP)
        }

        return null
    }

    /**
     * Evaluates whether a client device (identified by IP and optional resolved MAC) is allowed
     * to connect through the RelayGate hotspot gateway under the active AccessControlMode.
     */
    fun evaluate(
        clientIp: String,
        resolvedMac: String?,
        config: GatewayConfig
    ): AccessDecision {
        if (config.accessControlMode == AccessControlMode.DISABLED) {
            return DECISION_DISABLED
        }

        val cleanClientIp = clientIp.trim().lowercase()
        val index = getCompiledIndex(config.accessRules)

        return when (config.accessControlMode) {
            AccessControlMode.DISABLED -> DECISION_DISABLED

            AccessControlMode.BLACKLIST -> {
                if (index.blacklist.isEmpty) return DECISION_NOT_BLACKLISTED
                val cleanMac = if (index.blacklist.macs.isNotEmpty() && resolvedMac != null) {
                    normalizeMac(resolvedMac)
                } else {
                    null
                }
                val matched = index.blacklist.findMatch(cleanClientIp, cleanMac)
                if (matched != null) {
                    AccessDecision(
                        allowed = false,
                        reason = "Blacklisted (${matched.addressType.badge} ${matched.address})"
                    )
                } else {
                    DECISION_NOT_BLACKLISTED
                }
            }

            AccessControlMode.WHITELIST -> {
                // Always permit host-local probes (used by built-in Diagnostics & Speed Test) in Whitelist mode
                val cleanBind = config.bindAddress.trim().lowercase()
                val isHostLocal = cleanClientIp == "127.0.0.1" ||
                    cleanClientIp == "::1" ||
                    cleanClientIp == "0:0:0:0:0:0:0:1" ||
                    (cleanBind.isNotEmpty() && cleanBind != "0.0.0.0" && cleanClientIp == cleanBind)
                if (isHostLocal) {
                    return DECISION_HOST_LOCAL
                }
                val cleanMac = if (index.whitelist.macs.isNotEmpty() && resolvedMac != null) {
                    normalizeMac(resolvedMac)
                } else {
                    null
                }
                val matched = index.whitelist.findMatch(cleanClientIp, cleanMac)
                if (matched != null) {
                    AccessDecision(
                        allowed = true,
                        reason = "Whitelisted (${matched.addressType.badge} ${matched.address})"
                    )
                } else {
                    AccessDecision(
                        allowed = false,
                        reason = "Blocked by Whitelist mode ($clientIp not whitelisted)"
                    )
                }
            }
        }
    }

    fun isExplicitlyListed(
        clientIp: String,
        resolvedMac: String?,
        rules: List<AccessControlRule>,
        listType: AccessListType
    ): Boolean {
        if (rules.isEmpty()) return false
        val index = getCompiledIndex(rules)
        val bucket = if (listType == AccessListType.BLACKLIST) index.blacklist else index.whitelist
        if (bucket.isEmpty) return false
        val cleanIp = clientIp.trim().lowercase()
        val cleanMac = if (bucket.macs.isNotEmpty() && resolvedMac != null) {
            normalizeMac(resolvedMac)
        } else {
            null
        }
        return bucket.findMatch(cleanIp, cleanMac) != null
    }

    private fun ipv4ToInt(ip: String): Int? {
        val len = ip.length
        if (len < 7 || len > 15) return null
        var result = 0
        var octet = 0
        var digits = 0
        var dots = 0
        for (i in 0 until len) {
            val ch = ip[i]
            if (ch == '.') {
                if (digits == 0 || dots == 3 || octet > 255) return null
                result = (result shl 8) or octet
                octet = 0
                digits = 0
                dots++
            } else if (ch in '0'..'9') {
                octet = octet * 10 + (ch.code - '0'.code)
                digits++
                if (digits > 3 || octet > 255) return null
            } else {
                return null
            }
        }
        if (dots != 3 || digits == 0 || octet > 255) return null
        return (result shl 8) or octet
    }
}
