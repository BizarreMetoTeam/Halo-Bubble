package com.yogeshpaliyal.halo.overlay

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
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
import com.yogeshpaliyal.halo.data.SidebarPosition
import kotlin.math.abs

/**
 * The "Sidebar" menu style: apps in tall panels along the bubble's edge, like an edge panel,
 * instead of the half-rings of [RadialMenuView].
 *
 * Favourites sit in the column next to the bubble and recent apps in a second column beyond it.
 * Hold the bubble, slide onto an app and let go; or tap the bubble and tap an app. Resting on
 * (or tapping) a folder swaps the recents column for the folder's apps.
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
    /** Where the panels sit up and down the edge (Settings). */
    private val position: SidebarPosition = SidebarPosition.NEAR,
) : MenuOverlay(context) {

    private val density = resources.displayMetrics.density
    private fun px(v: Float) = v * density

    private val iconSize = px(ICON_DP)
    private val cell = px(CELL_DP)
    private val colW = px(COLUMN_DP)
    private val colGap = px(COLUMN_GAP_DP)
    private val pad = px(PANEL_PAD_DP)

    init {
        (favorites + recents).forEach { app -> app.icon; app.children.forEach { it.icon } }
    }

    /** One vertical panel of icons; [top] is its first cell's top, in view coordinates. */
    /**
     * One vertical panel of icons. [top] is the top of its visible part and [viewH] that part's
     * height; when the apps don't fit on screen the panel scrolls by [scroll].
     */
    private class Column(val items: List<AppEntry>, val index: Int, var extraCell: Boolean = false) {
        var top = 0f
        var viewH = 0f
        var scroll = 0f
        var contentH = 0f
        val cells: Int get() = items.size + if (extraCell) 1 else 0
        val maxScroll: Float get() = (contentH - viewH).coerceAtLeast(0f)
    }

    // With no favourites the recents take the column next to the edge. A close button with no
    // apps at all still gets a (tiny) column of its own.
    private val favColumn: Column? =
        if (favorites.isNotEmpty() || (recents.isEmpty() && showCloseFloating)) Column(favorites, 0) else null
    private val recentColumn: Column? =
        recents.takeIf { it.isNotEmpty() }?.let { Column(it, if (favColumn == null) 0 else 1) }

    init {
        // The close button sits at the foot of the column next to the edge, whichever that is.
        if (showCloseFloating) (favColumn ?: recentColumn)?.extraCell = true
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
    private val bandAlpha = Color.alpha(theme.band)
    private val scrim = Paint().apply { color = theme.scrim }
    private val panel = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = theme.band }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = px(if (theme.edgeGlow) 2f else 1.5f)
    }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = theme.glow }
    private val pill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = theme.pill }
    private val label = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = theme.pillText
        textSize = px(14f)
        isFakeBoldText = true
    }
    private val hint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = theme.hintText
        textSize = px(15f)
        textAlign = Paint.Align.CENTER
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFFF5A5F") }
    private val badgeRim = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val countText = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = px(10f)
        isFakeBoldText = true
        textAlign = Paint.Align.CENTER
    }
    private val closeLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = px(2.5f)
    }
    private val rect = RectF()

    // --- geometry -------------------------------------------------------------------------

    private val laidOut: Boolean get() = width > 0 && height > 0

    /** Centre x of column [index], sliding in from the edge with [p]. */
    private fun columnX(index: Int, p: Float = 1f): Float {
        val fromEdge = edgeGap + pad + colW / 2f + index * (colW + colGap)
        val slide = (1f - p.coerceIn(0f, 1f)) * px(36f)
        return if (onRightEdge) width - fromEdge + slide else fromEdge - slide
    }

    private fun columnHeight(c: Column): Float = c.cells * cell

    /**
     * Places every column between the status and navigation bars: next to the bubble or handle,
     * or at the top, middle or bottom (Settings). Columns too tall for the screen scroll.
     */
    private fun layoutColumns() {
        val lo = topInset + pad + px(8f)
        val hi = height - bottomInset - pad - px(8f)
        val avail = (hi - lo).coerceAtLeast(cell)
        val y = anchorScreenY - screenLoc[1]
        fun place(c: Column, centre: Float) {
            c.contentH = columnHeight(c)
            c.viewH = minOf(c.contentH, avail)
            c.scroll = c.scroll.coerceIn(0f, c.maxScroll)
            val wanted = when (position) {
                SidebarPosition.TOP -> lo
                SidebarPosition.CENTER -> (lo + hi - c.viewH) / 2f
                SidebarPosition.BOTTOM -> hi - c.viewH
                SidebarPosition.NEAR -> centre - c.viewH / 2f
            }
            c.top = wanted.coerceIn(lo, maxOf(lo, hi - c.viewH))
        }
        listOfNotNull(favColumn, recentColumn).forEach { place(it, y) }
        folderColumn?.let { c ->
            // Next to its folder, as far as the screen allows.
            val fav = favColumn ?: return@let
            c.contentH = columnHeight(c)
            c.viewH = minOf(c.contentH, avail)
            c.scroll = c.scroll.coerceIn(0f, c.maxScroll)
            val folderY = rowY(fav, folderRow)
            c.top = (folderY - c.viewH / 2f).coerceIn(lo, maxOf(lo, hi - c.viewH))
        }
    }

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
        if (ly < c.top - slack || ly > c.top + c.viewH + slack) return -1 to -1
        val inside = ly.coerceIn(c.top, c.top + c.viewH - 1f)
        val row = kotlin.math.floor((inside - c.top + c.scroll) / cell).toInt()
        return c.index to row.coerceIn(0, c.cells - 1)
    }

    // --- finger -----------------------------------------------------------------------------

    override fun updateFinger(rawX: Float, rawY: Float): Boolean {
        if (!laidOut) return false
        getLocationOnScreen(screenLoc)
        layoutColumns()
        lastRawX = rawX
        lastRawY = rawY
        val lx = rawX - screenLoc[0]
        val ly = rawY - screenLoc[1]
        if (onPick == null) updateAutoScroll(lx, ly)
        var (col, row) = hitTest(lx, ly)
        // Back in the favourites on another row: fold the open folder away.
        if (openFolder != null && col == 0 && row != folderRow) {
            closeFolder()
            val again = hitTest(lx, ly)
            col = again.first
            row = again.second
        }
        val column = columns.firstOrNull { it.index == col }
        val onClose = column != null && column.extraCell && row == column.items.size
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

    private var lastRawX = 0f
    private var lastRawY = 0f
    /** Sliding: the column being scrolled by resting near one of its ends, and which way. */
    private var autoColumn: Column? = null
    private var autoSpeed = 0f
    private val autoScroll = object : Runnable {
        override fun run() {
            val c = autoColumn ?: return
            val before = c.scroll
            c.scroll = (c.scroll + autoSpeed).coerceIn(0f, c.maxScroll)
            if (c.scroll == before) {
                autoColumn = null
                return
            }
            // Re-pick whatever is under the still finger now that the apps moved.
            updateFinger(lastRawX, lastRawY)
            invalidate()
            postOnAnimation(this)
        }
    }

    /** Finger resting near a long column's top or bottom: scroll it, faster closer to the end. */
    private fun updateAutoScroll(lx: Float, ly: Float) {
        val c = columns.firstOrNull { abs(lx - columnX(it.index)) < colW / 2f + px(24f) }
            ?.takeIf { it.maxScroll > 0f }
        val zone = cell * 0.8f
        val speed = when {
            c == null -> 0f
            ly < c.top + zone && c.scroll > 0f -> -px(14f) * ((c.top + zone - ly) / zone).coerceIn(0.2f, 1.5f)
            ly > c.top + c.viewH - zone && c.scroll < c.maxScroll ->
                px(14f) * ((ly - (c.top + c.viewH - zone)) / zone).coerceIn(0.2f, 1.5f)
            else -> 0f
        }
        if (speed == 0f) {
            autoColumn = null
            removeCallbacks(autoScroll)
            return
        }
        autoSpeed = speed
        if (autoColumn == null) {
            autoColumn = c
            postOnAnimation(autoScroll)
        } else {
            autoColumn = c
        }
    }

    /** Tap mode: the column a finger is dragging up or down, its start, and a fling after. */
    private var dragColumn: Column? = null
    private var dragging = false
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

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val pick = onPick ?: return false
        getLocationOnScreen(screenLoc)
        val lx = event.rawX - screenLoc[0]
        val ly = event.rawY - screenLoc[1]
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            scroller.forceFinished(true)
            flingColumn = null
            layoutColumns()
            dragColumn = columns.firstOrNull {
                it.maxScroll > 0f && abs(lx - columnX(it.index)) < colW / 2f &&
                    ly >= it.top && ly <= it.top + it.viewH
            }
            dragging = false
            dragStartY = ly
            dragStartScroll = dragColumn?.scroll ?: 0f
            velocity?.recycle()
            velocity = VelocityTracker.obtain()
        }
        velocity?.addMovement(event)
        val dc = dragColumn
        if (dc != null && event.actionMasked == MotionEvent.ACTION_MOVE) {
            if (!dragging && abs(ly - dragStartY) > touchSlop) {
                dragging = true
                selCol = -1
                selRow = -1
                selectedApp = null
                closeHover = false
            }
            if (dragging) {
                dc.scroll = (dragStartScroll - (ly - dragStartY)).coerceIn(0f, dc.maxScroll)
                invalidate()
                return true
            }
        }
        if (dragging && (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL)) {
            // Let go of a scroll: keep it going for a moment, and pick nothing.
            val vt = velocity
            if (vt != null && dc != null && event.actionMasked == MotionEvent.ACTION_UP) {
                vt.computeCurrentVelocity(1000)
                flingColumn = dc
                scroller.fling(0, dc.scroll.toInt(), 0, -vt.yVelocity.toInt(), 0, 0, 0, dc.maxScroll.toInt())
                postInvalidateOnAnimation()
            }
            dragging = false
            dragColumn = null
            velocity?.recycle()
            velocity = null
            return true
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE ->
                if (updateFinger(event.rawX, event.rawY) && Prefs.haptics(context)) {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                }
            MotionEvent.ACTION_UP -> {
                velocity?.recycle()
                velocity = null
                dragColumn = null
                updateFinger(event.rawX, event.rawY)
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
                    openFolderAt(selRow)
                    return true
                }
                onPick = null
                pick(sel)
            }
            MotionEvent.ACTION_CANCEL -> {
                closeHover = false
                onCloseFloating = null
                onPick = null
                pick(null)
            }
        }
        return true
    }

    // --- animation ----------------------------------------------------------------------------

    override fun show() {
        anim?.cancel()
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 200
            interpolator = DecelerateInterpolator(1.5f)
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
        removeCallbacks(autoScroll)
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
        scrim.alpha = (p * theme.scrimAlpha).toInt()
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
            val x = columnX(c.index, if (isFolder) minOf(p, folderProgress) else p)
            drawPanel(canvas, c, x, fade)
            canvas.save()
            canvas.clipRect(x - colW / 2f - px(12f), c.top, x + colW / 2f + px(12f), c.top + c.viewH)
            c.items.forEachIndexed { row, app ->
                val y = rowY(c, row)
                if (y < c.top - cell || y > c.top + c.viewH + cell) return@forEachIndexed
                val isSel = c.index == selCol && row == selRow && !closeHover
                val size = iconSize * (if (isSel) 1.2f else 1f) * (0.7f + 0.3f * fade)
                if (c === favColumn && openFolder != null && row == folderRow && !isSel) canvas.drawCircle(x, y, size * 0.66f, glow)
                if (isSel) {
                    canvas.drawCircle(x, y, size * 0.72f, glow)
                    selX = x
                    selY = y
                }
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
            if (c.extraCell) {
                val y = rowY(c, c.items.size)
                drawClose(canvas, x, y, fade)
                if (closeHover) {
                    selX = x
                    selY = y
                }
            }
            canvas.restore()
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

    /** Small arrows at a scrolling column's ends, where more apps are hidden. */
    private fun drawScrollHints(canvas: Canvas, c: Column, x: Float, fade: Float) {
        if (c.maxScroll <= 0f) return
        closeLine.color = theme.hintText
        closeLine.strokeWidth = px(2f)
        val a = px(5f)
        if (c.scroll > 1f) {
            closeLine.alpha = (fade * 170).toInt()
            val y = c.top - pad / 2f
            canvas.drawLine(x - a, y + a / 2f, x, y - a / 2f, closeLine)
            canvas.drawLine(x, y - a / 2f, x + a, y + a / 2f, closeLine)
        }
        if (c.scroll < c.maxScroll - 1f) {
            closeLine.alpha = (fade * 170).toInt()
            val y = c.top + c.viewH + pad / 2f
            canvas.drawLine(x - a, y - a / 2f, x, y + a / 2f, closeLine)
            canvas.drawLine(x, y + a / 2f, x + a, y - a / 2f, closeLine)
        }
        closeLine.strokeWidth = px(2.5f)
    }

    /** Rounded panel behind one column, with the theme's edge lines. */
    private fun drawPanel(canvas: Canvas, c: Column, x: Float, fade: Float) {
        val top = c.top - pad
        val bottom = c.top + c.viewH + pad
        rect.set(x - colW / 2f, top, x + colW / 2f, bottom)
        val r = colW / 2f
        panel.alpha = (fade * maxOf(bandAlpha, 170)).toInt()
        canvas.drawRoundRect(rect, r, r, panel)
        val color = theme.edgeOuter
        if (color != 0) {
            edge.color = color
            edge.alpha = (fade * Color.alpha(color)).toInt()
            if (theme.edgeGlow) edge.setShadowLayer(px(7f), 0f, 0f, color) else edge.clearShadowLayer()
            canvas.drawRoundRect(rect, r, r, edge)
        }
    }

    /** Close-all button at the foot of the favourites: a cross, dimmed with nothing open. */
    private fun drawClose(canvas: Canvas, x: Float, y: Float, fade: Float) {
        val active = floatingOpen > 0
        val f = fade * if (active) 1f else 0.45f
        val r = iconSize * 0.42f
        if (closeHover) canvas.drawCircle(x, y, r * 1.5f, glow)
        // A thin divider between the apps and the button.
        closeLine.color = theme.hintText
        closeLine.alpha = (fade * 70).toInt()
        closeLine.strokeWidth = px(1.5f)
        canvas.drawLine(x - colW * 0.28f, y - cell / 2f, x + colW * 0.28f, y - cell / 2f, closeLine)
        closeLine.strokeWidth = px(2.5f)
        closeLine.alpha = (f * 255).toInt()
        canvas.drawCircle(x, y, r, closeLine)
        val a = r * 0.42f
        canvas.drawLine(x - a, y - a, x + a, y + a, closeLine)
        canvas.drawLine(x + a, y - a, x - a, y + a, closeLine)
        if (active && fade > 0.5f) {
            val bx = x + r * 0.85f
            val by = y - r * 0.85f
            canvas.drawCircle(bx, by, px(9f), badgeRim)
            canvas.drawCircle(bx, by, px(7.5f), badgePaint)
            val n = if (floatingOpen > 9) "9+" else floatingOpen.toString()
            canvas.drawText(n, bx, by - (countText.descent() + countText.ascent()) / 2f, countText)
        }
    }

    /** Name in a pill just past the outermost column, level with the highlighted item. */
    private fun drawLabel(canvas: Canvas, text: String, y: Float, fade: Float) {
        val padText = px(10f)
        val name = TextUtils.ellipsize(text, label, width * 0.5f, TextUtils.TruncateAt.END).toString()
        val w = label.measureText(name) + padText * 2
        val h = label.textSize + padText * 1.4f
        val outer = (columns.maxOfOrNull { it.index } ?: 0)
        val gap = colW / 2f + px(10f)
        val left = if (onRightEdge) columnX(outer) - gap - w else columnX(outer) + gap
        val x = left.coerceIn(px(8f), width - w - px(8f))
        val top = y - h / 2f
        rect.set(x, top, x + w, top + h)
        pill.alpha = (fade * Color.alpha(theme.pill)).toInt()
        canvas.drawRoundRect(rect, h / 2f, h / 2f, pill)
        label.alpha = (fade * 255).toInt()
        canvas.drawText(name, x + padText, top + h / 2f - (label.descent() + label.ascent()) / 2f, label)
    }

    companion object {
        private const val ICON_DP = 44f
        /** Height of one row: an icon and the space around it. */
        private const val CELL_DP = 60f
        private const val COLUMN_DP = 66f
        private const val COLUMN_GAP_DP = 8f
        private const val PANEL_PAD_DP = 12f
        private const val FOLDER_DWELL_MS = 280L
    }
}
