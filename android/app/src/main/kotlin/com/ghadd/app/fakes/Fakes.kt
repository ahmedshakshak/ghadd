package com.ghadd.app.fakes

import com.ghadd.app.data.AppEntry
import com.ghadd.app.data.AppPrefs
import com.ghadd.app.data.AppPrefsState
import com.ghadd.app.data.InstalledApps
import com.ghadd.app.data.ListCatalog
import com.ghadd.app.data.SettingsStore
import com.ghadd.app.integration.PrivateDnsMode
import com.ghadd.app.integration.ShieldStatus
import com.ghadd.app.integration.SystemEnvironment
import com.ghadd.core.blocklist.ListKind
import com.ghadd.core.blocklist.Manifest
import com.ghadd.core.blocklist.ManifestList
import com.ghadd.core.data.RefreshOutcome
import com.ghadd.core.model.FilterSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** In-memory fakes for previews and tests. */
class FakeSettingsStore(
    initial: FilterSettings? = null,
) : SettingsStore {
    val state = MutableStateFlow(initial)
    override val settings: Flow<FilterSettings?> = state

    override suspend fun set(settings: FilterSettings) {
        state.value = settings
    }

    override suspend fun update(transform: (FilterSettings) -> FilterSettings) {
        state.value = state.value?.let(transform)
    }
}

class FakeAppPrefs(
    initial: AppPrefsState = AppPrefsState(),
) : AppPrefs {
    private val flow = MutableStateFlow(initial)
    override val state: StateFlow<AppPrefsState> = flow.asStateFlow()

    override fun update(transform: (AppPrefsState) -> AppPrefsState) {
        flow.value = transform(flow.value)
    }
}

class FakeShieldStatus(
    initial: Boolean = false,
) : ShieldStatus {
    val enabled = MutableStateFlow(initial)
    override val accessibilityEnabled: Flow<Boolean> = enabled
}

class FakeSystemEnvironment(
    override var sdkInt: Int = 34,
    var privateDns: PrivateDnsMode = PrivateDnsMode.AUTOMATIC,
    var vpnActive: Boolean = false,
) : SystemEnvironment {
    override fun privateDnsMode() = privateDns

    override fun vpnNetworkActive() = vpnActive
}

class FakeListCatalog(
    var manifest: Manifest? = null,
    var refreshResult: Result<RefreshOutcome> = Result.success(RefreshOutcome("2026-12-15T00:00:00Z", 0)),
) : ListCatalog {
    var refreshCalls = 0

    override suspend fun manifest(): Manifest? = manifest

    override suspend fun refresh(): Result<RefreshOutcome> {
        refreshCalls++
        return refreshResult
    }
}

class FakeInstalledApps(
    private val apps: List<AppEntry> = emptyList(),
) : InstalledApps {
    override suspend fun launchable(): List<AppEntry> = apps
}

/** A manifest with one list per kind of case the UI handles. */
object SampleData {
    private fun list(
        id: String,
        category: String,
        allowedIn: List<String> = listOf("play", "apk", "ios"),
        defaultOn: Map<String, Boolean> = mapOf("play" to true, "apk" to true),
        kind: ListKind = ListKind.BLOCK,
    ) = ManifestList(
        id = id,
        category = category,
        file = "$id.ghbl",
        count = 12_345,
        sha256 = "00",
        license = "GPL-3.0",
        attribution = "HaGeZi DNS Blocklists (https://github.com/hagezi/dns-blocklists)",
        kind = kind,
        defaultOn = defaultOn,
        allowedIn = allowedIn,
    )

    /** Includes an ads list that only `apk` allows, plus app lists and an allow list. */
    fun manifest(withObserve: Boolean = false): Manifest =
        Manifest(
            formatVersion = 1,
            generatedAt = "2026-12-14T03:00:00Z",
            lists =
                listOf(
                    list("hagezi-nsfw", "adult"),
                    list("ut1-dating", "dating"),
                    list("marriage-apps-allow", "dating", kind = ListKind.ALLOW),
                    list("hagezi-gambling-full", "gambling", defaultOn = emptyMap()),
                    list("hagezi-multi-normal", "ads", allowedIn = listOf("apk", "ios"), defaultOn = mapOf("apk" to true)),
                    list("app-tiktok", "apps", defaultOn = emptyMap()),
                    list("app-instagram", "apps", defaultOn = emptyMap()),
                ) +
                    if (withObserve) {
                        listOf(
                            list(
                                "ad-sdk-hints",
                                "ads",
                                allowedIn = listOf("play"),
                                defaultOn = mapOf("play" to true),
                                kind = ListKind.OBSERVE,
                            ),
                        )
                    } else {
                        emptyList()
                    },
        )

    val apps =
        listOf(
            AppEntry("com.example.bank", "Bank"),
            AppEntry("com.example.reader", "Quran Reader"),
        )
}
