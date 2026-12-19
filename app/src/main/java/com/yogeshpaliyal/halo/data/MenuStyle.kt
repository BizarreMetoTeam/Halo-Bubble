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


/** How the sidebar looks. */
enum class SidebarStyle(@StringRes val labelRes: Int, @StringRes val detailRes: Int) {
    /** Material 3 panels in the phone's own colours, like a Pixel's Quick Settings. */
    PIXEL(R.string.sidebar_style_pixel, R.string.sidebar_style_pixel_detail),

    /** Pill panels in the menu theme chosen under Appearance. */
    HALO(R.string.sidebar_style_halo, R.string.sidebar_style_halo_detail),
}
