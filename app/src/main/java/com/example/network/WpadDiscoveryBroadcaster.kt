package com.example.network

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo

/**
 * Zero-permission mDNS / DNS-SD auto-discovery broadcaster for non-rooted & hybrid Zero-Config mode.
 *
 * Advertises `_wpad._tcp.` and `_http._tcp.` ("RelayGate-AutoProxy") on the active hotspot LAN
 * using Android's built-in NsdManager so proxy auto-discovery clients can locate `/wpad.dat`
 * and `/setup` without manual IP entry.
 */
class WpadDiscoveryBroadcaster(context: Context) {

    private val nsdManager: NsdManager? = runCatching {
        context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    }.getOrNull()

    private var wpadListener: NsdManager.RegistrationListener? = null
    private var httpListener: NsdManager.RegistrationListener? = null
    private var registeredPort: Int = -1

    @Volatile
    var isAdvertising: Boolean = false
        private set

    fun start(httpPort: Int, onStateChanged: (Boolean) -> Unit = {}) {
        val manager = nsdManager ?: run {
            isAdvertising = false
            onStateChanged(false)
            return
        }
        if (isAdvertising && registeredPort == httpPort) {
            onStateChanged(true)
            return
        }
        stop()
        registeredPort = httpPort

        val wpadService = NsdServiceInfo().apply {
            serviceName = "RelayGate-WPAD"
            serviceType = "_wpad._tcp."
            port = httpPort
        }
        val httpService = NsdServiceInfo().apply {
            serviceName = "RelayGate-Setup"
            serviceType = "_http._tcp."
            port = httpPort
        }

        val wListener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                isAdvertising = true
                onStateChanged(true)
            }

            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                if (httpListener == null) {
                    isAdvertising = false
                    onStateChanged(false)
                }
            }

            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {
                // Handled by stop()
            }

            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                // Ignore teardown race
            }
        }

        val hListener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                isAdvertising = true
                onStateChanged(true)
            }

            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                // WPAD listener may still succeed
            }

            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
        }

        wpadListener = wListener
        httpListener = hListener

        runCatching {
            manager.registerService(wpadService, NsdManager.PROTOCOL_DNS_SD, wListener)
        }
        runCatching {
            manager.registerService(httpService, NsdManager.PROTOCOL_DNS_SD, hListener)
        }
    }

    fun stop() {
        val manager = nsdManager
        isAdvertising = false
        registeredPort = -1
        wpadListener?.let { listener ->
            runCatching { manager?.unregisterService(listener) }
        }
        httpListener?.let { listener ->
            runCatching { manager?.unregisterService(listener) }
        }
        wpadListener = null
        httpListener = null
    }
}
