package com.ghadd.feature.vpn

/** Sends one DNS query to a resolver outside the tunnel. */
fun interface DnsUpstream {
    /**
     * Returns the wire-format answer to [query], which is in wire format too.
     * Throws [java.io.IOException] on any failure, including a timeout.
     */
    suspend fun exchange(query: ByteArray): ByteArray

    /** Like [exchange], and says whether the answer only stands in for the user's own server. */
    suspend fun answer(query: ByteArray): UpstreamAnswer = UpstreamAnswer(exchange(query))
}

/** An upstream with connections to keep warm (decision 0028). */
interface ConnectedUpstream : DnsUpstream {
    /** Opens connections before apps need them. At most once a minute unless [force]. */
    suspend fun warmUp(force: Boolean = false)

    /** The default network changed: drop idle connections of the old one. */
    fun onNetworkChanged()
}

/**
 * One upstream answer. [standIn] is true when the user's own server failed and the default servers
 * answered instead (decision 0048). The tunnel does not cache such an answer and cuts its TTLs, so
 * the user's server answers again as soon as it is back.
 */
class UpstreamAnswer(
    val bytes: ByteArray,
    val standIn: Boolean = false,
)
