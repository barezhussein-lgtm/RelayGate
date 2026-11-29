package com.example.network

import com.example.model.GatewayConfig
import com.example.model.ProtocolType
import com.example.model.TrafficStatus
import java.io.OutputStream

/**
 * Modular, allocation-conscious responder for RelayGate's local HTTP utility endpoints:
 * `/proxy.pac`, `/wpad.dat`, `/status`, `/setup` onboarding portal, `/relaygate.mobileconfig`,
 * and simple error responses.
 *
 * Caches rendered UTF-8 payloads for static portal and Apple profile endpoints keyed by LAN IP
 * and active gateway ports so repeated LAN client fetches avoid rebuilding HTML/XML strings.
 */
internal object HttpProxyStaticResponder {

    private data class PortalCacheKey(
        val lanIp: String,
        val httpPort: Int,
        val socksPort: Int,
        val dohDisplayName: String
    )

    private class CachedBytes<K>(val key: K, val bytes: ByteArray)

    private data class MobileConfigCacheKey(
        val lanIp: String,
        val httpPort: Int
    )

    @Volatile
    private var cachedPortal: CachedBytes<PortalCacheKey>? = null

    @Volatile
    private var cachedMobileConfig: CachedBytes<MobileConfigCacheKey>? = null

    fun sendSimpleError(output: OutputStream, status: String, message: String) {
        val body = message.toByteArray(Charsets.UTF_8)
        val resp = "HTTP/1.1 $status\r\n" +
            "Content-Type: text/plain\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "Connection: close\r\n\r\n"
        runCatching {
            output.write(resp.toByteArray(Charsets.US_ASCII))
            output.write(body)
            output.flush()
        }
    }

    fun servePacScript(
        output: OutputStream,
        clientIp: String,
        config: GatewayConfig,
        lanIp: String,
        keepAlive: Boolean = false
    ) {
        val ruleCount = config.domainRoutingRules.size
        val bodyBytes = DomainRoutingEngine.getCachedPacScriptBytes(lanIp, config)
        val connHeader = if (keepAlive) "keep-alive" else "close"
        val headers = "HTTP/1.1 200 OK\r\n" +
            "Content-Type: application/x-ns-proxy-autoconfig\r\n" +
            "Content-Length: ${bodyBytes.size}\r\n" +
            "Cache-Control: no-cache\r\n" +
            "Connection: $connHeader\r\n\r\n"
        output.write(headers.toByteArray(Charsets.US_ASCII))
        output.write(bodyBytes)
        output.flush()

        GatewayTelemetryStore.addLog(
            clientIp = clientIp,
            protocol = ProtocolType.PAC,
            target = "/proxy.pac",
            detail = "Served auto-config ($ruleCount custom domain rules)",
            status = TrafficStatus.RESOLVED
        )
    }

    fun serveStatusPage(
        output: OutputStream,
        clientIp: String,
        config: GatewayConfig,
        rawLanIp: String,
        vpnActive: Boolean,
        bridgesRunning: Triple<Boolean, Boolean, Boolean>,
        keepAlive: Boolean = false
    ) {
        val lanIp = ProxySecurityGuard.escapeJsonString(rawLanIp)
        val dohProviderName = ProxySecurityGuard.escapeJsonString(config.effectiveDohDisplayName())
        val (httpUp, socksUp, dnsUp) = bridgesRunning
        val json = """{"service":"RelayGate","status":"running","lanIp":"$lanIp","httpProxyPort":${config.httpPort},"socks5Port":${config.socksPort},"dnsDohPort":${config.dnsPort},"dohProvider":"$dohProviderName","forceDoh":${config.proxyDnsViaDoh},"vpnActive":$vpnActive,"httpRunning":$httpUp,"socksRunning":$socksUp,"dnsRunning":$dnsUp,"authRequired":${config.authEnabled},"pacUrl":"http://$lanIp:${config.httpPort}/proxy.pac"}"""
        val bodyBytes = json.toByteArray(Charsets.UTF_8)
        val connHeader = if (keepAlive) "keep-alive" else "close"
        val headers = "HTTP/1.1 200 OK\r\n" +
            "Content-Type: application/json\r\n" +
            "Content-Length: ${bodyBytes.size}\r\n" +
            "Cache-Control: no-store\r\n" +
            "Connection: $connHeader\r\n\r\n"
        output.write(headers.toByteArray(Charsets.US_ASCII))
        output.write(bodyBytes)
        output.flush()
        if (!GatewayTelemetryStore.isLoopbackClient(clientIp)) {
            GatewayTelemetryStore.recordBytes(clientIp, upBytes = 0L, downBytes = bodyBytes.size.toLong())
        }
    }

    fun serveOnboardingPortal(
        output: OutputStream,
        clientIp: String,
        config: GatewayConfig,
        rawLanIp: String,
        keepAlive: Boolean = false
    ) {
        val dohName = config.effectiveDohDisplayName()
        val key = PortalCacheKey(
            lanIp = rawLanIp,
            httpPort = config.httpPort,
            socksPort = config.socksPort,
            dohDisplayName = dohName
        )
        val cached = cachedPortal
        val bodyBytes = if (cached != null && cached.key == key) {
            cached.bytes
        } else {
            val safeIp = ProxySecurityGuard.escapeHtmlOrXml(rawLanIp)
            val safePort = config.httpPort.toString()
            val safePacUrl = ProxySecurityGuard.escapeHtmlOrXml("http://$rawLanIp:${config.httpPort}/proxy.pac")
            val safeDoh = ProxySecurityGuard.escapeHtmlOrXml(dohName)
            val html = """<!doctype html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>RelayGate Auto-Connect Setup</title>
<style>
body{margin:0;padding:20px;background:#0B0F14;color:#F1F5F9;font-family:-apple-system,BlinkMacSystemFont,Segoe UI,Roboto,sans-serif;line-height:1.5}
.card{max-width:520px;margin:0 auto;background:#161F2C;border:1px solid #2B3A4E;border-radius:16px;padding:20px}
.pill{display:inline-block;padding:4px 10px;border-radius:999px;background:#073B2B;color:#10E5A3;font-size:12px;font-weight:700;letter-spacing:.04em}
h1{margin:10px 0 4px;font-size:22px}
p{color:#94A3B8;font-size:14px;margin:6px 0 14px}
.box{background:#111720;border:1px solid #2B3A4E;border-radius:12px;padding:12px;margin:10px 0;font-family:ui-monospace,SFMono-Regular,Menlo,monospace;font-size:13px;word-break:break-all;color:#38BDF8}
.btn{display:block;text-align:center;text-decoration:none;padding:12px 14px;border-radius:12px;font-weight:600;margin-top:10px;font-size:14px;border:none;width:100%;box-sizing:border-box;cursor:pointer}
.btn-primary{background:#10E5A3;color:#00291B}
.btn-sec{background:#1D2838;color:#F1F5F9;border:1px solid #2B3A4E}
.steps{font-size:13px;color:#CBD5E1;padding-left:18px;margin:12px 0 0}
</style></head><body>
<div class="card">
<span class="pill">RELAYGATE AUTO-CONFIG</span>
<h1>Instant Hotspot Proxy Setup</h1>
<p>Route traffic through RelayGate &amp; encrypted DoH ($safeDoh) with zero IP typing.</p>
<div class="box" id="pac">$safePacUrl</div>
<button class="btn btn-primary" onclick="navigator.clipboard&&navigator.clipboard.writeText(document.getElementById('pac').innerText);this.innerText='Copied PAC URL!'">Copy Auto-Config PAC URL</button>
<a class="btn btn-sec" href="/relaygate.mobileconfig">Download iOS / macOS Auto-Profile (.mobileconfig)</a>
<a class="btn btn-sec" href="/proxy.pac">View PAC Script</a>
<div class="box">Host: $safeIp &nbsp;|&nbsp; HTTP Port: $safePort &nbsp;|&nbsp; SOCKS5: ${config.socksPort}</div>
<ol class="steps">
<li><strong>Android (Zero Typing):</strong> Open RelayGate on this device &rarr; switch to <em>Client Mode</em> &rarr; tap <strong>Connect</strong>.</li>
<li><strong>iPhone / iPad / Mac:</strong> Tap the Auto-Profile button above, then go to Settings &rarr; Profile Downloaded &rarr; Install (or Wi-Fi &rarr; Configure Proxy &rarr; Automatic &rarr; paste PAC URL).</li>
<li><strong>Windows / Linux:</strong> Network Proxy &rarr; Automatic Setup &rarr; Paste PAC URL (or Manual Proxy: $safeIp port $safePort).</li>
<li><strong>Smart TV / PS5 / Xbox / Switch:</strong> Wi-Fi Advanced &rarr; Manual Proxy &rarr; Server <strong>$safeIp</strong>, Port <strong>$safePort</strong>.</li>
</ol>
</div></body></html>"""
            html.toByteArray(Charsets.UTF_8).also { cachedPortal = CachedBytes(key, it) }
        }
        val connHeader = if (keepAlive) "keep-alive" else "close"
        val headers = "HTTP/1.1 200 OK\r\n" +
            "Content-Type: text/html; charset=utf-8\r\n" +
            "Content-Length: ${bodyBytes.size}\r\n" +
            "Cache-Control: no-store\r\n" +
            "X-Content-Type-Options: nosniff\r\n" +
            "Connection: $connHeader\r\n\r\n"
        output.write(headers.toByteArray(Charsets.US_ASCII))
        output.write(bodyBytes)
        output.flush()
        GatewayTelemetryStore.addLog(
            clientIp = clientIp,
            protocol = ProtocolType.PAC,
            target = "/setup",
            detail = "Served Zero-Config onboarding portal",
            status = TrafficStatus.RESOLVED
        )
        GatewayTelemetryStore.recordBytes(clientIp, upBytes = 0L, downBytes = bodyBytes.size.toLong())
    }

    fun serveAppleMobileConfig(
        output: OutputStream,
        clientIp: String,
        config: GatewayConfig,
        rawLanIp: String,
        keepAlive: Boolean = false
    ) {
        val key = MobileConfigCacheKey(lanIp = rawLanIp, httpPort = config.httpPort)
        val cached = cachedMobileConfig
        val bodyBytes = if (cached != null && cached.key == key) {
            cached.bytes
        } else {
            val safePacUrl = ProxySecurityGuard.escapeHtmlOrXml("http://$rawLanIp:${config.httpPort}/proxy.pac")
            val xml = """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>PayloadContent</key><array><dict>
<key>PayloadDescription</key><string>Configures automatic PAC proxy routing for RelayGate Hotspot.</string>
<key>PayloadDisplayName</key><string>RelayGate Hotspot Proxy</string>
<key>PayloadIdentifier</key><string>com.relaygate.autoconfig.proxy</string>
<key>PayloadType</key><string>com.apple.proxy.http.global</string>
<key>PayloadUUID</key><string>5D6F2A91-8A4C-4B21-9E3A-1C4B88F9A201</string>
<key>PayloadVersion</key><integer>1</integer>
<key>ProxyType</key><string>Auto</string>
<key>ProxyAutoConfigURLString</key><string>$safePacUrl</string>
</dict></array>
<key>PayloadDescription</key><string>One-tap RelayGate Hotspot Auto-Config Profile</string>
<key>PayloadDisplayName</key><string>RelayGate Auto-Config</string>
<key>PayloadIdentifier</key><string>com.relaygate.autoconfig</string>
<key>PayloadType</key><string>Configuration</string>
<key>PayloadUUID</key><string>5D6F2A91-8A4C-4B21-9E3A-1C4B88F9A200</string>
<key>PayloadVersion</key><integer>1</integer>
</dict></plist>"""
            xml.toByteArray(Charsets.UTF_8).also { cachedMobileConfig = CachedBytes(key, it) }
        }
        val connHeader = if (keepAlive) "keep-alive" else "close"
        val headers = "HTTP/1.1 200 OK\r\n" +
            "Content-Type: application/x-apple-aspen-config\r\n" +
            "Content-Disposition: attachment; filename=\"relaygate.mobileconfig\"\r\n" +
            "Content-Length: ${bodyBytes.size}\r\n" +
            "Cache-Control: no-store\r\n" +
            "Connection: $connHeader\r\n\r\n"
        output.write(headers.toByteArray(Charsets.US_ASCII))
        output.write(bodyBytes)
        output.flush()
        GatewayTelemetryStore.addLog(
            clientIp = clientIp,
            protocol = ProtocolType.PAC,
            target = "/relaygate.mobileconfig",
            detail = "Served Apple Auto-Config profile",
            status = TrafficStatus.RESOLVED
        )
        GatewayTelemetryStore.recordBytes(clientIp, upBytes = 0L, downBytes = bodyBytes.size.toLong())
    }
}
