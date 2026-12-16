package com.ghadd.app

import android.content.Context
import com.ghadd.app.data.AppPrefs
import com.ghadd.app.data.AssetLicenseTexts
import com.ghadd.app.data.BuiltInListAssets
import com.ghadd.app.data.InstalledApps
import com.ghadd.app.data.LicenseTexts
import com.ghadd.app.data.ListCatalog
import com.ghadd.app.data.PackageManagerInstalledApps
import com.ghadd.app.data.RepositorySettingsStore
import com.ghadd.app.data.SettingsStore
import com.ghadd.app.data.SharedPreferencesAppPrefs
import com.ghadd.app.data.StoreListCatalog
import com.ghadd.app.integration.AndroidSystemEnvironment
import com.ghadd.app.integration.ProtectionController
import com.ghadd.app.integration.ServiceShieldStatus
import com.ghadd.app.integration.ShieldStatus
import com.ghadd.app.integration.SystemEnvironment
import com.ghadd.app.integration.VpnProtectionController
import com.ghadd.app.integration.shieldNotificationAction
import com.ghadd.app.shield.ShieldV1Container
import com.ghadd.app.ui.ViewModelFactory
import com.ghadd.app.ui.language.AppCompatLanguageSetting
import com.ghadd.app.ui.language.LanguageSetting
import com.ghadd.app.work.ListRefreshRunner
import com.ghadd.app.work.ListRefreshScheduler
import com.ghadd.app.work.WorkManagerListRefreshScheduler
import com.ghadd.core.data.BlocklistStore
import com.ghadd.core.data.SettingsRepository
import com.ghadd.core.model.Distribution
import com.ghadd.feature.vpn.VpnController
import com.ghadd.feature.vpn.VpnDependencies
import kotlinx.coroutines.flow.first
import okhttp3.OkHttpClient
import java.io.File

/** Manual dependency container. All wiring lives here. */
class AppContainer(
    context: Context,
) {
    val appContext: Context = context.applicationContext

    val distribution: Distribution = Distribution.fromId(BuildConfig.DISTRIBUTION)

    /** Decision 0007: false in the `play` flavor. */
    val adListsAllowed: Boolean = BuildConfig.AD_LISTS_ALLOWED

    private val httpClient = OkHttpClient()

    /** One repository and one store for the whole process; the VPN service uses the same ones. */
    val settingsRepository: SettingsRepository = SettingsRepository.create(appContext)
    val settingsStore: SettingsStore = RepositorySettingsStore(settingsRepository)

    // A refresh downloads only the lists the current settings use (decision 0034). The per-app
    // lists also ship in the APK, so turning one on works at once (decision 0044).
    val blocklistStore: BlocklistStore =
        BlocklistStore(
            File(appContext.filesDir, "lists"),
            httpClient,
            distribution,
            settings = { settingsRepository.settings.first() },
            builtIns = BuiltInListAssets.load(appContext.assets),
        )

    // Integration seam (decision 0026). Previews and tests use fakes.
    val shieldStatus: ShieldStatus = ServiceShieldStatus()

    /**
     * What `feature:vpn` needs. Passed to [VpnController.configure] in `Application.onCreate`.
     * The filter's notification also carries the shield's Pause or Resume button.
     */
    val vpnDependencies =
        VpnDependencies(
            blocklistStore = blocklistStore,
            settings = settingsRepository,
            httpClient = httpClient,
            notificationAction = shieldNotificationAction(appContext, shieldStatus.state),
        )

    // A running filter loads new lists as soon as they are installed.
    val listCatalog: ListCatalog = StoreListCatalog(blocklistStore, onInstalled = VpnController::reloadLists)
    val listRefreshRunner = ListRefreshRunner(blocklistStore::refreshIfDue, VpnController::reloadLists)
    val listRefreshScheduler: ListRefreshScheduler = WorkManagerListRefreshScheduler(appContext)
    val appPrefs: AppPrefs = SharedPreferencesAppPrefs(appContext)
    val licenseTexts: LicenseTexts = AssetLicenseTexts(appContext.assets)
    val installedApps: InstalledApps = PackageManagerInstalledApps(appContext)
    val systemEnvironment: SystemEnvironment = AndroidSystemEnvironment(appContext)

    // Integration seam (decision 0026). Previews and tests use InMemoryProtectionController.
    val protectionController: ProtectionController = VpnProtectionController(appContext)

    /** The in-app language (decision 0045). Read after the first screen exists, so AppCompat has loaded it. */
    val languageSetting: LanguageSetting by lazy { AppCompatLanguageSetting() }

    /** Shield v1: wrong-cover counts, diagnostics, battery help, the stop watchdog (decisions 0035, 0036). */
    val shieldV1 = ShieldV1Container(appContext, shieldStatus, appPrefs)

    val viewModelFactory = ViewModelFactory(this)
}
