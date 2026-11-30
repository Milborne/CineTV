package com.example.ui.util

import android.app.Activity
import android.app.UiModeManager
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext

/**
 * Detecta si el dispositivo es un Android TV mediante UiModeManager o features Leanback/Television.
 */
fun Context.isTelevisionDevice(): Boolean {
    val uiModeManager = getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
    val isTvMode = uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
    if (isTvMode) return true

    val configUiModeType = resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK
    if (configUiModeType == Configuration.UI_MODE_TYPE_TELEVISION) return true

    val pm = packageManager
    @Suppress("DEPRECATION")
    return pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
        pm.hasSystemFeature(PackageManager.FEATURE_TELEVISION)
}

/**
 * Obtiene la Activity asociada al Context de forma segura recorriendo ContextWrappers.
 */
tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Fuerza orientación horizontal (SENSOR_LANDSCAPE) mientras el Composable está activo
 * y restaura exactamente la orientación previa al salir sin retener ni filtrar la Activity.
 * En dispositivos Android TV mantiene el bloqueo horizontal de la app.
 */
@Composable
fun LockLandscapeOrientationEffect() {
    val context = LocalContext.current
    DisposableEffect(context) {
        val activity = context.findActivity()
        if (activity == null) {
            onDispose { }
        } else {
            val previousOrientation = activity.requestedOrientation
            val landscapeOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            if (activity.requestedOrientation != landscapeOrientation) {
                activity.requestedOrientation = landscapeOrientation
            }
            onDispose {
                val restoreOrientation = if (activity.isTelevisionDevice()) {
                    landscapeOrientation
                } else {
                    previousOrientation
                }
                if (activity.requestedOrientation != restoreOrientation) {
                    activity.requestedOrientation = restoreOrientation
                }
            }
        }
    }
}
