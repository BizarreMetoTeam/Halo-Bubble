package com.yogeshpaliyal.halo.overlay

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.annotation.StringRes
import com.yogeshpaliyal.halo.R

/** How the radial menu looks. */
enum class DialTheme(@StringRes val labelRes: Int) {
    CLASSIC(R.string.dial_classic),
    /** Material You: the phone's own colours (Android 12+), light or dark with the system. */
    SYSTEM(R.string.dial_system),
    MATCH(R.string.dial_match),
    GLASS(R.string.dial_glass),
    NEON(R.string.dial_neon),
    DAYLIGHT(R.string.dial_daylight),
}

/**
 * The colours one theme resolves to. Shared by the real dial and the previews in settings.
 * [edgeOuter]/[edgeInner] are thin lines along the band's edges (0 = none); [edgeGlow] makes
 * them glow; [blur] asks Android to blur the screen behind the dial where supported.
 */
data class DialColors(
    val scrim: Int,
    val scrimAlpha: Int,
    val band: Int,
    val edgeOuter: Int = 0,
    val edgeInner: Int = 0,
    val edgeGlow: Boolean = false,
    val glow: Int,
    val pill: Int,
    val pillText: Int,
    val hintText: Int,
    val blur: Boolean = false,
) {
    companion object {
        fun of(theme: DialTheme, palette: BubblePalette): DialColors = when (theme) {
            DialTheme.SYSTEM -> SystemDial.colors ?: of(DialTheme.CLASSIC, palette)
            DialTheme.CLASSIC -> DialColors(
                scrim = 0xFF000000.toInt(), scrimAlpha = 175,
                band = 0xE61E1B2E.toInt(),
                glow = 0x59B9A8FF,
                pill = 0xF2F1EDFF.toInt(), pillText = 0xFF14121F.toInt(), hintText = 0xFFFFFFFF.toInt(),
            )
            DialTheme.MATCH -> DialColors(
                scrim = 0xFF000000.toInt(), scrimAlpha = 160,
                // The bubble's own gradient ends, lightly see-through, so icons still read.
                band = withAlpha(palette.bottom, 0xEB),
                edgeOuter = withAlpha(palette.top, 0xCC),
                glow = withAlpha(palette.top, 0x80),
                pill = palette.top, pillText = palette.face, hintText = 0xFFFFFFFF.toInt(),
            )
            DialTheme.GLASS -> DialColors(
                scrim = 0xFF000000.toInt(), scrimAlpha = 70,
                band = 0x4DFFFFFF,
                edgeOuter = 0x99FFFFFF.toInt(), edgeInner = 0x66FFFFFF,
                glow = 0x66FFFFFF,
                pill = 0xEBFFFFFF.toInt(), pillText = 0xFF14121F.toInt(), hintText = 0xFFFFFFFF.toInt(),
                blur = true,
            )
            DialTheme.NEON -> DialColors(
                scrim = 0xFF05050A.toInt(), scrimAlpha = 215,
                band = 0xF00B0B14.toInt(),
                edgeOuter = 0xFF00F0FF.toInt(), edgeInner = 0xFFFF2BD6.toInt(), edgeGlow = true,
                glow = 0x6600F0FF,
                pill = 0xFF00F0FF.toInt(), pillText = 0xFF05050A.toInt(), hintText = 0xFF00F0FF.toInt(),
            )
            DialTheme.DAYLIGHT -> DialColors(
                scrim = 0xFFF4F2FA.toInt(), scrimAlpha = 150,
                band = 0xF7FFFFFF.toInt(),
                edgeOuter = 0x1F000000, edgeInner = 0x14000000,
                glow = 0x402D7FF9,
                pill = 0xFF1B1530.toInt(), pillText = 0xFFFFFFFF.toInt(), hintText = 0xFF1B1530.toInt(),
            )
        }

        internal fun withAlpha(color: Int, alpha: Int) = (color and 0x00FFFFFF) or (alpha shl 24)
    }
}

/**
 * Colours for [DialTheme.SYSTEM], read from the phone's Material You palette (the same tones the
 * Pixel's own panels use). Refreshed with [BubblePalette.refresh], so a new wallpaper or dark
 * mode shows up the next time the menu opens.
 */
object SystemDial {
    /** Null before Android 12, where the theme falls back to Classic. */
    @Volatile
    var colors: DialColors? = null
        private set

    val supported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    fun refresh(context: Context) {
        if (!supported) return
        fun c(id: Int) = context.getColor(id)
        val dark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        colors = if (dark) {
            DialColors(
                scrim = 0xFF000000.toInt(), scrimAlpha = 165,
                band = DialColors.withAlpha(c(android.R.color.system_neutral2_800), 0xF2),
                edgeOuter = DialColors.withAlpha(c(android.R.color.system_accent1_300), 0x40),
                glow = DialColors.withAlpha(c(android.R.color.system_accent1_300), 0x66),
                pill = c(android.R.color.system_accent1_100),
                pillText = c(android.R.color.system_accent1_900),
                hintText = c(android.R.color.system_neutral1_50),
            )
        } else {
            DialColors(
                scrim = 0xFF000000.toInt(), scrimAlpha = 110,
                band = DialColors.withAlpha(c(android.R.color.system_accent2_50), 0xF5),
                edgeOuter = DialColors.withAlpha(c(android.R.color.system_accent1_600), 0x33),
                glow = DialColors.withAlpha(c(android.R.color.system_accent1_400), 0x55),
                pill = c(android.R.color.system_accent1_700),
                pillText = c(android.R.color.system_accent1_0),
                hintText = c(android.R.color.system_neutral1_900),
            )
        }
    }
}
