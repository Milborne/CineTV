package com.example.ui.util

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.data.player.DeviceVideoCapabilitiesProvider
import com.example.data.player.DeviceVideoCapabilityProfile
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Márgenes seguros contra overscan de televisores reales (estándar Android TV: ~5% por borde,
 * equivalente a 48 dp horizontales y 27 dp verticales sobre un viewport TV de 960x540 dp).
 */
object TvDisplayDefaults {
    val OverscanHorizontal: Dp = 48.dp
    val OverscanVertical: Dp = 27.dp
    val MaxTopTabWidth: Dp = 220.dp
}

/**
 * Aplica márgenes seguros contra overscan ÚNICAMENTE en dispositivos Android TV.
 * En teléfonos y tablets mantiene el layout intacto sin recortar área útil.
 */
fun Modifier.tvOverscanSafePadding(
    isTv: Boolean,
    includeTop: Boolean = true,
    includeBottom: Boolean = true,
): Modifier =
    if (isTv) {
        this.padding(
            start = TvDisplayDefaults.OverscanHorizontal,
            end = TvDisplayDefaults.OverscanHorizontal,
            top = if (includeTop) TvDisplayDefaults.OverscanVertical else 0.dp,
            bottom = if (includeBottom) TvDisplayDefaults.OverscanVertical else 0.dp,
        )
    } else {
        this
    }

@Composable
fun rememberIsTelevisionDevice(): Boolean {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    return remember(context, configuration.uiMode) {
        context.isTelevisionDevice()
    }
}

@Immutable
data class DeviceDisplayDiagnostics(
    val widthPx: Int,
    val heightPx: Int,
    val density: Float,
    val densityDpi: Int,
    val densityBucket: String,
    val widthDp: Int,
    val heightDp: Int,
    val androidVersion: String,
    val apiLevel: Int,
    val supportedAbis: List<String>,
    val totalRamBytes: Long,
    val isTelevision: Boolean,
    val videoCapabilities: DeviceVideoCapabilityProfile = DeviceVideoCapabilityProfile(),
) {
    val resolutionPxFormatted: String
        get() = "$widthPx × $heightPx px"

    val densityFormatted: String
        get() = String.format(Locale.US, "%.2fx (%s • %d dpi)", density, densityBucket, densityDpi)

    val sizeDpFormatted: String
        get() = "$widthDp × $heightDp dp"

    val androidApiFormatted: String
        get() = "Android $androidVersion (API $apiLevel)"

    val abisFormatted: String
        get() = supportedAbis.takeIf { it.isNotEmpty() }?.joinToString(", ") ?: "Desconocida"

    val ramFormatted: String
        get() = formatRamBytes(totalRamBytes)

    companion object {
        fun formatRamBytes(bytes: Long): String {
            if (bytes <= 0L) return "No disponible"
            val gb = bytes / (1024.0 * 1024.0 * 1024.0)
            return if (gb >= 1.0) {
                String.format(Locale.US, "%.2f GB", gb)
            } else {
                val mb = (bytes / (1024.0 * 1024.0)).roundToInt()
                "$mb MB"
            }
        }

        fun densityBucketLabel(densityDpi: Int): String = when {
            densityDpi <= DisplayMetrics.DENSITY_LOW -> "ldpi"
            densityDpi <= DisplayMetrics.DENSITY_MEDIUM -> "mdpi"
            densityDpi in (DisplayMetrics.DENSITY_MEDIUM + 1)..DisplayMetrics.DENSITY_TV -> "tvdpi"
            densityDpi <= DisplayMetrics.DENSITY_HIGH -> "hdpi"
            densityDpi <= DisplayMetrics.DENSITY_XHIGH -> "xhdpi"
            densityDpi <= DisplayMetrics.DENSITY_XXHIGH -> "xxhdpi"
            densityDpi <= DisplayMetrics.DENSITY_XXXHIGH -> "xxxhdpi"
            else -> "${densityDpi}dpi"
        }
    }
}

object DeviceDiagnosticsProvider {

    fun collect(context: Context): DeviceDisplayDiagnostics {
        val metrics = context.resources.displayMetrics
        val (widthPx, heightPx) = resolveRealScreenPx(context, metrics)
        val density = metrics.density.takeIf { it > 0f } ?: 1f
        val densityDpi = metrics.densityDpi.takeIf { it > 0 }
            ?: (density * DisplayMetrics.DENSITY_DEFAULT).roundToInt()
        val widthDp = (widthPx / density).roundToInt()
        val heightDp = (heightPx / density).roundToInt()

        val totalRamBytes = runCatching {
            val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            if (activityManager != null) {
                val memInfo = ActivityManager.MemoryInfo()
                activityManager.getMemoryInfo(memInfo)
                memInfo.totalMem
            } else {
                0L
            }
        }.getOrDefault(0L)

        val abis = runCatching {
            Build.SUPPORTED_ABIS?.filter { it.isNotBlank() }.orEmpty()
        }.getOrDefault(emptyList())

        return DeviceDisplayDiagnostics(
            widthPx = widthPx,
            heightPx = heightPx,
            density = density,
            densityDpi = densityDpi,
            densityBucket = DeviceDisplayDiagnostics.densityBucketLabel(densityDpi),
            widthDp = widthDp,
            heightDp = heightDp,
            androidVersion = Build.VERSION.RELEASE?.takeIf { it.isNotBlank() } ?: "?",
            apiLevel = Build.VERSION.SDK_INT,
            supportedAbis = abis,
            totalRamBytes = totalRamBytes,
            isTelevision = context.isTelevisionDevice(),
            videoCapabilities = DeviceVideoCapabilitiesProvider.getProfile(),
        )
    }

    private fun resolveRealScreenPx(
        context: Context,
        fallbackMetrics: DisplayMetrics,
    ): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = runCatching {
                val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
                wm?.currentWindowMetrics?.bounds
            }.getOrNull()
            if (bounds != null && bounds.width() > 0 && bounds.height() > 0) {
                return bounds.width() to bounds.height()
            }
        }
        return fallbackMetrics.widthPixels.coerceAtLeast(1) to fallbackMetrics.heightPixels.coerceAtLeast(1)
    }
}
