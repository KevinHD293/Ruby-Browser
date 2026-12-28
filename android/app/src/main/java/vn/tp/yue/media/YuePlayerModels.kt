package vn.tp.yue.media

import android.graphics.Color
import vn.tp.yue.ui.YueTheme

/**
 * Shared immutable models and dark smoked-glass color helpers for Yue Pro Player UI.
 * Fullscreen video overlays always sit over dark footage, so mixing light-theme `toolbarBg`
 * would produce muddy low-contrast grey; blend obsidian `#0E131A` with only 8% `accent` instead.
 */
object YuePlayerPalette {
    private const val OBSIDIAN = 0xFF0E131A.toInt()

    fun obsidianGlass(palette: YueTheme.Palette, alpha: Int = 236): Int {
        val r = (Color.red(OBSIDIAN) * 0.92f + Color.red(palette.accent) * 0.08f).toInt().coerceIn(0, 255)
        val g = (Color.green(OBSIDIAN) * 0.92f + Color.green(palette.accent) * 0.08f).toInt().coerceIn(0, 255)
        val b = (Color.blue(OBSIDIAN) * 0.92f + Color.blue(palette.accent) * 0.08f).toInt().coerceIn(0, 255)
        return YueTheme.withAlpha(Color.rgb(r, g, b), alpha.coerceIn(0, 255))
    }

    /** Ensure accent stays vibrant and readable against dark smoked video glass even for deep light-mode accents. */
    fun accentOnDark(accent: Int): Int {
        val lum = Color.red(accent) * 0.299 + Color.green(accent) * 0.587 + Color.blue(accent) * 0.114
        if (lum >= 145.0) return accent
        val lift = ((155.0 - lum) / 155.0 * 0.58).toFloat().coerceIn(0.22f, 0.58f)
        val r = (Color.red(accent) + (255 - Color.red(accent)) * lift).toInt().coerceIn(0, 255)
        val g = (Color.green(accent) + (255 - Color.green(accent)) * lift).toInt().coerceIn(0, 255)
        val b = (Color.blue(accent) + (255 - Color.blue(accent)) * lift).toInt().coerceIn(0, 255)
        return Color.rgb(r, g, b)
    }

    fun inkOnAccent(fillAccent: Int): Int {
        val lum = Color.red(fillAccent) * 0.299 + Color.green(fillAccent) * 0.587 + Color.blue(fillAccent) * 0.114
        return if (lum > 145.0) 0xFF0C1014.toInt() else Color.WHITE
    }
}

data class YueQualityOption(
    val id: String,
    val label: String,
    val isActive: Boolean = false
)

data class YueCaptionTrack(
    val index: Int,
    val label: String,
    val lang: String,
    val isActive: Boolean = false
)

data class YueVideoChapter(
    val title: String,
    val startSec: Long
)

data class YueAudioTrackOption(
    val id: String,
    val label: String,
    val isOriginal: Boolean = false,
    val isAutoDubbed: Boolean = false,
    val isActive: Boolean = false
)

data class YuePlayerMeta(
    val qualities: List<YueQualityOption> = emptyList(),
    val activeQuality: String = "",
    val chapters: List<YueVideoChapter> = emptyList(),
    val captions: List<YueCaptionTrack> = emptyList(),
    val audioTracks: List<YueAudioTrackOption> = emptyList(),
    val captionsEnabled: Boolean = false,
    val hasPrev: Boolean = false,
    val hasNext: Boolean = false,
    val qualitySource: String = "" // "youtube" | "dom" | ""
)
