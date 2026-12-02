package com.example

import android.content.pm.ActivityInfo
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.example.data.diagnostics.TorrentDiagnosticsLog
import com.example.ui.CineTvApp
import com.example.ui.theme.CineTvTheme
import com.example.ui.util.isTelevisionDevice

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (isTelevisionDevice()) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent {
            CineTvTheme {
                CineTvApp()
            }
        }
    }

    override fun onDestroy() {
        if (isFinishing) {
            TorrentDiagnosticsLog.markCleanShutdown(this, reason = "activity_finishing")
        } else {
            TorrentDiagnosticsLog.logEvent("APP", "activity_destroyed finishing=false changingConfig=$isChangingConfigurations")
        }
        super.onDestroy()
    }
}
