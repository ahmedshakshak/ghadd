package com.ghadd.app.ui

import com.ghadd.app.MainDispatcherRule
import com.ghadd.app.fakes.FakeListCatalog
import com.ghadd.app.fakes.FakeSettingsStore
import com.ghadd.app.fakes.SampleData
import com.ghadd.app.ui.settings.ListsViewModel
import com.ghadd.core.model.Distribution
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ListsViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private val store = FakeSettingsStore(FilterSettings(GenderTarget.WOMEN))
    private val catalog = FakeListCatalog(SampleData.manifest())

    private fun vm(
        distribution: Distribution,
        adListsAllowed: Boolean,
    ) = ListsViewModel(store, catalog, distribution, adListsAllowed)

    private fun categories(vm: ListsViewModel) =
        vm.state.value.groups
            .map { it.category }

    @Test
    fun `play build hides the ads category entirely`() {
        val vm = vm(Distribution.PLAY, adListsAllowed = false)
        assertFalse("ads" in categories(vm))
        assertTrue(
            vm.state.value.groups
                .flatMap { it.items }
                .none { it.id == "hagezi-multi-normal" },
        )
    }

    @Test
    fun `ads are hidden when ad lists are not allowed even if the manifest allows them`() {
        val vm = vm(Distribution.APK, adListsAllowed = false)
        assertFalse("ads" in categories(vm))
    }

    @Test
    fun `apk build shows ads on by default`() {
        val vm = vm(Distribution.APK, adListsAllowed = true)
        val ads =
            vm.state.value.groups
                .first { it.category == "ads" }
        assertTrue(ads.items.single().enabled)
    }

    @Test
    fun `groups skip allow lists and per-app lists`() {
        val vm = vm(Distribution.APK, true)
        assertEquals(listOf("adult", "dating", "gambling", "ads"), categories(vm))
        assertEquals(
            listOf("hagezi-gambling-full"),
            vm.state.value.groups
                .first { it.category == "gambling" }
                .items
                .map { it.id },
        )
        assertEquals(
            "in the design's order",
            listOf("app-instagram", "app-tiktok"),
            vm.state.value.apps
                .map { it.id },
        )
    }

    @Test
    fun `default state follows manifest defaults and carries attribution`() {
        val vm = vm(Distribution.PLAY, false)
        val adult =
            vm.state.value.groups
                .first { it.category == "adult" }
                .items
                .single()
        assertTrue(adult.enabled)
        assertEquals("GPL-3.0", adult.license)
        assertTrue(adult.attribution.contains("HaGeZi"))
        assertFalse(
            vm.state.value.groups
                .first { it.category == "gambling" }
                .items
                .single()
                .enabled,
        )
    }

    @Test
    fun `toggling a list stores an override`() {
        val vm = vm(Distribution.PLAY, false)
        vm.toggleList("hagezi-nsfw", false)
        vm.toggleList("hagezi-gambling-full", true)
        assertEquals(mapOf("hagezi-nsfw" to false, "hagezi-gambling-full" to true), store.state.value!!.listOverrides)
        assertFalse(
            vm.state.value.groups
                .first { it.category == "adult" }
                .items
                .single()
                .enabled,
        )
    }

    @Test
    fun `app blocks are off by default and toggle through blockedApps`() {
        val vm = vm(Distribution.PLAY, false)
        assertTrue(
            vm.state.value.apps
                .none { it.enabled },
        )
        vm.toggleApp("app-tiktok", true)
        assertEquals(setOf("app-tiktok"), store.state.value!!.blockedApps)
        assertTrue(
            vm.state.value.apps
                .first { it.id == "app-tiktok" }
                .enabled,
        )
        vm.toggleApp("app-tiktok", false)
        assertTrue(
            store.state.value!!
                .blockedApps
                .isEmpty(),
        )
    }

    @Test
    fun `first run before any download`() {
        catalog.manifest = null
        val state = vm(Distribution.PLAY, false).state.value
        assertTrue(state.firstRun)
        assertTrue(state.groups.isEmpty())
    }

    @Test
    fun `update now reloads the manifest`() {
        catalog.manifest = null
        val vm = vm(Distribution.PLAY, false)
        catalog.manifest = SampleData.manifest()
        vm.updateNow()
        assertEquals(1, catalog.refreshCalls)
        assertFalse(vm.state.value.firstRun)
        assertFalse(vm.state.value.refreshing)
    }

    @Test
    fun `play shows the observe list in its own section, on by default`() {
        catalog.manifest = SampleData.manifest(withObserve = true)
        val vm = vm(Distribution.PLAY, adListsAllowed = false)
        val item =
            vm.state.value.observe
                .single()
        assertEquals("ad-sdk-hints", item.id)
        assertTrue(item.enabled)
        assertTrue(
            vm.state.value.groups
                .flatMap { it.items }
                .none { it.id == "ad-sdk-hints" },
        )
    }

    @Test
    fun `observe list can be switched off`() {
        catalog.manifest = SampleData.manifest(withObserve = true)
        val vm = vm(Distribution.PLAY, adListsAllowed = false)
        vm.toggleList("ad-sdk-hints", false)
        assertFalse(
            vm.state.value.observe
                .single()
                .enabled,
        )
    }

    @Test
    fun `apk has no observe section`() {
        catalog.manifest = SampleData.manifest(withObserve = true)
        assertTrue(
            vm(Distribution.APK, adListsAllowed = true)
                .state.value.observe
                .isEmpty(),
        )
    }

    @Test
    fun `a category switch turns its default list on, or every list off`() {
        val vm = vm(Distribution.APK, adListsAllowed = true)
        val gambling =
            vm.state.value.groups
                .first { it.category == "gambling" }
        assertFalse(gambling.enabled)
        vm.toggleCategory("gambling", true)
        assertEquals("no default here, so the first list", mapOf("hagezi-gambling-full" to true), store.state.value!!.listOverrides)
        assertTrue(
            vm.state.value.groups
                .first { it.category == "gambling" }
                .enabled,
        )
        vm.toggleCategory("adult", false)
        assertFalse(
            vm.state.value.groups
                .first { it.category == "adult" }
                .enabled,
        )
        assertEquals(false, store.state.value!!.listOverrides["hagezi-nsfw"])
    }

    @Test
    fun `choosing an option turns the other lists of the category off`() {
        catalog.manifest =
            SampleData.manifest().let { m ->
                m.copy(
                    lists =
                        m.lists +
                            m.lists.first { it.id == "hagezi-gambling-full" }.copy(
                                id = "hagezi-gambling-mini",
                                defaultOn =
                                    mapOf(
                                        "play" to true,
                                        "apk" to true,
                                    ),
                            ),
                )
            }
        val vm = vm(Distribution.PLAY, adListsAllowed = false)
        val gambling =
            vm.state.value.groups
                .first { it.category == "gambling" }
        assertTrue(gambling.hasOptions)
        assertEquals("hagezi-gambling-mini", gambling.selected?.id)
        vm.chooseOption("gambling", "hagezi-gambling-full")
        assertEquals(mapOf("hagezi-gambling-full" to true, "hagezi-gambling-mini" to false), store.state.value!!.listOverrides)
        assertEquals(
            "hagezi-gambling-full",
            vm.state.value.groups
                .first { it.category == "gambling" }
                .selected
                ?.id,
        )
        vm.toggleCategory("gambling", false)
        vm.toggleCategory("gambling", true)
        assertEquals(
            "on again means the default list",
            "hagezi-gambling-mini",
            vm.state.value.groups
                .first {
                    it.category == "gambling"
                }.selected
                ?.id,
        )
    }

    @Test
    fun `update now reports a failure`() {
        catalog.refreshResult = Result.failure(java.io.IOException("offline"))
        val vm = vm(Distribution.PLAY, false)
        vm.updateNow()
        assertTrue(vm.state.value.refreshFailed)
    }
}
