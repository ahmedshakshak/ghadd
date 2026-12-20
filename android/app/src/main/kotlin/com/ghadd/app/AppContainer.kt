package com.ghadd.app

import android.content.Context
import android.os.Build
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
import com.ghadd.app.integration.COVER_FIRST_MIN_SDK
import com.ghadd.app.integration.ProtectionController
import com.ghadd.app.integration.ServiceShieldStatus
import com.ghadd.app.integration.ShieldStatus
import com.ghadd.app.integration.SystemEnvironment
import com.ghadd.app.integration.VpnProtectionController
import com.ghadd.app.integration.shieldNotificationAction
import com.ghadd.app.shield.DebugReportNotifier
import com.ghadd.app.shield.DebugReports
import com.ghadd.app.shield.ShieldV1Container
import com.ghadd.app.ui.ViewModelFactory
import com.ghadd.app.ui.language.AppCompatLanguageSetting
import com.ghadd.app.ui.language.LanguageSetting
import com.ghadd.app.ui.settings.DnsServerChecker
import com.ghadd.app.work.GpuModelRunner
import com.ghadd.app.work.ListRefreshRunner
import com.ghadd.app.work.ListRefreshScheduler
import com.ghadd.app.work.WorkManagerGpuModelScheduler
import com.ghadd.app.work.WorkManagerListRefreshScheduler
import com.ghadd.core.data.BlocklistStore
import com.ghadd.core.data.SettingsRepository
import com.ghadd.core.model.Distribution
import com.ghadd.core.model.asRun
import com.ghadd.feature.shield.GpuModelDownloads
import com.ghadd.feature.shield.ShieldDiagnostics
import com.ghadd.feature.shield.report.DebugReportStore
import com.ghadd.feature.vpn.DnsServerCheck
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

    /** Decision 0011: the Play fallback switch. True in both flavors until Google rejects ad covering. */
    val adCoverAllowed: Boolean = BuildConfig.AD_COVER_ALLOWED

    /** The Android version the shield and its screens act for. A debug build can act as Android 13 (decision 0060). */
    val shieldApiLevel: Int = ShieldApiOverride.apiLevel(Build.VERSION.SDK_INT)

    /** One HTTP client for lists, DNS checks and the model download. */
    val httpClient = OkHttpClient()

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
            // The DNS speed line joins the shield's GhaddDebug lines while debug reports are on.
            debugLogging = { debugReports.enabled.value },
        )

    // A running filter loads new lists as soon as they are installed.
    val listCatalog: ListCatalog = StoreListCatalog(blocklistStore, onInstalled = VpnController::reloadLists)
    val listRefreshRunner = ListRefreshRunner(blocklistStore::refreshIfDue, VpnController::reloadLists)
    val listRefreshScheduler: ListRefreshScheduler = WorkManagerListRefreshScheduler(appContext)

    /**
     * Decision 0057, amended: slow phones download the graphics chip model on Wi-Fi, from the models
     * release this build pins. Both flavors do the same.
     */
    val gpuModelDownloads: GpuModelDownloads =
        GpuModelDownloads.create(
            appContext,
            BuildConfig.MODELS_URL,
            BuildConfig.VERSION_CODE.toLong(),
            WorkManagerGpuModelScheduler(appContext),
        )
    val gpuModelRunner = GpuModelRunner(gpuModelDownloads::run)
    val appPrefs: AppPrefs = SharedPreferencesAppPrefs(appContext)
    val licenseTexts: LicenseTexts = AssetLicenseTexts(appContext.assets)
    val installedApps: InstalledApps = PackageManagerInstalledApps(appContext)
    val systemEnvironment: SystemEnvironment = AndroidSystemEnvironment(appContext, shieldApiLevel)

    // Integration seam (decision 0026). Previews and tests use InMemoryProtectionController.
    val protectionController: ProtectionController = VpnProtectionController(appContext)

    /** The test lookup before a DNS server address is saved (decision 0048). Our app is outside the VPN. */
    val dnsServerChecker: DnsServerChecker = DnsServerChecker(DnsServerCheck(httpClient)::check)

    /** The in-app language (decision 0045). Read after the first screen exists, so AppCompat has loaded it. */
    val languageSetting: LanguageSetting by lazy { AppCompatLanguageSetting() }

    /** Shield v1: wrong-cover counts, diagnostics, battery help, the stop watchdog (decisions 0035, 0036). */
    val shieldV1 = ShieldV1Container(appContext, shieldStatus, appPrefs)

    /**
     * "Help improve detection" (decision 0046): the shield's rolling minute and the saved reports, in
     * private storage. Zips for the share sheet go to the cache folder the FileProvider serves.
     */
    val debugReports =
        DebugReports(
            DebugReportStore(File(appContext.filesDir, "debug"), File(appContext.cacheDir, REPORTS_SHARE_DIR)),
            settingsRepository.settings,
            testBuild = BuildConfig.TEST_BUILD,
            meta =
                mapOf(
                    "appVersion" to BuildConfig.VERSION_NAME,
                    "build" to "${BuildConfig.DISTRIBUTION} ${BuildConfig.BUILD_TYPE}${if (BuildConfig.TEST_BUILD) " test" else ""}",
                    "phone" to "${Build.MANUFACTURER} ${Build.MODEL}",
                    "android" to
                        "${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})" +
                        if (shieldApiLevel != Build.VERSION.SDK_INT) ", shield acts as SDK $shieldApiLevel" else "",
                ),
            // As the shield runs them (decisions 0011, 0059).
            shieldState = { ShieldDiagnostics.report.toJson(it?.asRun(shieldApiLevel >= COVER_FIRST_MIN_SDK, adCoverAllowed)) },
        )
    val debugReportNotifier = DebugReportNotifier(appContext)

    val viewModelFactory = ViewModelFactory(this)
}

/** The cache folder for shared report zips; `res/xml/report_paths.xml` names the same folder. */
const val REPORTS_SHARE_DIR = "reports"
