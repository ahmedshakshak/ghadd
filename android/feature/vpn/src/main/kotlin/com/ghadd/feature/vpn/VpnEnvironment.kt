package com.ghadd.feature.vpn

import android.app.AppOpsManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Process

/**
 * Read-only checks of Android's VPN state. None of them changes which app holds the VPN.
 *
 * `VpnService.prepare` is not one of them: for an app the user once consented to, it makes that
 * app the VPN app again and revokes the VPN of whichever app has it now (AOSP `Vpn.prepare`).
 * Ghadd calls it only for the user's own Start and at boot (decision 0041).
 */
internal object VpnEnvironment {
    /**
     * True when a VPN of another app is up. Ghadd excludes itself from its own tunnel, and Android
     * shows a VPN's owner only to that owner, so a VPN network not owned by us is someone else's.
     */
    fun otherVpnActive(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val me = Process.myUid()

        @Suppress("DEPRECATION") // No replacement lists every network at once.
        val networks = cm.allNetworks
        return networks.any { network ->
            val caps = cm.getNetworkCapabilities(network) ?: return@any false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && caps.ownerUid != me
        }
    }

    /**
     * True when the user consented to Ghadd's VPN: the `ACTIVATE_VPN` app op that Android's
     * consent dialog sets, and that `prepare` itself checks. When it cannot be read, true: a start
     * without consent fails cleanly, because Android refuses the tunnel.
     */
    fun consentHeld(context: Context): Boolean {
        val ops = context.getSystemService(AppOpsManager::class.java) ?: return true
        return try {
            ops.unsafeCheckOpNoThrow(OP_ACTIVATE_VPN, Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED
        } catch (_: RuntimeException) {
            true
        }
    }

    /** `AppOpsManager.OPSTR_ACTIVATE_VPN`, a system API constant. */
    private const val OP_ACTIVATE_VPN = "android:activate_vpn"
}
