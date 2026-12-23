package com.ghadd.app.ui

import androidx.appcompat.app.AppCompatDelegate
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.ghadd.app.AppContainer
import com.ghadd.app.MainActivity
import com.ghadd.app.data.PackageManagerBypassCandidates
import com.ghadd.app.data.VpnActivitySource
import com.ghadd.app.ui.about.AboutViewModel
import com.ghadd.app.ui.about.LicensesViewModel
import com.ghadd.app.ui.diagnostics.DiagnosticsViewModel
import com.ghadd.app.ui.filter.ActivityViewModel
import com.ghadd.app.ui.filter.FilterBypassViewModel
import com.ghadd.app.ui.home.HomeViewModel
import com.ghadd.app.ui.keeprunning.KeepRunningViewModel
import com.ghadd.app.ui.onboarding.OnboardingViewModel
import com.ghadd.app.ui.reports.ReportsViewModel
import com.ghadd.app.ui.settings.AllowlistViewModel
import com.ghadd.app.ui.settings.DnsServerViewModel
import com.ghadd.app.ui.settings.ListsViewModel
import com.ghadd.app.ui.settings.SettingsViewModel
import com.ghadd.feature.vpn.VpnController

/** Builds every ViewModel from the manual [AppContainer]. */
class ViewModelFactory(
    private val container: AppContainer,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T =
        when (modelClass) {
            OnboardingViewModel::class.java ->
                OnboardingViewModel(
                    container.settingsStore,
                    container.appPrefs,
                    container.protectionController,
                    container.shieldStatus,
                    container.languageSetting,
                    container.shieldV1.oemBrand,
                    returnToApp = { MainActivity.bringToFront(container.appContext) },
                )
            HomeViewModel::class.java ->
                HomeViewModel(
                    container.settingsStore,
                    container.protectionController,
                    container.shieldStatus,
                    container.systemEnvironment,
                    container.installedApps,
                    container.appPrefs,
                    container.shieldV1.wrongCoverLog,
                    container.adCoverAllowed,
                    container.debugReports,
                )
            SettingsViewModel::class.java ->
                SettingsViewModel(
                    container.settingsStore,
                    container.listCatalog,
                    container.distribution,
                    container.adListsAllowed,
                    container.languageSetting,
                    container.systemEnvironment.sdkInt,
                    container.debugReports,
                    container.shieldStatus,
                    container.adCoverAllowed,
                    container.protectionController.vpnDetails,
                    container.appPrefs,
                    AppCompatDelegate::setDefaultNightMode,
                )
            DnsServerViewModel::class.java ->
                DnsServerViewModel(
                    container.settingsStore,
                    container.dnsServerChecker,
                    container.protectionController.vpnDetails,
                )
            ListsViewModel::class.java ->
                ListsViewModel(container.settingsStore, container.listCatalog, container.distribution, container.adListsAllowed)
            AllowlistViewModel::class.java -> AllowlistViewModel(container.settingsStore, container.installedApps)
            AboutViewModel::class.java ->
                AboutViewModel(
                    container.listCatalog,
                    container.distribution,
                    container.adListsAllowed,
                    container.licenseTexts,
                )
            LicensesViewModel::class.java -> LicensesViewModel(container.licenseTexts)
            ActivityViewModel::class.java ->
                ActivityViewModel(
                    container.settingsStore,
                    VpnActivitySource(),
                    container.listCatalog,
                    container.protectionController.vpnState,
                )
            FilterBypassViewModel::class.java ->
                FilterBypassViewModel(
                    container.settingsStore,
                    PackageManagerBypassCandidates(container.appContext, container.installedApps),
                )
            DiagnosticsViewModel::class.java ->
                DiagnosticsViewModel(
                    container.shieldV1.diagnostics,
                    container.shieldV1.wrongCoverLog,
                    container.installedApps,
                    container.settingsStore,
                    container.debugReports,
                    VpnController.dnsStats::summary,
                )
            ReportsViewModel::class.java -> ReportsViewModel(container.debugReports, container.installedApps)
            KeepRunningViewModel::class.java ->
                KeepRunningViewModel(
                    container.shieldV1.batteryStatus,
                    container.shieldV1.oemBrand,
                    container.appPrefs,
                )
            else -> throw IllegalArgumentException("Unknown ViewModel: ${modelClass.name}")
        } as T
}
