package com.example.ui.home

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.ui.theme.CineTvTheme
import com.example.ui.util.DeviceDiagnosticsProvider
import com.example.ui.util.TvDisplayDefaults
import com.example.ui.util.rememberIsTelevisionDevice
import com.example.ui.util.tvOverscanSafePadding
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TopNavigationBarLayoutTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun enableTelevisionMode() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val uiModeManager = context.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager
        shadowOf(uiModeManager).currentModeType = Configuration.UI_MODE_TYPE_TELEVISION
    }

    private fun assertTopBarFitsWithinViewport(expectTvOverscan: Boolean = false) {
        if (expectTvOverscan) {
            enableTelevisionMode()
        }
        composeRule.setContent {
            CineTvTheme {
                val isTv = rememberIsTelevisionDevice()
                val tabRequesters = remember { CatalogTab.entries.associateWith { FocusRequester() } }
                val favoritesRequester = remember { FocusRequester() }
                val settingsRequester = remember { FocusRequester() }
                val contentRequester = remember { FocusRequester() }
                androidx.compose.foundation.layout.BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("test_root_viewport")
                        .tvOverscanSafePadding(isTv),
                ) {
                    TopNavigationBar(
                        selectedTab = CatalogTab.MOVIES,
                        isWideLayout = maxWidth >= 560.dp,
                        isContentFocused = false,
                        tabFocusRequesters = tabRequesters,
                        favoritesFocusRequester = favoritesRequester,
                        settingsFocusRequester = settingsRequester,
                        contentFocusRequester = contentRequester,
                        onTabSelected = {},
                        onTabFocused = {},
                        onFavoritesClick = {},
                        onFavoritesFocused = {},
                        onSettingsClick = {},
                        onSettingsFocused = {},
                    )
                }
            }
        }

        val rootBounds = composeRule.onNodeWithTag("test_root_viewport").getUnclippedBoundsInRoot()
        val logoNode = composeRule.onNodeWithTag("cinetv_brand_logo").assertIsDisplayed()
        val moviesNode = composeRule.onNodeWithTag("tab_movies").assertIsDisplayed()
        val seriesNode = composeRule.onNodeWithTag("tab_series").assertIsDisplayed()
        val liveTvNode = composeRule.onNodeWithTag("tab_live_tv").assertIsDisplayed()
        val favoritesNode = composeRule.onNodeWithTag("nav_favorites_button").assertIsDisplayed()
        val settingsNode = composeRule.onNodeWithTag("nav_settings_button").assertIsDisplayed()

        val logoBounds = logoNode.getUnclippedBoundsInRoot()
        val moviesBounds = moviesNode.getUnclippedBoundsInRoot()
        val seriesBounds = seriesNode.getUnclippedBoundsInRoot()
        val liveTvBounds = liveTvNode.getUnclippedBoundsInRoot()
        val favoritesBounds = favoritesNode.getUnclippedBoundsInRoot()
        val settingsBounds = settingsNode.getUnclippedBoundsInRoot()

        val allElements = listOf(
            "logo" to logoBounds,
            "movies" to moviesBounds,
            "series" to seriesBounds,
            "liveTv" to liveTvBounds,
            "favorites" to favoritesBounds,
            "settings" to settingsBounds,
        )

        val tolerance = 1.dp
        for ((name, bounds) in allElements) {
            assertTrue(
                "$name left (${bounds.left}) debe estar dentro de la pantalla (>= 0)",
                bounds.left >= rootBounds.left - tolerance,
            )
            assertTrue(
                "$name right (${bounds.right}) debe caber dentro de la pantalla (${rootBounds.right})",
                bounds.right <= rootBounds.right + tolerance,
            )
            assertTrue(
                "$name width (${bounds.right - bounds.left}) debe ser positivo",
                (bounds.right - bounds.left) > 0.dp,
            )
        }

        // Ninguna pestaña debe estirarse por encima de 220 dp ni cubrir todo el ancho
        for ((name, bounds) in listOf(
            "movies" to moviesBounds,
            "series" to seriesBounds,
            "liveTv" to liveTvBounds,
        )) {
            val tabWidth = bounds.right - bounds.left
            assertTrue(
                "La pestaña $name ($tabWidth) no debe exceder ${TvDisplayDefaults.MaxTopTabWidth}",
                tabWidth <= TvDisplayDefaults.MaxTopTabWidth + tolerance,
            )
        }

        // Orden izquierda-a-derecha sin solapamiento: Logo -> Películas -> Series -> TV en Vivo -> Favoritos -> Configuración
        assertTrue("Logo debe quedar a la izquierda de Películas", logoBounds.right <= moviesBounds.left + tolerance)
        assertTrue("Películas debe quedar a la izquierda de Series", moviesBounds.right <= seriesBounds.left + tolerance)
        assertTrue("Series debe quedar a la izquierda de TV en Vivo", seriesBounds.right <= liveTvBounds.left + tolerance)
        assertTrue("TV en Vivo debe quedar a la izquierda de Favoritos", liveTvBounds.right <= favoritesBounds.left + tolerance)
        assertTrue("Favoritos debe quedar inmediatamente a la izquierda de Configuración", favoritesBounds.right <= settingsBounds.left + tolerance)

        if (expectTvOverscan) {
            assertTrue(
                "En TV el logo debe respetar el margen seguro horizontal (${TvDisplayDefaults.OverscanHorizontal}), actual=${logoBounds.left}",
                logoBounds.left >= TvDisplayDefaults.OverscanHorizontal - tolerance,
            )
            assertTrue(
                "En TV el botón de configuración debe respetar el margen derecho (${TvDisplayDefaults.OverscanHorizontal})",
                (rootBounds.right - settingsBounds.right) >= TvDisplayDefaults.OverscanHorizontal - tolerance,
            )
        }
    }

    @Test
    @Config(sdk = [36], qualifiers = "w1280dp-h720dp-land-television-mdpi")
    fun `top bar fits cleanly on 1280x720 at density 1_0 mdpi`() {
        assertTopBarFitsWithinViewport(expectTvOverscan = true)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w962dp-h541dp-land-television-tvdpi")
    fun `top bar fits cleanly on 1280x720 at density 1_33 tvdpi`() {
        assertTopBarFitsWithinViewport(expectTvOverscan = true)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w960dp-h540dp-land-television-xhdpi")
    fun `top bar fits cleanly on 1920x1080 at density 2_0 xhdpi`() {
        assertTopBarFitsWithinViewport(expectTvOverscan = true)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w1280dp-h720dp-land-television-xxhdpi")
    fun `top bar fits cleanly on 3840x2160 at density 3_0 xxhdpi`() {
        assertTopBarFitsWithinViewport(expectTvOverscan = true)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w800dp-h360dp-land-xhdpi")
    fun `top bar fits cleanly on phone in landscape`() {
        assertTopBarFitsWithinViewport(expectTvOverscan = false)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w960dp-h540dp-land-television-xhdpi")
    fun `top bar applies TV overscan margins and keeps all tabs plus gear inside safe bounds`() {
        assertTopBarFitsWithinViewport(expectTvOverscan = true)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w960dp-h540dp-land-television-xhdpi")
    fun `diagnostics provider collects display metrics and detects TV mode`() {
        enableTelevisionMode()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val diag = DeviceDiagnosticsProvider.collect(context)
        assertTrue(diag.widthPx > 0)
        assertTrue(diag.heightPx > 0)
        assertTrue(diag.density > 0f)
        assertTrue(diag.widthDp > 0)
        assertTrue(diag.heightDp > 0)
        assertTrue(diag.apiLevel >= 24)
        assertTrue(diag.isTelevision)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w800dp-h360dp-land-xhdpi")
    fun `diagnostics provider does not flag standard landscape phone as TV`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val diag = DeviceDiagnosticsProvider.collect(context)
        assertFalse(diag.isTelevision)
    }
}
