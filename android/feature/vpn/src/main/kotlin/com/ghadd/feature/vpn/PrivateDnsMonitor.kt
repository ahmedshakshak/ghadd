package com.ghadd.feature.vpn

import android.content.ContentResolver
import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.os.Handler
import android.os.Looper
import android.provider.Settings

/**
 * Watches Android's Private DNS setting, best effort. In "hostname" (strict) mode Android sends DNS
 * over TLS to that host and our tunnel never sees it, so the filter is bypassed.
 *
 * Our app is excluded from the VPN, so our default network is the real one, not the tunnel.
 * Callbacks run on the main thread.
 */
internal class PrivateDnsMonitor(
    context: Context,
    private val onHostnameChanged: (String?) -> Unit,
    private val onNetworkAvailable: () -> Unit,
) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val resolver: ContentResolver = context.contentResolver
    private var registered = false

    /** The strict Private DNS host, or null when Private DNS is off or automatic. */
    var hostname: String? = null
        private set

    private val callback =
        object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = onNetworkAvailable()

            override fun onLinkPropertiesChanged(
                network: Network,
                linkProperties: LinkProperties,
            ) = update(linkProperties)
        }

    fun start() {
        update(connectivity.activeNetwork?.let { connectivity.getLinkProperties(it) })
        connectivity.registerDefaultNetworkCallback(callback, Handler(Looper.getMainLooper()))
        registered = true
    }

    fun stop() {
        if (!registered) return
        registered = false
        try {
            connectivity.unregisterNetworkCallback(callback)
        } catch (_: IllegalArgumentException) {
        }
    }

    private fun update(properties: LinkProperties?) {
        // Link properties are exact. The setting is a fallback when there is no network.
        val name = if (properties != null) properties.privateDnsServerName else hostnameFromSettings()
        if (name == hostname) return
        hostname = name
        onHostnameChanged(name)
    }

    private fun hostnameFromSettings(): String? =
        try {
            if (Settings.Global.getString(resolver, PRIVATE_DNS_MODE) == MODE_HOSTNAME) {
                Settings.Global.getString(resolver, PRIVATE_DNS_SPECIFIER)
            } else {
                null
            }
        } catch (_: SecurityException) {
            // Hidden settings may be unreadable on newer Android versions.
            null
        }

    private companion object {
        const val PRIVATE_DNS_MODE = "private_dns_mode"
        const val PRIVATE_DNS_SPECIFIER = "private_dns_specifier"
        const val MODE_HOSTNAME = "hostname"
    }
}
