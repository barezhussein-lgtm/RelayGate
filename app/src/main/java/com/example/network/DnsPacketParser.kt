package com.example.network

import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicInteger

data class ParsedDnsQuery(
    val transactionId: Int,
    val domain: String,
    val qType: Int,
    val qTypeName: String,
    val qClass: Int
)

data class ParsedDnsResponse(
    val transactionId: Int,
    val rcode: Int,
    val rcodeName: String,
    val answers: List<String>,
    val minTtlSeconds: Long
)

object DnsPacketParser {

    private val txIdGenerator = AtomicInteger(0x1000)

    const val TYPE_A = 1
    const val TYPE_NS = 2
    const val TYPE_CNAME = 5
    const val TYPE_PTR = 12
    const val TYPE_MX = 15
    const val TYPE_TXT = 16
    const val TYPE_AAAA = 28
    const val TYPE_SRV = 33
    const val TYPE_HTTPS = 65

    fun typeName(qType: Int): String = when (qType) {
        TYPE_A -> "A"
        TYPE_NS -> "NS"
        TYPE_CNAME -> "CNAME"
        TYPE_PTR -> "PTR"
        TYPE_MX -> "MX"
        TYPE_TXT -> "TXT"
        TYPE_AAAA -> "AAAA"
        TYPE_SRV -> "SRV"
        TYPE_HTTPS -> "HTTPS"
        else -> "TYPE$qType"
    }

    fun rcodeName(rcode: Int): String = when (rcode) {
        0 -> "NOERROR"
        1 -> "FORMERR"
        2 -> "SERVFAIL"
        3 -> "NXDOMAIN"
        4 -> "NOTIMP"
        5 -> "REFUSED"
        else -> "RCODE$rcode"
    }

    /**
     * Parses the first question in a DNS wire-format query packet (RFC 1035).
     */
    fun parseQuery(packet: ByteArray, length: Int = packet.size): ParsedDnsQuery? {
        if (length < 12) return null
        val txId = ((packet[0].toInt() and 0xFF) shl 8) or (packet[1].toInt() and 0xFF)
        val qdCount = ((packet[4].toInt() and 0xFF) shl 8) or (packet[5].toInt() and 0xFF)
        if (qdCount < 1) return null

        val (domain, nextOffset) = readDomainName(packet, 12, length) ?: return null
        if (nextOffset + 4 > length) return null

        val qType = ((packet[nextOffset].toInt() and 0xFF) shl 8) or
            (packet[nextOffset + 1].toInt() and 0xFF)
        val qClass = ((packet[nextOffset + 2].toInt() and 0xFF) shl 8) or
            (packet[nextOffset + 3].toInt() and 0xFF)

        return ParsedDnsQuery(
            transactionId = txId,
            domain = domain.ifEmpty { "." },
            qType = qType,
            qTypeName = typeName(qType),
            qClass = qClass
        )
    }

    /**
     * Parses a DNS wire-format response to extract RCODE, human-readable answers, and minimum TTL.
     */
    fun parseResponse(packet: ByteArray, length: Int = packet.size): ParsedDnsResponse? {
        if (length < 12) return null
        val txId = ((packet[0].toInt() and 0xFF) shl 8) or (packet[1].toInt() and 0xFF)
        val rcode = packet[3].toInt() and 0x0F
        val qdCount = ((packet[4].toInt() and 0xFF) shl 8) or (packet[5].toInt() and 0xFF)
        val anCount = ((packet[6].toInt() and 0xFF) shl 8) or (packet[7].toInt() and 0xFF)

        var offset = 12
        repeat(qdCount) {
            val (_, next) = readDomainName(packet, offset, length) ?: return ParsedDnsResponse(
                transactionId = txId,
                rcode = rcode,
                rcodeName = rcodeName(rcode),
                answers = emptyList(),
                minTtlSeconds = 60L
            )
            offset = next + 4
            if (offset > length) {
                return ParsedDnsResponse(txId, rcode, rcodeName(rcode), emptyList(), 60L)
            }
        }

        val answers = mutableListOf<String>()
        var minTtl = Long.MAX_VALUE

        for (i in 0 until anCount) {
            if (offset >= length) break
            val (_, afterName) = readDomainName(packet, offset, length) ?: break
            if (afterName + 10 > length) break

            val rType = ((packet[afterName].toInt() and 0xFF) shl 8) or
                (packet[afterName + 1].toInt() and 0xFF)
            val ttl = ((packet[afterName + 4].toLong() and 0xFF) shl 24) or
                ((packet[afterName + 5].toLong() and 0xFF) shl 16) or
                ((packet[afterName + 6].toLong() and 0xFF) shl 8) or
                (packet[afterName + 7].toLong() and 0xFF)
            val rdLength = ((packet[afterName + 8].toInt() and 0xFF) shl 8) or
                (packet[afterName + 9].toInt() and 0xFF)

            val rDataOffset = afterName + 10
            if (rDataOffset + rdLength > length) break

            if (ttl > 0) {
                minTtl = minOf(minTtl, ttl)
            }

            when (rType) {
                TYPE_A -> if (rdLength == 4) {
                    val addr = ByteArray(4)
                    System.arraycopy(packet, rDataOffset, addr, 0, 4)
                    runCatching { InetAddress.getByAddress(addr).hostAddress }
                        .getOrNull()?.let { answers.add(it) }
                }
                TYPE_AAAA -> if (rdLength == 16) {
                    val addr = ByteArray(16)
                    System.arraycopy(packet, rDataOffset, addr, 0, 16)
                    runCatching { InetAddress.getByAddress(addr).hostAddress }
                        .getOrNull()?.let { answers.add(it) }
                }
                TYPE_CNAME, TYPE_NS, TYPE_PTR -> {
                    readDomainName(packet, rDataOffset, length)?.first?.let {
                        if (it.isNotEmpty()) answers.add(it)
                    }
                }
                TYPE_TXT -> {
                    if (rdLength > 1) {
                        val txtLen = packet[rDataOffset].toInt() and 0xFF
                        val actualLen = minOf(txtLen, rdLength - 1)
                        val text = String(packet, rDataOffset + 1, actualLen, Charsets.UTF_8)
                        if (text.isNotEmpty()) answers.add("\"$text\"")
                    }
                }
            }

            offset = rDataOffset + rdLength
        }

        val resolvedTtl = if (minTtl == Long.MAX_VALUE) 60L else minTtl.coerceIn(30L, 3600L)
        return ParsedDnsResponse(
            transactionId = txId,
            rcode = rcode,
            rcodeName = rcodeName(rcode),
            answers = answers,
            minTtlSeconds = resolvedTtl
        )
    }

    /**
     * Builds a standard RFC 1035 recursive DNS query packet for a domain and record type.
     */
    fun buildQueryPacket(domain: String, qType: Int = TYPE_A): ByteArray {
        val txId = txIdGenerator.incrementAndGet() and 0xFFFF
        val out = ByteArrayOutputStream()
        // Header (12 bytes): ID, Flags (0x0100 = standard query + RD), QDCOUNT=1, AN/NS/AR=0
        out.write((txId shr 8) and 0xFF)
        out.write(txId and 0xFF)
        out.write(0x01)
        out.write(0x00)
        out.write(0x00); out.write(0x01)
        out.write(0x00); out.write(0x00)
        out.write(0x00); out.write(0x00)
        out.write(0x00); out.write(0x00)

        val cleaned = domain.trim().trimEnd('.')
        if (cleaned.isNotEmpty()) {
            for (label in cleaned.split('.')) {
                val bytes = label.toByteArray(Charsets.UTF_8)
                if (bytes.isEmpty() || bytes.size > 63) continue
                out.write(bytes.size)
                out.write(bytes)
            }
        }
        out.write(0x00) // root terminator
        out.write((qType shr 8) and 0xFF)
        out.write(qType and 0xFF)
        out.write(0x00); out.write(0x01) // QCLASS IN
        return out.toByteArray()
    }

    /**
     * Builds a SERVFAIL or REFUSED DNS error reply preserving the original transaction ID & question.
     */
    fun buildErrorResponse(queryPacket: ByteArray, length: Int, rcode: Int): ByteArray {
        val copyLen = minOf(length, queryPacket.size).coerceAtLeast(12)
        val resp = ByteArray(copyLen)
        System.arraycopy(queryPacket, 0, resp, 0, minOf(copyLen, queryPacket.size))
        // Set QR=1, RA=1, and RCODE
        resp[2] = ((resp[2].toInt() and 0x79) or 0x80).toByte()
        resp[3] = (0x80 or (rcode and 0x0F)).toByte()
        // Zero ANCOUNT, NSCOUNT, ARCOUNT
        for (i in 6 until 12) resp[i] = 0
        return resp
    }

    /**
     * Builds a valid RFC 1035 IPv4 A-record response for local auto-discovery names (e.g. wpad,
     * wpad.local, relaygate.local) preserving the requester's transaction ID and question section.
     */
    fun buildLocalARecordResponse(
        queryPacket: ByteArray,
        ipv4Address: String,
        ttlSeconds: Int = 60
    ): ByteArray? {
        if (queryPacket.size < 12) return null
        val octets = ipv4Address.trim().split('.')
        if (octets.size != 4) return null
        val ipBytes = ByteArray(4)
        for (i in 0 until 4) {
            val v = octets[i].toIntOrNull() ?: return null
            if (v !in 0..255) return null
            ipBytes[i] = v.toByte()
        }

        val (_, nameEnd) = readDomainName(queryPacket, 12, queryPacket.size) ?: return null
        val questionEnd = nameEnd + 4
        if (questionEnd > queryPacket.size) return null

        val out = ByteArrayOutputStream(questionEnd + 16)
        // Copy header + question section cleanly
        out.write(queryPacket, 0, questionEnd)
        val headerAndQuestion = out.toByteArray()
        // Set QR=1, AA=1, RD preserved; RA=1, RCODE=0
        headerAndQuestion[2] = ((headerAndQuestion[2].toInt() and 0x01) or 0x84).toByte()
        headerAndQuestion[3] = 0x80.toByte()
        // QDCOUNT = 1, ANCOUNT = 1, NSCOUNT = 0, ARCOUNT = 0
        headerAndQuestion[4] = 0x00; headerAndQuestion[5] = 0x01
        headerAndQuestion[6] = 0x00; headerAndQuestion[7] = 0x01
        headerAndQuestion[8] = 0x00; headerAndQuestion[9] = 0x00
        headerAndQuestion[10] = 0x00; headerAndQuestion[11] = 0x00

        val finalOut = ByteArrayOutputStream(headerAndQuestion.size + 16)
        finalOut.write(headerAndQuestion)
        // Answer section: compression pointer to offset 12 (0xC00C)
        finalOut.write(0xC0); finalOut.write(0x0C)
        // TYPE A (1), CLASS IN (1)
        finalOut.write(0x00); finalOut.write(0x01)
        finalOut.write(0x00); finalOut.write(0x01)
        // TTL (4 bytes)
        val clampedTtl = ttlSeconds.coerceIn(10, 3600)
        finalOut.write((clampedTtl shr 24) and 0xFF)
        finalOut.write((clampedTtl shr 16) and 0xFF)
        finalOut.write((clampedTtl shr 8) and 0xFF)
        finalOut.write(clampedTtl and 0xFF)
        // RDLENGTH = 4 + IPv4 bytes
        finalOut.write(0x00); finalOut.write(0x04)
        finalOut.write(ipBytes)
        return finalOut.toByteArray()
    }

    /**
     * Rewrites the 2-byte Transaction ID of a cached DNS response so it matches the requester's ID.
     */
    fun patchTransactionId(responsePacket: ByteArray, txId: Int): ByteArray {
        val copy = responsePacket.copyOf()
        if (copy.size >= 2) {
            copy[0] = ((txId shr 8) and 0xFF).toByte()
            copy[1] = (txId and 0xFF).toByte()
        }
        return copy
    }

    private fun readDomainName(
        packet: ByteArray,
        startOffset: Int,
        length: Int
    ): Pair<String, Int>? {
        val labels = mutableListOf<String>()
        var offset = startOffset
        var jumped = false
        var endOffset = startOffset
        var guard = 0

        var terminated = false
        while (offset < length && guard++ < 64) {
            val len = packet[offset].toInt() and 0xFF
            if (len == 0) {
                if (!jumped) endOffset = offset + 1
                terminated = true
                break
            }
            // Compression pointer (top 2 bits = 11)
            if ((len and 0xC0) == 0xC0) {
                if (offset + 1 >= length) return null
                val pointer = ((len and 0x3F) shl 8) or (packet[offset + 1].toInt() and 0xFF)
                if (pointer >= length) return null
                if (!jumped) endOffset = offset + 2
                offset = pointer
                jumped = true
                continue
            }
            // Reject reserved DNS label bit patterns (01 or 10)
            if ((len and 0xC0) != 0) return null
            offset++
            if (offset + len > length) return null
            labels.add(String(packet, offset, len, Charsets.US_ASCII))
            offset += len
            if (!jumped) endOffset = offset
        }

        if (!terminated) return null
        return Pair(labels.joinToString("."), endOffset)
    }
}
