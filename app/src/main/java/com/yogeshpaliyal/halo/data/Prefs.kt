package com.yogeshpaliyal.halo.data

import android.content.Context
import com.yogeshpaliyal.halo.overlay.Accessory
import com.yogeshpaliyal.halo.overlay.BubbleCharacter
import com.yogeshpaliyal.halo.overlay.BubblePalette
import com.yogeshpaliyal.halo.overlay.DialTheme
import com.yogeshpaliyal.halo.overlay.SystemDial
import android.content.SharedPreferences
import androidx.core.content.edit

/** Small settings store. Favourites are kept as an ordered, comma-separated package list. */
object Prefs {
    /** Favourites on the dial's inner ring. */
    const val MAX_FAVORITES = 6
    /** Favourites the sidebar can hold; its column scrolls. */
    const val MAX_SIDEBAR_FAVORITES = 24
    const val MAX_RECENTS = 8

    private const val FILE = "halo"
    const val KEY_FAVORITES = "favorites"
    const val KEY_BUBBLE_RIGHT = "bubble_right"
    private const val KEY_BUBBLE_Y = "bubble_y"
    private const val KEY_SECOND_BUBBLE_Y = "second_bubble_y"
    const val KEY_DUAL_BUBBLE = "dual_bubble"
    const val KEY_DUAL_BUBBLE_WIDE_ONLY = "dual_bubble_wide_only"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_TAP_ACTION = "tap_action"
    private const val KEY_DOUBLE_TAP_ACTION = "double_tap_action"
    private const val KEY_TAP_APP = "tap_app"
    private const val KEY_DOUBLE_TAP_APP = "double_tap_app"
    private const val KEY_HOLD_DELAY = "hold_delay"
    private const val KEY_HAPTICS = "haptics"
    private const val KEY_BRIGHTNESS_SLIDER = "brightness_slider"
    private const val KEY_VOLUME_SLIDER = "volume_slider"
    private const val KEY_VOLUME_ON_TOP = "volume_on_top"
    private const val KEY_HIDDEN_RECENTS = "hidden_recents"
    private const val KEY_SHOW_RECENTS = "show_recents"
    private const val KEY_RECENT_COUNT = "recent_count"
    private const val KEY_RECENT_WINDOW = "recent_window"
    private const val KEY_HIDE_CLOSED_RECENTS = "hide_closed_recents"
    const val KEY_HIDE_FULLSCREEN = "hide_fullscreen"
    const val KEY_BUBBLE_OPACITY = "bubble_opacity"
    const val KEY_BUBBLE_SIZE = "bubble_size"
    private const val KEY_DIAL_SIZE = "dial_size"
    const val KEY_TUCK_BUBBLE = "tuck_bubble"
    const val KEY_HIDE_IN_APPS = "hide_in_apps"
    const val KEY_NOTIFICATION_DOTS = "notification_dots"
    const val KEY_FOLDERS = "folders"
    const val KEY_SHORTCUTS = "shortcuts"
    const val KEY_BUBBLE_PALETTE = "bubble_palette"
    const val KEY_BUBBLE_CHARACTER = "bubble_character"
    const val KEY_BUBBLE_ANIMATIONS = "bubble_animations"
    const val KEY_BUBBLE_REACTIONS = "bubble_reactions"
    const val KEY_DIAL_THEME = "dial_theme"
    const val KEY_ICON_SHAPE = "icon_shape"
    const val KEY_THEMED_ICONS = "themed_icons"
    const val KEY_AVATAR_VERSION = "avatar_version"
    private const val KEY_TUTORIAL_DONE = "tutorial_done"
    const val KEY_BUBBLE_ACCESSORY = "bubble_accessory"
    const val KEY_SWITCH_COUNT = "switch_count"
    const val KEY_SNOOZED_UNTIL = "snoozed_until"
    const val KEY_FLOATING_WINDOWS = "floating_windows"
    const val KEY_MENU_STYLE = "menu_style"
    const val KEY_TRIGGER = "trigger"
    const val KEY_HANDLE_POS = "handle_pos"
    const val KEY_HANDLE_LEN = "handle_len"
    const val MIN_HANDLE_LEN = 40f
    const val MAX_HANDLE_LEN = 140f
    private const val KEY_SIDEBAR_OFFSET = "sidebar_offset"
    private const val KEY_SIDEBAR_ROWS = "sidebar_rows"
    private const val KEY_SIDEBAR_SCALE = "sidebar_scale"
    private const val KEY_SIDEBAR_STYLE = "sidebar_style"
    const val MIN_SIDEBAR_SCALE = 0.7f
    const val MAX_SIDEBAR_SCALE = 1.3f
    const val MIN_SIDEBAR_ROWS = 3
    const val MAX_SIDEBAR_ROWS = 12

    private fun sp(context: Context): SharedPreferences =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun favorites(context: Context): List<String> =
        sp(context).getString(KEY_FAVORITES, "").orEmpty()
            .split(',')
            .filter { it.isNotBlank() }

    fun setFavorites(context: Context, packages: List<String>) = sp(context).edit {
        // Kept even past the dial's six, so switching between dial and sidebar loses nothing.
        putString(KEY_FAVORITES, packages.take(MAX_SIDEBAR_FAVORITES).joinToString(","))
    }

    /** [key] is [AppEntry.key]: the package name, plus "@profile" for work apps, or "action:…" for quick actions. */
    fun toggleFavorite(context: Context, key: String): List<String> {
        val current = favorites(context).toMutableList()
        if (!current.remove(key) && current.size < maxFavorites(context)) current += key
        setFavorites(context, current)
        return current
    }

    /** Moves the favourite at [from] by [delta] slots (negative = earlier / higher on the ring). */
    fun moveFavorite(context: Context, from: Int, delta: Int): List<String> {
        val current = favorites(context).toMutableList()
        val to = (from + delta).coerceIn(0, current.lastIndex)
        if (from in current.indices && to != from) current.add(to, current.removeAt(from))
        setFavorites(context, current)
        return current
    }

    /** Trades the favourites at [from] and [to], so a drag dropped on a slot swaps the two. */
    fun swapFavorites(context: Context, from: Int, to: Int): List<String> {
        val current = favorites(context).toMutableList()
        if (from in current.indices && to in current.indices && from != to) {
            current[from] = current[to].also { current[to] = current[from] }
        }
        setFavorites(context, current)
        return current
    }

    fun foldersJson(context: Context): String? = sp(context).getString(KEY_FOLDERS, null)
    fun setFoldersJson(context: Context, json: String) = sp(context).edit { putString(KEY_FOLDERS, json) }

    /** Links and app shortcuts, see [Shortcuts]. */
    fun shortcutsJson(context: Context): String? = sp(context).getString(KEY_SHORTCUTS, null)
    fun setShortcutsJson(context: Context, json: String) = sp(context).edit { putString(KEY_SHORTCUTS, json) }

    /** Recent apps fill the dial's outer ring. On by default; off leaves favourites and sliders only. */
    fun showRecents(context: Context): Boolean = sp(context).getBoolean(KEY_SHOW_RECENTS, true)
    fun setShowRecents(context: Context, on: Boolean) = sp(context).edit { putBoolean(KEY_SHOW_RECENTS, on) }

    /** How many recent apps the outer ring shows, 1 to [MAX_RECENTS]. */
    fun recentCount(context: Context): Int =
        sp(context).getInt(KEY_RECENT_COUNT, MAX_RECENTS).coerceIn(1, MAX_RECENTS)
    fun setRecentCount(context: Context, count: Int) =
        sp(context).edit { putInt(KEY_RECENT_COUNT, count.coerceIn(1, MAX_RECENTS)) }

    /** How far back the outer ring looks for recently opened apps. Three days by default. */
    fun recentWindow(context: Context): RecentWindow =
        sp(context).getString(KEY_RECENT_WINDOW, null)
            ?.let { runCatching { RecentWindow.valueOf(it) }.getOrNull() }
            ?: RecentWindow.DAYS_3
    fun setRecentWindow(context: Context, window: RecentWindow) =
        sp(context).edit { putString(KEY_RECENT_WINDOW, window.name) }

    /**
     * Best guess at leaving out apps closed from Recents (issue #49): drops an app once every
     * screen it opened has been destroyed. Off by default.
     */
    fun hideClosedRecents(context: Context): Boolean = sp(context).getBoolean(KEY_HIDE_CLOSED_RECENTS, false)
    fun setHideClosedRecents(context: Context, on: Boolean) =
        sp(context).edit { putBoolean(KEY_HIDE_CLOSED_RECENTS, on) }

    /** Packages the user never wants in the recent-apps ring. */
    fun hiddenRecents(context: Context): Set<String> =
        sp(context).getStringSet(KEY_HIDDEN_RECENTS, emptySet()).orEmpty()

    fun toggleHiddenRecent(context: Context, pkg: String): Set<String> {
        val next = hiddenRecents(context).toMutableSet().apply { if (!remove(pkg)) add(pkg) }
        sp(context).edit { putStringSet(KEY_HIDDEN_RECENTS, next) }
        return next
    }

    /** Hide the bubble while another app is full screen (games, video, OTT). On by default. */
    fun hideInFullscreen(context: Context): Boolean = sp(context).getBoolean(KEY_HIDE_FULLSCREEN, true)
    fun setHideInFullscreen(context: Context, on: Boolean) = sp(context).edit { putBoolean(KEY_HIDE_FULLSCREEN, on) }

    /** Resting opacity of the bubble, 0.3 to 1.0. The menu and the held bubble stay fully opaque. */
    fun bubbleOpacity(context: Context): Float =
        sp(context).getFloat(KEY_BUBBLE_OPACITY, 0.8f).coerceIn(0.3f, 1f)

    fun setBubbleOpacity(context: Context, value: Float) =
        sp(context).edit { putFloat(KEY_BUBBLE_OPACITY, value.coerceIn(0.3f, 1f)) }

    /** Resting bubble tucks half into the screen edge and slides out when touched. Off by default. */
    fun tuckBubble(context: Context): Boolean = sp(context).getBoolean(KEY_TUCK_BUBBLE, false)
    fun setTuckBubble(context: Context, on: Boolean) = sp(context).edit { putBoolean(KEY_TUCK_BUBBLE, on) }

    fun bubbleSize(context: Context): BubbleSize =
        sp(context).getString(KEY_BUBBLE_SIZE, null)
            ?.let { runCatching { BubbleSize.valueOf(it) }.getOrNull() }
            ?: BubbleSize.MEDIUM

    fun setBubbleSize(context: Context, size: BubbleSize) =
        sp(context).edit { putString(KEY_BUBBLE_SIZE, size.name) }

    /** Size of the dial: standard, or compact for one-handed use. */
    fun dialSize(context: Context): DialSize =
        sp(context).getString(KEY_DIAL_SIZE, null)
            ?.let { runCatching { DialSize.valueOf(it) }.getOrNull() }
            ?: DialSize.STANDARD

    fun setDialSize(context: Context, size: DialSize) =
        sp(context).edit { putString(KEY_DIAL_SIZE, size.name) }

    fun bubblePalette(context: Context): BubblePalette =
        sp(context).getString(KEY_BUBBLE_PALETTE, null)
            ?.let { runCatching { BubblePalette.valueOf(it) }.getOrNull() }
            ?.takeIf { it in BubblePalette.available() }
            ?: BubblePalette.MIDNIGHT

    fun setBubblePalette(context: Context, palette: BubblePalette) =
        sp(context).edit { putString(KEY_BUBBLE_PALETTE, palette.name) }

    fun bubbleCharacter(context: Context): BubbleCharacter =
        sp(context).getString(KEY_BUBBLE_CHARACTER, null)
            ?.let { runCatching { BubbleCharacter.valueOf(it) }.getOrNull() }
            ?: BubbleCharacter.CLASSIC

    fun setBubbleCharacter(context: Context, character: BubbleCharacter) =
        sp(context).edit { putString(KEY_BUBBLE_CHARACTER, character.name) }

    /** Blinks and idle moves for characters. Touch reactions always play. */
    fun bubbleAnimations(context: Context): Boolean = sp(context).getBoolean(KEY_BUBBLE_ANIMATIONS, true)
    fun setBubbleAnimations(context: Context, on: Boolean) = sp(context).edit { putBoolean(KEY_BUBBLE_ANIMATIONS, on) }

    /** What the character wears; falls back to nothing if not unlocked (yet). */
    fun bubbleAccessory(context: Context): Accessory =
        sp(context).getString(KEY_BUBBLE_ACCESSORY, null)
            ?.let { runCatching { Accessory.valueOf(it) }.getOrNull() }
            ?.takeIf { switchCount(context) >= it.unlockAt }
            ?: Accessory.NONE

    fun setBubbleAccessory(context: Context, accessory: Accessory) =
        sp(context).edit { putString(KEY_BUBBLE_ACCESSORY, accessory.name) }

    /** App switches made with Halo. Only a number, kept on the phone, for unlocking accessories. */
    fun switchCount(context: Context): Int = sp(context).getInt(KEY_SWITCH_COUNT, 0)
    fun addSwitch(context: Context) = sp(context).edit { putInt(KEY_SWITCH_COUNT, switchCount(context) + 1) }

    /** The gesture tutorial was finished or dismissed; hides its card on the home screen. */
    fun tutorialDone(context: Context): Boolean = sp(context).getBoolean(KEY_TUTORIAL_DONE, false)
    fun setTutorialDone(context: Context) = sp(context).edit { putBoolean(KEY_TUTORIAL_DONE, true) }

    /** Bumped when a new avatar photo is saved, so the bubble reloads it. */
    fun bumpAvatarVersion(context: Context) =
        sp(context).edit { putLong(KEY_AVATAR_VERSION, System.currentTimeMillis()) }

    fun dialTheme(context: Context): DialTheme =
        sp(context).getString(KEY_DIAL_THEME, null)
            ?.let { runCatching { DialTheme.valueOf(it) }.getOrNull() }
            ?.takeIf { it != DialTheme.SYSTEM || SystemDial.supported }
            // Untouched: follow the phone's own colours where it has them.
            ?: if (SystemDial.supported) DialTheme.SYSTEM else DialTheme.CLASSIC

    fun setDialTheme(context: Context, theme: DialTheme) = sp(context).edit { putString(KEY_DIAL_THEME, theme.name) }

    fun iconShape(context: Context): IconShape =
        sp(context).getString(KEY_ICON_SHAPE, null)
            ?.let { runCatching { IconShape.valueOf(it) }.getOrNull() }
            ?: IconShape.SYSTEM

    fun setIconShape(context: Context, shape: IconShape) {
        sp(context).edit { putString(KEY_ICON_SHAPE, shape.name) }
        IconShapes.changed()
    }

    /** Single-colour icons in wallpaper colours, like the launcher's themed icons (Android 13+). */
    fun themedIcons(context: Context): Boolean = sp(context).getBoolean(KEY_THEMED_ICONS, false)
    fun setThemedIcons(context: Context, on: Boolean) {
        sp(context).edit { putBoolean(KEY_THEMED_ICONS, on) }
        IconShapes.changed()
    }

    /** Characters sleep at night, sweat on low battery, show a bolt while charging, hop for notifications. */
    fun bubbleReactions(context: Context): Boolean = sp(context).getBoolean(KEY_BUBBLE_REACTIONS, true)
    fun setBubbleReactions(context: Context, on: Boolean) = sp(context).edit { putBoolean(KEY_BUBBLE_REACTIONS, on) }

    /** Packages where the bubble hides itself while they're on screen. */
    fun hideInApps(context: Context): Set<String> =
        sp(context).getStringSet(KEY_HIDE_IN_APPS, emptySet()).orEmpty()

    fun toggleHideInApp(context: Context, pkg: String): Set<String> {
        val next = hideInApps(context).toMutableSet().apply { if (!remove(pkg)) add(pkg) }
        sp(context).edit { putStringSet(KEY_HIDE_IN_APPS, next) }
        return next
    }

    /** Open apps from the dial in a floating window (a system bubble) instead of full screen. */
    fun floatingWindows(context: Context): Boolean = sp(context).getBoolean(KEY_FLOATING_WINDOWS, false)
    fun setFloatingWindows(context: Context, on: Boolean) = sp(context).edit { putBoolean(KEY_FLOATING_WINDOWS, on) }

    /** Dial (half-rings) or sidebar (edge panels). */
    fun menuStyle(context: Context): MenuStyle =
        sp(context).getString(KEY_MENU_STYLE, null)
            ?.let { runCatching { MenuStyle.valueOf(it) }.getOrNull() }
            ?: MenuStyle.DIAL

    fun setMenuStyle(context: Context, style: MenuStyle) =
        sp(context).edit { putString(KEY_MENU_STYLE, style.name) }

    /** Bubble or edge handle. */
    fun trigger(context: Context): TriggerStyle =
        sp(context).getString(KEY_TRIGGER, null)
            ?.let { runCatching { TriggerStyle.valueOf(it) }.getOrNull() }
            ?: TriggerStyle.BUBBLE

    fun setTrigger(context: Context, style: TriggerStyle) =
        sp(context).edit { putString(KEY_TRIGGER, style.name) }

    /** Sidebar height on screen: 0 = top, 1 = bottom of the free space, same in any orientation. */
    fun sidebarOffset(context: Context): Float = sp(context).getFloat(KEY_SIDEBAR_OFFSET, 0.5f)
    fun setSidebarOffset(context: Context, value: Float) =
        sp(context).edit { putFloat(KEY_SIDEBAR_OFFSET, value.coerceIn(0f, 1f)) }

    /** Pixel (Material 3, phone colours) or Halo (menu theme) look for the sidebar. */
    fun sidebarStyle(context: Context): SidebarStyle =
        sp(context).getString(KEY_SIDEBAR_STYLE, null)
            ?.let { runCatching { SidebarStyle.valueOf(it) }.getOrNull() }
            ?: SidebarStyle.PIXEL
    fun setSidebarStyle(context: Context, style: SidebarStyle) =
        sp(context).edit { putString(KEY_SIDEBAR_STYLE, style.name) }

    /** Size of the sidebar's icons and panels, 1 = standard. */
    fun sidebarScale(context: Context): Float =
        sp(context).getFloat(KEY_SIDEBAR_SCALE, 1f).coerceIn(MIN_SIDEBAR_SCALE, MAX_SIDEBAR_SCALE)
    fun setSidebarScale(context: Context, value: Float) =
        sp(context).edit { putFloat(KEY_SIDEBAR_SCALE, value.coerceIn(MIN_SIDEBAR_SCALE, MAX_SIDEBAR_SCALE)) }

    /** App rows a sidebar column shows before it scrolls. */
    fun sidebarRows(context: Context): Int =
        sp(context).getInt(KEY_SIDEBAR_ROWS, 6).coerceIn(MIN_SIDEBAR_ROWS, MAX_SIDEBAR_ROWS)
    fun setSidebarRows(context: Context, rows: Int) =
        sp(context).edit { putInt(KEY_SIDEBAR_ROWS, rows.coerceIn(MIN_SIDEBAR_ROWS, MAX_SIDEBAR_ROWS)) }

    /** The menu opens as the sidebar: from the edge handle, or with the Sidebar menu style. */
    fun usesSidebar(context: Context): Boolean =
        trigger(context) == TriggerStyle.HANDLE || menuStyle(context) == MenuStyle.SIDEBAR

    /** How many favourites can be picked: six for the dial, more for the scrolling sidebar. */
    fun maxFavorites(context: Context): Int =
        if (usesSidebar(context)) MAX_SIDEBAR_FAVORITES else MAX_FAVORITES

    /** Edge handle height on screen: 0 = top, 1 = bottom of the free space, any orientation. */
    /** Length of the edge handle's line in dp; the swipe area is just a little longer. */
    fun handleLength(context: Context): Float =
        sp(context).getFloat(KEY_HANDLE_LEN, 72f).coerceIn(MIN_HANDLE_LEN, MAX_HANDLE_LEN)
    fun setHandleLength(context: Context, value: Float) =
        sp(context).edit { putFloat(KEY_HANDLE_LEN, value.coerceIn(MIN_HANDLE_LEN, MAX_HANDLE_LEN)) }

    fun handlePosition(context: Context): Float = sp(context).getFloat(KEY_HANDLE_POS, 0.4f)
    fun setHandlePosition(context: Context, value: Float) =
        sp(context).edit { putFloat(KEY_HANDLE_POS, value.coerceIn(0f, 1f)) }

    /** Show dots for apps with notifications. Off by default: it needs Notification access. */
    fun notificationDots(context: Context): Boolean = sp(context).getBoolean(KEY_NOTIFICATION_DOTS, false)
    fun setNotificationDots(context: Context, on: Boolean) = sp(context).edit { putBoolean(KEY_NOTIFICATION_DOTS, on) }

    fun registerListener(context: Context, listener: SharedPreferences.OnSharedPreferenceChangeListener) =
        sp(context).registerOnSharedPreferenceChangeListener(listener)

    fun unregisterListener(context: Context, listener: SharedPreferences.OnSharedPreferenceChangeListener) =
        sp(context).unregisterOnSharedPreferenceChangeListener(listener)

    fun bubbleOnRight(context: Context): Boolean = sp(context).getBoolean(KEY_BUBBLE_RIGHT, true)
    /** Moves the resting bubble to the other edge; a running bubble slides across. */
    fun setBubbleOnRight(context: Context, onRight: Boolean) = sp(context).edit { putBoolean(KEY_BUBBLE_RIGHT, onRight) }
    fun bubbleY(context: Context, default: Int): Int = sp(context).getInt(KEY_BUBBLE_Y, default)

    fun saveBubble(context: Context, onRight: Boolean, y: Int) = sp(context).edit {
        putBoolean(KEY_BUBBLE_RIGHT, onRight)
        putInt(KEY_BUBBLE_Y, y)
    }

    /** A second bubble on the opposite edge, for tablets and big screens. Off by default. */
    fun dualBubble(context: Context): Boolean = sp(context).getBoolean(KEY_DUAL_BUBBLE, false)
    fun setDualBubble(context: Context, on: Boolean) = sp(context).edit { putBoolean(KEY_DUAL_BUBBLE, on) }

    /** Show the second bubble only on wide screens (tablets, unfolded foldables). Off by default. */
    fun dualBubbleWideOnly(context: Context): Boolean = sp(context).getBoolean(KEY_DUAL_BUBBLE_WIDE_ONLY, false)
    fun setDualBubbleWideOnly(context: Context, on: Boolean) =
        sp(context).edit { putBoolean(KEY_DUAL_BUBBLE_WIDE_ONLY, on) }

    /** Height of the second bubble; its side is always opposite the first bubble's. */
    fun secondBubbleY(context: Context, default: Int): Int = sp(context).getInt(KEY_SECOND_BUBBLE_Y, default)
    fun saveSecondBubbleY(context: Context, y: Int) = sp(context).edit { putInt(KEY_SECOND_BUBBLE_Y, y) }

    fun tapAction(context: Context): TapAction =
        sp(context).getString(KEY_TAP_ACTION, null)
            ?.let { runCatching { TapAction.valueOf(it) }.getOrNull() }
            ?: TapAction.PREVIOUS_APP

    fun setTapAction(context: Context, action: TapAction) =
        sp(context).edit { putString(KEY_TAP_ACTION, action.name) }

    /** Defaults to the app before last, so tap and double tap reach your two latest apps. */
    fun doubleTapAction(context: Context): TapAction =
        sp(context).getString(KEY_DOUBLE_TAP_ACTION, null)
            ?.let { runCatching { TapAction.valueOf(it) }.getOrNull() }
            ?: TapAction.SECOND_APP

    fun setDoubleTapAction(context: Context, action: TapAction) =
        sp(context).edit { putString(KEY_DOUBLE_TAP_ACTION, action.name) }

    /** The app (or quick action) key opened by tap / double tap when set to "Open an app". */
    fun tapApp(context: Context): String? = sp(context).getString(KEY_TAP_APP, null)
    fun setTapApp(context: Context, key: String) = sp(context).edit { putString(KEY_TAP_APP, key) }
    fun doubleTapApp(context: Context): String? = sp(context).getString(KEY_DOUBLE_TAP_APP, null)
    fun setDoubleTapApp(context: Context, key: String) = sp(context).edit { putString(KEY_DOUBLE_TAP_APP, key) }

    fun holdDelay(context: Context): HoldDelay =
        sp(context).getString(KEY_HOLD_DELAY, null)
            ?.let { runCatching { HoldDelay.valueOf(it) }.getOrNull() }
            ?: HoldDelay.MEDIUM

    fun setHoldDelay(context: Context, delay: HoldDelay) =
        sp(context).edit { putString(KEY_HOLD_DELAY, delay.name) }

    fun haptics(context: Context): Boolean = sp(context).getBoolean(KEY_HAPTICS, true)

    /** Brightness and volume sliders around the dial; both on by default. */
    fun brightnessSlider(context: Context): Boolean = sp(context).getBoolean(KEY_BRIGHTNESS_SLIDER, true)
    fun setBrightnessSlider(context: Context, on: Boolean) = sp(context).edit { putBoolean(KEY_BRIGHTNESS_SLIDER, on) }
    fun volumeSlider(context: Context): Boolean = sp(context).getBoolean(KEY_VOLUME_SLIDER, true)
    fun setVolumeSlider(context: Context, on: Boolean) = sp(context).edit { putBoolean(KEY_VOLUME_SLIDER, on) }
    /** Volume on the dial's upper half and brightness on the lower; off by default. */
    fun volumeOnTop(context: Context): Boolean = sp(context).getBoolean(KEY_VOLUME_ON_TOP, false)
    fun setVolumeOnTop(context: Context, on: Boolean) = sp(context).edit { putBoolean(KEY_VOLUME_ON_TOP, on) }
    fun setHaptics(context: Context, on: Boolean) = sp(context).edit { putBoolean(KEY_HAPTICS, on) }

    fun enabled(context: Context): Boolean = sp(context).getBoolean(KEY_ENABLED, false)
    fun setEnabled(context: Context, enabled: Boolean) = sp(context).edit { putBoolean(KEY_ENABLED, enabled) }

    /** Wall-clock time (ms) the bubble stays hidden until, after a snooze from the dial; 0 when not snoozed. */
    fun snoozedUntil(context: Context): Long = sp(context).getLong(KEY_SNOOZED_UNTIL, 0L)
    fun setSnoozedUntil(context: Context, until: Long) = sp(context).edit { putLong(KEY_SNOOZED_UNTIL, until) }
    fun clearSnooze(context: Context) = sp(context).edit { remove(KEY_SNOOZED_UNTIL) }
}
