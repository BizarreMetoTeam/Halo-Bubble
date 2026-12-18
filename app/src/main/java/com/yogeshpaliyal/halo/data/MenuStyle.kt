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

/** What sits at the screen edge and opens the menu. */
enum class TriggerStyle(@StringRes val labelRes: Int, @StringRes val detailRes: Int) {
    /** The floating bubble: hold, tap, double tap, drag. */
    BUBBLE(R.string.trigger_bubble, R.string.trigger_bubble_detail),

    /** A thin line on the edge: swipe it inwards and the sidebar slides in. */
    HANDLE(R.string.trigger_handle, R.string.trigger_handle_detail),
}

/** Where the sidebar's panels sit along the edge. */
enum class SidebarPosition(@StringRes val labelRes: Int, @StringRes val detailRes: Int) {
    /** Centred on the bubble or handle, as far as the screen allows. */
    NEAR(R.string.sidebar_pos_near, R.string.sidebar_pos_near_detail),
    TOP(R.string.sidebar_pos_top, R.string.sidebar_pos_top_detail),
    CENTER(R.string.sidebar_pos_center, R.string.sidebar_pos_center_detail),
    BOTTOM(R.string.sidebar_pos_bottom, R.string.sidebar_pos_bottom_detail),
}
