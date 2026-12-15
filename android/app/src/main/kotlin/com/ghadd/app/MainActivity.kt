package com.ghadd.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.ghadd.app.ui.nav.GhaddNavHost
import com.ghadd.app.ui.theme.GhaddTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as GhaddApp).container
        setContent {
            GhaddTheme {
                GhaddNavHost(container)
            }
        }
    }
}
