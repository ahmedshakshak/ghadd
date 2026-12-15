package com.ghadd.app

import android.content.Context
import com.ghadd.app.data.AppPrefs
import com.ghadd.app.data.InstalledApps
import com.ghadd.app.data.ListCatalog
import com.ghadd.app.data.PackageManagerInstalledApps
import com.ghadd.app.data.RepositorySettingsStore
import com.ghadd.app.data.SettingsStore
import com.ghadd.app.data.SharedPreferencesAppPrefs
import com.ghadd.app.data.StoreListCatalog
import com.ghadd.app.integration.AndroidSystemEnvironment
import com.ghadd.app.integration.InMemoryProtectionController
import com.ghadd.app.integration.ProtectionController
import com.ghadd.app.integration.SettingsShieldStatus
import com.ghadd.app.integration.ShieldStatus
import com.ghadd.app.integration.SystemEnvironment
import com.ghadd.app.ui.ViewModelFactory
import com.ghadd.core.data.BlocklistStore
import com.ghadd.core.data.SettingsRepository
import com.ghadd.core.model.Distribution
import okhttp3.OkHttpClient
import java.io.File

/**
 * Manual dependency container. All wiring lives here.
 *
 * To plug in the real services, replace [protectionController] with the controller of `feature:vpn`
 * and, if needed, [shieldStatus] with one from `feature:shield`. Nothing else changes.
 */
class AppContainer(
    context: Context,
) {
    private val appContext = context.applicationContext

    val distribution: Distribution = Distribution.fromId(BuildConfig.DISTRIBUTION)

    /** Decision 0007: false in the `play` flavor. */
    val adListsAllowed: Boolean = BuildConfig.AD_LISTS_ALLOWED

    val settingsStore: SettingsStore = RepositorySettingsStore(SettingsRepository.create(appContext))

    val blocklistStore: BlocklistStore =
        BlocklistStore(File(appContext.filesDir, "lists"), OkHttpClient(), distribution)

    val listCatalog: ListCatalog = StoreListCatalog(blocklistStore)
    val appPrefs: AppPrefs = SharedPreferencesAppPrefs(appContext)
    val installedApps: InstalledApps = PackageManagerInstalledApps(appContext)
    val systemEnvironment: SystemEnvironment = AndroidSystemEnvironment(appContext)

    // Integration seam. See docs/decisions/0026-app-onboarding-and-settings.md.
    val protectionController: ProtectionController = InMemoryProtectionController()
    val shieldStatus: ShieldStatus = SettingsShieldStatus(appContext)

    val viewModelFactory = ViewModelFactory(this)
}
