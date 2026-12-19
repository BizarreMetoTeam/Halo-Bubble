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
 * Swipe it inwards and the sidebar slides in, then tap an app. A plain tap does nothing, and the
 * strip is kept narrow so taps near the edge mostly reach the app underneath. Its height is set in
 * the app (a slider), so a slide along the line does nothing and can't move it by accident.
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
    }

    /** [IGNORED]: the finger slid along the edge instead of in; the rest of that touch does nothing. */
    private enum class State { IDLE, PRESSED, OPEN, IGNORED }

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
        val len = (height - 2 * END_PAD_DP * density).coerceAtLeast(w)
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
                        abs(along) > slop * DRAG_SLOP && abs(along) > inward -> state = State.IGNORED
                    }
                    State.OPEN -> listener.onHandleMove(event.rawX, event.rawY)
                    State.IGNORED, State.IDLE -> Unit
                }
            }
            MotionEvent.ACTION_UP -> {
                when (state) {
                    // Only a swipe opens the sidebar; a plain tap is ignored.
                    State.OPEN -> listener.onHandleRelease(event.rawX, event.rawY)
                    State.PRESSED, State.IGNORED, State.IDLE -> Unit
                }
                state = State.IDLE
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> {
                when (state) {
                    State.OPEN -> listener.onHandleCancel()
                    else -> Unit
                }
                state = State.IDLE
                invalidate()
            }
        }
        return true
    }

    companion object {
        /**
         * Window size. Narrow, so taps near the edge reach the app below (an overlay can't pass
         * a touch on), yet a swipe from the screen edge still starts inside it.
         */
        const val TOUCH_WIDTH_DP = 14f
        /** Landscape: the strip widens towards the system's back-swipe zone, up to this. */
        const val LANDSCAPE_TOUCH_WIDTH_DP = 24f
        /** The swipe area reaches this far past each end of the line (its length is a setting). */
        const val END_PAD_DP = 6f
        private const val LINE_WIDTH_DP = 4f
        private const val LINE_INSET_DP = 3f
        /** Swipe this many touch slops inwards to open; this many along the edge and it's ignored. */
        private const val OPEN_SLOP = 1.5f
        private const val DRAG_SLOP = 2f
    }
}
