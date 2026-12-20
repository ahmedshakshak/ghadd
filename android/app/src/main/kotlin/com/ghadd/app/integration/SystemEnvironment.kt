package com.ghadd.app.integration

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.provider.Settings

enum class PrivateDnsMode { OFF, AUTOMATIC, SPECIFIC_PROVIDER, UNKNOWN }

/** Best-effort reads of the phone's state for the home warnings. */
interface SystemEnvironment {
    val sdkInt: Int

    fun privateDnsMode(): PrivateDnsMode

    /** True when a VPN network is active. The caller decides whether it is ours. */
    fun vpnNetworkActive(): Boolean
}

class AndroidSystemEnvironment(
    private val context: Context,
    /** The phone's Android version, or the one the shield acts for in a debug build (decision 0060). */
    override val sdkInt: Int = Build.VERSION.SDK_INT,
) : SystemEnvironment {
    override fun privateDnsMode(): PrivateDnsMode =
        parsePrivateDnsMode(Settings.Global.getString(context.contentResolver, "private_dns_mode"))

    override fun vpnNetworkActive(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }

    companion object {
        fun parsePrivateDnsMode(value: String?): PrivateDnsMode =
            when (value) {
                "off" -> PrivateDnsMode.OFF
                "opportunistic" -> PrivateDnsMode.AUTOMATIC
                "hostname" -> PrivateDnsMode.SPECIFIC_PROVIDER
                else -> PrivateDnsMode.UNKNOWN
            }
    }
}

/** Cover-first needs Android 14 (decisions 0005, 0009). */
const val COVER_FIRST_MIN_SDK = 34
