package com.ghadd.app.ui.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.ghadd.app.AppContainer
import com.ghadd.app.ui.about.AboutScreen
import com.ghadd.app.ui.about.AboutViewModel
import com.ghadd.app.ui.about.LicensesScreen
import com.ghadd.app.ui.about.LicensesViewModel
import com.ghadd.app.ui.common.openAccessibilitySettings
import com.ghadd.app.ui.common.rememberVpnPermissionRequester
import com.ghadd.app.ui.diagnostics.DiagnosticsScreen
import com.ghadd.app.ui.diagnostics.DiagnosticsViewModel
import com.ghadd.app.ui.filter.ActivityScreen
import com.ghadd.app.ui.filter.ActivityViewModel
import com.ghadd.app.ui.filter.FilterBypassScreen
import com.ghadd.app.ui.filter.FilterBypassViewModel
import com.ghadd.app.ui.home.HomeScreen
import com.ghadd.app.ui.home.HomeViewModel
import com.ghadd.app.ui.keeprunning.KeepRunningScreen
import com.ghadd.app.ui.keeprunning.KeepRunningViewModel
import com.ghadd.app.ui.onboarding.OnboardingScreen
import com.ghadd.app.ui.onboarding.OnboardingViewModel
import com.ghadd.app.ui.settings.AllowlistScreen
import com.ghadd.app.ui.settings.AllowlistViewModel
import com.ghadd.app.ui.settings.ListsScreen
import com.ghadd.app.ui.settings.ListsViewModel
import com.ghadd.app.ui.settings.SettingsScreen
import com.ghadd.app.ui.settings.SettingsViewModel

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
            val context = LocalContext.current
            val requestVpn = rememberVpnPermissionRequester(vm::onVpnPermissionResult)
            OnboardingScreen(
                viewModel = vm,
                requestVpnPermission = requestVpn,
                openAccessibilitySettings = { context.openAccessibilitySettings() },
                onFinished = {
                    container.listRefreshScheduler.refreshNow()
                    nav.navigate(Routes.HOME) { popUpTo(Routes.ONBOARDING) { inclusive = true } }
                },
            )
        }
        composable(Routes.HOME) {
            HomeScreen(viewModel<HomeViewModel>(factory = factory), onOpenSettings = { nav.navigate(Routes.SETTINGS) })
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(
                viewModel<SettingsViewModel>(factory = factory),
                onBack = { nav.popBackStack() },
                onOpenLists = { nav.navigate(Routes.LISTS) },
                onOpenAllowlist = { nav.navigate(Routes.ALLOWLIST) },
                onOpenAbout = { nav.navigate(Routes.ABOUT) },
                onOpenActivity = { nav.navigate(Routes.ACTIVITY) },
                onOpenFilterBypass = { nav.navigate(Routes.FILTER_BYPASS) },
                onOpenKeepRunning = { nav.navigate(Routes.KEEP_RUNNING) },
            )
        }
        composable(Routes.LISTS) { ListsScreen(viewModel<ListsViewModel>(factory = factory)) { nav.popBackStack() } }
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
        composable(Routes.DIAGNOSTICS) { DiagnosticsScreen(viewModel<DiagnosticsViewModel>(factory = factory)) { nav.popBackStack() } }
        composable(Routes.KEEP_RUNNING) {
            KeepRunningScreen(viewModel<KeepRunningViewModel>(factory = factory), onBack = { nav.popBackStack() })
        }
    }
    LaunchedEffect(openRoute) { if (openRoute != null && start == Routes.HOME) nav.navigate(openRoute) }
}
