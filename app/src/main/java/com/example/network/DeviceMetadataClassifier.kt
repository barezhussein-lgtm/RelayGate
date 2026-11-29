package com.example.network

import com.example.model.NetworkDeviceType
import com.example.model.SignalStrengthLevel
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure, deterministic LAN node metadata classifier and IPv4 subnet helper.
 *
 * Combines real observed network signals—IEEE MAC OUI vendor prefixes, mDNS/NSD service types,
 * open TCP port fingerprints, reverse-DNS hostnames, and measured probe RTT/jitter + host link
 * RSSI—to classify local network device types and estimate peer signal strength.
 */
object DeviceMetadataClassifier {

    // Compact IEEE OUI (first 3 MAC octets) -> Vendor mapping for common LAN/mobile/IoT devices
    private val ouiVendorMap: Map<String, String> = mapOf(
        // Apple
        "00:03:93" to "Apple", "00:1B:63" to "Apple", "04:0C:CE" to "Apple",
        "10:DD:B1" to "Apple", "18:AF:61" to "Apple", "28:CF:E9" to "Apple",
        "3C:15:C2" to "Apple", "40:A6:D9" to "Apple", "54:26:96" to "Apple",
        "60:F8:1D" to "Apple", "70:56:81" to "Apple", "84:FC:FE" to "Apple",
        "A4:5E:60" to "Apple", "AC:BC:32" to "Apple", "BC:52:B7" to "Apple",
        "D0:03:4B" to "Apple", "E0:AC:CB" to "Apple", "F0:18:98" to "Apple",
        // Samsung
        "00:12:FB" to "Samsung", "00:21:19" to "Samsung", "08:D4:2B" to "Samsung",
        "14:49:E0" to "Samsung", "24:4B:81" to "Samsung", "38:AA:3C" to "Samsung",
        "50:CC:F8" to "Samsung", "6C:2F:2C" to "Samsung", "84:25:DB" to "Samsung",
        "A0:CC:2B" to "Samsung", "BC:44:86" to "Samsung", "D0:22:BE" to "Samsung",
        "E4:92:FB" to "Samsung", "F4:09:D8" to "Samsung",
        // Google / Nest / Pixel
        "00:1A:11" to "Google", "18:B4:30" to "Google Nest", "3C:5A:B4" to "Google",
        "54:60:09" to "Google", "64:16:66" to "Google Nest", "94:EB:2C" to "Google",
        "A4:77:33" to "Google", "D8:6C:63" to "Google", "F4:F5:D8" to "Google",
        // Xiaomi / Redmi / Poco
        "04:CF:8C" to "Xiaomi", "14:F6:5A" to "Xiaomi", "28:6C:07" to "Xiaomi",
        "34:CE:00" to "Xiaomi", "50:EC:50" to "Xiaomi", "64:09:80" to "Xiaomi",
        "78:11:DC" to "Xiaomi", "98:FA:E3" to "Xiaomi", "F8:A4:5F" to "Xiaomi",
        // OnePlus / Oppo / Huawei
        "C0:EE:FB" to "OnePlus", "94:65:2D" to "OnePlus", "AC:37:43" to "HTC",
        "00:E0:FC" to "Huawei", "24:09:95" to "Huawei", "48:46:FB" to "Huawei",
        // Intel / Dell / Lenovo / Microsoft / Realtek (Laptops & PCs)
        "00:1B:21" to "Intel", "3C:A9:F4" to "Intel", "68:05:CA" to "Intel",
        "80:86:F2" to "Intel", "A4:4C:C8" to "Dell", "B8:AC:6F" to "Dell",
        "D4:BE:D9" to "Dell", "00:21:CC" to "Lenovo", "50:7B:9D" to "Lenovo",
        "98:FA:9B" to "Lenovo", "28:18:78" to "Microsoft", "7C:1E:52" to "Microsoft",
        "00:E0:4C" to "Realtek", "52:54:00" to "QEMU/KVM",
        // Printers (HP, Epson, Brother, Canon)
        "00:17:A4" to "HP", "3C:D9:2B" to "HP", "A0:D3:C1" to "HP",
        "00:26:AB" to "Epson", "64:EB:8C" to "Epson",
        "00:1B:A9" to "Brother", "30:05:5C" to "Brother",
        "00:1E:8F" to "Canon", "18:0C:AC" to "Canon",
        // Routers & Networking (TP-Link, Netgear, Asus, Ubiquiti, Cisco, MikroTik)
        "14:CC:20" to "TP-Link", "50:C7:BF" to "TP-Link", "B0:BE:76" to "TP-Link",
        "00:14:6C" to "Netgear", "20:4E:7F" to "Netgear", "A4:2B:8C" to "Netgear",
        "04:D4:C4" to "Asus", "2C:56:DC" to "Asus", "54:A0:50" to "Asus",
        "04:18:D6" to "Ubiquiti", "78:8A:20" to "Ubiquiti", "F0:9F:C2" to "Ubiquiti",
        "00:00:0C" to "Cisco", "00:1B:54" to "Cisco", "4C:5E:0C" to "MikroTik",
        // Smart TV / Media / Gaming (Sony, LG, Roku, Amazon, Sonos, Nintendo)
        "00:1D:BA" to "Sony", "AC:9B:0A" to "Sony",
        "00:1C:62" to "LG", "A8:23:FE" to "LG", "C4:36:6C" to "LG",
        "B0:A7:37" to "Roku", "D8:31:34" to "Roku",
        "44:65:0D" to "Amazon", "74:C2:46" to "Amazon", "F0:27:2D" to "Amazon",
        "00:0E:58" to "Sonos", "5C:AA:FD" to "Sonos",
        "00:1F:32" to "Nintendo", "7C:BB:8A" to "Nintendo",
        // IoT / SBC / NAS (Raspberry Pi, Espressif, Tuya, Synology, QNAP)
        "B8:27:EB" to "Raspberry Pi", "DC:A6:32" to "Raspberry Pi", "E4:5F:01" to "Raspberry Pi",
        "24:0A:C4" to "Espressif", "30:AE:A4" to "Espressif", "A4:CF:12" to "Espressif",
        "10:D5:61" to "Tuya", "50:8A:06" to "Tuya",
        "00:11:32" to "Synology", "00:08:9B" to "QNAP"
    )

    private val portHintNames: Map<Int, String> = mapOf(
        22 to "SSH",
        53 to "DNS",
        80 to "HTTP",
        443 to "HTTPS",
        445 to "SMB",
        548 to "AFP",
        631 to "IPP",
        3389 to "RDP",
        5000 to "UPnP",
        5555 to "ADB",
        7000 to "AirPlay",
        8008 to "Cast",
        8009 to "Cast",
        9100 to "Print",
        62078 to "iOS"
    )

    fun serviceHintForPort(port: Int): String? = portHintNames[port]

    fun lookupVendorFromMac(macAddress: String?): String? {
        val normalized = AccessControlEngine.normalizeMac(macAddress ?: return null) ?: return null
        val prefix = normalized.take(8)
        ouiVendorMap[prefix]?.let { return it }
        // Detect locally administered (randomized) MAC addresses (bit 1 of first octet set)
        val firstOctet = normalized.substring(0, 2).toIntOrNull(16) ?: return null
        if ((firstOctet and 0x02) != 0) {
            return "Private MAC"
        }
        return null
    }

    /**
     * Classifies a LAN node into a [NetworkDeviceType] using hostname keywords, mDNS service
     * advertisements, open TCP ports, vendor OUI, and gateway IP conventions.
     */
    fun classifyDeviceType(
        ipAddress: String,
        hostname: String? = null,
        vendorName: String? = null,
        openPorts: Set<Int> = emptySet(),
        mdnsServices: Set<String> = emptySet(),
        gatewayIp: String? = null
    ): NetworkDeviceType {
        val host = hostname?.lowercase().orEmpty()
        val vendor = vendorName?.lowercase().orEmpty()
        val services = mdnsServices.map { it.lowercase() }

        // 1. Explicit gateway / router indicators
        if (gatewayIp != null && ipAddress == gatewayIp) return NetworkDeviceType.ROUTER
        if (host.contains("router") || host.contains("gateway") || host.contains("openwrt") ||
            host.contains("fritz") || host.contains("unifi") || host.contains("mikrotik") ||
            host.contains("asus") && host.contains("rt-")
        ) {
            return NetworkDeviceType.ROUTER
        }
        if ((ipAddress.endsWith(".1") || ipAddress.endsWith(".254")) && 53 in openPorts) {
            return NetworkDeviceType.ROUTER
        }

        // 2. Printer fingerprints (IPP :631, RAW JetDirect :9100, mDNS _ipp / _printer)
        if (631 in openPorts || 9100 in openPorts ||
            services.any { it.contains("ipp") || it.contains("printer") } ||
            host.contains("printer") || host.contains("laserjet") || host.contains("deskjet") ||
            host.contains("epson") || host.contains("brother") || host.contains("canon") ||
            vendor in setOf("epson", "brother", "canon")
        ) {
            return NetworkDeviceType.PRINTER
        }

        // 3. Smart TV / Cast / AirPlay media receivers
        if (8008 in openPorts || 8009 in openPorts || 7000 in openPorts ||
            services.any { it.contains("googlecast") || it.contains("airplay") || it.contains("raop") } ||
            host.contains("chromecast") || host.contains("appletv") || host.contains("apple-tv") ||
            host.contains("bravia") || host.contains("roku") || host.contains("webos") ||
            host.contains("smarttv") || host.contains("firetv") || host.contains("shield") ||
            vendor in setOf("roku", "sonos")
        ) {
            return NetworkDeviceType.SMART_TV
        }

        // 4. Tablet indicators (check before smartphone because of iPad/Galaxy Tab)
        if (host.contains("ipad") || host.contains("tablet") || host.contains("galaxy-tab") ||
            host.contains("tab-") || host.contains("surface-go")
        ) {
            return NetworkDeviceType.TABLET
        }

        // 5. Smartphone indicators (Apple lockdownd :62078, Android ADB :5555, mobile hostnames)
        if (62078 in openPorts || 5555 in openPorts ||
            host.contains("iphone") || host.contains("pixel") || host.contains("galaxy") ||
            host.contains("android") || host.contains("oneplus") || host.contains("redmi") ||
            host.contains("xiaomi") || host.contains("phone") || host.contains("huawei")
        ) {
            return NetworkDeviceType.SMARTPHONE
        }

        // 6. Server / NAS indicators
        if (host.contains("nas") || host.contains("synology") || host.contains("qnap") ||
            host.contains("proxmox") || host.contains("server") || host.contains("ubuntu") ||
            host.contains("debian") || host.contains("raspberrypi") ||
            vendor in setOf("synology", "qnap", "raspberry pi")
        ) {
            return NetworkDeviceType.SERVER
        }

        // 7. Laptop / Workstation / PC indicators
        if (445 in openPorts || 548 in openPorts || 3389 in openPorts ||
            services.any { it.contains("smb") || it.contains("workstation") || it.contains("afp") } ||
            host.contains("macbook") || host.contains("imac") || host.contains("mac-mini") ||
            host.contains("desktop") || host.contains("laptop") || host.contains("thinkpad") ||
            host.contains("windows") || host.contains("-pc") || host.endsWith("pc") ||
            vendor in setOf("dell", "lenovo", "intel", "microsoft", "hp")
        ) {
            return NetworkDeviceType.LAPTOP
        }

        // 8. IoT & Smart Home indicators
        if (host.contains("esp") || host.contains("shelly") || host.contains("tuya") ||
            host.contains("hue") || host.contains("nest") || host.contains("echo") ||
            host.contains("homepod") || host.contains("cam") || host.contains("sensor") ||
            vendor in setOf("espressif", "tuya", "google nest", "amazon")
        ) {
            return NetworkDeviceType.IOT
        }

        // 9. Vendor / fallback hints
        if (vendor in setOf("tp-link", "netgear", "asus", "ubiquiti", "cisco", "mikrotik")) {
            return NetworkDeviceType.ROUTER
        }
        if (vendor in setOf("samsung", "oneplus", "xiaomi", "google", "apple", "huawei")) {
            return NetworkDeviceType.SMARTPHONE
        }
        if (22 in openPorts) {
            return NetworkDeviceType.SERVER
        }
        if (80 in openPorts || 443 in openPorts) {
            return NetworkDeviceType.IOT
        }

        return NetworkDeviceType.UNKNOWN
    }

    /**
     * Estimates peer signal strength in dBm and [SignalStrengthLevel] from measured local-network
     * probe RTT, probe jitter, and the host's Wi-Fi RSSI (or local hotspot AP baseline).
     *
     * On standard non-root Android, peer-to-peer Wi-Fi RSSI isn't directly exposed by the kernel
     * per station, so combining real measured LAN RTT + RTT variance with host link RSSI provides
     * a responsive, physically grounded link-quality estimate.
     */
    fun estimateSignalStrength(
        rttMs: Long?,
        jitterMs: Long = 0L,
        hostWifiRssiDbm: Int? = null,
        isLocalHotspot: Boolean = false
    ): Pair<Int?, SignalStrengthLevel> {
        if (rttMs == null || rttMs < 0L) {
            return null to SignalStrengthLevel.UNKNOWN
        }

        // Anchor baseline: local hotspot AP starts strong (-42 dBm); Wi-Fi client uses host RSSI
        val baselineDbm = when {
            isLocalHotspot -> -42
            hostWifiRssiDbm != null && hostWifiRssiDbm in -100..-25 ->
                ((hostWifiRssiDbm + (-46)) / 2).coerceIn(-82, -40)
            else -> -46
        }

        // Latency & jitter attenuation penalty across local wireless hops
        val rttPenalty = when {
            rttMs <= 4L -> 3
            rttMs <= 10L -> 8 + ((rttMs - 4L) * 1.1).roundToInt()
            rttMs <= 25L -> 15 + ((rttMs - 10L) * 0.7).roundToInt()
            rttMs <= 60L -> 26 + ((rttMs - 25L) * 0.35).roundToInt()
            else -> 38 + ((rttMs - 60L).coerceAtMost(80L) * 0.12).roundToInt()
        }
        val jitterPenalty = (abs(jitterMs).coerceAtMost(40L) / 4L).toInt()
        val estimatedDbm = (baselineDbm - rttPenalty - jitterPenalty).coerceIn(-92, -38)

        val level = when {
            estimatedDbm >= -55 -> SignalStrengthLevel.EXCELLENT
            estimatedDbm >= -67 -> SignalStrengthLevel.GOOD
            estimatedDbm >= -78 -> SignalStrengthLevel.FAIR
            else -> SignalStrengthLevel.WEAK
        }
        return estimatedDbm to level
    }

    /**
     * Enumerates IPv4 host addresses to probe for a local interface, clamped to the enclosing /24
     * block (at most 254 hosts) so large /16 or /8 corporate subnets remain fast and bounded.
     * Excludes network address, broadcast address, and [localIp] itself.
     */
    fun enumerateSubnetHosts(localIp: String, prefixLength: Int): List<String> {
        val ipInt = ipv4ToInt(localIp) ?: return emptyList()
        val effectivePrefix = prefixLength.coerceIn(24, 30)
        val mask = (-1 shl (32 - effectivePrefix))
        val network = ipInt and mask
        val broadcast = network or mask.inv()
        val firstHost = network + 1
        val lastHost = broadcast - 1
        if (firstHost > lastHost) return emptyList()

        val hosts = ArrayList<String>((lastHost - firstHost + 1).coerceAtMost(254))
        var current = firstHost
        while (current <= lastHost && hosts.size < 254) {
            if (current != ipInt) {
                hosts.add(intToIpv4(current))
            }
            if (current == Int.MAX_VALUE) break
            current++
        }
        return hosts
    }

    fun formatSubnetCidr(localIp: String, prefixLength: Int): String {
        val ipInt = ipv4ToInt(localIp) ?: return "$localIp/24"
        val effectivePrefix = prefixLength.coerceIn(24, 30)
        val mask = (-1 shl (32 - effectivePrefix))
        val network = ipInt and mask
        return "${intToIpv4(network)}/$effectivePrefix"
    }

    private fun ipv4ToInt(ip: String): Int? {
        val parts = ip.trim().split('.')
        if (parts.size != 4) return null
        var acc = 0
        for (p in parts) {
            val octet = p.toIntOrNull() ?: return null
            if (octet !in 0..255) return null
            acc = (acc shl 8) or octet
        }
        return acc
    }

    private fun intToIpv4(value: Int): String {
        return "${(value ushr 24) and 0xFF}.${(value ushr 16) and 0xFF}.${(value ushr 8) and 0xFF}.${value and 0xFF}"
    }
}
