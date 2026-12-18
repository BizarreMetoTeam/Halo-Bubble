package com.yogeshpaliyal.halo.overlay

import android.content.Context
import android.view.View
import com.yogeshpaliyal.halo.data.AppEntry

/**
 * What [HaloService] needs from the full-screen menu that opens from the bubble, whichever
 * layout it uses: the half-ring dial ([RadialMenuView]) or the edge panel ([SidebarMenuView]).
 *
 * Two modes, as for the dial: in hold mode the window is non-touchable and the bubble forwards
 * the finger through [updateFinger]; in tap mode [onPick] is set and the view takes touches.
 */
abstract class MenuOverlay(context: Context) : View(context) {

    /** App under the finger, or null. */
    abstract val selected: AppEntry?

    /** Tap mode: called once with the chosen app, or null to dismiss. */
    abstract var onPick: ((AppEntry?) -> Unit)?

    /** Tap mode: called once when a snooze time is tapped. */
    abstract var onSnoozePick: ((SnoozeChoice) -> Unit)?

    /** True while the finger is on the snooze button itself. */
    abstract val onSnoozeButton: Boolean

    /** The snooze time under the finger, if any. */
    abstract val snoozeChoice: SnoozeChoice?

    abstract var onBrightnessLocked: (() -> Unit)?
    abstract var onVolumeBlocked: ((Int) -> Unit)?

    /** True while the finger is on the "close floating windows" button. */
    abstract val onCloseButton: Boolean

    /** Tap mode: called once when the "close floating windows" button is tapped. */
    abstract var onCloseFloating: (() -> Unit)?

    /** Returns true when the highlighted item changed (used for a haptic tick). */
    abstract fun updateFinger(rawX: Float, rawY: Float): Boolean

    /** Finger lifted. True when it was on a slider, so the lift picks no app. */
    abstract fun endSlider(): Boolean

    /** Opens the highlighted folder right away (finger lifted on it). */
    abstract fun openSelectedFolder()

    abstract fun show()

    /** Closing animation, then [onEnd]. */
    abstract fun dismiss(onEnd: () -> Unit)
}
