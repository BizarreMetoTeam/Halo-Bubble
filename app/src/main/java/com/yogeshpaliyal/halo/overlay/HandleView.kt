package com.yogeshpaliyal.halo.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.yogeshpaliyal.halo.data.Prefs
import kotlin.math.abs

/**
 * The "Edge handle" trigger: a thin line at the screen edge instead of the bubble, like the
 * smart sidebar on OnePlus phones.
 *
 * Swipe it inwards and the sidebar slides in: keep sliding onto an app and let go to open it,
 * or let go anywhere and tap an app. A tap on the line opens the sidebar too. Sliding along the
 * line moves it up or down the edge.
 */
@SuppressLint("ViewConstructor")
class HandleView(
    context: Context,
    private val onRightEdge: Boolean,
    private val listener: Listener,
) : View(context) {

    interface Listener {
        /** Swiped inwards: open the sidebar under the finger. */
        fun onHandleOpen(rawX: Float, rawY: Float)
        fun onHandleMove(rawX: Float, rawY: Float)
        fun onHandleRelease(rawX: Float, rawY: Float)
        fun onHandleCancel()
        fun onHandleTap()
        /** Sliding along the edge: move the handle so its centre follows [rawY]. */
        fun onHandleDrag(rawY: Float)
        fun onHandleDragEnd()
    }

    private enum class State { IDLE, PRESSED, OPEN, DRAG }

    private var state = State.IDLE
    private var downX = 0f
    private var downY = 0f
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val density = resources.displayMetrics.density

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    /** A darker rim so the line still shows on white screens. */
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.STROKE
        strokeWidth = density
    }
    private val rect = RectF()
    private val exclusion = Rect()

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        // Gesture navigation treats a swipe in from the edge as "back". Over the handle, the
        // swipe is ours: ask the system to leave it alone (Android 10+).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            exclusion.set(0, 0, width, height)
            systemGestureExclusionRects = listOf(exclusion)
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = LINE_WIDTH_DP * density
        val inset = LINE_INSET_DP * density
        val len = height * LINE_LENGTH
        val pressed = state != State.IDLE
        val x = if (onRightEdge) width - inset - w else inset
        val top = (height - len) / 2f
        rect.set(x, top, x + w, top + len)
        line.alpha = if (pressed) 235 else 150
        rim.alpha = if (pressed) 70 else 45
        canvas.drawRoundRect(rect, w / 2f, w / 2f, line)
        canvas.drawRoundRect(rect, w / 2f, w / 2f, rim)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
                state = State.PRESSED
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                val inward = if (onRightEdge) downX - event.rawX else event.rawX - downX
                val along = event.rawY - downY
                when (state) {
                    State.PRESSED -> when {
                        inward > slop * OPEN_SLOP && inward > abs(along) -> {
                            state = State.OPEN
                            if (Prefs.haptics(context)) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            listener.onHandleOpen(event.rawX, event.rawY)
                        }
                        abs(along) > slop * DRAG_SLOP && abs(along) > inward -> state = State.DRAG
                    }
                    State.OPEN -> listener.onHandleMove(event.rawX, event.rawY)
                    State.DRAG -> listener.onHandleDrag(event.rawY)
                    State.IDLE -> Unit
                }
            }
            MotionEvent.ACTION_UP -> {
                when (state) {
                    State.PRESSED -> listener.onHandleTap()
                    State.OPEN -> listener.onHandleRelease(event.rawX, event.rawY)
                    State.DRAG -> listener.onHandleDragEnd()
                    State.IDLE -> Unit
                }
                state = State.IDLE
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> {
                when (state) {
                    State.OPEN -> listener.onHandleCancel()
                    State.DRAG -> listener.onHandleDragEnd()
                    else -> Unit
                }
                state = State.IDLE
                invalidate()
            }
        }
        return true
    }

    companion object {
        /** Window size: wide enough to catch a thumb, tall enough to find. */
        const val TOUCH_WIDTH_DP = 22f
        const val TOUCH_HEIGHT_DP = 120f
        private const val LINE_WIDTH_DP = 4f
        private const val LINE_INSET_DP = 3f
        /** Share of the window's height the line covers. */
        private const val LINE_LENGTH = 0.62f
        /** Swipe this many touch slops inwards to open; slide this many along to move. */
        private const val OPEN_SLOP = 1.5f
        private const val DRAG_SLOP = 2f
    }
}
