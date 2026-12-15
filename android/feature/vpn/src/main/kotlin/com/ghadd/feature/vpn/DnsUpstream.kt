package com.ghadd.feature.vpn

/** Sends one DNS query to a resolver outside the tunnel. */
fun interface DnsUpstream {
    /**
     * Returns the wire-format answer to [query], which is in wire format too.
     * Throws [java.io.IOException] on any failure, including a timeout.
     */
    suspend fun exchange(query: ByteArray): ByteArray
}
