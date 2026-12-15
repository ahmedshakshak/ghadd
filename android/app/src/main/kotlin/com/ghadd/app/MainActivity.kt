package com.ghadd.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.ghadd.app.ui.nav.GhaddNavHost
import com.ghadd.app.ui.nav.Routes
import com.ghadd.app.ui.theme.GhaddTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as GhaddApp).container
        val openRoute = Routes.KEEP_RUNNING.takeIf { savedInstanceState == null && intent.getBooleanExtra(EXTRA_KEEP_RUNNING, false) }
        setContent {
            GhaddTheme {
                GhaddNavHost(container, openRoute)
            }
        }
    }

    companion object {
        private const val EXTRA_KEEP_RUNNING = "com.ghadd.app.KEEP_RUNNING"

        /** Opens "Keep the shield running" over Home. From the "shield stopped" notification. */
        fun keepRunningIntent(context: Context): Intent =
            Intent(context, MainActivity::class.java).putExtra(EXTRA_KEEP_RUNNING, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
