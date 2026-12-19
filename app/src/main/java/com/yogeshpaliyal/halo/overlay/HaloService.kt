package com.yogeshpaliyal.halo.overlay

import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Point
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.text.format.DateFormat
import android.view.animation.DecelerateInterpolator
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.yogeshpaliyal.halo.R
import com.yogeshpaliyal.halo.data.AppEntry
import com.yogeshpaliyal.halo.data.MenuStyle
import com.yogeshpaliyal.halo.data.SidebarStyle
import com.yogeshpaliyal.halo.data.TriggerStyle
import com.yogeshpaliyal.halo.data.AppRepository
import com.yogeshpaliyal.halo.data.Folders
import com.yogeshpaliyal.halo.data.Permissions
import com.yogeshpaliyal.halo.data.Prefs
import com.yogeshpaliyal.halo.data.TapAction
import com.yogeshpaliyal.halo.ui.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Date

/** Foreground service that owns the bubble window and, during a long-press, the menu window. */
class HaloService : Service() {

    private lateinit var wm: WindowManager
    private lateinit var repo: AppRepository
    /** The bubbles on screen: the first one, plus the optional second one on the other edge. */
    private val docks = mutableListOf<Dock>()
    private var menu: MenuOverlay? = null
    /** The bubble whose dial is open. */
    private var menuOwner: Dock? = null
    /** The edge handle, used instead of the bubble when the trigger setting says so. */
    private var handle: EdgeHandle? = null


    /** Bubble width and height in px, from the size setting (shared by both bubbles). */
    private var bubbleSize = 0

    // The window is a bit larger than the bubble itself, so its animations have room.
    private fun sizePx() = (Prefs.bubbleSize(this).dp / BubbleView.ART_SCALE * resources.displayMetrics.density).toInt()

    override fun onBind(intent: Intent?): IBinder? = null

    // Menus and notifications in the app's own language (before Android 13 it isn't automatic).
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(com.yogeshpaliyal.halo.data.Languages.wrap(newBase))
    }

    override fun onCreate() {
        super.onCreate()
        startAsForeground()
        if (!Permissions.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        wm = getSystemService(WindowManager::class.java)
        repo = AppRepository(this)
        Prefs.registerListener(this, prefListener)
        NotificationBadges.addListener(badgeListener)
        ContextCompat.registerReceiver(
            this,
            screenOnReceiver,
            IntentFilter(Intent.ACTION_SCREEN_ON),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        // Adds the bubble, unless a snooze from before a restart is still running.
        applySnooze()
        updateAppWatch()
        updateBubbleBadge()
        _running.value = true
        HaloTileService.requestUpdate(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Prefs.setEnabled(this, false)
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_WAKE) Prefs.clearSnooze(this)
        // Started again from AudioAccessActivity: every start via startForegroundService must
        // be answered with startForeground, and this one also carries "while in use" access.
        if (intent?.action == ACTION_AUDIO_ACCESS) startAsForeground()
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // New wallpaper colours (Material You), language or dark mode.
        docks.forEach { it.view?.refreshStyle() }
        // Rotation or fold/unfold: put the handle back on its edge of the new screen.
        handle?.let {
            removeMenu(animate = false)
            it.readd()
        }
        // Rotation or fold/unfold: re-dock to the same side of the new screen size.
        if (docks.isNotEmpty()) {
            val homes = docks.map { dock -> (dock.restY ?: dock.params.y).also { dock.restY = null } }
            removeMenu(animate = false)
            docks.zip(homes).forEach { (dock, y) -> dock.redock(y) }
            // Folding or unfolding can change whether the second bubble belongs on this screen.
            updateSecondBubble()
        }
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        Prefs.unregisterListener(this, prefListener)
        NotificationBadges.removeListener(badgeListener)
        runCatching { unregisterReceiver(screenOnReceiver) }
        detector?.let { runCatching { wm.removeView(it) } }
        detector = null
        removeMenu(animate = false)
        docks.forEach { it.remove() }
        docks.clear()
        handle?.remove()
        handle = null
        _running.value = false
        HaloTileService.requestUpdate(this)
        super.onDestroy()
    }

    // --- full screen ----------------------------------------------------------------------

    private val main = Handler(Looper.getMainLooper())
    private var detector: View? = null
    private var fullscreen = false
    private var hiddenNow = false
    private val applyRunnable = Runnable { applyVisibility() }
    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when (key) {
            Prefs.KEY_HIDE_FULLSCREEN -> applyVisibility()
            Prefs.KEY_SNOOZED_UNTIL -> applySnooze()
            Prefs.KEY_BUBBLE_OPACITY -> docks.forEach { it.view?.refreshOpacity() }
            Prefs.KEY_BUBBLE_SIZE -> resizeBubble()
            Prefs.KEY_TUCK_BUBBLE -> applyTuckSetting()
            Prefs.KEY_BUBBLE_RIGHT -> {
                applySideSetting()
                handle?.readd()
            }
            Prefs.KEY_HANDLE_POS -> handle?.applyPosition()
            Prefs.KEY_HANDLE_LEN -> handle?.readd()
            Prefs.KEY_TRIGGER -> {
                // Swap the bubble for the handle (or back): rebuild the windows.
                if (docks.isNotEmpty() || handle != null) {
                    removeWindows()
                    addWindows()
                    applyVisibility()
                }
            }
            Prefs.KEY_BUBBLE_PALETTE, Prefs.KEY_BUBBLE_CHARACTER, Prefs.KEY_BUBBLE_ANIMATIONS,
            Prefs.KEY_BUBBLE_REACTIONS, Prefs.KEY_AVATAR_VERSION, Prefs.KEY_BUBBLE_ACCESSORY ->
                docks.forEach { it.view?.refreshStyle() }
            Prefs.KEY_DUAL_BUBBLE, Prefs.KEY_DUAL_BUBBLE_WIDE_ONLY -> updateSecondBubble()
            Prefs.KEY_HIDE_IN_APPS -> updateAppWatch()
            Prefs.KEY_NOTIFICATION_DOTS, Prefs.KEY_FAVORITES, Prefs.KEY_FOLDERS -> updateBubbleBadge()
        }
    }

    private val badgeListener: () -> Unit = { main.post { updateBubbleBadge() } }

    /** Dot on the bubble when any favourite has notifications waiting. */
    private fun updateBubbleBadge() {
        val on = Prefs.notificationDots(this) &&
            Folders.expand(this, Prefs.favorites(this)).any { it in NotificationBadges.keys }
        docks.forEach { it.view?.badge = on }
    }

    /**
     * Games, video and OTT apps hide the status bar when they go full screen. We can't see which
     * app is open (that would need Accessibility), but a 1px, invisible, non-touchable overlay is
     * told whenever the status bar hides or shows, which is exactly the signal we need.
     */
    private fun addFullscreenDetector() {
        val view = View(this)
        val params = WindowManager.LayoutParams(
            1,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSPARENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) fitInsetsTypes = 0
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            view.setOnApplyWindowInsetsListener { _, insets ->
                onFullscreenChanged(!insets.isVisible(WindowInsets.Type.statusBars()))
                insets
            }
        } else {
            @Suppress("DEPRECATION")
            view.setOnSystemUiVisibilityChangeListener { visibility ->
                onFullscreenChanged(visibility and View.SYSTEM_UI_FLAG_FULLSCREEN != 0)
            }
        }
        runCatching { wm.addView(view, params) }.onSuccess { detector = view }
    }

    private fun onFullscreenChanged(isFullscreen: Boolean) {
        fullscreen = isFullscreen
        main.removeCallbacks(applyRunnable)
        // Hide straight away; come back after a short pause so swiping the bars into view
        // for a moment in a game doesn't make the bubble flash.
        if (isFullscreen) applyVisibility() else main.postDelayed(applyRunnable, 600)
    }

    // --- hide in chosen apps ----------------------------------------------------------------

    private var foregroundPkg: String? = null
    private var lastEventCheck = 0L
    private val appWatch = object : Runnable {
        override fun run() {
            checkForegroundApp()
            main.postDelayed(this, APP_WATCH_MS)
        }
    }

    /**
     * Watches which app is on screen, but only while the user has picked apps to hide in.
     * Reads only new usage events since the last check (about once a second, screen on only),
     * so the cost stays small.
     */
    private fun updateAppWatch() {
        main.removeCallbacks(appWatch)
        val active = Prefs.hideInApps(this).isNotEmpty() && Permissions.hasUsageAccess(this)
        if (active) {
            lastEventCheck = System.currentTimeMillis() - 60_000
            main.post(appWatch)
        } else {
            foregroundPkg = null
        }
        applyVisibility()
    }

    private fun checkForegroundApp() {
        if (getSystemService(PowerManager::class.java)?.isInteractive == false) return
        val usm = getSystemService(UsageStatsManager::class.java) ?: return
        val now = System.currentTimeMillis()
        val events = runCatching { usm.queryEvents(lastEventCheck, now) }.getOrNull() ?: return
        lastEventCheck = now
        val e = UsageEvents.Event()
        var latest: String? = null
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            @Suppress("DEPRECATION") // Same value as ACTIVITY_RESUMED (API 29+).
            if (e.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) latest = e.packageName
        }
        if (latest != null && latest != foregroundPkg) {
            foregroundPkg = latest
            applyVisibility()
        }
    }

    // --- snooze ---------------------------------------------------------------------------

    private val snoozeEnd = Runnable { applySnooze() }

    /**
     * Handler delays stop counting while the phone sleeps, so a long snooze is also checked
     * again each time the screen comes on.
     */
    private val screenOnReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = applySnooze()
    }

    private fun snoozed(): Boolean = Prefs.snoozedUntil(this) > System.currentTimeMillis()

    /** Picked on the dial's snooze button: hide the bubble for a while, or turn it off. */
    private fun snooze(choice: SnoozeChoice) {
        if (choice == SnoozeChoice.OFF) {
            Toast.makeText(this, R.string.snooze_off_toast, Toast.LENGTH_LONG).show()
            stop(this)
            return
        }
        val until = System.currentTimeMillis() + choice.minutes * 60_000L
        Prefs.setSnoozedUntil(this, until)
        Toast.makeText(this, getString(R.string.snooze_toast, formatTime(until)), Toast.LENGTH_SHORT).show()
    }

    /**
     * Removes the bubble (and the full-screen detector) from the screen for the saved snooze,
     * adds them back once it's over, and wakes up when it ends.
     */
    private fun applySnooze() {
        main.removeCallbacks(snoozeEnd)
        val until = Prefs.snoozedUntil(this)
        val left = until - System.currentTimeMillis()
        when {
            left > 0 -> main.postDelayed(snoozeEnd, left)
            // Over: forget it (this calls back in here once more, with nothing saved).
            until != 0L -> {
                Prefs.clearSnooze(this)
                return
            }
        }
        if (left > 0) removeWindows() else addWindows()
        applyVisibility()
        updateNotification()
    }

    /** Puts the bubble and the full-screen detector on screen, if they aren't already. */
    private fun addWindows() {
        if (docks.isNotEmpty() || handle != null) return
        hiddenNow = false
        bubbleSize = sizePx()
        if (Prefs.trigger(this) == TriggerStyle.HANDLE) {
            handle = EdgeHandle().also { it.add() }
        } else {
            docks += Dock(second = false).also { it.add() }
            updateSecondBubble()
        }
        if (detector == null) addFullscreenDetector()
        updateBubbleBadge()
    }

    /** Takes the bubble and its helper windows off the screen entirely while snoozed. */
    private fun removeWindows() {
        if (docks.isEmpty() && handle == null && detector == null) return
        // The dial is usually already closing; let that animation finish on its own.
        if (menu != null) removeMenu()
        main.removeCallbacks(applyRunnable)
        detector?.let { runCatching { wm.removeView(it) } }
        detector = null
        docks.forEach { it.remove() }
        docks.clear()
        handle?.remove()
        handle = null
        fullscreen = false
        hiddenNow = false
    }

    private fun formatTime(millis: Long): String = DateFormat.getTimeFormat(this).format(Date(millis))

    /** Hidden while another app is full screen (if enabled) or while a chosen app is open. */
    private fun applyVisibility() {
        val inHiddenApp = foregroundPkg?.let { it in Prefs.hideInApps(this) } == true
        val hide = (fullscreen && Prefs.hideInFullscreen(this)) || inHiddenApp
        if (hide == hiddenNow) return
        hiddenNow = hide
        if (docks.isEmpty() && handle == null) return
        if (hide) removeMenu()
        docks.forEach { it.setHidden(hide) }
        handle?.setHidden(hide)
    }

    // --- windows --------------------------------------------------------------------------

    private fun overlayParams(width: Int, height: Int, extraFlags: Int) = WindowManager.LayoutParams(
        width,
        height,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            extraFlags,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    /** Applies a new size setting: keep each bubble's centre, then re-dock it. */
    private fun resizeBubble() {
        if (docks.isEmpty()) return
        removeMenu(animate = false)
        val oldSize = bubbleSize
        bubbleSize = sizePx()
        docks.forEach { it.resize(oldSize) }
    }

    /** True when the settings ask for a second bubble on this screen. */
    private fun wantSecondBubble(): Boolean =
        Prefs.dualBubble(this) &&
            (!Prefs.dualBubbleWideOnly(this) || resources.configuration.smallestScreenWidthDp >= WIDE_SCREEN_DP)

    /** Adds or removes the second bubble to match the settings and the current screen. */
    private fun updateSecondBubble() {
        if (docks.isEmpty()) return
        val second = docks.getOrNull(1)
        val want = wantSecondBubble()
        if (want && second == null) {
            val dock = Dock(second = true)
            docks += dock
            dock.add()
            updateBubbleBadge()
        } else if (!want && second != null) {
            if (menuOwner === second) removeMenu(animate = false)
            second.remove()
            docks.remove(second)
        }
    }

    /**
     * @param tapMode true when opened by a tap: the menu window then takes touches itself
     * and waits for the user to tap an app (or anywhere else to close).
     */
    private fun showMenu(owner: Dock, tapMode: Boolean = false) {
        removeMenu(animate = false)
        // Empty folders (all their apps uninstalled) are left out of the dial.
        val favorites = repo.favorites().filter { !it.isFolder || it.children.isNotEmpty() }
        val recents = if (Prefs.showRecents(this)) {
            repo.recents(Prefs.recentCount(this), excludeKeys = favorites.mapTo(HashSet()) { it.key }, forRing = true)
        } else {
            emptyList()
        }

        // Floating windows on: the menu gets a button that closes them all.
        val floatingOn = Prefs.floatingWindows(this) && FloatingWindows.supported
        val floatingOpen = if (floatingOn) FloatingWindows.openCount(this) else 0
        val view: MenuOverlay = if (Prefs.menuStyle(this) == MenuStyle.SIDEBAR) {
            buildSidebar(owner, favorites, recents, floatingOn, floatingOpen)
        } else {
            buildDial(owner, favorites, recents, floatingOn, floatingOpen)
        }
        addMenuWindow(view, tapMode, owner)
    }

    /** The edge handle's sidebar, sliding in next to the handle. */
    private fun showHandleMenu(h: EdgeHandle, tapMode: Boolean) {
        removeMenu(animate = false)
        val favorites = repo.favorites().filter { !it.isFolder || it.children.isNotEmpty() }
        val recents = if (Prefs.showRecents(this)) {
            repo.recents(Prefs.recentCount(this), excludeKeys = favorites.mapTo(HashSet()) { it.key }, forRing = true)
        } else {
            emptyList()
        }
        val floatingOn = Prefs.floatingWindows(this) && FloatingWindows.supported
        val (top, bottom) = safeInsets()
        val view = SidebarMenuView(
            context = this,
            anchorScreenY = h.centerY(),
            onRightEdge = h.onRight,
            edgeGap = HANDLE_GAP_DP * resources.displayMetrics.density,
            favorites = favorites,
            recents = recents,
            badged = if (Prefs.notificationDots(this)) NotificationBadges.keys else emptySet(),
            topInset = top,
            bottomInset = bottom,
            showCloseFloating = floatingOn,
            floatingOpen = if (floatingOn) FloatingWindows.openCount(this) else 0,
            offset = Prefs.sidebarOffset(this),
            maxRows = Prefs.sidebarRows(this),
            scale = Prefs.sidebarScale(this),
            pixel = Prefs.sidebarStyle(this) == SidebarStyle.PIXEL,
        )
        addMenuWindow(view, tapMode, owner = null)
    }

    /** Puts a built menu on screen, full size, above everything. */
    private fun addMenuWindow(view: MenuOverlay, tapMode: Boolean, owner: Dock?) {
        // Exact display size instead of MATCH_PARENT: an overlay sized MATCH_PARENT stops at the
        // navigation bar, which left an undimmed strip at the bottom.
        val full = screenSize()
        val menuParams = overlayParams(
            full.x,
            full.y,
            if (tapMode) {
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
            } else {
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
            },
        )
        menuParams.x = 0
        menuParams.y = 0
        // Glass theme: blur whatever is behind the dial, on phones that support it.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            DialColors.of(Prefs.dialTheme(this), Prefs.bubblePalette(this)).blur &&
            wm.isCrossWindowBlurEnabled
        ) {
            menuParams.flags = menuParams.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            menuParams.blurBehindRadius = (24 * resources.displayMetrics.density).toInt()
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Don't let the system shrink the window to avoid the status and navigation bars.
            menuParams.setFitInsetsTypes(0)
            menuParams.setFitInsetsSides(0)
            menuParams.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        // Brightness slider used before "Modify system settings" is allowed: take them there.
        view.onBrightnessLocked = {
            removeMenu()
            runCatching { startActivity(SystemControls.writeSettingsIntent(this)) }
        }
        // Volume change ignored: Halo was restarted in the background without audio access.
        view.onVolumeBlocked = { index -> AudioAccessActivity.open(this, index) }
        if (tapMode) armTapMode(view)
        wm.addView(view, menuParams)
        menu = view
        menuOwner = owner
        view.show()
    }

    /** The half-ring dial, centred on the bubble (which slides to fit it on screen). */
    private fun buildDial(
        owner: Dock,
        favorites: List<AppEntry>,
        recents: List<AppEntry>,
        floatingOn: Boolean,
        floatingOpen: Int,
    ): RadialMenuView {
        // Near the top or bottom the dial can't be centred on the bubble without spilling
        // off screen, so centre it where it fits and slide the bubble there while it's open.
        val showBrightness = Prefs.brightnessSlider(this)
        val showVolume = Prefs.volumeSlider(this)
        val fullHalf = RadialMenuView.halfExtentPx(
            this,
            favorites.isNotEmpty(),
            recents.isNotEmpty() || favorites.any { it.isFolder },
            hasSliders = showBrightness || showVolume,
        )
        val screen = screenSize()
        val screenH = screen.y
        val (top, bottom) = safeInsets()
        // Compact dial (Settings), and shrink further whenever the dial wouldn't fit between the
        // system bars or across the screen, e.g. in landscape, so no icon is ever cut off.
        val fit = if (fullHalf > 0f) {
            minOf((screenH - top - bottom) / (2f * fullHalf), (screen.x - bubbleSize / 2f) / fullHalf)
        } else {
            1f
        }
        val scale = minOf(Prefs.dialSize(this).scale, fit).coerceIn(MIN_DIAL_SCALE, 1f)
        val half = fullHalf * scale
        val params = owner.params
        val bubbleCenter = params.y + bubbleSize / 2f
        val lo = top + half
        val hi = screenH - bottom - half
        val centerY = if (lo <= hi) bubbleCenter.coerceIn(lo, hi) else (top + screenH - bottom) / 2f
        if (kotlin.math.abs(centerY - bubbleCenter) > 1f) {
            owner.restY = params.y
        }
        // A tucked bubble is already sliding out from the touch; make sure it ends fully out
        // (and at the dial's centre) even if the move above would cancel that slide.
        if (kotlin.math.abs(centerY - bubbleCenter) > 1f || params.x != dockedX(owner.onRight)) {
            owner.moveBubble(dockedX(owner.onRight), (centerY - bubbleSize / 2f).toInt(), animate = true)
        }

        return RadialMenuView(
            context = this,
            anchorScreenX = (dockedX(owner.onRight) + bubbleSize / 2).toFloat(),
            anchorScreenY = centerY,
            onRightEdge = owner.onRight,
            favorites = favorites,
            recents = recents,
            badged = if (Prefs.notificationDots(this)) NotificationBadges.keys else emptySet(),
            showBrightness = showBrightness,
            showVolume = showVolume,
            volumeOnTop = Prefs.volumeOnTop(this),
            bottomInset = bottom,
            scale = scale,
            showCloseFloating = floatingOn,
            floatingOpen = floatingOpen,
        )
    }

    /** Edge panels next to the bubble; the bubble stays where it is, fully out from the edge. */
    private fun buildSidebar(
        owner: Dock,
        favorites: List<AppEntry>,
        recents: List<AppEntry>,
        floatingOn: Boolean,
        floatingOpen: Int,
    ): SidebarMenuView {
        val (top, bottom) = safeInsets()
        val params = owner.params
        if (params.x != dockedX(owner.onRight)) {
            owner.moveBubble(dockedX(owner.onRight), params.y, animate = true)
        }
        return SidebarMenuView(
            context = this,
            anchorScreenY = params.y + bubbleSize / 2f,
            onRightEdge = owner.onRight,
            edgeGap = bubbleSize.toFloat(),
            favorites = favorites,
            recents = recents,
            badged = if (Prefs.notificationDots(this)) NotificationBadges.keys else emptySet(),
            topInset = top,
            bottomInset = bottom,
            showCloseFloating = floatingOn,
            floatingOpen = floatingOpen,
            offset = Prefs.sidebarOffset(this),
            maxRows = Prefs.sidebarRows(this),
            scale = Prefs.sidebarScale(this),
            pixel = Prefs.sidebarStyle(this) == SidebarStyle.PIXEL,
        )
    }

    /** Menus playing their close animation; removed for good when it ends. */
    private val closingMenus = mutableSetOf<MenuOverlay>()

    /**
     * Closes the dial. Animated by default; [animate] = false removes it at once (service
     * shutting down, rotation, resize, or a new menu about to open).
     */
    private fun removeMenu(animate: Boolean = true) {
        val view = menu
        val owner = menuOwner
        menu = null
        menuOwner = null
        if (!animate) {
            closingMenus.forEach { runCatching { wm.removeView(it) } }
            closingMenus.clear()
        }
        if (view != null) {
            if (animate && view.isAttachedToWindow) {
                // Let touches through to the app underneath while the dial fades out.
                (view.layoutParams as? WindowManager.LayoutParams)?.let { lp ->
                    // Drop the glass blur as it closes, and let touches through to the app.
                    lp.flags = (lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) and
                        WindowManager.LayoutParams.FLAG_BLUR_BEHIND.inv()
                    runCatching { wm.updateViewLayout(view, lp) }
                }
                closingMenus += view
                view.dismiss {
                    if (closingMenus.remove(view)) runCatching { wm.removeView(view) }
                }
            } else {
                runCatching { wm.removeView(view) }
            }
        }
        owner?.restY?.let { y ->
            owner.restY = null
            owner.moveBubble(owner.params.x, y, animate = true)
        }
        docks.forEach { it.scheduleTuck() }
    }

    /**
     * Status bar / cutout height at the top and navigation bar height at the bottom, in px.
     * The bubble stays between them so it never hides behind system bars.
     */
    private fun safeInsets(): Pair<Int, Int> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val insets = wm.currentWindowMetrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
            )
            insets.top to insets.bottom
        } else {
            fun dimen(name: String): Int {
                val id = resources.getIdentifier(name, "dimen", "android")
                return if (id > 0) resources.getDimensionPixelSize(id) else 0
            }
            dimen("status_bar_height") to dimen("navigation_bar_height")
        }

    /** X with the whole bubble on screen against its edge. */
    private fun dockedX(right: Boolean) = if (right) screenSize().x - bubbleSize else 0

    /** X where a bubble rests: docked, or half off screen when tucking is on. */
    private fun restX(right: Boolean): Int {
        if (!Prefs.tuckBubble(this)) return dockedX(right)
        val hidden = (bubbleSize * TUCK_FRACTION).toInt()
        return if (right) dockedX(right) + hidden else -hidden
    }

    /** Side picked in the app (tutorial), or the other bubble swapped edges: slide across. */
    private fun applySideSetting() {
        if (menu != null) return
        docks.forEach { it.applySide() }
    }

    private fun applyTuckSetting() {
        docks.forEach { it.applyTuck() }
    }

    private fun screenSize(): Point =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = wm.currentWindowMetrics.bounds
            Point(b.width(), b.height())
        } else {
            @Suppress("DEPRECATION")
            Point().also { wm.defaultDisplay.getRealSize(it) }
        }

    // --- actions --------------------------------------------------------------------------

    /** Opens an app and counts the switch (it unlocks accessories; stays on the phone). */
    private fun launch(app: AppEntry) {
        // Floating windows on: open the app in a system bubble; anything that can't float opens as usual.
        val opened = (FloatingWindows.canOpen(this, app) && FloatingWindows.open(this, app)) || repo.launch(app)
        // Counts switches for unlocking the bubble's accessories.
        if (opened) Prefs.addSwitch(this)
    }

    private fun perform(owner: Dock, action: TapAction, appKey: String?) {
        when (action) {
            // Quick toggle, like Alt+Tab.
            TapAction.PREVIOUS_APP -> repo.recents(1).firstOrNull()?.let { launch(it) }
            // The one before that: tap and double tap cover your two latest apps.
            TapAction.SECOND_APP -> repo.recents(2).getOrNull(1)?.let { launch(it) }
            TapAction.OPEN_MENU -> showMenu(owner, tapMode = true)
            // The app picked for this gesture; works for quick actions and work apps too.
            TapAction.OPEN_APP -> appKey?.let(repo::entryFor)?.let { launch(it) }
            TapAction.NOTHING -> Unit
        }
    }

    /** A hold ended but the dial stays up: let its window take the next tap. */
    private fun keepOpenForTap(view: MenuOverlay) {
        armTapMode(view)
        (view.layoutParams as? WindowManager.LayoutParams)?.let { lp ->
            lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            runCatching { wm.updateViewLayout(view, lp) }
        }
    }

    /** Menu takes touches itself: tapping an app opens it, a folder opens the folder, anything else closes. */
    private fun armTapMode(view: MenuOverlay) {
        view.onPick = { app ->
            removeMenu()
            app?.let { launch(it) }
        }
        view.onSnoozePick = { choice ->
            removeMenu()
            snooze(choice)
        }
        view.onCloseFloating = {
            removeMenu()
            FloatingWindows.closeAll(this)
        }
    }

    // --- one bubble -----------------------------------------------------------------------

    /**
     * One bubble window and its docking, tucking and gestures. The first bubble keeps the
     * saved side; the optional [second] one (tablets) always sits on the opposite edge and
     * remembers its own height. Dragging either across the screen swaps their sides.
     */
    private inner class Dock(val second: Boolean) : BubbleView.Listener {
        private val ctx: Context get() = this@HaloService
        var view: BubbleView? = null
        lateinit var params: WindowManager.LayoutParams
        var onRight = true
        private var snapAnimator: ValueAnimator? = null
        /** Where the bubble rests while the menu has temporarily moved it to the dial's centre. */
        var restY: Int? = null
        /** True while a finger is on the bubble; it stays out until the gesture ends. */
        var touching = false
        private val tuckRunnable = Runnable { tuckNow() }

        private fun savedRight(): Boolean = Prefs.bubbleOnRight(ctx) != second

        fun add() {
            val screen = screenSize()
            onRight = savedRight()
            params = overlayParams(bubbleSize, bubbleSize, WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
            setNoLimits(Prefs.tuckBubble(ctx))
            // Added while the others are hidden (full screen, hidden app): start hidden too.
            if (hiddenNow) params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            val defaultY = (screen.y * 0.4f).toInt()
            val y = if (second) Prefs.secondBubbleY(ctx, defaultY) else Prefs.bubbleY(ctx, defaultY)
            // Work out the docked position first, then add the window already in place.
            snapTo(onRight, y, animate = false)
            val v = BubbleView(ctx, this)
            view = v
            wm.addView(v, params)
            if (hiddenNow) v.setHidden(true)
        }

        fun remove() {
            snapAnimator?.cancel()
            main.removeCallbacks(tuckRunnable)
            restY = null
            touching = false
            view?.let { runCatching { wm.removeView(it) } }
            view = null
        }

        fun resize(oldSize: Int) {
            val v = view ?: return
            val centerY = params.y + oldSize / 2
            params.width = bubbleSize
            params.height = bubbleSize
            runCatching { wm.updateViewLayout(v, params) }
            snapTo(onRight, centerY - bubbleSize / 2, animate = false)
        }

        /** Hidden bubbles must not catch touches meant for the game underneath. */
        fun setHidden(hide: Boolean) {
            val v = view ?: return
            params.flags = if (hide) {
                params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            } else {
                params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            }
            runCatching { wm.updateViewLayout(v, params) }
            v.setHidden(hide)
        }

        /** Rotation or fold/unfold: re-dock to the same side of the new screen size. */
        fun redock(homeY: Int) = snapTo(onRight, homeY, animate = false)

        /** Moves the bubble window, optionally animating both axes. */
        fun moveBubble(targetX: Int, targetY: Int, animate: Boolean) {
            snapAnimator?.cancel()
            if (!animate) {
                params.x = targetX
                params.y = targetY
                // A window that was just added isn't attached yet but can already be moved, so
                // don't gate on isAttachedToWindow here; only skip if it was never added at all.
                view?.let { runCatching { wm.updateViewLayout(it, params) } }
                return
            }
            val startX = params.x
            val startY = params.y
            snapAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 200
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    val f = it.animatedValue as Float
                    params.x = (startX + (targetX - startX) * f).toInt()
                    params.y = (startY + (targetY - startY) * f).toInt()
                    view?.let { b -> if (b.isAttachedToWindow) wm.updateViewLayout(b, params) }
                }
                start()
            }
        }

        /**
         * Docks to a side. Animated snaps (after a drag) land fully out and tuck in a moment later;
         * instant ones (start, rotation, resize) go straight to the tucked spot when tucking is on.
         */
        fun snapTo(right: Boolean, y: Int, animate: Boolean) {
            val screen = screenSize()
            val (top, bottom) = safeInsets()
            onRight = right
            val maxY = (screen.y - bottom - bubbleSize).coerceAtLeast(top)
            val targetY = y.coerceIn(top, maxY)
            if (second) Prefs.saveSecondBubbleY(ctx, targetY) else Prefs.saveBubble(ctx, right, targetY)
            if (animate) {
                moveBubble(dockedX(right), targetY, animate = true)
                scheduleTuck()
            } else {
                main.removeCallbacks(tuckRunnable)
                moveBubble(restX(right), targetY, animate = false)
            }
        }

        /** Lets the bubble window sit partly past the screen edge (only needed when tucking). */
        private fun setNoLimits(on: Boolean) {
            val flag = WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
            params.flags = if (on) params.flags or flag else params.flags and flag.inv()
        }

        /** Slides back into the edge after a short pause, unless something still needs it out. */
        fun scheduleTuck() {
            main.removeCallbacks(tuckRunnable)
            if (Prefs.tuckBubble(ctx)) main.postDelayed(tuckRunnable, TUCK_DELAY_MS)
        }

        private fun tuckNow() {
            if (touching || menu != null || restY != null || view == null) return
            val target = restX(onRight)
            if (params.x != target) moveBubble(target, params.y, animate = true)
        }

        /** Follows the saved side: the first bubble's own, or the opposite one for the second. */
        fun applySide() {
            if (view == null || touching) return
            val right = savedRight()
            if (right != onRight) snapTo(right, params.y, animate = true)
        }

        fun applyTuck() {
            val v = view ?: return
            val on = Prefs.tuckBubble(ctx)
            main.removeCallbacks(tuckRunnable)
            if (on) {
                setNoLimits(true)
                runCatching { wm.updateViewLayout(v, params) }
                scheduleTuck()
            } else if (menu == null && !touching) {
                // Slide back out fully, then drop the off-screen allowance once it's in place.
                moveBubble(dockedX(onRight), params.y, animate = false)
                setNoLimits(false)
                runCatching { wm.updateViewLayout(v, params) }
            } else {
                setNoLimits(false)
            }
        }

        // --- BubbleView.Listener ----------------------------------------------------------

        override fun onTap() = perform(this, Prefs.tapAction(ctx), Prefs.tapApp(ctx))

        override fun onDoubleTap() =
            perform(this, Prefs.doubleTapAction(ctx), Prefs.doubleTapApp(ctx))

        override fun onTouchStart() {
            touching = true
            main.removeCallbacks(tuckRunnable)
            val out = dockedX(onRight)
            if (Prefs.tuckBubble(ctx) && menu == null && params.x != out) {
                moveBubble(out, params.y, animate = true)
            }
        }

        override fun onTouchEnd() {
            touching = false
            scheduleTuck()
        }

        override fun onDragMove(rawX: Float, rawY: Float) {
            snapAnimator?.cancel()
            params.x = (rawX - bubbleSize / 2f).toInt()
            params.y = (rawY - bubbleSize / 2f).toInt()
            view?.let { wm.updateViewLayout(it, params) }
        }

        override fun onDragEnd(rawX: Float, rawY: Float) {
            val right = rawX > screenSize().x / 2f
            snapTo(right = right, y = params.y, animate = true)
            // The second bubble's side is the first's opposite: dropping it across swaps them,
            // and the first bubble slides over (through the side setting's listener).
            if (second && Prefs.bubbleOnRight(ctx) == right) Prefs.setBubbleOnRight(ctx, !right)
        }

        override fun onMenuOpen(rawX: Float, rawY: Float) = showMenu(this)

        override fun onMenuMove(rawX: Float, rawY: Float) {
            if (menuOwner !== this) return
            if (menu?.updateFinger(rawX, rawY) == true) view?.tick()
        }

        override fun onMenuRelease(rawX: Float, rawY: Float) {
            if (menuOwner !== this) return
            val menuView = menu
            menuView?.updateFinger(rawX, rawY)
            // Let go on a snooze time: hide the bubble for that long.
            menuView?.snoozeChoice?.let { choice ->
                removeMenu()
                snooze(choice)
                return
            }
            // Let go on the snooze button itself: keep its times up and take the next tap.
            if (menuView != null && menuView.onSnoozeButton) {
                keepOpenForTap(menuView)
                return
            }
            // Let go on the cross: close every floating window Halo opened.
            if (menuView != null && menuView.onCloseButton) {
                removeMenu()
                FloatingWindows.closeAll(ctx)
                return
            }
            // Let go on the brightness or volume slider: the change is already made, just close.
            if (menuView?.endSlider() == true) {
                removeMenu()
                return
            }
            val target = menuView?.selected
            if (menuView != null && target != null && target.isFolder) {
                // Let go on a folder: keep the dial up with the folder open, and take the next tap.
                menuView.openSelectedFolder()
                keepOpenForTap(menuView)
                return
            }
            // Sidebar: the hold only brings it in; it waits for a tap on an app.
            if (menuView is SidebarMenuView) {
                keepOpenForTap(menuView)
                return
            }
            removeMenu()
            target?.let { launch(it) }
        }

        override fun onMenuCancel() {
            if (menuOwner === this) removeMenu()
        }
    }

    // --- edge handle ----------------------------------------------------------------------

    /**
     * The thin line at the screen edge that replaces the bubble with the "Edge handle" trigger.
     * Swiping it inwards slides the sidebar in (see [HandleView]).
     */
    private inner class EdgeHandle : HandleView.Listener {
        private val ctx: Context get() = this@HaloService
        var view: HandleView? = null
        lateinit var params: WindowManager.LayoutParams
        var onRight = true

        private fun px(dp: Float) = (dp * resources.displayMetrics.density).toInt()

        fun centerY(): Float = params.y + params.height / 2f

        fun add() {
            val screen = screenSize()
            onRight = Prefs.bubbleOnRight(ctx)
            val w = touchWidth()
            val h = px(Prefs.handleLength(ctx) + 2 * HandleView.END_PAD_DP)
            params = overlayParams(w, h, WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
            params.x = if (onRight) screen.x - w else 0
            params.y = yFor(Prefs.handlePosition(ctx))
            if (hiddenNow) params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            val v = HandleView(ctx, onRight, this)
            if (hiddenNow) v.alpha = 0f
            view = v
            wm.addView(v, params)
        }

        /**
         * Portrait: a narrow strip (taps beside it reach the app below). Landscape, where a
         * swipe at the edge often starts a bit off the line and turns into "back": wider, up to
         * the system's back-swipe zone but no more than [HandleView.LANDSCAPE_TOUCH_WIDTH_DP].
         */
        private fun touchWidth(): Int {
            val min = px(HandleView.TOUCH_WIDTH_DP)
            val screen = screenSize()
            if (screen.x <= screen.y) return min
            val cap = px(HandleView.LANDSCAPE_TOUCH_WIDTH_DP)
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return cap
            val insets = runCatching {
                wm.currentWindowMetrics.windowInsets.getInsets(WindowInsets.Type.systemGestures())
            }.getOrNull() ?: return cap
            val zone = if (onRight) insets.right else insets.left
            return zone.coerceIn(min, cap)
        }

        fun remove() {
            view?.let { runCatching { wm.removeView(it) } }
            view = null
        }

        /** New side or screen size: take it off and put it back where it belongs. */
        fun readd() {
            remove()
            add()
        }

        fun setHidden(hide: Boolean) {
            val v = view ?: return
            params.flags = if (hide) {
                params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            } else {
                params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            }
            runCatching { wm.updateViewLayout(v, params) }
            v.animate().alpha(if (hide) 0f else 1f).setDuration(150).start()
        }

        /** Window top for a 0..1 height setting: the same spot in portrait and landscape. */
        private fun yFor(fraction: Float): Int {
            val (top, bottom) = safeInsets()
            val free = screenSize().y - top - bottom - params.height
            return top + (free.coerceAtLeast(0) * fraction.coerceIn(0f, 1f)).toInt()
        }

        /** The height setting changed (slider in the app): move there. */
        fun applyPosition() {
            val v = view ?: return
            params.y = yFor(Prefs.handlePosition(ctx))
            runCatching { wm.updateViewLayout(v, params) }
        }

        // The swipe only brings the sidebar in; the app is then chosen with a tap, so a quick
        // swipe never opens one by accident. The rest of the gesture is ignored.
        override fun onHandleOpen(rawX: Float, rawY: Float) = showHandleMenu(this, tapMode = true)

        override fun onHandleMove(rawX: Float, rawY: Float) = Unit

        override fun onHandleRelease(rawX: Float, rawY: Float) = Unit

        override fun onHandleCancel() = Unit

        override fun onHandleTap() = showHandleMenu(this, tapMode = true)
    }

    // --- foreground notification ----------------------------------------------------------

    private fun startAsForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.notification_channel), NotificationManager.IMPORTANCE_MIN),
        )
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else {
                0
            },
        )
    }

    /** Shows the snooze in the notification, with a button to bring the bubble back now. */
    private fun updateNotification() {
        runCatching { getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification()) }
    }

    private fun buildNotification(): Notification {
        val until = Prefs.snoozedUntil(this)
        val snoozed = until > System.currentTimeMillis()
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, HaloService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(
                if (snoozed) getString(R.string.notification_snoozed, formatTime(until))
                else getString(R.string.notification_text),
            )
            .setContentIntent(openApp)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
        if (snoozed) {
            val wake = PendingIntent.getService(
                this, 2, Intent(this, HaloService::class.java).setAction(ACTION_WAKE), PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(0, getString(R.string.notification_wake), wake)
        }
        return builder.addAction(0, getString(R.string.notification_stop), stop).build()
    }

    companion object {
        private const val CHANNEL_ID = "bubble"

        /** The "bubble is on" notification's channel settings, where it can be switched off. */
        fun statusNotificationSettings(context: Context): Intent =
            Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
                .putExtra(android.provider.Settings.EXTRA_CHANNEL_ID, CHANNEL_ID)

        /** True when the user switched the status notification's channel off. */
        fun statusNotificationHidden(context: Context): Boolean =
            context.getSystemService(NotificationManager::class.java)
                .getNotificationChannel(CHANNEL_ID)?.importance == NotificationManager.IMPORTANCE_NONE
        private const val APP_WATCH_MS = 1000L
        /** Share of the bubble window hidden past the edge when tucked. */
        private const val TUCK_FRACTION = 0.5f
        /** Smallest the dial shrinks to fit a short (landscape) screen; icons stay tappable. */
        private const val MIN_DIAL_SCALE = 0.5f
        /** Space the sidebar leaves between the screen edge and its panels with the edge handle. */
        private const val HANDLE_GAP_DP = 6f
        /** How long the bubble stays out after you let go before tucking back in. */
        private const val TUCK_DELAY_MS = 1500L
        /** Smallest-width (dp) from which a screen counts as wide: tablets and unfolded foldables. */
        private const val WIDE_SCREEN_DP = 600
        private const val NOTIFICATION_ID = 1
        private const val ACTION_STOP = "com.yogeshpaliyal.halo.STOP"
        private const val ACTION_WAKE = "com.yogeshpaliyal.halo.WAKE"
        const val ACTION_AUDIO_ACCESS = "com.yogeshpaliyal.halo.AUDIO_ACCESS"

        private val _running = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running

        /** [wake] = true also ends a snooze (the user switched the bubble on themselves). */
        fun start(context: Context, wake: Boolean = false) {
            if (wake) Prefs.clearSnooze(context)
            Prefs.setEnabled(context, true)
            ContextCompat.startForegroundService(context, Intent(context, HaloService::class.java))
        }

        fun stop(context: Context) {
            Prefs.setEnabled(context, false)
            Prefs.clearSnooze(context)
            context.stopService(Intent(context, HaloService::class.java))
        }
    }
}
