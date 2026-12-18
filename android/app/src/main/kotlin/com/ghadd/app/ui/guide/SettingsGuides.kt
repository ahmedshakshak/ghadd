package com.ghadd.app.ui.guide

import android.os.Build
import androidx.annotation.StringRes
import com.ghadd.app.BuildConfig
import com.ghadd.app.R
import com.ghadd.app.shield.OemBrand

/** A trip to Android settings that gets a guide first (decision 0052). */
enum class GuideTopic {
    /** Switch the screen shield on. */
    ACCESSIBILITY,

    /** Let Android stop limiting Ghadd's battery. */
    BATTERY,

    /** Make Ghadd the always-on VPN. */
    ALWAYS_ON_VPN,

    /** Set Private DNS back to Automatic. */
    PRIVATE_DNS,
}

/** What picks the steps: the phone maker, the Android version and the build flavor. */
data class PhoneInfo(
    val manufacturer: String,
    val brand: String = "",
    val sdk: Int,
    val distribution: String,
) {
    val samsung: Boolean get() = OemBrand.from(manufacturer, brand) == OemBrand.SAMSUNG

    /** Android 13+ blocks the accessibility switch for apps installed from a file ("Restricted setting"). */
    val restrictedSettings: Boolean get() = distribution == APK && sdk >= Build.VERSION_CODES.TIRAMISU

    companion object {
        const val APK = "apk"

        fun current() = PhoneInfo(Build.MANUFACTURER.orEmpty(), Build.BRAND.orEmpty(), Build.VERSION.SDK_INT, BuildConfig.DISTRIBUTION)
    }
}

/** A guide: a title, the taps in order, and the page "Open settings" opens. */
data class SettingsGuide(
    @StringRes val title: Int,
    @StringRes val steps: List<Int>,
    val opens: SystemScreen,
    /** Adds the "Restricted setting" help with an App info button. */
    val restrictedHelp: Boolean = false,
)

/**
 * The steps for [topic] on [phone]. Samsung (One UI) has its own menu names; Pixel and other
 * phones get the AOSP names. Android 12 renamed "services" to "apps" in Accessibility.
 */
fun settingsGuide(
    topic: GuideTopic,
    phone: PhoneInfo,
): SettingsGuide {
    val android12 = phone.sdk >= Build.VERSION_CODES.S
    return when (topic) {
        GuideTopic.ACCESSIBILITY ->
            SettingsGuide(
                R.string.guide_title_shield,
                when {
                    phone.samsung ->
                        listOf(
                            if (android12) R.string.guide_acc_samsung_installed_apps else R.string.guide_acc_samsung_installed_services,
                            R.string.onb_shield_step_1,
                            R.string.onb_shield_step_2,
                            R.string.onb_shield_step_3,
                        )
                    android12 -> listOf(R.string.guide_acc_downloaded_apps, R.string.guide_acc_use_ghadd, R.string.onb_shield_step_3)
                    else -> listOf(R.string.guide_acc_downloaded_services, R.string.onb_shield_step_2, R.string.onb_shield_step_3)
                },
                SystemScreen.ACCESSIBILITY,
                restrictedHelp = phone.restrictedSettings,
            )
        GuideTopic.BATTERY ->
            when {
                phone.samsung && android12 ->
                    SettingsGuide(
                        R.string.guide_title_battery,
                        listOf(R.string.guide_battery_samsung_tap_battery, R.string.guide_battery_samsung_unrestricted),
                        SystemScreen.APP_INFO,
                    )
                phone.samsung ->
                    SettingsGuide(
                        R.string.guide_title_battery,
                        listOf(R.string.guide_battery_samsung_list_all, R.string.guide_battery_samsung_switch_off),
                        SystemScreen.BATTERY_OPTIMIZATION,
                    )
                else ->
                    SettingsGuide(
                        R.string.guide_title_battery,
                        listOf(R.string.guide_battery_list_all, R.string.onb_shield_step_1, R.string.guide_battery_dont_optimize),
                        SystemScreen.BATTERY_OPTIMIZATION,
                    )
            }
        GuideTopic.ALWAYS_ON_VPN ->
            SettingsGuide(
                R.string.guide_title_vpn,
                listOf(R.string.guide_vpn_gear, R.string.guide_vpn_always_on),
                SystemScreen.VPN,
            )
        GuideTopic.PRIVATE_DNS ->
            SettingsGuide(
                R.string.guide_title_dns,
                listOfNotNull(
                    R.string.guide_dns_samsung_more.takeIf { phone.samsung },
                    R.string.guide_dns_private,
                    R.string.guide_dns_automatic,
                    R.string.guide_dns_save,
                ),
                SystemScreen.NETWORK,
            )
    }
}
