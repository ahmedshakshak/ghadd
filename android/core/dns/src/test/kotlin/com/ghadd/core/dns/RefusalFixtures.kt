package com.ghadd.core.dns

/**
 * Packets for [PacketRefusal] and the refusals they get. Built once by an independent Python script
 * (struct + RFC 1071 checksums), so they cross-check our checksums and sequence numbers.
 */
object RefusalFixtures {
    /** 10.111.222.1:51000 -> 1.1.1.1:443, SYN, seq 0x11223344, MSS option. */
    const val V4_SYN = "4500002c1234400040063e260a6fde0101010101c73801bb11223344000000006002ffffa05a0000020405b4"

    /** RST|ACK, seq 0, ack 0x11223345. */
    const val V4_SYN_RST = "45000028000040004006505e010101010a6fde0101bbc738000000001122334550140000b8030000"

    /** 10.111.222.1:51002 -> 1.1.1.1:443, PSH|ACK with 10 data bytes, seq 0x01020304, ack 0xa0b0c0d0. */
    const val V4_DATA =
        "450000322345400040062d0f0a6fde0101010101c73a01bb01020304a0b0c0d0501804008dc9000030313233343536373839"

    /** RST, seq 0xa0b0c0d0 (their ack), no ACK. */
    const val V4_DATA_RST = "45000028000040004006505e010101010a6fde0101bbc73aa0b0c0d000000000500400009af70000"

    /** fdc4:6768:6164::1:51001 -> [2606:4700:4700::1111]:853, SYN, seq 0xdeadbeef. */
    const val V6_SYN =
        "6000000000140640fdc4676861640000000000000000000126064700470000000000000000001111" +
            "c7390355deadbeef000000005002ffffbc0c0000"

    /** RST|ACK, seq 0, ack 0xdeadbef0. */
    const val V6_SYN_RST =
        "600000000014064026064700470000000000000000001111fdc46768616400000000000000000001" +
            "0355c73900000000deadbef050140000bbf90000"

    /** 10.111.222.1:52000 -> 8.8.8.8:443 UDP (QUIC), 30 payload bytes 0x00..0x1d. */
    const val V4_QUIC =
        "4500003a3456400040110ddd0a6fde0108080808cb2001bb00266764000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d"

    /** ICMP type 3 code 3 from 8.8.8.8, quoting all of [V4_QUIC]. */
    const val V4_QUIC_UNREACHABLE =
        "450000560000400040014227080808080a6fde010303f5b400000000" + V4_QUIC

    /** fdc4:6768:6164::1:52001 -> [2620:fe::fe]:853 UDP (DoQ), 20 payload bytes 0x00..0x13. */
    const val V6_DOQ =
        "60000000001c1140fdc46768616400000000000000000001262000fe0000000000000000000000fe" +
            "cb210355001ce82c000102030405060708090a0b0c0d0e0f10111213"

    /** ICMPv6 type 1 code 4 from 2620:fe::fe, quoting all of [V6_DOQ]. */
    const val V6_DOQ_UNREACHABLE =
        "60000000004c3a40262000fe0000000000000000000000fefdc46768616400000000000000000001" +
            "01049e9700000000" + V6_DOQ
}
