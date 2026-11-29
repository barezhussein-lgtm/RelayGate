package com.example.network

import com.example.model.DomainRouteAction
import com.example.model.GatewayConfig
import com.example.model.SpeedTestPhase
import com.example.model.SpeedTestState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.Authenticator
import okhttp3.Credentials
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketAddress
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory
import kotlin.math.abs

/**
 * Real-time network speed test engine measuring actual Ping, Jitter, Download Mbps, and Upload Mbps
 * either through the live RelayGate hotspot proxy bridge or directly over the host VPN/uplink.
 */
object SpeedTestEngine {

    private const val PING_URL = "https://speed.cloudflare.com/__down?bytes=0"
    private const val DOWNLOAD_URL = "https://speed.cloudflare.com/__down?bytes=25000000"
    private const val UPLOAD_URL = "https://speed.cloudflare.com/__up"

    private const val MAX_DOWNLOAD_DURATION_MS = 6_000L
    private const val MAX_UPLOAD_DURATION_MS = 5_000L
    private const val MAX_UPLOAD_BYTES = 16L * 1024L * 1024L // 16 MB cap (time-bounded at 5s)
    private const val UPLOAD_FLUSH_INTERVAL_BYTES = 256 * 1024
    private const val SAMPLE_INTERVAL_MS = 160L

    suspend fun runSpeedTest(
        config: GatewayConfig,
        gatewayRunning: Boolean,
        httpRunning: Boolean,
        socksRunning: Boolean,
        viaGatewayProxy: Boolean,
        dohResolver: DohResolver? = null,
        bypassDnsResolver: ((String) -> List<InetAddress>)? = null,
        onProgress: (SpeedTestState) -> Unit
    ): SpeedTestState = withContext(Dispatchers.IO) {
        val useProxy = viaGatewayProxy && gatewayRunning && (httpRunning || socksRunning)
        val routeLabel = when {
            useProxy && httpRunning -> "RelayGate HTTPS Proxy (:${config.httpPort})"
            useProxy && socksRunning -> "RelayGate SOCKS5 Proxy (:${config.socksPort})"
            else -> "Direct Host Uplink"
        }

        var state = SpeedTestState(
            isVisible = true,
            phase = SpeedTestPhase.PING,
            viaGatewayProxy = useProxy,
            routeLabel = routeLabel,
            progress = 0.04f
        )
        onProgress(state)

        val client = buildClient(
            config = config,
            useProxy = useProxy,
            httpRunning = httpRunning,
            socksRunning = socksRunning,
            dohResolver = dohResolver,
            bypassDnsResolver = bypassDnsResolver
        )

        try {
            // --- PHASE 1: PING & JITTER (1 warm-up handshake + 4 measured warm RTT probes) ---
            val pingReq = Request.Builder()
                .url(PING_URL)
                .header("Cache-Control", "no-cache")
                .get()
                .build()
            if (!currentCoroutineContext().isActive) throw CancellationException()
            client.newCall(pingReq).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("Probe HTTP ${resp.code}")
                }
                resp.body?.bytes()
            }

            val pingSamples = mutableListOf<Double>()
            for (i in 0 until 4) {
                if (!currentCoroutineContext().isActive) throw CancellationException()
                val t0 = System.nanoTime()
                client.newCall(pingReq).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IOException("Probe HTTP ${resp.code}")
                    }
                    resp.body?.bytes()
                }
                val rttMs = (System.nanoTime() - t0) / 1_000_000.0
                pingSamples.add(rttMs)
                state = state.copy(
                    pingMs = pingSamples.average(),
                    jitterMs = computeJitterMs(pingSamples),
                    progress = 0.04f + ((i + 1) / 4f) * 0.14f
                )
                onProgress(state)
            }

            // --- PHASE 2: REAL-TIME DOWNLOAD THROUGHPUT ---
            state = state.copy(
                phase = SpeedTestPhase.DOWNLOAD,
                currentLiveMbps = 0.0,
                progress = 0.20f
            )
            onProgress(state)

            val dlSamples = mutableListOf<Double>()
            var totalDlBytes = 0L
            val dlStartNs = System.nanoTime()
            var windowStartNs = dlStartNs
            var windowBytes = 0L

            val dlReq = Request.Builder()
                .url(DOWNLOAD_URL)
                .header("Cache-Control", "no-cache")
                .get()
                .build()

            client.newCall(dlReq).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("Download server returned HTTP ${resp.code}")
                }
                val body = resp.body ?: throw IOException("Empty download response")
                val stream = body.byteStream()
                RelayBufferPool.borrowBulkBuffer().use { pooled ->
                    val buffer = pooled.array

                    while (currentCoroutineContext().isActive) {
                        val read = stream.read(buffer)
                        if (read == -1) break
                        totalDlBytes += read
                        windowBytes += read

                        val nowNs = System.nanoTime()
                        val elapsedMs = (nowNs - dlStartNs) / 1_000_000L
                        val windowElapsedMs = (nowNs - windowStartNs) / 1_000_000L

                        if (windowElapsedMs >= SAMPLE_INTERVAL_MS) {
                            val instantMbps = bytesAndNanosToMbps(windowBytes, nowNs - windowStartNs)
                            val avgMbps = bytesAndNanosToMbps(totalDlBytes, nowNs - dlStartNs)
                            dlSamples.add(instantMbps)
                            windowStartNs = nowNs
                            windowBytes = 0L

                            val dlFrac = (elapsedMs.toFloat() / MAX_DOWNLOAD_DURATION_MS.toFloat()).coerceIn(0f, 1f)
                            state = state.copy(
                                currentLiveMbps = instantMbps,
                                downloadMbps = avgMbps,
                                bytesDownloaded = totalDlBytes,
                                downloadSamplesMbps = dlSamples.toList(),
                                progress = 0.20f + dlFrac * 0.40f
                            )
                            onProgress(state)
                        }

                        if (elapsedMs >= MAX_DOWNLOAD_DURATION_MS) {
                            break
                        }
                    }
                }
            }

            val finalDlMbps = bytesAndNanosToMbps(totalDlBytes, (System.nanoTime() - dlStartNs).coerceAtLeast(1L))
            if (dlSamples.isEmpty() && finalDlMbps > 0.0) {
                dlSamples.add(finalDlMbps)
            }
            state = state.copy(
                downloadMbps = finalDlMbps,
                bytesDownloaded = totalDlBytes,
                downloadSamplesMbps = dlSamples.toList(),
                progress = 0.60f
            )
            onProgress(state)

            // --- PHASE 3: REAL-TIME UPLOAD THROUGHPUT ---
            state = state.copy(
                phase = SpeedTestPhase.UPLOAD,
                currentLiveMbps = 0.0,
                progress = 0.62f
            )
            onProgress(state)

            val ulSamples = mutableListOf<Double>()
            var totalUlBytes = 0L
            var ulStartNs = System.nanoTime()
            var ulEndNs = ulStartNs
            val coroutineCtx = currentCoroutineContext()

            val streamingUploadBody = object : RequestBody() {
                override fun contentType() = "application/octet-stream".toMediaType()

                override fun writeTo(sink: BufferedSink) {
                    totalUlBytes = 0L
                    ulSamples.clear()
                    ulStartNs = System.nanoTime()
                    RelayBufferPool.borrowBulkBuffer().use { pooled ->
                        val chunk = pooled.array
                        for (idx in chunk.indices) {
                            chunk[idx] = ((idx * 31) and 0xFF).toByte()
                        }
                        var winStart = ulStartNs
                        var winBytes = 0L
                        var sinceFlush = 0

                        while (coroutineCtx.isActive && totalUlBytes < MAX_UPLOAD_BYTES) {
                            val elapsedMs = (System.nanoTime() - ulStartNs) / 1_000_000L
                            if (elapsedMs >= MAX_UPLOAD_DURATION_MS) break

                            val remaining = (MAX_UPLOAD_BYTES - totalUlBytes).coerceAtMost(chunk.size.toLong()).toInt()
                            sink.write(chunk, 0, remaining)
                            totalUlBytes += remaining
                            winBytes += remaining
                            sinceFlush += remaining
                            if (sinceFlush >= UPLOAD_FLUSH_INTERVAL_BYTES) {
                                sink.flush()
                                sinceFlush = 0
                            }

                            val nowNs = System.nanoTime()
                            val winMs = (nowNs - winStart) / 1_000_000L
                            if (winMs >= SAMPLE_INTERVAL_MS) {
                                val instantMbps = bytesAndNanosToMbps(winBytes, nowNs - winStart)
                                val avgMbps = bytesAndNanosToMbps(totalUlBytes, nowNs - ulStartNs)
                                ulSamples.add(instantMbps)
                                winStart = nowNs
                                winBytes = 0L

                                val ulFrac = maxOf(
                                    (elapsedMs.toFloat() / MAX_UPLOAD_DURATION_MS.toFloat()),
                                    (totalUlBytes.toFloat() / MAX_UPLOAD_BYTES.toFloat())
                                ).coerceIn(0f, 1f)

                                state = state.copy(
                                    currentLiveMbps = instantMbps,
                                    uploadMbps = avgMbps,
                                    bytesUploaded = totalUlBytes,
                                    uploadSamplesMbps = ulSamples.toList(),
                                    progress = 0.62f + ulFrac * 0.36f
                                )
                                onProgress(state)
                            }
                        }
                        sink.flush()
                        ulEndNs = System.nanoTime()
                    }
                }
            }

            val ulReq = Request.Builder()
                .url(UPLOAD_URL)
                .header("Cache-Control", "no-cache")
                .post(streamingUploadBody)
                .build()

            client.newCall(ulReq).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("Upload server returned HTTP ${resp.code}")
                }
                resp.body?.bytes()
            }

            val ulDurationNs = (ulEndNs - ulStartNs).takeIf { it > 0L } ?: (System.nanoTime() - ulStartNs).coerceAtLeast(1L)
            val finalUlMbps = bytesAndNanosToMbps(totalUlBytes, ulDurationNs)
            if (ulSamples.isEmpty() && finalUlMbps > 0.0) {
                ulSamples.add(finalUlMbps)
            }

            val finalState = state.copy(
                phase = SpeedTestPhase.COMPLETED,
                progress = 1f,
                currentLiveMbps = finalDlMbps,
                downloadMbps = finalDlMbps,
                uploadMbps = finalUlMbps,
                bytesDownloaded = totalDlBytes,
                bytesUploaded = totalUlBytes,
                downloadSamplesMbps = dlSamples.toList(),
                uploadSamplesMbps = ulSamples.toList(),
                errorMessage = null
            )
            onProgress(finalState)
            finalState
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val failed = state.copy(
                phase = SpeedTestPhase.ERROR,
                currentLiveMbps = 0.0,
                errorMessage = e.message ?: "Speed test failed — check internet/VPN connectivity"
            )
            onProgress(failed)
            failed
        } finally {
            runCatching { client.dispatcher.cancelAll() }
            runCatching { client.connectionPool.evictAll() }
            runCatching { client.dispatcher.executorService.shutdown() }
        }
    }

    private fun buildClient(
        config: GatewayConfig,
        useProxy: Boolean,
        httpRunning: Boolean,
        socksRunning: Boolean,
        dohResolver: DohResolver? = null,
        bypassDnsResolver: ((String) -> List<InetAddress>)? = null
    ): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)

        if (useProxy) {
            val proxyHost = if (config.bindAddress == "0.0.0.0" || config.bindAddress.isBlank()) {
                "127.0.0.1"
            } else {
                config.bindAddress
            }
            if (httpRunning) {
                builder.proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress(proxyHost, config.httpPort)))
                if (config.authEnabled) {
                    val credential = Credentials.basic(config.authUsername, config.authPassword)
                    builder.proxyAuthenticator(Authenticator { _, response ->
                        if (response.request.header("Proxy-Authorization") != null) {
                            null
                        } else {
                            response.request.newBuilder()
                                .header("Proxy-Authorization", credential)
                                .build()
                        }
                    })
                }
            } else if (socksRunning) {
                // Use our RFC 1928/1929 SOCKS5 socket factory with deferred hostname DNS so OkHttp
                // never leaks plaintext local OS DNS and Socks5ProxyServer applies DoH + Domain Routing.
                builder.proxy(Proxy.NO_PROXY)
                builder.dns(createSocks5DeferredDns())
                builder.socketFactory(LocalSocks5SocketFactory(config))
            }
        } else if (config.proxyDnsViaDoh && dohResolver != null) {
            builder.dns(
                dohResolver.asOkHttpDns(
                    strictDoh = true,
                    overrideUrlProvider = { config.effectiveDohUrl() },
                    bypassMatcher = { host ->
                        DomainRoutingEngine.matchRule(host, config.domainRoutingRules)?.action == DomainRouteAction.BYPASS
                    },
                    bypassResolver = bypassDnsResolver ?: { host ->
                        InetAddress.getAllByName(host).toList().sortedBy { if (it is Inet4Address) 0 else 1 }
                    }
                )
            )
        }
        return builder.build()
    }

    internal fun createSocks5DeferredDns(): Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            return listOf(InetAddress.getByAddress(hostname, byteArrayOf(0, 0, 0, 0)))
        }
    }

    /**
     * Custom [SocketFactory] that opens TCP sockets through RelayGate's local SOCKS5 bridge
     * with full RFC 1929 username/password authentication support.
     */
    private class LocalSocks5SocketFactory(
        private val config: GatewayConfig
    ) : SocketFactory() {

        override fun createSocket(): Socket = DeferredSocks5Socket(config)

        override fun createSocket(host: String, port: Int): Socket =
            DomainRoutingEngine.connectViaLocalSocks5(host, port, config)

        override fun createSocket(host: String, port: Int, localHost: InetAddress?, localPort: Int): Socket =
            DomainRoutingEngine.connectViaLocalSocks5(host, port, config)

        override fun createSocket(host: InetAddress, port: Int): Socket =
            DomainRoutingEngine.connectViaLocalSocks5(host.hostAddress ?: host.hostName, port, config)

        override fun createSocket(
            address: InetAddress,
            port: Int,
            localAddress: InetAddress?,
            localPort: Int
        ): Socket = DomainRoutingEngine.connectViaLocalSocks5(address.hostAddress ?: address.hostName, port, config)
    }

    /**
     * OkHttp invokes `socketFactory.createSocket()` then `socket.connect(endpoint, timeout)`.
     * This wrapper delegates all stream/socket calls to the SOCKS5-tunneled socket created on connect().
     */
    internal class DeferredSocks5Socket(
        private val config: GatewayConfig,
        private val connector: (String, Int, GatewayConfig, Int) -> Socket = { host, port, cfg, timeout ->
            DomainRoutingEngine.connectViaLocalSocks5(
                targetHost = host,
                targetPort = port,
                config = cfg,
                timeoutMs = timeout,
                isInternalChain = false
            )
        }
    ) : Socket() {
        @Volatile
        private var delegate: Socket? = null

        @Volatile
        private var closedFlag: Boolean = false

        @Volatile
        private var pendingSoTimeout: Int? = null

        @Volatile
        private var pendingTcpNoDelay: Boolean? = null

        override fun connect(endpoint: SocketAddress) {
            connect(endpoint, 10_000)
        }

        override fun connect(endpoint: SocketAddress, timeout: Int) {
            if (closedFlag) throw IOException("Socket closed")
            val isa = endpoint as? InetSocketAddress
                ?: throw IOException("Unsupported socket address: $endpoint")
            val host = isa.hostString?.takeIf { it.isNotBlank() }
                ?: isa.address?.hostAddress
                ?: throw IOException("Unresolved SOCKS5 target host")
            val sock = connector(host, isa.port, config, timeout.coerceAtLeast(3_000))
            if (closedFlag) {
                runCatching { sock.close() }
                throw IOException("Socket closed")
            }
            pendingSoTimeout?.let { sock.soTimeout = it }
            pendingTcpNoDelay?.let { sock.tcpNoDelay = it }
            delegate = sock
            if (closedFlag) {
                runCatching { sock.close() }
                delegate = null
                throw IOException("Socket closed")
            }
        }

        private fun requireDelegate(): Socket = delegate ?: throw IOException("SOCKS5 socket not connected")

        override fun getInputStream() = requireDelegate().getInputStream()
        override fun getOutputStream() = requireDelegate().getOutputStream()
        override fun isConnected() = !closedFlag && delegate?.isConnected == true
        override fun isClosed() = closedFlag || delegate?.isClosed == true || super.isClosed()
        override fun setSoTimeout(timeout: Int) {
            pendingSoTimeout = timeout
            delegate?.soTimeout = timeout
        }
        override fun getSoTimeout(): Int = delegate?.soTimeout ?: (pendingSoTimeout ?: 0)
        override fun setTcpNoDelay(on: Boolean) {
            pendingTcpNoDelay = on
            delegate?.tcpNoDelay = on
        }
        override fun getTcpNoDelay(): Boolean = delegate?.tcpNoDelay ?: (pendingTcpNoDelay ?: true)
        override fun getInetAddress(): InetAddress? = delegate?.inetAddress
        override fun getLocalAddress(): InetAddress = delegate?.localAddress ?: super.getLocalAddress()
        override fun getPort(): Int = delegate?.port ?: 0
        override fun getLocalPort(): Int = delegate?.localPort ?: -1
        override fun shutdownInput() {
            delegate?.shutdownInput()
        }
        override fun shutdownOutput() {
            delegate?.shutdownOutput()
        }
        override fun close() {
            closedFlag = true
            runCatching { delegate?.close() }
            super.close()
        }
    }

    fun bytesAndNanosToMbps(bytes: Long, elapsedNanos: Long): Double {
        if (bytes <= 0L || elapsedNanos <= 0L) return 0.0
        val seconds = elapsedNanos / 1_000_000_000.0
        return (bytes * 8.0) / (seconds * 1_000_000.0)
    }

    fun computeJitterMs(samplesMs: List<Double>): Double {
        if (samplesMs.size < 2) return 0.0
        var diffSum = 0.0
        for (i in 1 until samplesMs.size) {
            diffSum += abs(samplesMs[i] - samplesMs[i - 1])
        }
        return diffSum / (samplesMs.size - 1)
    }
}
