package com.ghadd.core.dns

/** IP version of a tunnel packet, with its address size in bytes. */
enum class IpVersion(
    val addressSize: Int,
) {
    V4(4),
    V6(16),
}

/** A UDP datagram inside an IPv4 or IPv6 packet. Treat the arrays as read-only. */
class UdpPacket(
    val ipVersion: IpVersion,
    val sourceAddress: ByteArray,
    val destinationAddress: ByteArray,
    val sourcePort: Int,
    val destinationPort: Int,
    val payload: ByteArray,
) {
    init {
        require(sourceAddress.size == ipVersion.addressSize) { "Bad source address size" }
        require(destinationAddress.size == ipVersion.addressSize) { "Bad destination address size" }
        require(sourcePort in 0..0xffff && destinationPort in 0..0xffff) { "Bad port" }
    }

    /** The packet that answers this one with [payload]: addresses and ports swapped. */
    fun reply(payload: ByteArray): UdpPacket = UdpPacket(ipVersion, destinationAddress, sourceAddress, destinationPort, sourcePort, payload)

    override fun equals(other: Any?): Boolean =
        other is UdpPacket &&
            ipVersion == other.ipVersion &&
            sourceAddress.contentEquals(other.sourceAddress) &&
            destinationAddress.contentEquals(other.destinationAddress) &&
            sourcePort == other.sourcePort &&
            destinationPort == other.destinationPort &&
            payload.contentEquals(other.payload)

    override fun hashCode(): Int {
        var h = ipVersion.hashCode()
        h = 31 * h + sourceAddress.contentHashCode()
        h = 31 * h + destinationAddress.contentHashCode()
        h = 31 * h + sourcePort
        h = 31 * h + destinationPort
        return 31 * h + payload.contentHashCode()
    }

    override fun toString(): String = "UdpPacket($ipVersion, $sourcePort -> $destinationPort, ${payload.size} bytes)"
}
