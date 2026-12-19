package com.ghadd.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.ghadd.app.data.showPauseButtonAgain
import com.ghadd.app.ui.guide.SettingsGuideHost
import com.ghadd.app.ui.nav.GhaddNavHost
import com.ghadd.app.ui.nav.Routes
import com.ghadd.app.ui.theme.GhaddTheme
import com.ghadd.core.data.LatinDigits
import kotlinx.coroutines.launch

/** AppCompat, so the in-app language also works on Android 11 and 12 (decision 0045). */
class MainActivity : AppCompatActivity() {
    /** Arabic keeps Latin digits (decision 0050). */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LatinDigits.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as GhaddApp).container
        val openRoute =
            when {
                savedInstanceState != null -> null
                intent.getBooleanExtra(EXTRA_KEEP_RUNNING, false) -> Routes.KEEP_RUNNING
                intent.getBooleanExtra(EXTRA_REPORTS, false) -> Routes.REPORTS
                else -> null
            }
        setContent {
            GhaddTheme {
                SettingsGuideHost { GhaddNavHost(container, openRoute) }
            }
        }
    }

    /** Opening Ghadd brings back a pause button the user dragged to the X (decision 0058). */
    override fun onStart() {
        super.onStart()
        val store = (application as GhaddApp).container.settingsStore
        lifecycleScope.launch { store.showPauseButtonAgain() }
    }

    companion object {
        private const val EXTRA_KEEP_RUNNING = "com.ghadd.app.KEEP_RUNNING"
        private const val EXTRA_REPORTS = "com.ghadd.app.REPORTS"

        /** Opens the saved reports over Home. From the "Report a miss" notifications (decision 0046). */
        fun reportsIntent(context: Context): Intent =
            Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_REPORTS, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

        /** Opens "Keep Ghadd running" over Home. From the "shield stopped" notification. */
        fun keepRunningIntent(context: Context): Intent =
            Intent(context, MainActivity::class.java).putExtra(EXTRA_KEEP_RUNNING, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        /**
         * Brings Ghadd back to the front, for example when the user switched the shield on in
         * Android settings during first run. Android allows it while the accessibility service is bound.
         */
        fun bringToFront(context: Context) {
            val intent =
                Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            try {
                context.startActivity(intent)
            } catch (_: RuntimeException) {
                // Android refused a start from the background; the user comes back by hand.
            }
        }
    }
}
