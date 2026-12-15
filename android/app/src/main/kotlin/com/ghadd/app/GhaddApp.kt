package com.ghadd.app

import android.app.Application
import com.ghadd.app.work.ListRefreshWorker
import com.ghadd.feature.vpn.VpnController

class GhaddApp : Application() {
    val container: AppContainer by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        // Before anything else: Android can start the always-on VPN service right after boot.
        VpnController.configure(container.vpnDependencies)
        ListRefreshWorker.schedule(this)
    }
}
