package com.ghadd.app.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class AppEntry(
    val packageName: String,
    val label: String,
)

/** Apps the user can open from the launcher. */
interface InstalledApps {
    suspend fun launchable(): List<AppEntry>
}

/**
 * Lists launcher apps through the `<queries>` launcher intent in the manifest.
 * The app does not hold QUERY_ALL_PACKAGES (decision 0026).
 */
class PackageManagerInstalledApps(
    private val context: Context,
) : InstalledApps {
    override suspend fun launchable(): List<AppEntry> =
        withContext(Dispatchers.IO) {
            val pm = context.packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val resolved =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.queryIntentActivities(intent, 0)
                }
            resolved
                .map { AppEntry(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
                .filter { it.packageName != context.packageName }
                .distinctBy { it.packageName }
                .sortedBy { it.label.lowercase() }
        }
}
