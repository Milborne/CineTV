package com.example.ui.settings

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import com.example.R
import com.example.data.settings.CacheClearResult
import com.example.data.settings.SettingsRepository
import com.example.ui.theme.CineTvTheme
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w960dp-h720dp-land-xhdpi")
class SettingsMenuNavigationTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var testScope: CoroutineScope
    private lateinit var tempPrefsFile: File
    private lateinit var viewModel: SettingsViewModel

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        testScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        tempPrefsFile = File(context.cacheDir, "settings_menu_test_${UUID.randomUUID()}.preferences_pb")
        val dataStore = PreferenceDataStoreFactory.create(
            scope = testScope,
            produceFile = { tempPrefsFile },
        )
        val repository = SettingsRepository(dataStore)
        viewModel = SettingsViewModel(
            settingsRepository = repository,
            clearCacheAction = { CacheClearResult(deletedFiles = 0, freedBytes = 0L) },
            appVersion = "1.0.0-test",
        )
    }

    @After
    fun tearDown() {
        testScope.cancel()
        tempPrefsFile.delete()
    }

    @Test
    fun `initial settings screen shows only main category titles and hides detail options`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        composeRule.setContent {
            CineTvTheme {
                SettingsScreen(
                    onBack = {},
                    viewModel = viewModel,
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_header_title")
            .assertIsDisplayed()
            .assertTextEquals(context.getString(R.string.settings_title))

        composeRule.onNodeWithTag("settings_category_menu_list").assertIsDisplayed()

        // Las 8 categorías principales existen en el menú inicial
        SettingsCategory.entries.forEach { category ->
            composeRule.onNodeWithTag(category.testTag)
                .performScrollTo()
                .assertIsDisplayed()
        }

        // Ninguna opción interna detallada debe mostrarse en el menú inicial
        composeRule.onNodeWithTag("setting_preferred_quality").assertDoesNotExist()
        composeRule.onNodeWithTag("setting_subtitle_language").assertDoesNotExist()
        composeRule.onNodeWithTag("setting_livetv_default_list").assertDoesNotExist()
        composeRule.onNodeWithTag("setting_torrent_max_cache").assertDoesNotExist()
        composeRule.onNodeWithTag("setting_clear_cache").assertDoesNotExist()
        composeRule.onNodeWithTag("setting_about_version").assertDoesNotExist()
    }

    @Test
    fun `selecting a category displays its options and back returns to category menu`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var exitedSettingsCount = 0

        composeRule.setContent {
            CineTvTheme {
                SettingsScreen(
                    onBack = { exitedSettingsCount += 1 },
                    onPlayTorrent = { _, _ -> },
                    viewModel = viewModel,
                )
            }
        }
        composeRule.waitForIdle()

        // Entrar a Reproducción
        composeRule.onNodeWithTag(SettingsCategory.PLAYBACK.testTag).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_header_title")
            .assertTextEquals(context.getString(R.string.settings_category_playback))
        composeRule.onNodeWithTag("settings_category_menu_list").assertDoesNotExist()
        composeRule.onNodeWithTag("setting_preferred_quality").assertIsDisplayed()
        composeRule.onNodeWithTag("setting_autoplay_next").assertIsDisplayed()
        composeRule.onNodeWithTag("setting_resume_playback").assertIsDisplayed()
        composeRule.onNodeWithTag("setting_play_magnet").assertIsDisplayed()
        // No deben aparecer opciones de otras categorías
        composeRule.onNodeWithTag("setting_torrent_max_cache").assertDoesNotExist()

        // Volver al menú de categorías con el botón Atrás
        composeRule.onNodeWithTag("settings_back_button").performClick()
        composeRule.waitForIdle()

        assertEquals(0, exitedSettingsCount)
        composeRule.onNodeWithTag("settings_header_title")
            .assertTextEquals(context.getString(R.string.settings_title))
        composeRule.onNodeWithTag("settings_category_menu_list").assertIsDisplayed()
        composeRule.onNodeWithTag("setting_preferred_quality").assertDoesNotExist()

        // Entrar a Torrents y verificar sus opciones
        composeRule.onNodeWithTag(SettingsCategory.TORRENTS.testTag)
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_header_title")
            .assertTextEquals(context.getString(R.string.settings_category_torrents))
        composeRule.onNodeWithTag("setting_torrent_max_cache").assertIsDisplayed()
        composeRule.onNodeWithTag("setting_torrent_download_limit").assertIsDisplayed()

        // Volver al menú principal y luego salir de Configuración
        composeRule.onNodeWithTag("settings_back_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_back_button").performClick()
        composeRule.waitForIdle()

        assertEquals(1, exitedSettingsCount)
    }

    @Test
    fun `selecting addons or iptv opens external management screens directly`() {
        var addonsOpened = 0
        var iptvOpened = 0

        composeRule.setContent {
            CineTvTheme {
                SettingsScreen(
                    onBack = {},
                    onOpenAddons = { addonsOpened += 1 },
                    onOpenIptv = { iptvOpened += 1 },
                    viewModel = viewModel,
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(SettingsCategory.ADDONS.testTag)
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(1, addonsOpened)
        composeRule.onNodeWithTag("settings_category_menu_list").assertIsDisplayed()

        composeRule.onNodeWithTag(SettingsCategory.IPTV.testTag)
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(1, iptvOpened)
        composeRule.onNodeWithTag("settings_category_menu_list").assertIsDisplayed()
    }
}
