package com.mos.launcher

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.mos.launcher.ui.LauncherApp
import com.mos.launcher.ui.Ui

class MainActivity : ComponentActivity() {
    private val ui = Ui()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        enableEdgeToEdge()
        setContent { LauncherApp(ui) }
    }

    override fun onResume() {
        super.onResume()
        ui.resumes++
    }

    /** Pressing Home while the launcher is open goes back to the Home panel. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        ui.homeRequests++
    }
}
