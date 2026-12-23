package com.ghadd.app.ui.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.ghadd.app.AppContainer
import com.ghadd.app.ui.about.AboutScreen
import com.ghadd.app.ui.about.AboutViewModel
import com.ghadd.app.ui.about.LicensesScreen
import com.ghadd.app.ui.about.LicensesViewModel
import com.ghadd.app.ui.common.rememberVpnPermissionRequester
import com.ghadd.app.ui.diagnostics.DiagnosticsScreen
import com.ghadd.app.ui.diagnostics.DiagnosticsViewModel
import com.ghadd.app.ui.filter.ActivityScreen
import com.ghadd.app.ui.filter.ActivityViewModel
import com.ghadd.app.ui.filter.FilterBypassScreen
import com.ghadd.app.ui.filter.FilterBypassViewModel
import com.ghadd.app.ui.guide.GuideTopic
import com.ghadd.app.ui.guide.rememberSettingsOpener
import com.ghadd.app.ui.home.HomeNavigation
import com.ghadd.app.ui.home.HomeScreen
import com.ghadd.app.ui.home.HomeViewModel
import com.ghadd.app.ui.keeprunning.KeepRunningScreen
import com.ghadd.app.ui.keeprunning.KeepRunningViewModel
import com.ghadd.app.ui.onboarding.OnboardingScreen
import com.ghadd.app.ui.onboarding.OnboardingViewModel
import com.ghadd.app.ui.reports.ReportsScreen
import com.ghadd.app.ui.reports.ReportsViewModel
import com.ghadd.app.ui.settings.AdvancedShieldScreen
import com.ghadd.app.ui.settings.AllowlistScreen
import com.ghadd.app.ui.settings.AllowlistViewModel
import com.ghadd.app.ui.settings.AppearanceScreen
import com.ghadd.app.ui.settings.DnsServerScreen
import com.ghadd.app.ui.settings.DnsServerViewModel
import com.ghadd.app.ui.settings.ListSourcesScreen
import com.ghadd.app.ui.settings.ListsScreen
import com.ghadd.app.ui.settings.ListsViewModel
import com.ghadd.app.ui.settings.ProtectedScreensScreen
import com.ghadd.app.ui.settings.SettingsNavigation
import com.ghadd.app.ui.settings.SettingsScreen
import com.ghadd.app.ui.settings.SettingsViewModel
import com.ghadd.app.ui.settings.ShieldModeScreen
import com.ghadd.app.ui.settings.YouTubeScreen

object Routes {
    const val ONBOARDING = "onboarding"
    const val HOME = "home"
    const val SETTINGS = "settings"
    const val LISTS = "settings/lists"
    const val ALLOWLIST = "settings/allowlist"
    const val ABOUT = "about"
    const val ACTIVITY = "settings/activity"
    const val FILTER_BYPASS = "settings/filter-bypass"
    const val DIAGNOSTICS = "about/diagnostics"
    const val LICENSES = "about/licenses"
    const val KEEP_RUNNING = "settings/keep-running"
    const val SHIELD_MODE = "settings/shield-mode"
    const val PROTECTED_SCREENS = "settings/protected-screens"
    const val YOUTUBE = "settings/youtube"
    const val APPEARANCE = "settings/appearance"
    const val LIST_SOURCES = "settings/lists/sources"
    const val REPORTS = "settings/reports"
    const val ADVANCED = "settings/advanced"
    const val DNS_SERVER = "settings/dns-server"
}

@Composable
fun GhaddNavHost(
    container: AppContainer,
    /** A screen to open over Home, from a notification. */
    openRoute: String? = null,
) {
    val nav = rememberNavController()
    val factory = container.viewModelFactory
    val start = remember { if (container.appPrefs.state.value.onboardingCompleted) Routes.HOME else Routes.ONBOARDING }
    NavHost(nav, startDestination = start) {
        composable(Routes.ONBOARDING) {
            val vm = viewModel<OnboardingViewModel>(factory = factory)
            val requestVpn = rememberVpnPermissionRequester(vm::onVpnPermissionResult)
            OnboardingScreen(
                viewModel = vm,
                requestVpnPermission = requestVpn,
                openAccessibilitySettings = rememberSettingsOpener(GuideTopic.ACCESSIBILITY),
                onFinished = {
                    container.listRefreshScheduler.refreshNow()
                    nav.navigate(Routes.HOME) { popUpTo(Routes.ONBOARDING) { inclusive = true } }
                },
                onOpenKeepRunning = { nav.navigate(Routes.KEEP_RUNNING) },
            )
        }
        composable(Routes.HOME) {
            HomeScreen(
                viewModel<HomeViewModel>(factory = factory),
                HomeNavigation(
                    openSettings = { nav.navigate(Routes.SETTINGS) },
                    openShieldIgnored = { nav.navigate(Routes.ALLOWLIST) },
                    openFilterIgnored = { nav.navigate(Routes.FILTER_BYPASS) },
                    openKeepRunning = { nav.navigate(Routes.KEEP_RUNNING) },
                    openDnsServer = { nav.navigate(Routes.DNS_SERVER) },
                    openReports = { nav.navigate(Routes.REPORTS) },
                ),
            )
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(
                viewModel<SettingsViewModel>(factory = factory),
                SettingsNavigation(
                    back = { nav.popBackStack() },
                    lists = { nav.navigate(Routes.LISTS) },
                    shieldIgnored = { nav.navigate(Routes.ALLOWLIST) },
                    filterIgnored = { nav.navigate(Routes.FILTER_BYPASS) },
                    shieldMode = { nav.navigate(Routes.SHIELD_MODE) },
                    protectedScreens = { nav.navigate(Routes.PROTECTED_SCREENS) },
                    advanced = { nav.navigate(Routes.ADVANCED) },
                    youTube = { nav.navigate(Routes.YOUTUBE) },
                    dnsServer = { nav.navigate(Routes.DNS_SERVER) },
                    keepRunning = { nav.navigate(Routes.KEEP_RUNNING) },
                    about = { nav.navigate(Routes.ABOUT) },
                    activity = { nav.navigate(Routes.ACTIVITY) },
                    reports = { nav.navigate(Routes.REPORTS) },
                    appearance = { nav.navigate(Routes.APPEARANCE) },
                ),
            )
        }
        composable(Routes.SHIELD_MODE) { ShieldModeScreen(viewModel<SettingsViewModel>(factory = factory)) { nav.popBackStack() } }
        composable(
            Routes.PROTECTED_SCREENS,
        ) { ProtectedScreensScreen(viewModel<SettingsViewModel>(factory = factory)) { nav.popBackStack() } }
        composable(Routes.ADVANCED) { AdvancedShieldScreen(viewModel<SettingsViewModel>(factory = factory)) { nav.popBackStack() } }
        composable(Routes.APPEARANCE) { AppearanceScreen(viewModel<SettingsViewModel>(factory = factory)) { nav.popBackStack() } }
        composable(Routes.YOUTUBE) { YouTubeScreen(viewModel<SettingsViewModel>(factory = factory)) { nav.popBackStack() } }
        composable(Routes.DNS_SERVER) { DnsServerScreen(viewModel<DnsServerViewModel>(factory = factory)) { nav.popBackStack() } }
        composable(Routes.LISTS) {
            ListsScreen(viewModel<ListsViewModel>(factory = factory), onBack = {
                nav.popBackStack()
            }, onOpenSources = { nav.navigate(Routes.LIST_SOURCES) })
        }
        composable(Routes.LIST_SOURCES) { ListSourcesScreen(viewModel<ListsViewModel>(factory = factory)) { nav.popBackStack() } }
        composable(Routes.ALLOWLIST) { AllowlistScreen(viewModel<AllowlistViewModel>(factory = factory)) { nav.popBackStack() } }
        composable(Routes.ACTIVITY) { ActivityScreen(viewModel<ActivityViewModel>(factory = factory)) { nav.popBackStack() } }
        composable(Routes.FILTER_BYPASS) { FilterBypassScreen(viewModel<FilterBypassViewModel>(factory = factory)) { nav.popBackStack() } }
        composable(Routes.ABOUT) {
            AboutScreen(
                viewModel<AboutViewModel>(factory = factory),
                onBack = { nav.popBackStack() },
                onOpenDiagnostics = { nav.navigate(Routes.DIAGNOSTICS) },
                onOpenLicenses = { nav.navigate(Routes.LICENSES) },
            )
        }
        composable(Routes.LICENSES) { LicensesScreen(viewModel<LicensesViewModel>(factory = factory)) { nav.popBackStack() } }
        composable(Routes.DIAGNOSTICS) {
            DiagnosticsScreen(
                viewModel<DiagnosticsViewModel>(factory = factory),
                onBack = { nav.popBackStack() },
                onOpenReports = { nav.navigate(Routes.REPORTS) },
            )
        }
        composable(Routes.REPORTS) { ReportsScreen(viewModel<ReportsViewModel>(factory = factory)) { nav.popBackStack() } }
        composable(Routes.KEEP_RUNNING) {
            KeepRunningScreen(viewModel<KeepRunningViewModel>(factory = factory), onBack = { nav.popBackStack() })
        }
    }
    LaunchedEffect(openRoute) { if (openRoute != null && start == Routes.HOME) nav.navigate(openRoute) }
}
