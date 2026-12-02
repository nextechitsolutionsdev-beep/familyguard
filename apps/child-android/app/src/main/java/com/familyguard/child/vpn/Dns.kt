package com.familyguard.child.vpn

import java.io.ByteArrayOutputStream

/**
 * Minimal DNS message handling (RFC 1035) — just what the website filter needs.
 * Pure Kotlin, unit-tested on the JVM.
 */
object Dns {
    const val TYPE_A = 1
    const val TYPE_AAAA = 28

    data class Question(val id: Int, val name: String, val type: Int, val questionEnd: Int)

    /** Reads the first question of a DNS query, or null if the bytes aren't a usable query. */
    fun parseQuery(msg: ByteArray): Question? {
        if (msg.size < 12) return null
        val flags = u16(msg, 2)
        if (flags and 0x8000 != 0) return null // it's a response, not a query
        if (u16(msg, 4) < 1) return null
        val (name, end) = readName(msg, 12) ?: return null
        if (end + 4 > msg.size) return null
        return Question(u16(msg, 0), name.lowercase().trimEnd('.'), u16(msg, end), end + 4)
    }

    /**
     * Answer for a blocked name: 0.0.0.0 for A, :: for AAAA, nothing for other types.
     * Apps then fail immediately instead of waiting.
     */
    fun blockedResponse(query: ByteArray, q: Question): ByteArray = when (q.type) {
        TYPE_A -> answer(query, q, listOf(ByteArray(4)), TYPE_A, 60)
        TYPE_AAAA -> answer(query, q, listOf(ByteArray(16)), TYPE_AAAA, 60)
        else -> answer(query, q, emptyList(), q.type, 60)
    }

    /** Builds a NOERROR response to [query] with the given address records (all pointing at the question name). */
    fun answer(query: ByteArray, q: Question, addresses: List<ByteArray>, type: Int, ttl: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(query, 0, 2) // id
        val rd = query[2].toInt() and 0x01
        out.write(0x80 or rd) // QR=1, opcode 0, RD copied
        out.write(0x80) // RA=1, rcode 0
        writeU16(out, 1) // QDCOUNT
        writeU16(out, addresses.size) // ANCOUNT
        writeU16(out, 0)
        writeU16(out, 0)
        out.write(query, 12, q.questionEnd - 12) // the original question
        for (addr in addresses) {
            writeU16(out, 0xC00C) // name = pointer to the question name
            writeU16(out, type)
            writeU16(out, 1) // class IN
            writeU16(out, ttl ushr 16)
            writeU16(out, ttl and 0xFFFF)
            writeU16(out, addr.size)
            out.write(addr)
        }
        return out.toByteArray()
    }

    /** A brand-new query for [name] (used to resolve safe-search targets). */
    fun query(id: Int, name: String, type: Int): ByteArray {
        val out = ByteArrayOutputStream()
        writeU16(out, id)
        writeU16(out, 0x0100) // RD
        writeU16(out, 1)
        writeU16(out, 0)
        writeU16(out, 0)
        writeU16(out, 0)
        for (label in name.trimEnd('.').split('.')) {
            val bytes = label.toByteArray(Charsets.US_ASCII)
            out.write(bytes.size)
            out.write(bytes)
        }
        out.write(0)
        writeU16(out, type)
        writeU16(out, 1)
        return out.toByteArray()
    }

    /** All A / AAAA record data in a response's answer section. */
    fun addresses(response: ByteArray, type: Int): List<ByteArray> {
        if (response.size < 12) return emptyList()
        val qd = u16(response, 4)
        val an = u16(response, 6)
        var pos = 12
        repeat(qd) {
            pos = skipName(response, pos) ?: return emptyList()
            pos += 4
        }
        val out = ArrayList<ByteArray>()
        repeat(an) {
            pos = skipName(response, pos) ?: return out
            if (pos + 10 > response.size) return out
            val rType = u16(response, pos)
            val len = u16(response, pos + 8)
            pos += 10
            if (pos + len > response.size) return out
            if (rType == type) out.add(response.copyOfRange(pos, pos + len))
            pos += len
        }
        return out
    }

    /** True when a filtering resolver answered "blocked" (0.0.0.0 or ::). */
    fun isFilteredResponse(response: ByteArray): Boolean =
        (addresses(response, TYPE_A) + addresses(response, TYPE_AAAA)).any { addr -> addr.all { it.toInt() == 0 } }

    // ---- helpers

    private fun u16(b: ByteArray, i: Int) = ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)

    private fun writeU16(out: ByteArrayOutputStream, v: Int) {
        out.write((v ushr 8) and 0xFF)
        out.write(v and 0xFF)
    }

    /** Reads an uncompressed name (queries never use compression). */
    private fun readName(b: ByteArray, start: Int): Pair<String, Int>? {
        val sb = StringBuilder()
        var pos = start
        while (true) {
            if (pos >= b.size) return null
            val len = b[pos].toInt() and 0xFF
            if (len == 0) return sb.toString() to pos + 1
            if (len and 0xC0 != 0 || len > 63 || pos + 1 + len > b.size || sb.length > 255) return null
            if (sb.isNotEmpty()) sb.append('.')
            for (i in 1..len) sb.append((b[pos + i].toInt() and 0xFF).toChar())
            pos += 1 + len
        }
    }

    /** Skips a possibly-compressed name and returns the position after it. */
    private fun skipName(b: ByteArray, start: Int): Int? {
        var pos = start
        while (pos < b.size) {
            val len = b[pos].toInt() and 0xFF
            if (len == 0) return pos + 1
            if (len and 0xC0 == 0xC0) return pos + 2
            pos += 1 + len
        }
        return null
    }
}
