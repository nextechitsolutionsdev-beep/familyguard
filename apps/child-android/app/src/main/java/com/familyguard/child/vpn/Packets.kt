package com.familyguard.child.vpn

/** IPv4 + UDP packet handling for DNS packets passing through the local VPN. Pure Kotlin, unit-tested. */
object Packets {
    data class UdpPacket(val srcIp: ByteArray, val dstIp: ByteArray, val srcPort: Int, val dstPort: Int, val payload: ByteArray)

    /** Returns the UDP packet inside an IPv4 datagram, or null for anything else (TCP, IPv6, fragments...). */
    fun parseIpv4Udp(packet: ByteArray, length: Int): UdpPacket? {
        if (length < 28) return null
        val version = (packet[0].toInt() and 0xF0) ushr 4
        if (version != 4) return null
        val ihl = (packet[0].toInt() and 0x0F) * 4
        if (ihl < 20 || length < ihl + 8) return null
        if (packet[9].toInt() and 0xFF != 17) return null // not UDP
        val fragment = ((packet[6].toInt() and 0x3F) shl 8) or (packet[7].toInt() and 0xFF)
        if (fragment != 0 || (packet[6].toInt() and 0x20) != 0) return null // fragmented: ignore
        val total = minOf(length, u16(packet, 2))
        val udpLen = u16(packet, ihl + 4)
        if (udpLen < 8 || ihl + udpLen > total) return null
        return UdpPacket(
            srcIp = packet.copyOfRange(12, 16),
            dstIp = packet.copyOfRange(16, 20),
            srcPort = u16(packet, ihl),
            dstPort = u16(packet, ihl + 2),
            payload = packet.copyOfRange(ihl + 8, ihl + udpLen),
        )
    }

    /** Builds the reply datagram: addresses and ports swapped, valid IPv4 checksum, UDP checksum 0 (allowed in IPv4). */
    fun buildIpv4UdpReply(request: UdpPacket, payload: ByteArray): ByteArray {
        val total = 20 + 8 + payload.size
        val p = ByteArray(total)
        p[0] = 0x45
        p[2] = (total ushr 8).toByte()
        p[3] = total.toByte()
        p[6] = 0x40 // don't fragment
        p[8] = 64 // TTL
        p[9] = 17 // UDP
        System.arraycopy(request.dstIp, 0, p, 12, 4)
        System.arraycopy(request.srcIp, 0, p, 16, 4)
        val csum = checksum(p, 0, 20)
        p[10] = (csum ushr 8).toByte()
        p[11] = csum.toByte()
        p[20] = (request.dstPort ushr 8).toByte()
        p[21] = request.dstPort.toByte()
        p[22] = (request.srcPort ushr 8).toByte()
        p[23] = request.srcPort.toByte()
        val udpLen = 8 + payload.size
        p[24] = (udpLen ushr 8).toByte()
        p[25] = udpLen.toByte()
        System.arraycopy(payload, 0, p, 28, payload.size)
        return p
    }

    fun checksum(b: ByteArray, off: Int, len: Int): Int {
        var sum = 0L
        var i = off
        while (i < off + len - 1) {
            sum += u16(b, i)
            i += 2
        }
        if (len % 2 == 1) sum += (b[off + len - 1].toInt() and 0xFF) shl 8
        while (sum ushr 16 != 0L) sum = (sum and 0xFFFF) + (sum ushr 16)
        return sum.inv().toInt() and 0xFFFF
    }

    private fun u16(b: ByteArray, i: Int) = ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)
}
