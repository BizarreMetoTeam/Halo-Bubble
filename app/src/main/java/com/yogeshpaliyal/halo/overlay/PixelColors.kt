package com.yogeshpaliyal.halo.overlay

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build

/**
 * Colours for the "Pixel" sidebar style: the Material 3 (Expressive) roles a Pixel's own panels
 * use, read from the phone's dynamic palette so the sidebar matches Quick Settings and the
 * launcher. Light or dark with the system.
 */
class PixelColors(
    /** Panel background: surface container high, opaque. */
    val surface: Int,
    /** Pressed app: primary container. */
    val highlight: Int,
    /** Arrows and hints: on-surface variant. */
    val onSurfaceVariant: Int,
    /** Close button: secondary container, with its "on" colour for the cross. */
    val closeBg: Int,
    val onClose: Int,
    /** App-name tooltip: inverse surface, with inverse on-surface text. */
    val tooltip: Int,
    val onTooltip: Int,
) {
    companion object {
        fun resolve(context: Context): PixelColors {
            val dark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
            fun c(id: Int) = context.getColor(id)
            return when {
                // Android 12+: the Material 3 roles, from the phone's tonal palettes (the role
                // colours themselves aren't all public).
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> if (dark) {
                    PixelColors(
                        c(android.R.color.system_neutral1_800),
                        c(android.R.color.system_accent1_700),
                        c(android.R.color.system_neutral2_200),
                        c(android.R.color.system_accent2_700),
                        c(android.R.color.system_accent2_100),
                        c(android.R.color.system_neutral1_100),
                        c(android.R.color.system_neutral1_800),
                    )
                } else {
                    PixelColors(
                        c(android.R.color.system_neutral1_100),
                        c(android.R.color.system_accent1_100),
                        c(android.R.color.system_neutral2_700),
                        c(android.R.color.system_accent2_100),
                        c(android.R.color.system_accent2_900),
                        c(android.R.color.system_neutral1_800),
                        c(android.R.color.system_neutral1_50),
                    )
                }
                // Older phones: Material 3's baseline colours.
                dark -> PixelColors(
                    Color.parseColor("#FF2B2930"), Color.parseColor("#FF4F378B"), Color.parseColor("#FFCAC4D0"),
                    Color.parseColor("#FF4A4458"), Color.parseColor("#FFE8DEF8"),
                    Color.parseColor("#FFE6E0E9"), Color.parseColor("#FF322F35"),
                )
                else -> PixelColors(
                    Color.parseColor("#FFECE6F0"), Color.parseColor("#FFEADDFF"), Color.parseColor("#FF49454F"),
                    Color.parseColor("#FFE8DEF8"), Color.parseColor("#FF1D192B"),
                    Color.parseColor("#FF322F35"), Color.parseColor("#FFF5EFF7"),
                )
            }
        }
    }
}
