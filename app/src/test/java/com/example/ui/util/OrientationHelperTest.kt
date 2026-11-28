package com.example.ui.util

import android.app.UiModeManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import com.example.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OrientationHelperTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `detects phone vs Android TV via UiModeManager and PackageManager features`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val shadowPm = shadowOf(context.packageManager)
        val uiModeManager = context.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager
        val shadowUiMode = shadowOf(uiModeManager)

        // Teléfono / tablet estándar
        shadowUiMode.currentModeType = Configuration.UI_MODE_TYPE_NORMAL
        shadowPm.setSystemFeature(PackageManager.FEATURE_LEANBACK, false)
        @Suppress("DEPRECATION")
        shadowPm.setSystemFeature(PackageManager.FEATURE_TELEVISION, false)
        assertFalse(context.isTelevisionDevice())

        // TV detectado por UiModeManager
        shadowUiMode.currentModeType = Configuration.UI_MODE_TYPE_TELEVISION
        assertTrue(context.isTelevisionDevice())

        // TV detectado por FEATURE_LEANBACK
        shadowUiMode.currentModeType = Configuration.UI_MODE_TYPE_NORMAL
        shadowPm.setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
        assertTrue(context.isTelevisionDevice())

        // TV detectado por FEATURE_TELEVISION
        shadowPm.setSystemFeature(PackageManager.FEATURE_LEANBACK, false)
        @Suppress("DEPRECATION")
        shadowPm.setSystemFeature(PackageManager.FEATURE_TELEVISION, true)
        assertTrue(context.isTelevisionDevice())
    }

    @Test
    fun `MainActivity keeps free orientation on phones and locks landscape on Android TV`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val shadowPm = shadowOf(context.packageManager)
        val uiModeManager = context.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager
        val shadowUiMode = shadowOf(uiModeManager)

        // Teléfono: orientación libre fuera del reproductor
        shadowUiMode.currentModeType = Configuration.UI_MODE_TYPE_NORMAL
        shadowPm.setSystemFeature(PackageManager.FEATURE_LEANBACK, false)
        @Suppress("DEPRECATION")
        shadowPm.setSystemFeature(PackageManager.FEATURE_TELEVISION, false)
        val phoneActivity = Robolectric.buildActivity(MainActivity::class.java).create().get()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, phoneActivity.requestedOrientation)

        // Android TV: bloquea horizontal desde el arranque
        shadowUiMode.currentModeType = Configuration.UI_MODE_TYPE_TELEVISION
        val tvActivity = Robolectric.buildActivity(MainActivity::class.java).create().get()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, tvActivity.requestedOrientation)
    }

    @Test
    fun `LockLandscapeOrientationEffect forces sensor landscape and restores previous orientation on exit`() {
        val activity = composeRule.activity
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT

        var inPlayer by mutableStateOf(false)
        composeRule.setContent {
            if (inPlayer) {
                LockLandscapeOrientationEffect()
            }
        }
        composeRule.waitForIdle()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, activity.requestedOrientation)

        // Entrar al reproductor -> fuerza SENSOR_LANDSCAPE
        inPlayer = true
        composeRule.waitForIdle()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, activity.requestedOrientation)

        // Salir del reproductor -> restaura orientación previa (PORTRAIT)
        inPlayer = false
        composeRule.waitForIdle()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, activity.requestedOrientation)
    }

    @Test
    fun `MainActivity declares configChanges to prevent recreation on rotation`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val activityInfo = context.packageManager.getActivityInfo(
            ComponentName(context, MainActivity::class.java),
            0,
        )
        val requiredMask = ActivityInfo.CONFIG_ORIENTATION or
            ActivityInfo.CONFIG_SCREEN_SIZE or
            ActivityInfo.CONFIG_SCREEN_LAYOUT or
            ActivityInfo.CONFIG_SMALLEST_SCREEN_SIZE or
            ActivityInfo.CONFIG_KEYBOARD_HIDDEN
        assertEquals(requiredMask, activityInfo.configChanges and requiredMask)
    }
}
