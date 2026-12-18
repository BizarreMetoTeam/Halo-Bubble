package com.yogeshpaliyal.halo.data

import androidx.annotation.StringRes
import com.yogeshpaliyal.halo.R

/** How the menu that opens from the bubble lays out its apps. */
enum class MenuStyle(@StringRes val labelRes: Int, @StringRes val detailRes: Int) {
    /** Half-rings around the bubble, with the brightness and volume sliders and snooze. */
    DIAL(R.string.menu_style_dial, R.string.menu_style_dial_detail),

    /** Tall panels along the edge, favourites next to the bubble and recents beyond. */
    SIDEBAR(R.string.menu_style_sidebar, R.string.menu_style_sidebar_detail),
}
