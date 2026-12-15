package com.ghadd.app

import android.app.Application
import com.ghadd.app.work.ListRefreshWorker

class GhaddApp : Application() {
    val container: AppContainer by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        ListRefreshWorker.schedule(this)
    }
}
