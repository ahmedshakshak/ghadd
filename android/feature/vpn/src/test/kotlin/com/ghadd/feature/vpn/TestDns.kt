package com.ghadd.feature.vpn

import com.ghadd.core.blocklist.AllowList
import com.ghadd.core.blocklist.BlockList
import com.ghadd.core.blocklist.DomainMatcher
import com.ghadd.core.blocklist.GhblWriter
import com.ghadd.core.blocklist.ObserveList
import com.ghadd.core.dns.DnsClass
import com.ghadd.core.dns.DnsFlags
import com.ghadd.core.dns.DnsMessage
import com.ghadd.core.dns.DnsQuestion
import com.ghadd.core.dns.DnsRcode
import com.ghadd.core.dns.DnsRecord
import com.ghadd.core.dns.DnsType
import com.ghadd.core.dns.FilterEngine
import com.ghadd.core.dns.IpVersion
import com.ghadd.core.dns.PacketCodec
import com.ghadd.core.dns.PacketParseResult
import com.ghadd.core.dns.RecordData
import com.ghadd.core.dns.SafeSearchRules
import com.ghadd.core.dns.UdpPacket
import com.ghadd.core.model.FilterSettings
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress

/** Packets, lists and a fake upstream for tunnel tests. */
internal object TestDns {
    val client: ByteArray = byteArrayOf(10, 111, 222.toByte(), 1)
    val server: ByteArray = byteArrayOf(10, 111, 222.toByte(), 2)
    const val CLIENT_PORT = 40_000

    val safeSearch: SafeSearchRules by lazy { SafeSearchRules.parse(File("src/main/assets/safesearch-fallback.json").readText()) }

    fun matcher() =
        DomainMatcher(
            blockLists =
                listOf(
                    BlockList("hagezi-nsfw", "adult", GhblWriter.setOf("bad.com")),
                    BlockList("hagezi-doh", "bypass", GhblWriter.setOf("dns.google")),
                ),
            allowLists = listOf(AllowList("allow", GhblWriter.setOf("ok.bad.com"))),
            observeLists = listOf(ObserveList("ad-sdk-hints", "ads", GhblWriter.setOf("applovin.com"))),
        )

    fun snapshot(
        matcher: DomainMatcher = matcher(),
        settings: FilterSettings = FilterSnapshot.DEFAULT_SETTINGS,
    ) = FilterSnapshot(FilterEngine(matcher, safeSearch), safeSearch, settings, 3, false)

    fun message(
        name: String,
        type: Int = DnsType.A,
        id: Int = 0x1234,
        udpSize: Int? = null,
        questions: List<DnsQuestion> = listOf(DnsQuestion(name, type)),
        flags: Int = DnsFlags.RD,
    ): DnsMessage {
        val opt = udpSize?.let { listOf(DnsRecord("", DnsType.OPT, it, 0, RecordData.Raw(ByteArray(0)))) }.orEmpty()
        return DnsMessage(id, flags, questions, additionals = opt)
    }

    fun packet(
        query: DnsMessage,
        port: Int = 53,
        source: ByteArray = client,
    ): ByteArray = PacketCodec.build(UdpPacket(IpVersion.V4, source, server, CLIENT_PORT, port, query.toByteArray()))

    fun query(
        name: String,
        type: Int = DnsType.A,
        id: Int = 0x1234,
        udpSize: Int? = null,
    ): ByteArray = packet(message(name, type, id, udpSize))

    /** Parses a reply packet and checks it goes back to the client. */
    fun reply(packet: ByteArray): DnsMessage {
        val udp = (PacketCodec.parse(packet) as PacketParseResult.Udp).packet
        assertArrayEquals(client, udp.destinationAddress)
        assertArrayEquals(server, udp.sourceAddress)
        assertEquals(CLIENT_PORT, udp.destinationPort)
        assertEquals(53, udp.sourcePort)
        return requireNotNull(DnsMessage.parse(udp.payload))
    }

    fun ipv4(text: String) = InetAddress.getByName(text) as Inet4Address

    /** An upstream answer with one A record per address for each question. */
    fun answer(
        query: DnsMessage,
        ttl: Long = 300,
        vararg addresses: String = arrayOf("93.184.216.34"),
    ): DnsMessage {
        val q = query.questions.single()
        val records = addresses.map { DnsRecord(q.name, DnsType.A, DnsClass.IN, ttl, RecordData.A(ipv4(it))) }
        return DnsMessage(query.id, DnsFlags.QR or DnsFlags.RD or DnsFlags.RA, query.questions, answers = records)
    }

    fun nxdomain(query: DnsMessage): DnsMessage = DnsMessage(query.id, DnsFlags.QR or DnsFlags.RA or DnsRcode.NXDOMAIN, query.questions)
}

/** Answers with [respond] and records every query it got. */
internal class FakeUpstream(
    var respond: (DnsMessage) -> DnsMessage = { TestDns.answer(it) },
) : DnsUpstream {
    val queries: MutableList<DnsMessage> = java.util.Collections.synchronizedList(mutableListOf())

    @Volatile var failing = false

    /** When set, answers with these bytes instead of [respond], for answers our encoder would not write. */
    @Volatile var respondRaw: ((DnsMessage) -> ByteArray)? = null

    /** When true, every answer stands in for the user's failing server (decision 0048). */
    @Volatile var standIn = false

    override suspend fun exchange(query: ByteArray): ByteArray {
        val message = requireNotNull(DnsMessage.parse(query))
        queries += message
        if (failing) throw IOException("upstream down")
        return respondRaw?.invoke(message) ?: respond(message).toByteArray()
    }

    override suspend fun answer(query: ByteArray): UpstreamAnswer = UpstreamAnswer(exchange(query), standIn)
}

/**
 * An answer written the way real resolvers write it: owner names are compression pointers
 * (RFC 1035 section 4.1.4). Our own encoder never compresses, so raw-byte paths need this.
 */
internal class CompressedAnswer(
    query: DnsMessage,
) {
    private val out = ByteArrayOutputStream()
    private var count = 0

    init {
        val q = query.questions.single()
        u16(query.id)
        u16(DnsFlags.QR or DnsFlags.RD or DnsFlags.RA)
        u16(1)
        u16(0)
        u16(0)
        u16(0)
        name(q.name)
        u16(q.type)
        u16(q.dnsClass)
    }

    /** Adds a CNAME owned by the name at [owner] and returns the offset of its [target]. */
    fun cname(
        owner: Int,
        ttl: Long,
        target: String,
    ): Int {
        record(owner, DnsType.CNAME, ttl, target.length + 2)
        return out.size().also { name(target) }
    }

    fun a(
        owner: Int,
        ttl: Long,
        address: String,
    ) {
        record(owner, DnsType.A, ttl, 4)
        out.write(TestDns.ipv4(address).address)
    }

    fun bytes(): ByteArray =
        out.toByteArray().also {
            it[6] = (count ushr 8).toByte()
            it[7] = count.toByte()
        }

    private fun record(
        owner: Int,
        type: Int,
        ttl: Long,
        length: Int,
    ) {
        count++
        u16(0xc000 or owner)
        u16(type)
        u16(DnsClass.IN)
        u16((ttl ushr 16).toInt())
        u16((ttl and 0xffff).toInt())
        u16(length)
    }

    private fun name(name: String) {
        for (label in name.split('.')) {
            out.write(label.length)
            out.write(label.toByteArray(Charsets.US_ASCII))
        }
        out.write(0)
    }

    private fun u16(value: Int) {
        out.write(value ushr 8 and 0xff)
        out.write(value and 0xff)
    }

    companion object {
        /** Offset of the question name, right after the 12-byte header. */
        const val QUESTION = 12
    }
}
