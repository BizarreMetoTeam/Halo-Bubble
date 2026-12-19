package com.yogeshpaliyal.halo.overlay

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.graphics.RectF
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.widget.OverScroller
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import com.yogeshpaliyal.halo.R
import com.yogeshpaliyal.halo.data.AppEntry
import com.yogeshpaliyal.halo.data.Prefs
import kotlin.math.abs
import kotlin.math.hypot

/**
 * The "Sidebar" menu style: apps in tall panels along the bubble's edge, like an edge panel,
 * instead of the half-rings of [RadialMenuView].
 *
 * Favourites sit in the column next to the bubble and recent apps in a second column beyond it.
 * Whatever opens it (hold, swipe or tap), it just slides in and waits: tap an app to open it, so
 * a quick gesture never opens one by accident. Tapping a folder swaps the recents column for the
 * folder's apps. Columns longer than the row limit scroll.
 *
 * With floating windows on, a button with a cross at the foot of the favourites column closes
 * every floating window Halo opened.
 */
@SuppressLint("ViewConstructor")
class SidebarMenuView(
    context: Context,
    /** Screen y of the bubble's centre: the panels centre on it where they fit. */
    private val anchorScreenY: Float,
    private val onRightEdge: Boolean,
    /** Width kept free next to the screen edge for the bubble, in px. */
    private val edgeGap: Float,
    favorites: List<AppEntry>,
    recents: List<AppEntry>,
    private val badged: Set<String> = emptySet(),
    private val topInset: Int = 0,
    private val bottomInset: Int = 0,
    private val showCloseFloating: Boolean = false,
    private val floatingOpen: Int = 0,
    /** Where the panels sit up and down the free space: 0 = top, 1 = bottom (Settings). */
    private val offset: Float = 0.5f,
    /** Most app rows a column shows before it scrolls (Settings). */
    private val maxRows: Int = 6,
    /** Size of the icons and panels, 1 = standard (Settings). Text keeps its size. */
    private val scale: Float = 1f,
    /** Pixel style: Material 3 panels in the phone's own colours, instead of the dial theme. */
    private val pixel: Boolean = false,
) : MenuOverlay(context) {

    private val density = resources.displayMetrics.density
    private fun px(v: Float) = v * density
    /** Panel geometry, scaled with the size setting. */
    private fun sp(v: Float) = v * density * scale

    private val iconSize = sp(ICON_DP)
    private val cell = sp(CELL_DP)
    private val colW = sp(COLUMN_DP)
    private val colGap = sp(COLUMN_GAP_DP)
    private val pad = sp(PANEL_PAD_DP)

    init {
        (favorites + recents).forEach { app -> app.icon; app.children.forEach { it.icon } }
    }

    /** One vertical panel of icons; [top] is its first cell's top, in view coordinates. */
    /**
     * One vertical panel of icons. [top] is the top of its visible part and [viewH] that part's
     * height; when the apps don't fit on screen the panel scrolls by [scroll].
     */
    private class Column(val items: List<AppEntry>, val index: Int, var hasClose: Boolean = false) {
        var top = 0f
        var viewH = 0f
        var scroll = 0f
        var contentH = 0f
        val maxScroll: Float get() = (contentH - viewH).coerceAtLeast(0f)
        /** Room above and below the apps for the scroll arrows; 0 when nothing scrolls. */
        var hint = 0f
    }

    // With no favourites the recents take the column next to the edge. A close button with no
    // apps at all still gets a (tiny) column of its own.
    private val favColumn: Column? =
        if (favorites.isNotEmpty() || (recents.isEmpty() && showCloseFloating)) Column(favorites, 0) else null
    private val recentColumn: Column? =
        recents.takeIf { it.isNotEmpty() }?.let { Column(it, if (favColumn == null) 0 else 1) }

    init {
        // The close button sits at the foot of the column next to the edge, whichever that is.
        if (showCloseFloating) (favColumn ?: recentColumn)?.hasClose = true
    }

    /** The folder whose apps replace the recents column right now, and its favourites row. */
    private var openFolder: AppEntry? = null
    private var folderRow = -1
    private var folderColumn: Column? = null
    private val openFolderLater = Runnable { if (selCol == 0 && selRow >= 0) openFolderAt(selRow) }

    private val columns: List<Column>
        get() = listOfNotNull(favColumn, folderColumn ?: recentColumn)

    private var selectedApp: AppEntry? = null
    override val selected: AppEntry? get() = selectedApp
    private var selCol = -1
    private var selRow = -1

    override var onPick: ((AppEntry?) -> Unit)? = null
    override var onSnoozePick: ((SnoozeChoice) -> Unit)? = null
    override val onSnoozeButton: Boolean get() = false
    override val snoozeChoice: SnoozeChoice? get() = null
    override var onBrightnessLocked: (() -> Unit)? = null
    override var onVolumeBlocked: ((Int) -> Unit)? = null

    private var closeHover = false
    override val onCloseButton: Boolean get() = closeHover
    override var onCloseFloating: (() -> Unit)? = null

    private var progress = 0f
    private var anim: ValueAnimator? = null
    private var folderAnim: ValueAnimator? = null
    private var folderProgress = 1f
    private val screenLoc = IntArray(2)

    private val theme = run {
        BubblePalette.refresh(context)
        DialColors.of(Prefs.dialTheme(context), Prefs.bubblePalette(context))
    }
    private val pixelColors: PixelColors? = if (pixel) PixelColors.resolve(context) else null
    private val bandAlpha = Color.alpha(theme.band)
    /** Pixel panels are opaque, like Quick Settings; the themed ones let the scrim through. */
    private val panelAlpha = if (pixel) 255 else maxOf(bandAlpha, 170)
    private val scrimAlpha = if (pixel) 90 else theme.scrimAlpha
    private val scrim = Paint().apply { color = theme.scrim }
    private val panel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = pixelColors?.surface ?: theme.band
        // A soft Material elevation shadow for the Pixel style.
        if (pixel) setShadowLayer(px(10f), 0f, px(3f), 0x40000000)
    }
    /** Pixel style: the pressed app's rounded-square highlight, and the close button. */
    private val highlight = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pixelColors?.highlight ?: theme.glow }
    private val closeFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = pixelColors?.closeBg ?: theme.band
        if (pixel) setShadowLayer(px(8f), 0f, px(2f), 0x40000000)
    }
    /** Text and line colour for hints and arrows. */
    private val hintColor = pixelColors?.onSurfaceVariant ?: theme.hintText
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = px(if (theme.edgeGlow) 2f else 1.5f)
    }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = theme.glow }
    private val pill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pixelColors?.tooltip ?: theme.pill }
    private val label = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = pixelColors?.onTooltip ?: theme.pillText
        textSize = px(14f)
        if (pixel) {
            // Pixel's own UI font where the phone has it (falls back to the system font).
            typeface = android.graphics.Typeface.create("google-sans-text", android.graphics.Typeface.NORMAL)
        } else {
            isFakeBoldText = true
        }
    }
    private val hint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = pixelColors?.onSurfaceVariant ?: theme.hintText
        textSize = px(15f)
        textAlign = Paint.Align.CENTER
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFFF5A5F") }
    private val badgeRim = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val closeLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = px(2.5f)
    }
    private val rect = RectF()
    private val strokePath = Path()
    /** How long the fade at a scrolling column's ends is (the arrow strip, then about half a row). */
    private val fadeLen get() = cell * 0.6f

    // --- geometry -------------------------------------------------------------------------

    private val laidOut: Boolean get() = width > 0 && height > 0

    /** Centre x of column [index], sliding in from the edge with [p]. */
    private fun columnX(index: Int, p: Float = 1f): Float {
        val fromEdge = edgeGap + pad + colW / 2f + index * (colW + colGap)
        // Not clamped above 1: the Pixel style's spring overshoots a little towards the middle.
        val slide = (1f - p.coerceAtLeast(0f)) * px(36f)
        return if (onRightEdge) width - fromEdge + slide else fromEdge - slide
    }

    /**
     * Places the columns between the status and navigation bars, at the same relative height in
     * portrait and landscape ([offset]). Each shows at most [maxRows] apps and scrolls past
     * that; the close button sits below the apps and never scrolls.
     */
    private fun layoutColumns() {
        val lo = topInset + pad + px(8f)
        val hi = height - bottomInset - pad - px(8f)
        val avail = (hi - lo).coerceAtLeast(cell)
        fun size(c: Column) {
            val closeH = closeBlock(c)
            c.contentH = c.items.size * cell
            fun fit(hint: Float) = kotlin.math.floor((avail - closeH - 2 * hint) / cell).coerceAtLeast(1f) * cell
            val limit = maxRows.coerceAtLeast(1) * cell
            // Scrolling columns get a strip above and below the apps for the arrows.
            c.hint = if (c.contentH > minOf(limit, fit(0f))) hintPad else 0f
            c.viewH = minOf(c.contentH, limit, fit(c.hint))
            c.scroll = c.scroll.coerceIn(0f, c.maxScroll)
        }
        listOfNotNull(favColumn, recentColumn).forEach { c ->
            size(c)
            val panelH = c.viewH + 2 * c.hint + closeBlock(c)
            c.top = lo + c.hint + (avail - panelH).coerceAtLeast(0f) * offset.coerceIn(0f, 1f)
        }
        folderColumn?.let { c ->
            // Next to its folder, as far as the screen allows.
            val fav = favColumn ?: return@let
            size(c)
            val folderY = rowY(fav, folderRow)
            c.top = (folderY - c.viewH / 2f).coerceIn(lo + c.hint, maxOf(lo + c.hint, hi - c.viewH - c.hint))
        }
    }

    /** Bottom of a column's panel. */
    private fun panelBottom(c: Column): Float = c.top + c.viewH + c.hint + padOf(c)

    /** Top of a column's panel. */
    private fun panelTop(c: Column): Float = c.top - c.hint - padOf(c)

    /** A scrolling column trades most of its margin for the arrow strip, so it isn't taller. */
    private fun padOf(c: Column): Float = if (c.hint > 0f) scrollPad else pad
    private val scrollPad = sp(SCROLL_PAD_DP)

    /** Centre of the close button: a round button of its own, just below the panel. */
    private fun closeY(c: Column): Float = panelBottom(c) + closeGap + closeD / 2f

    /** Space between the panel and the close button, and the button's size. */
    private val closeGap = sp(CLOSE_GAP_DP)
    private val closeD = sp(CLOSE_DP)
    private val hintPad = sp(HINT_DP)

    /** Height the close button takes under a column, its gap included. */
    private fun closeBlock(c: Column): Float = if (c.hasClose) closeGap + closeD else 0f

    private fun rowY(c: Column, row: Int): Float = c.top + (row + 0.5f) * cell - c.scroll

    /** Column and row under the point, or -1s. The close button is row == items.size. */
    private fun hitTest(lx: Float, ly: Float): Pair<Int, Int> {
        val cols = columns
        if (cols.isEmpty()) return -1 to -1
        // On the bubble itself, or back at the edge: nothing, so lifting there cancels.
        val fromEdge = if (onRightEdge) width - lx else lx
        if (fromEdge < edgeGap) return -1 to -1
        val tap = onPick != null
        var best: Column? = null
        var bestDx = Float.MAX_VALUE
        cols.forEach { c ->
            val dx = abs(lx - columnX(c.index))
            if (dx < bestDx) {
                bestDx = dx
                best = c
            }
        }
        val c = best ?: return -1 to -1
        // Far past the panels towards the middle of the screen: cancel zone.
        val reach = colW / 2f + if (tap) 0f else px(56f)
        if (bestDx > reach) return -1 to -1
        // Just past the panel's ends still counts while sliding, not for a tap.
        val slack = if (tap) 0f else cell
        val bottom = panelBottom(c) + closeBlock(c)
        if (ly < c.top - c.hint - slack || ly > bottom + slack) return -1 to -1
        if (c.hasClose && ly >= panelBottom(c)) {
            // The round button only, for a tap; anywhere below the panel while sliding.
            val onIt = !tap || abs(lx - columnX(c.index)) <= closeD / 2f
            return if (onIt) c.index to c.items.size else -1 to -1
        }
        // The arrow strips scroll, they don't pick, for a tap.
        if (tap && (ly < c.top || ly > c.top + c.viewH)) return -1 to -1
        if (c.items.isEmpty()) return -1 to -1
        val inside = ly.coerceIn(c.top, c.top + c.viewH - 1f)
        val row = kotlin.math.floor((inside - c.top + c.scroll) / cell).toInt()
        return c.index to row.coerceIn(0, c.items.lastIndex)
    }

    // --- finger -----------------------------------------------------------------------------

    override fun updateFinger(rawX: Float, rawY: Float): Boolean {
        // Only taps pick: while the opening gesture is still under way, nothing is chosen.
        if (!laidOut || onPick == null) return false
        getLocationOnScreen(screenLoc)
        layoutColumns()
        val lx = rawX - screenLoc[0]
        val ly = rawY - screenLoc[1]
        var (col, row) = hitTest(lx, ly)
        // Back in the favourites on another row: fold the open folder away.
        if (openFolder != null && col == 0 && row != folderRow) {
            closeFolder()
            val again = hitTest(lx, ly)
            col = again.first
            row = again.second
        }
        val column = columns.firstOrNull { it.index == col }
        val onClose = column != null && column.hasClose && row == column.items.size
        val app = if (column != null && !onClose) column.items.getOrNull(row) else null
        val changed = col != selCol || row != selRow
        selCol = col
        selRow = row
        selectedApp = app
        closeHover = onClose
        if (changed) {
            removeCallbacks(openFolderLater)
            if (col == 0 && app != null && app.isFolder && openFolder?.key != app.key) {
                postDelayed(openFolderLater, FOLDER_DWELL_MS)
            }
            invalidate()
        }
        return changed && (app != null || onClose)
    }

    override fun endSlider(): Boolean = false

    // --- scrolling --------------------------------------------------------------------------

    /** Tap mode: the column a finger is dragging up or down, its start, and a fling after. */
    private var dragColumn: Column? = null
    private var dragging = false
    private var dragStartX = 0f
    private var dragStartY = 0f
    private var dragStartScroll = 0f
    private var velocity: VelocityTracker? = null
    private val scroller = OverScroller(context)
    private var flingColumn: Column? = null
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    override fun computeScroll() {
        val c = flingColumn ?: return
        if (scroller.computeScrollOffset()) {
            c.scroll = scroller.currY.toFloat().coerceIn(0f, c.maxScroll)
            postInvalidateOnAnimation()
        } else {
            flingColumn = null
        }
    }

    override fun openSelectedFolder() {
        if (selCol == 0 && selRow >= 0) openFolderAt(selRow)
    }

    private fun openFolderAt(row: Int) {
        val fav = favColumn ?: return
        val folder = fav.items.getOrNull(row)?.takeIf { it.isFolder && it.children.isNotEmpty() } ?: return
        removeCallbacks(openFolderLater)
        if (openFolder?.key == folder.key) return
        openFolder = folder
        folderRow = row
        folderColumn = Column(folder.children, if (favColumn == null) 0 else 1)
        if (Prefs.haptics(context)) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        folderAnim?.cancel()
        folderAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 180
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                folderProgress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
        invalidate()
    }

    private fun closeFolder() {
        removeCallbacks(openFolderLater)
        folderAnim?.cancel()
        openFolder = null
        folderRow = -1
        folderColumn = null
        folderProgress = 1f
    }

    /** Tap mode: the finger moved past the touch slop, so this touch is a swipe, not a tap. */
    private var movedAway = false

    /**
     * In a scrolling column the highlight (and the name tooltip) waits a moment after the press,
     * as Android's own lists do, so starting a scroll doesn't flash the app's name.
     */
    private var downRawX = 0f
    private var downRawY = 0f
    private val pressLater = Runnable { if (!movedAway) updateFinger(downRawX, downRawY) }

    /**
     * Tap mode. A press lights up the app under it; lifting without having moved opens it. Any
     * swipe drops the highlight: in a scrolling column it scrolls, elsewhere it does nothing. No
     * buzzing while the finger travels.
     */
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val pick = onPick ?: return false
        getLocationOnScreen(screenLoc)
        val lx = event.rawX - screenLoc[0]
        val ly = event.rawY - screenLoc[1]
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                scroller.forceFinished(true)
                flingColumn = null
                layoutColumns()
                dragColumn = columns.firstOrNull {
                    it.maxScroll > 0f && abs(lx - columnX(it.index)) < colW / 2f &&
                        ly >= it.top && ly <= it.top + it.viewH
                }
                dragging = false
                movedAway = false
                dragStartX = lx
                dragStartY = ly
                dragStartScroll = dragColumn?.scroll ?: 0f
                velocity?.recycle()
                velocity = VelocityTracker.obtain().also { it.addMovement(event) }
                // Light up what's under the finger (no tick: nothing is chosen yet). Over a
                // column that scrolls, wait a moment first in case this is a scroll.
                downRawX = event.rawX
                downRawY = event.rawY
                removeCallbacks(pressLater)
                if (dragColumn != null) {
                    clearHighlight()
                    postDelayed(pressLater, PRESS_DELAY_MS)
                } else updateFinger(event.rawX, event.rawY)
            }
            MotionEvent.ACTION_MOVE -> {
                velocity?.addMovement(event)
                if (!movedAway && hypot(lx - dragStartX, ly - dragStartY) > touchSlop) {
                    movedAway = true
                    removeCallbacks(pressLater)
                    clearHighlight()
                    dragging = dragColumn != null
                }
                val dc = dragColumn
                if (dragging && dc != null) {
                    dc.scroll = (dragStartScroll - (ly - dragStartY)).coerceIn(0f, dc.maxScroll)
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP -> {
                velocity?.addMovement(event)
                val dc = dragColumn
                val vt = velocity
                if (dragging && dc != null && vt != null) {
                    // Let go of a scroll: keep it going for a moment, and pick nothing.
                    vt.computeCurrentVelocity(1000)
                    flingColumn = dc
                    scroller.fling(0, dc.scroll.toInt(), 0, -vt.yVelocity.toInt(), 0, 0, 0, dc.maxScroll.toInt())
                    postInvalidateOnAnimation()
                }
                velocity?.recycle()
                velocity = null
                dragColumn = null
                // A quick tap lifted before the highlight showed: pick what was pressed.
                if (!movedAway && selRow < 0 && !closeHover) updateFinger(downRawX, downRawY)
                removeCallbacks(pressLater)
                val wasSwipe = movedAway
                dragging = false
                movedAway = false
                // A swipe that started off the panels closes the sidebar, like a tap there would.
                if (wasSwipe && dc != null) return true
                if (wasSwipe && selColAtDown >= 0) return true
                if (closeHover) {
                    closeHover = false
                    val cb = onCloseFloating
                    onPick = null
                    onCloseFloating = null
                    cb?.invoke() ?: pick(null)
                    return true
                }
                val sel = selectedApp
                if (sel != null && sel.isFolder) {
                    // Tapping a folder opens it; the next tap picks one of its apps.
                    if (Prefs.haptics(context)) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    openFolderAt(selRow)
                    clearHighlight()
                    return true
                }
                if (sel != null && Prefs.haptics(context)) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onPick = null
                pick(sel)
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(pressLater)
                velocity?.recycle()
                velocity = null
                closeHover = false
                onCloseFloating = null
                onPick = null
                pick(null)
            }
        }
        return true
    }

    /** Column the current touch went down on (-1 off the panels), to tell swipes on them apart. */
    private val selColAtDown: Int
        get() = columns.firstOrNull { abs(dragStartX - columnX(it.index)) < colW / 2f }?.index ?: -1

    private fun clearHighlight() {
        removeCallbacks(openFolderLater)
        selCol = -1
        selRow = -1
        selectedApp = null
        closeHover = false
        invalidate()
    }

    // --- animation ----------------------------------------------------------------------------

    override fun show() {
        anim?.cancel()
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 200
            // Pixel style: Material Expressive's springy entrance.
            interpolator = if (pixel) android.view.animation.OvershootInterpolator(1.1f) else DecelerateInterpolator(1.5f)
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun dismiss(onEnd: () -> Unit) {
        onPick = null
        onSnoozePick = null
        onCloseFloating = null
        anim?.cancel()
        var done = false
        val finish = { if (!done) { done = true; onEnd() } }
        anim = ValueAnimator.ofFloat(progress.coerceIn(0f, 1f), 0f).apply {
            duration = 150
            interpolator = AccelerateInterpolator(1.4f)
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) = finish()
                override fun onAnimationCancel(animation: Animator) = finish()
            })
            start()
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(openFolderLater)
        bitmaps.values.forEach { it.recycle() }
        bitmaps.clear()
        velocity?.recycle()
        velocity = null
        folderAnim?.cancel()
        anim?.cancel()
        super.onDetachedFromWindow()
    }

    // --- drawing ------------------------------------------------------------------------------

    override fun onDraw(canvas: Canvas) {
        getLocationOnScreen(screenLoc)
        layoutColumns()
        val p = progress.coerceIn(0f, 1f)
        scrim.alpha = (p.coerceIn(0f, 1f) * scrimAlpha).toInt()
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrim)

        val cols = columns
        if (cols.isEmpty()) {
            hint.alpha = (p * 255).toInt()
            canvas.drawText(
                context.getString(R.string.menu_empty_hint),
                width / 2f,
                anchorScreenY - screenLoc[1],
                hint,
            )
            return
        }

        var selX = 0f
        var selY = 0f
        cols.forEach { c ->
            val isFolder = c === folderColumn
            val fade = p * if (isFolder) folderProgress.coerceIn(0f, 1f) else 1f
            val x = columnX(c.index, if (isFolder) minOf(p, folderProgress) else progress)
            drawPanel(canvas, c, x, fade)
            // A scrolling column draws its apps off screen first, then fades that picture out
            // smoothly towards both ends and puts it in place, so apps melt into the panel with no
            // cut or line. A short column draws straight on, with nothing trimmed.
            val sy = if (c.maxScroll > 0f) drawFaded(canvas, c, x, fade) else drawItems(canvas, c, x, fade)
            if (sy != null) {
                selX = x
                selY = sy
            }
            if (c.hasClose) {
                val y = closeY(c)
                drawClose(canvas, x, y, fade)
                if (closeHover) {
                    selX = x
                    selY = y
                }
            }
            drawScrollHints(canvas, c, x, fade)
        }

        val text = when {
            closeHover && floatingOpen > 0 ->
                resources.getQuantityString(R.plurals.floating_close_n, floatingOpen, floatingOpen)
            closeHover -> context.getString(R.string.floating_none_open)
            else -> selectedApp?.label
        }
        if (text != null) drawLabel(canvas, text, selY, p)
    }

    /** A column's apps (and highlight, badges). Returns the highlighted app's y, if any. */
    private fun drawItems(canvas: Canvas, c: Column, x: Float, fade: Float): Float? {
        var selY: Float? = null
        val lo = c.top - c.hint - cell
        val hi = c.top + c.viewH + c.hint + cell
        c.items.forEachIndexed { row, app ->
            val y = rowY(c, row)
            if (y < lo || y > hi) return@forEachIndexed
            val isSel = c.index == selCol && row == selRow && !closeHover
            // Highlight sized to stay within its own row.
            val grow = if (pixel) 1.04f else 1.12f
            val size = iconSize * (if (isSel) grow else 1f) * (0.7f + 0.3f * fade)
            val openFolderRow = c === favColumn && openFolder != null && row == folderRow && !isSel
            if (pixel) {
                // Material 3: a rounded-square container behind the pressed (or open) item.
                if (isSel || openFolderRow) {
                    val half = minOf(iconSize * 0.64f, cell / 2f - px(1f))
                    rect.set(x - half, y - half, x + half, y + half)
                    highlight.alpha = (fade * if (isSel) 255 else 140).toInt()
                    canvas.drawRoundRect(rect, half * 0.62f, half * 0.62f, highlight)
                }
            } else {
                if (openFolderRow) canvas.drawCircle(x, y, size * 0.66f, glow)
                if (isSel) canvas.drawCircle(x, y, minOf(size * 0.68f, cell / 2f), glow)
            }
            if (isSel) selY = y
            val half = (size / 2f).toInt()
            app.icon.setBounds(x.toInt() - half, y.toInt() - half, x.toInt() + half, y.toInt() + half)
            app.icon.alpha = (fade * if (app.available) 255 else 100).toInt()
            app.icon.draw(canvas)
            val dot = app.key in badged || app.children.any { it.key in badged }
            if (dot && fade > 0.5f) {
                val bx = x + size * 0.36f
                val by = y - size * 0.36f
                canvas.drawCircle(bx, by, size * 0.15f, badgeRim)
                canvas.drawCircle(bx, by, size * 0.11f, badgePaint)
            }
        }
        return selY
    }

    /**
     * Draws a scrolling column's apps into a bitmap covering the panel's inside (the arrow strips
     * included), masks it with a soft gradient at the ends that can still scroll, then draws it.
     * Every row of the picture's edges is fully clear, so there's nothing for the eye to catch.
     */
    private fun drawFaded(canvas: Canvas, c: Column, x: Float, fade: Float): Float? {
        val left = kotlin.math.floor(x - colW / 2f - px(14f))
        val top = kotlin.math.floor(c.top - c.hint)
        val w = kotlin.math.ceil(colW + px(28f)).toInt() + 1
        val h = kotlin.math.ceil(c.viewH + 2 * c.hint).toInt() + 1
        if (w <= 0 || h <= 0) return null
        val bmp = bitmaps[c.index]?.takeIf { it.width == w && it.height == h }
            ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bitmaps[c.index] = it }
        bmp.eraseColor(Color.TRANSPARENT)
        val bc = Canvas(bmp)
        bc.translate(-left, -top)
        val sy = drawItems(bc, c, x, fade)
        bc.translate(left, top)
        // Keep (DST_IN) only as much as the mask's alpha.
        val ramp = (cell - iconSize) / 2f + c.hint + 1f
        val topWeight = (c.scroll / ramp).coerceIn(0f, 1f)
        val bottomWeight = ((c.maxScroll - c.scroll) / ramp).coerceIn(0f, 1f)
        // Fully clear under the arrow (its strip and a little more), then easing in, so the
        // arrow never sits on top of a half-seen app.
        val clear = ((c.hint + px(6f)) / h).coerceAtMost(0.2f)
        val f = (fadeLen / h).coerceAtMost(0.45f - clear)
        val n = FADE_STEPS
        val colors = IntArray(2 * n + 4)
        val stops = FloatArray(2 * n + 4)
        val topClear = Color.argb(((1f - topWeight) * 255).toInt(), 0, 0, 0)
        colors[0] = topClear
        stops[0] = 0f
        for (i in 0..n) {
            val t = i / n.toFloat()
            val a = 1f - topWeight * (1f - ease(t))
            colors[1 + i] = Color.argb((a * 255).toInt(), 0, 0, 0)
            stops[1 + i] = clear + t * f
        }
        for (i in 0..n) {
            val t = i / n.toFloat()
            val a = 1f - bottomWeight * (1f - ease(1f - t))
            colors[n + 2 + i] = Color.argb((a * 255).toInt(), 0, 0, 0)
            stops[n + 2 + i] = 1f - clear - f + t * f
        }
        colors[2 * n + 3] = Color.argb(((1f - bottomWeight) * 255).toInt(), 0, 0, 0)
        stops[2 * n + 3] = 1f
        maskPaint.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), colors, stops, Shader.TileMode.CLAMP)
        bc.drawRect(0f, 0f, w.toFloat(), h.toFloat(), maskPaint)
        canvas.drawBitmap(bmp, left, top, bitmapPaint)
        return sy
    }

    private val bitmaps = HashMap<Int, Bitmap>()
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val maskPaint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }

    /** Smoothstep: starts and ends gently. */
    private fun ease(t: Float) = t * t * (3f - 2f * t)

    /** Small arrows at a scrolling column's ends, fading in as there is more to scroll. */
    private fun drawScrollHints(canvas: Canvas, c: Column, x: Float, fade: Float) {
        if (c.maxScroll <= 0f) return
        closeLine.color = hintColor
        closeLine.strokeWidth = px(2f)
        val a = px(5f) * scale
        val upAmount = (c.scroll / fadeLen).coerceIn(0f, 1f)
        if (upAmount > 0f) {
            closeLine.alpha = (fade * 170 * upAmount).toInt()
            val y = c.top - c.hint / 2f
            // One stroke, so the two arms don't double up where they meet.
            strokePath.reset()
            strokePath.moveTo(x - a, y + a / 2f)
            strokePath.lineTo(x, y - a / 2f)
            strokePath.lineTo(x + a, y + a / 2f)
            canvas.drawPath(strokePath, closeLine)
        }
        val downAmount = ((c.maxScroll - c.scroll) / fadeLen).coerceIn(0f, 1f)
        if (downAmount > 0f) {
            closeLine.alpha = (fade * 170 * downAmount).toInt()
            val y = c.top + c.viewH + c.hint / 2f
            strokePath.reset()
            strokePath.moveTo(x - a, y - a / 2f)
            strokePath.lineTo(x, y + a / 2f)
            strokePath.lineTo(x + a, y - a / 2f)
            canvas.drawPath(strokePath, closeLine)
        }
        closeLine.strokeWidth = px(2.5f)
    }

    /** Rounded panel behind one column, with the theme's edge lines. */
    private fun drawPanel(canvas: Canvas, c: Column, x: Float, fade: Float) {
        rect.set(x - colW / 2f, panelTop(c), x + colW / 2f, panelBottom(c))
        // Pixel: Material's large rounded corners rather than a full pill, and no outline.
        val r = if (pixel) minOf(colW / 2f, sp(PIXEL_CORNER_DP)) else colW / 2f
        panel.alpha = (fade * panelAlpha).toInt()
        canvas.drawRoundRect(rect, r, r, panel)
        val color = theme.edgeOuter
        if (!pixel && color != 0) {
            edge.color = color
            edge.alpha = (fade * Color.alpha(color)).toInt()
            if (theme.edgeGlow) edge.setShadowLayer(px(7f), 0f, 0f, color) else edge.clearShadowLayer()
            canvas.drawRoundRect(rect, r, r, edge)
        }
    }

    /**
     * Close-all, a button of its own under the panel with a thin cross: round in the themed
     * style, a Material rounded square in the secondary container colour in the Pixel style.
     */
    private fun drawClose(canvas: Canvas, x: Float, y: Float, fade: Float) {
        val active = floatingOpen > 0
        val f = fade * if (active) 0.9f else 0.4f
        val r = closeD / 2f
        if (pixel) {
            rect.set(x - r, y - r, x + r, y + r)
            val corner = sp(PIXEL_CORNER_DP) * 0.7f
            closeFill.alpha = (fade * 255).toInt()
            canvas.drawRoundRect(rect, corner, corner, closeFill)
            if (closeHover) {
                highlight.alpha = (fade * 255).toInt()
                canvas.drawRoundRect(rect, corner, corner, highlight)
            }
            closeLine.color = pixelColors?.onClose ?: hintColor
        } else {
            panel.alpha = (fade * panelAlpha).toInt()
            canvas.drawCircle(x, y, r, panel)
            val color = theme.edgeOuter
            if (color != 0) {
                edge.color = color
                edge.alpha = (fade * Color.alpha(color)).toInt()
                if (theme.edgeGlow) edge.setShadowLayer(px(7f), 0f, 0f, color) else edge.clearShadowLayer()
                canvas.drawCircle(x, y, r, edge)
            }
            if (closeHover) canvas.drawCircle(x, y, r * 0.85f, glow)
            closeLine.color = hintColor
        }
        closeLine.strokeWidth = px(2f)
        closeLine.alpha = (f * 255).toInt()
        val a = r * 0.3f
        // Both bars in one path: drawn as one shape, so the middle isn't darker.
        strokePath.reset()
        strokePath.moveTo(x - a, y - a)
        strokePath.lineTo(x + a, y + a)
        strokePath.moveTo(x + a, y - a)
        strokePath.lineTo(x - a, y + a)
        canvas.drawPath(strokePath, closeLine)
        closeLine.strokeWidth = px(2.5f)
    }

    /**
     * Name in a pill just past the outermost column, level with the highlighted item. A text
     * too long for the room beside the panel wraps onto a second line instead of being cut.
     */
    private fun drawLabel(canvas: Canvas, text: String, y: Float, fade: Float) {
        val padText = px(10f)
        val margin = px(8f)
        val outer = (columns.maxOfOrNull { it.index } ?: 0)
        val gap = colW / 2f + px(10f)
        val room = if (onRightEdge) columnX(outer) - gap - margin else width - margin - (columnX(outer) + gap)
        val maxText = (room - padText * 2).coerceIn(px(80f), width * 0.8f).toInt()
        val textW = kotlin.math.min(label.measureText(text).toInt() + 1, maxText)
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, label, textW)
            .setMaxLines(2)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setIncludePad(false)
            .build()
        var lineW = 0f
        for (i in 0 until layout.lineCount) lineW = kotlin.math.max(lineW, layout.getLineWidth(i))
        val w = lineW + padText * 2
        val h = layout.height + padText * 1.4f
        val left = if (onRightEdge) columnX(outer) - gap - w else columnX(outer) + gap
        val x = left.coerceIn(margin, width - w - margin)
        val top = y - h / 2f
        rect.set(x, top, x + w, top + h)
        pill.alpha = (fade * if (pixel) 255 else Color.alpha(theme.pill)).toInt()
        // Pixel: a Material plain tooltip (small corners); themed: a full pill (rounder
        // corners when it wraps).
        val corner = if (pixel) px(6f) else kotlin.math.min(h / 2f, px(20f))
        canvas.drawRoundRect(rect, corner, corner, pill)
        label.alpha = (fade * 255).toInt()
        canvas.save()
        canvas.translate(x + padText, top + (h - layout.height) / 2f)
        layout.draw(canvas)
        canvas.restore()
    }

    companion object {
        /** How long a press in a scrolling column waits before it lights up. */
        private const val PRESS_DELAY_MS = 150L
        private const val ICON_DP = 44f
        /** Height of one row: an icon and the space around it. */
        private const val CELL_DP = 60f
        private const val COLUMN_DP = 66f
        private const val COLUMN_GAP_DP = 8f
        private const val PANEL_PAD_DP = 12f
        private const val FOLDER_DWELL_MS = 280L
        /** Pixel style: panel corner radius (Material's "extra large" shape). */
        private const val PIXEL_CORNER_DP = 28f
        /** Samples along each eased fade gradient. */
        private const val FADE_STEPS = 8
        private const val CLOSE_GAP_DP = 10f
        private const val CLOSE_DP = 52f
        /** Strip above and below scrolling apps that holds the arrows. */
        private const val HINT_DP = 10f
        /** Margin left above and below a scrolling column's arrow strip. */
        private const val SCROLL_PAD_DP = 6f
    }
}
