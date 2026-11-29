package com.example.network

import com.example.model.DomainRouteAction
import com.example.model.DomainRoutingRule
import com.example.model.GatewayConfig
import java.io.DataInputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

import java.util.concurrent.ConcurrentHashMap

/**
 * Validates, evaluates, and enforces domain-specific routing rules (Direct Bypass vs SOCKS5 Proxy)
 * across both auto-generated PAC scripts (/proxy.pac) and live HTTP/HTTPS proxy chaining.
 */
object DomainRoutingEngine {

    private const val INTERNAL_HOP_TTL_MS = 30_000L
    private val internalHopLocalPorts = ConcurrentHashMap<Int, Long>()

    internal fun registerInternalHop(localPort: Int, nowMs: Long = System.currentTimeMillis()) {
        if (localPort <= 0) return
        if (internalHopLocalPorts.size >= 64) {
            pruneStaleInternalHops(nowMs)
        }
        internalHopLocalPorts[localPort] = nowMs
    }

    internal fun pruneStaleInternalHops(nowMs: Long = System.currentTimeMillis()): Int {
        var removed = 0
        val iter = internalHopLocalPorts.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (nowMs - entry.value > INTERNAL_HOP_TTL_MS) {
                iter.remove()
                removed++
            }
        }
        return removed
    }

    internal fun activeInternalHopCount(): Int = internalHopLocalPorts.size

    /**
     * Returns true and consumes the registration if [remoteClientPort] belongs to an internal
     * HTTP->SOCKS5 chained hop opened by this process, preventing double telemetry accounting.
     */
    fun consumeInternalHop(remoteClientPort: Int): Boolean {
        return internalHopLocalPorts.remove(remoteClientPort) != null
    }

    // Strict RFC-compliant hostname or leading-wildcard domain (blocks quotes, semicolons, spaces, JS injection)
    private val validPatternRegex = Regex(
        "^(\\*\\.)?[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)+$"
    )
    private val singleLabelWildcardRegex = Regex("^\\*\\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$")

    /**
     * Normalizes user input (stripping schemes, paths, ports) and strictly validates it as a safe
     * domain or wildcard pattern (e.g. "netflix.com", "*.local", "*.internal.corp").
     */
    fun normalizeAndValidatePattern(raw: String): String? {
        val cleaned = raw.trim()
            .lowercase()
            .removePrefix("https://")
            .removePrefix("http://")
            .substringBefore("/")
            .substringBefore("?")
            .substringBefore("#")
            .substringBefore(":")
            .trimEnd('.')

        if (cleaned.isEmpty() || cleaned.length > 253) return null
        if (validPatternRegex.matches(cleaned) || singleLabelWildcardRegex.matches(cleaned)) {
            return cleaned
        }
        return null
    }

    private class CompiledDomainIndex(
        val rulesRef: List<DomainRoutingRule>,
        val byBase: HashMap<String, DomainRoutingRule>
    )

    private data class PacCacheKey(
        val lanIp: String,
        val httpEnabled: Boolean,
        val httpPort: Int,
        val socksEnabled: Boolean,
        val socksPort: Int,
        val rules: List<DomainRoutingRule>
    )

    private class CachedPacPayload(
        val key: PacCacheKey,
        val script: String,
        val bytes: ByteArray
    )

    @Volatile
    private var compiledDomainCache: CompiledDomainIndex? = null

    @Volatile
    private var cachedPac: CachedPacPayload? = null

    private fun getCompiledDomainIndex(rules: List<DomainRoutingRule>): CompiledDomainIndex {
        val cached = compiledDomainCache
        if (cached != null && cached.rulesRef === rules) {
            return cached
        }
        val byBase = HashMap<String, DomainRoutingRule>(rules.size * 2)
        for (i in 0 until rules.size) {
            val rule = rules[i]
            val base = rule.pattern.lowercase().removePrefix("*.").trimEnd('.')
            if (base.isEmpty()) continue
            val existing = byBase[base]
            if (existing == null || (!rule.pattern.startsWith("*.") && existing.pattern.startsWith("*."))) {
                byBase[base] = rule
            }
        }
        val built = CompiledDomainIndex(rules, byBase)
        compiledDomainCache = built
        return built
    }

    /**
     * Evaluates a target host against configured domain routing rules in O(domain labels).
     * More specific (longer suffix) rules take precedence over broader wildcards, and exact
     * patterns take precedence over wildcards of equal base length.
     */
    fun matchRule(host: String, rules: List<DomainRoutingRule>): DomainRoutingRule? {
        if (rules.isEmpty()) return null
        val normalizedHost = host.trim()
            .lowercase()
            .substringBefore(":")
            .trimEnd('.')
        if (normalizedHost.isEmpty()) return null

        val byBase = getCompiledDomainIndex(rules).byBase
        if (byBase.isEmpty()) return null

        byBase[normalizedHost]?.let { return it }

        var dotIdx = normalizedHost.indexOf('.')
        while (dotIdx >= 0 && dotIdx + 1 < normalizedHost.length) {
            val suffix = normalizedHost.substring(dotIdx + 1)
            byBase[suffix]?.let { return it }
            dotIdx = normalizedHost.indexOf('.', dotIdx + 1)
        }
        return null
    }

    val SPEEDTEST_BYPASS_PRESETS: List<com.example.model.SpeedtestBypassPreset> = listOf(
        com.example.model.SpeedtestBypassPreset(
            id = "ookla",
            label = "Ookla Speedtest",
            domains = listOf("speedtest.net", "*.ooklaserver.net", "ookla.com", "cdnst.net"),
            note = "Ookla Speedtest VPN Bypass"
        ),
        com.example.model.SpeedtestBypassPreset(
            id = "fast",
            label = "Fast.com",
            domains = listOf("fast.com", "*.nflxvideo.net", "oca.nflxvideo.net"),
            note = "Fast.com Speedtest VPN Bypass"
        ),
        com.example.model.SpeedtestBypassPreset(
            id = "nperf",
            label = "nPerf",
            domains = listOf("nperf.com", "nperf.net"),
            note = "nPerf Speedtest VPN Bypass"
        )
    )

    /**
     * Returns a cached UTF-8 encoded PAC script for [lanIp] and [config] to avoid regenerating
     * the JavaScript body on every `/proxy.pac` / `/wpad.dat` client fetch.
     */
    fun getCachedPacScriptBytes(lanIp: String, config: GatewayConfig): ByteArray {
        val key = PacCacheKey(
            lanIp = lanIp,
            httpEnabled = config.httpEnabled,
            httpPort = config.httpPort,
            socksEnabled = config.socksEnabled,
            socksPort = config.socksPort,
            rules = config.domainRoutingRules
        )
        val cached = cachedPac
        if (cached != null && cached.key == key) {
            return cached.bytes
        }
        val script = buildPacScript(lanIp, config)
        val bytes = script.toByteArray(Charsets.UTF_8)
        cachedPac = CachedPacPayload(key = key, script = script, bytes = bytes)
        return bytes
    }

    /**
     * Generates a standards-compliant Proxy Auto-Config (PAC) script embedding all validated
     * domain-specific VPN Bypass and SOCKS5 routing rules.
     *
     * Note: `BYPASS` rules continue routing through RelayGate's Host proxy (rather than guest-side
     * `DIRECT`), because Wi-Fi Direct / hotspot guests have no direct internet without the Host.
     * RelayGate executes the true non-VPN underlying-uplink bypass on the Host phone!
     */
    fun buildPacScript(lanIp: String, config: GatewayConfig): String {
        val key = PacCacheKey(
            lanIp = lanIp,
            httpEnabled = config.httpEnabled,
            httpPort = config.httpPort,
            socksEnabled = config.socksEnabled,
            socksPort = config.socksPort,
            rules = config.domainRoutingRules
        )
        val existing = cachedPac
        if (existing != null && existing.key == key) {
            return existing.script
        }

        val safeLanIp = lanIp.replace("\"", "").replace(";", "").trim()
        val defaultChain = buildList {
            if (config.httpEnabled) add("PROXY $safeLanIp:${config.httpPort}")
            if (config.socksEnabled) add("SOCKS5 $safeLanIp:${config.socksPort}")
            add("DIRECT")
        }.joinToString("; ")

        val socksChain = buildList {
            if (config.socksEnabled) add("SOCKS5 $safeLanIp:${config.socksPort}")
            if (config.httpEnabled) add("PROXY $safeLanIp:${config.httpPort}")
            add("DIRECT")
        }.joinToString("; ")

        // Sort most-specific patterns first so narrower rules match before broader wildcards
        val sortedRules = config.domainRoutingRules
            .mapNotNull { rule ->
                normalizeAndValidatePattern(rule.pattern)?.let { safe -> rule.copy(pattern = safe) }
            }
            .sortedByDescending { it.pattern.removePrefix("*.").length }

        val script = buildString {
            appendLine("function FindProxyForURL(url, host) {")
            appendLine("  var h = (host || \"\").toLowerCase();")
            appendLine("  if (isPlainHostName(h) ||")
            appendLine("      shExpMatch(h, \"*.local\") ||")
            appendLine("      isInNet(h, \"10.0.0.0\", \"255.0.0.0\") ||")
            appendLine("      isInNet(h, \"172.16.0.0\", \"255.240.0.0\") ||")
            appendLine("      isInNet(h, \"192.168.0.0\", \"255.255.0.0\") ||")
            appendLine("      isInNet(h, \"127.0.0.0\", \"255.0.0.0\")) {")
            appendLine("    return \"DIRECT\";")
            appendLine("  }")

            for (rule in sortedRules) {
                val base = rule.pattern.removePrefix("*.")
                val directive = when (rule.action) {
                    // Route to RelayGate Host so Host executes true non-VPN uplink bypass
                    // (guest-side DIRECT fails on Wi-Fi Direct / non-routed hotspots)
                    DomainRouteAction.BYPASS -> defaultChain
                    DomainRouteAction.SOCKS5 -> socksChain
                }
                val comment = if (rule.action == DomainRouteAction.BYPASS) {
                    " // Host VPN Bypass"
                } else {
                    ""
                }
                appendLine("  if (h === \"$base\" || dnsDomainIs(h, \".$base\")) {")
                appendLine("    return \"$directive\";$comment")
                appendLine("  }")
            }

            appendLine("  return \"$defaultChain\";")
            appendLine("}")
        }
        cachedPac = CachedPacPayload(key = key, script = script, bytes = script.toByteArray(Charsets.UTF_8))
        return script
    }

    /**
     * Opens a TCP tunnel to [targetHost]:[targetPort] by chaining through RelayGate's local
     * SOCKS5 proxy bridge (RFC 1928 + optional RFC 1929 auth), preserving remote DoH resolution.
     */
    fun connectViaLocalSocks5(
        targetHost: String,
        targetPort: Int,
        config: GatewayConfig,
        timeoutMs: Int = 10_000,
        isInternalChain: Boolean = false
    ): Socket {
        val socksHost = if (config.bindAddress == "0.0.0.0" || config.bindAddress.isBlank()) {
            "127.0.0.1"
        } else {
            config.bindAddress
        }
        val socket = Socket()
        var registeredPort = -1
        try {
            SocketRelayEngine.tuneSocket(socket, idleTimeoutMs = 30_000)
            if (isInternalChain) {
                socket.bind(InetSocketAddress(0))
                registeredPort = socket.localPort
                if (registeredPort > 0) {
                    registerInternalHop(registeredPort)
                }
            }
            socket.connect(InetSocketAddress(socksHost, config.socksPort), timeoutMs)
            val input = DataInputStream(socket.getInputStream())
            val output = socket.getOutputStream()
            val scratch = ByteArray(264)

            // 1. SOCKS5 Greeting
            val authMethod = if (config.authEnabled) 0x02.toByte() else 0x00.toByte()
            scratch[0] = 0x05
            scratch[1] = 0x01
            scratch[2] = authMethod
            output.write(scratch, 0, 3)
            output.flush()

            input.readFully(scratch, 0, 2)
            val ver = scratch[0].toInt() and 0xFF
            val chosen = scratch[1].toInt() and 0xFF
            if (ver != 0x05 || chosen != (authMethod.toInt() and 0xFF)) {
                throw IOException("SOCKS5 handshake rejected (method=$chosen)")
            }

            // 2. Optional RFC 1929 Username/Password Authentication
            if (config.authEnabled) {
                val userBytes = config.authUsername.toByteArray(Charsets.UTF_8)
                val passBytes = config.authPassword.toByteArray(Charsets.UTF_8)
                if (userBytes.size > 255 || passBytes.size > 255 || passBytes.isEmpty()) {
                    throw IOException("Invalid SOCKS5 credential length (must be 1..255 UTF-8 bytes)")
                }
                val authLen = 3 + userBytes.size + passBytes.size
                val authBuf = if (authLen <= scratch.size) scratch else ByteArray(authLen)
                authBuf[0] = 0x01
                authBuf[1] = userBytes.size.toByte()
                System.arraycopy(userBytes, 0, authBuf, 2, userBytes.size)
                authBuf[2 + userBytes.size] = passBytes.size.toByte()
                System.arraycopy(passBytes, 0, authBuf, 3 + userBytes.size, passBytes.size)
                output.write(authBuf, 0, authLen)
                output.flush()

                input.readFully(scratch, 0, 2)
                val authVer = scratch[0].toInt() and 0xFF
                val authStatus = scratch[1].toInt() and 0xFF
                if (authVer != 0x01 || authStatus != 0x00) {
                    throw IOException("SOCKS5 authentication rejected")
                }
            }

            // 3. SOCKS5 CONNECT Request with ATYP=0x03 (domain name)
            val hostBytes = targetHost.toByteArray(Charsets.UTF_8)
            if (hostBytes.size > 255) {
                throw IOException("Target hostname exceeds 255 bytes")
            }
            val reqLen = 7 + hostBytes.size
            scratch[0] = 0x05 // VER
            scratch[1] = 0x01 // CMD=CONNECT
            scratch[2] = 0x00 // RSV
            scratch[3] = 0x03 // ATYP=DOMAIN
            scratch[4] = hostBytes.size.toByte()
            System.arraycopy(hostBytes, 0, scratch, 5, hostBytes.size)
            scratch[5 + hostBytes.size] = ((targetPort ushr 8) and 0xFF).toByte()
            scratch[6 + hostBytes.size] = (targetPort and 0xFF).toByte()
            output.write(scratch, 0, reqLen)
            output.flush()

            // 4. Read SOCKS5 Reply
            input.readFully(scratch, 0, 4)
            val repVer = scratch[0].toInt() and 0xFF
            val repCode = scratch[1].toInt() and 0xFF
            val repAtyp = scratch[3].toInt() and 0xFF
            if (repVer != 0x05 || repCode != 0x00) {
                throw IOException("SOCKS5 CONNECT failed (code=0x${repCode.toString(16)})")
            }
            when (repAtyp) {
                0x01 -> input.readFully(scratch, 0, 6) // 4 IPv4 + 2 port
                0x03 -> {
                    val len = input.readUnsignedByte()
                    input.readFully(scratch, 0, len + 2)
                }
                0x04 -> input.readFully(scratch, 0, 18) // 16 IPv6 + 2 port
                else -> input.readFully(scratch, 0, 2)
            }
            return socket
        } catch (e: Exception) {
            if (registeredPort > 0) {
                internalHopLocalPorts.remove(registeredPort)
            }
            runCatching { socket.close() }
            throw e
        }
    }
}
