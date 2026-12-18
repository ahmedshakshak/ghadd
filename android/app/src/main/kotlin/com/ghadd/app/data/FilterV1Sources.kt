package com.ghadd.app.data

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.ghadd.core.dns.DnsEvent
import com.ghadd.feature.vpn.DnsActivityLog
import com.ghadd.feature.vpn.VpnController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/** The filter's recent decisions, in memory only (decision 0033). */
interface ActivitySource {
    /** Changes whenever the log changes. */
    val version: Flow<Long>

    /** Newest first. */
    fun snapshot(): List<DnsEvent>

    fun clear()

    /** "Record recent activity": off clears the log and records nothing more. */
    fun setRecording(on: Boolean)
}

class VpnActivitySource(
    private val log: DnsActivityLog = VpnController.activityLog,
) : ActivitySource {
    override val version: Flow<Long> get() = log.version

    override fun snapshot(): List<DnsEvent> = log.snapshot()

    override fun clear() = log.clear()

    override fun setRecording(on: Boolean) = log.setRecording(on)
}

/** Apps the "Apps the filter skips" screen offers (decision 0032). */
interface BypassCandidates {
    suspend fun apps(): List<AppEntry>
}

/**
 * Launcher apps, plus [EXTRA_PACKAGES] when installed. Those have no launcher icon, so the
 * manifest names them in `<queries>`. We do not use QUERY_ALL_PACKAGES (decision 0026).
 */
class PackageManagerBypassCandidates(
    private val context: Context,
    private val installed: InstalledApps,
) : BypassCandidates {
    override suspend fun apps(): List<AppEntry> {
        val launchable = installed.launchable()
        val extras =
            withContext(Dispatchers.IO) {
                val pm = context.packageManager
                EXTRA_PACKAGES.mapNotNull { name ->
                    try {
                        val info =
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                pm.getApplicationInfo(name, PackageManager.ApplicationInfoFlags.of(0))
                            } else {
                                @Suppress("DEPRECATION")
                                pm.getApplicationInfo(name, 0)
                            }
                        AppEntry(name, pm.getApplicationLabel(info).toString())
                    } catch (_: PackageManager.NameNotFoundException) {
                        null
                    }
                }
            }
        return (launchable + extras).distinctBy { it.packageName }.sortedBy { it.label.lowercase() }
    }

    companion object {
        /** Android Auto: no launcher icon since Android 10, and a common victim of VPNs. */
        val EXTRA_PACKAGES = listOf("com.google.android.projection.gearhead")
    }
}
