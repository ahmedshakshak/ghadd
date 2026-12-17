package com.ghadd.feature.vpn

import okhttp3.Dns
import java.net.InetAddress
import java.net.UnknownHostException

/**
 * Resolves the DoH hosts to fixed IPs, so reaching the upstream never depends on any DNS,
 * including our own tunnel. Other hosts go to [fallback].
 */
class BootstrapDns(
    private val hosts: Map<String, List<InetAddress>>,
    private val fallback: Dns = Dns.SYSTEM,
) : Dns {
    override fun lookup(hostname: String): List<InetAddress> = hosts[hostname.lowercase()] ?: fallback.lookup(hostname)

    companion object {
        fun of(
            endpoints: List<DohEndpoint>,
            fallback: Dns = Dns.SYSTEM,
        ): BootstrapDns =
            BootstrapDns(
                endpoints.groupBy({ it.host.lowercase() }, { it.bootstrapIps }).mapValues { (_, ips) ->
                    ips.flatten().map(::ipLiteral)
                },
                fallback,
            )

        /** Parses an IP literal. Never does a DNS lookup. */
        fun ipLiteral(ip: String): InetAddress {
            val literal = ip.all { it.isDigit() || it == '.' } || ':' in ip
            if (!literal) throw UnknownHostException("Not an IP literal: $ip")
            return InetAddress.getByName(ip)
        }
    }
}
