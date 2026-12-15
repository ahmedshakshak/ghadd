package com.ghadd.feature.vpn

/**
 * Addresses and routes of the DNS-only tunnel (decisions 0004, 0028).
 *
 * Only the virtual DNS servers and [DOH_RESOLVER_IPS] are routed into the tunnel. All other
 * traffic uses the normal network and never reaches us.
 */
object TunnelConfig {
    const val MTU = 1500

    /** Interface address. 10.111.222.0/24 is private and rarely used by home or mobile networks. */
    const val IPV4_ADDRESS = "10.111.222.1"
    const val IPV4_DNS = "10.111.222.2"

    /** Unique local addresses (RFC 4193) with a fixed global id. */
    const val IPV6_ADDRESS = "fdc4:6768:6164::1"
    const val IPV6_DNS = "fdc4:6768:6164::2"

    /**
     * Well-known public resolvers that browsers and apps use directly for DoH, DoT or plain DNS.
     * Routing them into the tunnel breaks encrypted DNS to them, so clients fall back to system
     * DNS (us). Plain DNS to them on port 53 is answered and filtered by us.
     *
     * A small curated set of the major public resolvers that browsers offer as presets. The main IPv4
     * entries were spot-checked against HaGeZi's DoH IP list (`ips/doh.txt`, about 1,200 IPv4 entries)
     * on 2026-12-15. That list has no IPv6, so the IPv6 entries come from each provider's docs.
     * Hosts not here are still caught by name through the `hagezi-doh` block list.
     * Our own DoH upstream is on this list too, which is why our app is excluded from the VPN.
     */
    val DOH_RESOLVER_IPS: List<String> =
        listOf(
            // Google Public DNS
            "8.8.8.8",
            "8.8.4.4",
            "2001:4860:4860::8888",
            "2001:4860:4860::8844",
            // Cloudflare 1.1.1.1, including the malware and family variants
            "1.1.1.1",
            "1.0.0.1",
            "1.1.1.2",
            "1.0.0.2",
            "1.1.1.3",
            "1.0.0.3",
            "2606:4700:4700::1111",
            "2606:4700:4700::1001",
            "2606:4700:4700::1112",
            "2606:4700:4700::1002",
            "2606:4700:4700::1113",
            "2606:4700:4700::1003",
            // Quad9: secure, unfiltered and ECS variants
            "9.9.9.9",
            "149.112.112.112",
            "9.9.9.10",
            "149.112.112.10",
            "9.9.9.11",
            "149.112.112.11",
            "2620:fe::fe",
            "2620:fe::9",
            "2620:fe::10",
            "2620:fe::fe:10",
            "2620:fe::11",
            "2620:fe::fe:11",
            // Cisco OpenDNS, and its DoH host doh.opendns.com
            "208.67.222.222",
            "208.67.220.220",
            "146.112.41.2",
            "2620:119:35::35",
            "2620:119:53::53",
            "2620:119:fc::2",
            // AdGuard DNS: default, family and non-filtering
            "94.140.14.14",
            "94.140.15.15",
            "94.140.14.15",
            "94.140.15.16",
            "94.140.14.140",
            "94.140.14.141",
            "2a10:50c0::ad1:ff",
            "2a10:50c0::ad2:ff",
            "2a10:50c0::bad1:ff",
            "2a10:50c0::bad2:ff",
            "2a10:50c0::1:ff",
            "2a10:50c0::2:ff",
            // Mullvad DNS
            "194.242.2.2",
            "194.242.2.3",
            "194.242.2.4",
            "2a07:e340::2",
            "2a07:e340::3",
            "2a07:e340::4",
            // Control D free resolver
            "76.76.2.0",
            "2606:1a40::",
            "2606:1a40:1::",
            // DNS.SB
            "185.222.222.222",
            "45.11.45.11",
            "2a09::",
            "2a11::",
        )

    fun isIpv6(ip: String): Boolean = ':' in ip

    /** Prefix length that routes exactly [ip]. */
    fun hostPrefix(ip: String): Int = if (isIpv6(ip)) 128 else 32
}
