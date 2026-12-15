package com.ghadd.core.dns

import java.io.ByteArrayOutputStream

/** Encodes messages without compression. Throws [IllegalArgumentException] on values that cannot be encoded. */
internal object DnsWriter {
    private const val MAX_NAME = 255
    private const val MAX_LABEL = 63

    fun write(message: DnsMessage): ByteArray {
        val out = ByteArrayOutputStream(512)
        out.u16(message.id)
        out.u16(message.flags)
        for (section in listOf(message.questions, message.answers, message.authorities, message.additionals)) {
            require(section.size <= 0xffff) { "Too many entries: ${section.size}" }
            out.u16(section.size)
        }
        for (q in message.questions) {
            out.write(encodeName(q.name))
            out.u16(q.type)
            out.u16(q.dnsClass)
        }
        for (r in message.answers + message.authorities + message.additionals) writeRecord(out, r)
        return out.toByteArray()
    }

    private fun writeRecord(
        out: ByteArrayOutputStream,
        r: DnsRecord,
    ) {
        out.write(encodeName(r.name))
        out.u16(r.type)
        out.u16(r.dnsClass)
        out.u16((r.ttl ushr 16).toInt())
        out.u16(r.ttl.toInt())
        val data =
            when (val d = r.data) {
                is RecordData.A -> d.address.address
                is RecordData.Aaaa -> d.address.address
                is RecordData.Cname -> encodeName(d.target)
                is RecordData.Raw -> d.bytes
            }
        require(data.size <= 0xffff) { "Record data too long: ${data.size}" }
        out.u16(data.size)
        out.write(data)
    }

    /** Wire form of [name]: length-prefixed labels and a zero byte. "" and "." are the root; a trailing dot is allowed. */
    fun encodeName(name: String): ByteArray {
        if (name == ".") return byteArrayOf(0)
        val out = ByteArrayOutputStream(name.length + 2)
        val label = ByteArrayOutputStream(MAX_LABEL)
        var trailingDot = false
        var i = 0
        while (i < name.length) {
            var c = name[i++]
            if (c == '.') {
                flushLabel(label, out)
                trailingDot = i == name.length
                continue
            }
            if (c == '\\') {
                require(i < name.length) { "Dangling escape in $name" }
                c = name[i++]
            }
            require(c.code <= 0xff) { "Not a single-byte char in $name" }
            label.write(c.code)
        }
        if (name.isNotEmpty() && !trailingDot) flushLabel(label, out)
        out.write(0)
        require(out.size() <= MAX_NAME) { "Name longer than $MAX_NAME bytes: $name" }
        return out.toByteArray()
    }

    private fun flushLabel(
        label: ByteArrayOutputStream,
        out: ByteArrayOutputStream,
    ) {
        require(label.size() in 1..MAX_LABEL) { "Bad label length ${label.size()}" }
        out.write(label.size())
        label.writeTo(out)
        label.reset()
    }

    private fun ByteArrayOutputStream.u16(v: Int) {
        write(v ushr 8 and 0xff)
        write(v and 0xff)
    }
}
