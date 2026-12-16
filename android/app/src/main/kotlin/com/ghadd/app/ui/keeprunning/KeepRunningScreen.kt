package com.ghadd.app.ui.keeprunning

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.annotation.ArrayRes
import androidx.annotation.StringRes
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.ghadd.app.R
import com.ghadd.app.shield.OemBrand
import com.ghadd.app.ui.common.Body
import com.ghadd.app.ui.common.BulletList
import com.ghadd.app.ui.common.Disclosure
import com.ghadd.app.ui.common.DisclosureGateHost
import com.ghadd.app.ui.common.Hint
import com.ghadd.app.ui.common.ScreenScaffold
import com.ghadd.app.ui.common.SectionTitle
import com.ghadd.app.ui.common.openAccessibilitySettings
import com.ghadd.app.ui.common.openUrl
import com.ghadd.app.ui.common.openVpnSettings

/**
 * "Keep Ghadd running" (decision 0045): one page for both parts. The filter's always-on VPN
 * (decision 0038), then the shield's battery steps (decision 0036). [openAccessibilitySettings]
 * runs after the shield disclosure (decision 0040); tests replace it.
 */
@Composable
fun KeepRunningScreen(
    viewModel: KeepRunningViewModel,
    onBack: () -> Unit,
    openAccessibilitySettings: () -> Unit = LocalContext.current.let { context -> { context.openAccessibilitySettings() } },
) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }
    DisclosureGateHost(viewModel.disclosures, onStep = { if (it == Disclosure.SHIELD) openAccessibilitySettings() }) {
        KeepRunningContent(
            state = state,
            onBack = onBack,
            onOpenBattery = { context.openBatteryOptimizationSettings() },
            onOpenHelp = { context.openUrl(state.brand.helpUrl) },
            onOpenAccessibility = viewModel::requestShieldSettings,
            onOpenVpnSettings = { context.openVpnSettings() },
        )
    }
}

@Composable
fun KeepRunningContent(
    state: KeepRunningUiState,
    onBack: () -> Unit,
    onOpenBattery: () -> Unit,
    onOpenHelp: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onOpenVpnSettings: () -> Unit = {},
) {
    ScreenScaffold(stringResource(R.string.keep_title), stringResource(R.string.navigate_up), onBack) {
        Body(stringResource(R.string.keep_intro))

        // The site filter: Android's always-on VPN, and the lockdown trade-off (decision 0038).
        SectionTitle(stringResource(R.string.keep_filter_title))
        Body(stringResource(R.string.settings_keep_filter_body))
        BulletList(stringArrayResource(R.array.settings_keep_filter_steps).toList())
        OutlinedButton(onClick = onOpenVpnSettings) { Text(stringResource(R.string.action_vpn_settings)) }
        Hint(stringResource(R.string.settings_lockdown_body))

        SectionTitle(stringResource(R.string.keep_shield_title))
        Body(stringResource(if (state.batteryUnrestricted) R.string.keep_battery_ok else R.string.keep_battery_limited))
        if (!state.batteryUnrestricted) {
            Hint(stringResource(R.string.keep_battery_steps))
            OutlinedButton(onClick = onOpenBattery) { Text(stringResource(R.string.keep_battery_action)) }
        }

        val brandName = state.brand.nameRes()
        SectionTitle(
            if (brandName != null) {
                stringResource(R.string.keep_brand_title, stringResource(brandName))
            } else {
                stringResource(R.string.keep_brand_other_title)
            },
        )
        BulletList(stringArrayResource(state.brand.stepsRes()).toList())
        Hint(stringResource(R.string.keep_brand_hint))
        OutlinedButton(onClick = onOpenHelp) { Text(stringResource(R.string.keep_more_help)) }

        SectionTitle(stringResource(R.string.keep_stopped_title))
        Body(stringResource(R.string.keep_stopped_body))
        OutlinedButton(onClick = onOpenAccessibility) { Text(stringResource(R.string.action_accessibility_settings)) }
    }
}

/**
 * The battery optimization list. Play allows the direct exemption prompt only for some kinds of
 * apps, so Ghadd opens the list and never declares `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` (0036).
 */
private fun Context.openBatteryOptimizationSettings() {
    try {
        startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: android.content.ActivityNotFoundException) {
        // Some phones hide this list. The brand steps below still apply.
    }
}

@StringRes
private fun OemBrand.nameRes(): Int? =
    when (this) {
        OemBrand.XIAOMI -> R.string.brand_xiaomi
        OemBrand.SAMSUNG -> R.string.brand_samsung
        OemBrand.HUAWEI -> R.string.brand_huawei
        OemBrand.OPPO -> R.string.brand_oppo
        OemBrand.VIVO -> R.string.brand_vivo
        OemBrand.ONEPLUS -> R.string.brand_oneplus
        OemBrand.OTHER -> null
    }

@ArrayRes
private fun OemBrand.stepsRes(): Int =
    when (this) {
        OemBrand.XIAOMI -> R.array.keep_steps_xiaomi
        OemBrand.SAMSUNG -> R.array.keep_steps_samsung
        OemBrand.HUAWEI -> R.array.keep_steps_huawei
        OemBrand.OPPO -> R.array.keep_steps_oppo
        OemBrand.VIVO -> R.array.keep_steps_vivo
        OemBrand.ONEPLUS -> R.array.keep_steps_oneplus
        OemBrand.OTHER -> R.array.keep_steps_other
    }
