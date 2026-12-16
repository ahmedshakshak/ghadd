package com.ghadd.core.dns

import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

internal class DnsFormatException(
    message: String,
) : Exception(message)

/** Bounds-checked DNS message parser. Throws only [DnsFormatException]. */
internal class DnsReader(
    private val b: ByteArray,
) {
    private var pos = 0

    fun readMessage(): DnsMessage {
        val id = u16()
        val flags = u16()
        val qd = u16()
        val an = u16()
        val ns = u16()
        val ar = u16()
        // Counts come from the wire, so lists grow as records are read instead of being preallocated.
        val questions = buildList { repeat(qd) { add(DnsQuestion(readName(), u16(), u16())) } }
        return DnsMessage(id, flags, questions, readRecords(an), readRecords(ns), readRecords(ar))
    }

    private fun readRecords(count: Int): List<DnsRecord> = buildList { repeat(count) { add(readRecord()) } }

    /** Offsets of the TTL field of every answer, authority and additional record, except OPT. */
    fun ttlOffsets(): List<Int> {
        u16()
        u16()
        val qd = u16()
        val records = u16() + u16() + u16()
        repeat(qd) {
            readName()
            need(4)
            pos += 4
        }
        return buildList {
            repeat(records) {
                readName()
                val type = u16()
                need(2)
                pos += 2
                if (type != DnsType.OPT) add(pos)
                need(4)
                pos += 4
                val length = u16()
                need(length)
                pos += length
            }
        }
    }

    private fun readRecord(): DnsRecord {
        val name = readName()
        val type = u16()
        val dnsClass = u16()
        val ttl = u32()
        val length = u16()
        need(length)
        val end = pos + length
        val data =
            when (type) {
                DnsType.A -> RecordData.A(InetAddress.getByAddress(fixed(length, 4)) as Inet4Address)
                DnsType.AAAA -> RecordData.Aaaa(Inet6Address.getByAddress(null, fixed(length, 16), -1))
                DnsType.CNAME -> RecordData.Cname(readName())
                else -> RecordData.Raw(rawData(type, end))
            }
        if (pos != end) throw DnsFormatException("Record data length mismatch")
        return DnsRecord(name, type, dnsClass, ttl, data)
    }

    private fun fixed(
        length: Int,
        expected: Int,
    ): ByteArray {
        if (length != expected) throw DnsFormatException("Address length $length, expected $expected")
        return b.copyOfRange(pos, pos + length).also { pos += length }
    }

    /** Copies record data, expanding compressed names in the well-known types of RFC 3597 section 4. */
    private fun rawData(
        type: Int,
        end: Int,
    ): ByteArray {
        val layout = nameLayouts[type]
        if (layout == null) return b.copyOfRange(pos, end).also { pos = end }
        val out = ByteArrayOutputStream()
        for (field in layout) {
            if (field == NAME) {
                out.write(DnsWriter.encodeName(readName()))
            } else {
                need(field)
                out.write(b, pos, field)
                pos += field
            }
            if (pos > end) throw DnsFormatException("Name runs past record data")
        }
        return out.toByteArray()
    }

    /** Reads a name, following compression pointers (RFC 1035 section 4.1.4). */
    fun readName(): String {
        val name = StringBuilder()
        var p = pos
        var resumeAt = -1
        // Each pointer must go strictly below the previous one, so pointers cannot loop.
        var limit = pos
        var wireLength = 0
        var jumps = 0
        while (true) {
            if (p >= b.size) throw DnsFormatException("Name runs past the message")
            val len = b[p].toInt() and 0xff
            when (len and 0xc0) {
                0x00 -> {
                    wireLength += len + 1
                    if (wireLength > MAX_NAME) throw DnsFormatException("Name longer than $MAX_NAME bytes")
                    if (len == 0) {
                        p++
                        break
                    }
                    if (p + 1 + len > b.size) throw DnsFormatException("Label runs past the message")
                    if (name.isNotEmpty()) name.append('.')
                    appendLabel(name, p + 1, len)
                    p += 1 + len
                }
                0xc0 -> {
                    if (p + 1 >= b.size) throw DnsFormatException("Pointer runs past the message")
                    val target = ((len and 0x3f) shl 8) or (b[p + 1].toInt() and 0xff)
                    if (target >= limit || ++jumps > MAX_JUMPS) throw DnsFormatException("Bad compression pointer")
                    if (resumeAt < 0) resumeAt = p + 2
                    limit = target
                    p = target
                }
                else -> throw DnsFormatException("Unknown label type")
            }
        }
        pos = if (resumeAt >= 0) resumeAt else p
        return name.toString()
    }

    private fun appendLabel(
        out: StringBuilder,
        from: Int,
        length: Int,
    ) {
        for (i in from until from + length) {
            val c = (b[i].toInt() and 0xff).toChar()
            if (c == '.' || c == '\\') out.append('\\')
            out.append(c)
        }
    }

    private fun need(n: Int) {
        if (pos + n > b.size) throw DnsFormatException("Message truncated")
    }

    private fun u16(): Int {
        need(2)
        return ((b[pos].toInt() and 0xff) shl 8 or (b[pos + 1].toInt() and 0xff)).also { pos += 2 }
    }

    private fun u32(): Long = (u16().toLong() shl 16) or u16().toLong()

    private companion object {
        const val MAX_NAME = 255
        const val MAX_JUMPS = 64
        const val NAME = -1

        // Field layouts: NAME, or a fixed byte count.
        val nameLayouts =
            mapOf(
                DnsType.NS to listOf(NAME),
                3 to listOf(NAME), // MD
                4 to listOf(NAME), // MF
                DnsType.SOA to listOf(NAME, NAME, 20),
                7 to listOf(NAME), // MB
                8 to listOf(NAME), // MG
                9 to listOf(NAME), // MR
                DnsType.PTR to listOf(NAME),
                14 to listOf(NAME, NAME), // MINFO
                DnsType.MX to listOf(2, NAME),
            )
    }
}
