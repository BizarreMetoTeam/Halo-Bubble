package com.yogeshpaliyal.halo.overlay

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.LocusId
import android.content.pm.ActivityInfo
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.annotation.RequiresApi
import com.yogeshpaliyal.halo.R
import com.yogeshpaliyal.halo.data.AppEntry
import com.yogeshpaliyal.halo.data.Prefs

/**
 * Opens apps in a floating window: a real system bubble, the same one the Pixel Launcher's
 * "Bubble" menu item makes on Android 17.
 *
 * Android gives no public way to ask SystemUI for an "app bubble" (only the default launcher
 * can), but any app may post a conversation notification that shows as a bubble. So Halo posts
 * one per app, its bubble opens [FloatingHostActivity] inside the floating window, and that
 * activity starts the chosen app *without* FLAG_ACTIVITY_NEW_TASK, so the app's screen opens in
 * the same task, inside the bubble. This works on Android 11 and later, not only on Pixels.
 *
 * Limits: the user has to let Halo's conversations bubble (Settings > Notifications > Bubbles),
 * and apps whose main screen is "singleTask"/"singleInstance" always start their own task, so
 * [canOpen] leaves those to open normally, full screen.
 */
object FloatingWindows {
    private const val TAG = "HaloFloating"
    private const val CHANNEL_ID = "floating_windows"
    private const val SHORTCUT_PREFIX = "float:"
    private const val SCHEME = "halo-float"
    private const val ICON_PX = 192

    /** Notification bubbles that can hold any activity arrived in Android 11. */
    val supported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    /** Whether the system will actually show Halo's notifications as bubbles. */
    fun allowed(context: Context): Boolean {
        if (!supported) return false
        val nm = context.getSystemService(NotificationManager::class.java)
        if (!nm.areNotificationsEnabled()) return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            nm.areBubblesEnabled() && when (nm.bubblePreference) {
                NotificationManager.BUBBLE_PREFERENCE_ALL -> true
                NotificationManager.BUBBLE_PREFERENCE_SELECTED ->
                    nm.getNotificationChannel(CHANNEL_ID)?.canBubble() == true
                else -> false
            }
        } else {
            @Suppress("DEPRECATION")
            nm.areBubblesAllowed()
        }
    }

    /** Halo's "Bubbles" page in Settings, where "All conversations can bubble" is switched on. */
    fun settingsIntent(context: Context): Intent =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(Settings.ACTION_APP_NOTIFICATION_BUBBLE_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        } else {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Only plain apps of the personal profile can be hosted in Halo's own task. */
    fun canOpen(context: Context, app: AppEntry): Boolean =
        supported && Prefs.floatingWindows(context) && app.isApp && app.available &&
            app.component != null && app.user == Process.myUserHandle() &&
            app.packageName != context.packageName && !opensOwnTask(context, app.component) &&
            allowed(context)

    /**
     * Opens [app] in a bubble. The notification has to be posted while Halo is on screen, or
     * Android won't expand the bubble by itself, so a see-through [FloatingPostActivity] posts it.
     */
    fun open(context: Context, app: AppEntry): Boolean {
        val component = app.component ?: return false
        val intent = Intent(context, FloatingPostActivity::class.java)
            .setData(uriFor(component))
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION or
                    Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS or
                    Intent.FLAG_ACTIVITY_NO_HISTORY,
            )
        return runCatching { context.startActivity(intent) }
            .onFailure { Log.w(TAG, "Couldn't open the poster", it) }
            .isSuccess
    }

    private fun uriFor(component: ComponentName): Uri =
        Uri.Builder().scheme(SCHEME).authority(component.packageName)
            .appendPath(component.className).build()

    fun componentFrom(intent: Intent?): ComponentName? {
        val data = intent?.data ?: return null
        if (data.scheme != SCHEME) return null
        val pkg = data.authority ?: return null
        val cls = data.lastPathSegment ?: return null
        return ComponentName(pkg, cls)
    }

    private fun notificationId(component: ComponentName) = component.packageName.hashCode()

    /** Posts (or re-posts) the bubble for [component]. Call only while an activity is resumed. */
    @RequiresApi(Build.VERSION_CODES.R)
    fun post(context: Context, component: ComponentName): Boolean {
        val pm = context.packageManager
        val info = runCatching { pm.getActivityInfo(component, 0) }.getOrNull() ?: return false
        val label = info.loadLabel(pm).toString()
        val icon = Icon.createWithBitmap(
            render(runCatching { pm.getActivityIcon(component) }.getOrElse { info.loadIcon(pm) }),
        )
        val nm = context.getSystemService(NotificationManager::class.java)
        ensureChannel(context, nm)

        val shortcutId = SHORTCUT_PREFIX + component.packageName
        val person = Person.Builder().setName(label).setIcon(icon).setKey(shortcutId).setImportant(true).build()
        val hostIntent = Intent(context, FloatingHostActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .setData(uriFor(component))

        // A bubble has to belong to a conversation, and a conversation needs a long-lived shortcut.
        val shortcut = ShortcutInfo.Builder(context, shortcutId)
            .setShortLabel(label)
            .setLongLabel(label)
            .setIcon(icon)
            .setIntent(hostIntent)
            .setPerson(person)
            .setLongLived(true)
            .setLocusId(LocusId(shortcutId))
            .setCategories(setOf(SHORTCUT_CATEGORY))
            .build()
        runCatching { context.getSystemService(ShortcutManager::class.java).pushDynamicShortcut(shortcut) }
            .onFailure { Log.w(TAG, "Couldn't publish the shortcut", it); return false }

        var flags = PendingIntent.FLAG_UPDATE_CURRENT
        // Android 12+ refuses bubbles whose intent can't be filled in by SystemUI.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) flags = flags or PendingIntent.FLAG_MUTABLE
        val pending = PendingIntent.getActivity(context, notificationId(component), hostIntent, flags)

        val bubble = Notification.BubbleMetadata.Builder(pending, icon)
            .setDesiredHeightResId(R.dimen.floating_window_height)
            .setAutoExpandBubble(true)
            .setSuppressNotification(true)
            .build()

        val me = Person.Builder().setName(context.getString(R.string.floating_you)).build()
        val style = Notification.MessagingStyle(me)
            .addMessage(context.getString(R.string.floating_message, label), System.currentTimeMillis(), person)

        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(label)
            .setContentText(context.getString(R.string.floating_message, label))
            .setContentIntent(pending)
            .setShortcutId(shortcutId)
            .setLocusId(LocusId(shortcutId))
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setStyle(style)
            .setBubbleMetadata(bubble)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .build()

        val id = notificationId(component)
        // A bubble the user dragged away keeps its notification without the bubble flag. Posting
        // over it wouldn't bring the bubble back, so clear it first. A live bubble is just updated,
        // which expands it again and keeps the app inside as it was.
        val existing = nm.activeNotifications.firstOrNull { it.id == id }
        if (existing != null && (existing.notification.flags and Notification.FLAG_BUBBLE) == 0) nm.cancel(id)
        return runCatching { nm.notify(id, notification) }
            .onFailure { Log.w(TAG, "Couldn't post the bubble", it) }
            .isSuccess
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun ensureChannel(context: Context, nm: NotificationManager) {
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.floating_channel),
            // High so the bubble can expand on its own; the notification itself is suppressed.
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = context.getString(R.string.floating_channel_body)
            setAllowBubbles(true)
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun render(drawable: Drawable): Bitmap {
        val bitmap = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, ICON_PX, ICON_PX)
        drawable.draw(canvas)
        return bitmap
    }

    /** Main screens that always start their own task, so they can't live inside the bubble. */
    fun opensOwnTask(context: Context, component: ComponentName): Boolean {
        val info = runCatching { context.packageManager.getActivityInfo(component, 0) }.getOrNull()
            ?: return false
        return info.launchMode == ActivityInfo.LAUNCH_SINGLE_TASK ||
            info.launchMode == ActivityInfo.LAUNCH_SINGLE_INSTANCE ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                info.launchMode == ActivityInfo.LAUNCH_SINGLE_INSTANCE_PER_TASK)
    }

    private const val SHORTCUT_CATEGORY = "com.yogeshpaliyal.halo.category.FLOATING_WINDOW"

    @Suppress("DEPRECATION")
    internal fun Activity.noAnimation() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(Activity.OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            overridePendingTransition(0, 0)
        }
    }
}

/**
 * See-through and gone at once: posts the bubble while Halo counts as "on screen", which is
 * what lets the bubble open by itself instead of waiting to be tapped.
 */
class FloatingPostActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        with(FloatingWindows) { noAnimation() }
        val component = FloatingWindows.componentFrom(intent)
        val posted = component != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            FloatingWindows.post(this, component)
        if (!posted && component != null) {
            // Never leave the user with nothing: open the app the usual way.
            runCatching {
                startActivity(
                    Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                        .setComponent(component)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED),
                )
            }
        }
        finish()
        with(FloatingWindows) { noAnimation() }
    }
}

/**
 * Runs inside the bubble. Starts the chosen app in this same task, so it shows in the floating
 * window, then steps out of the way.
 */
class FloatingHostActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val component = FloatingWindows.componentFrom(intent)
        if (component == null) {
            finish()
            return
        }
        // No FLAG_ACTIVITY_NEW_TASK: the app's screen joins this task, the one in the bubble.
        val launch = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(component)
        runCatching { startActivity(launch) }
            .onFailure {
                Log.w("HaloFloating", "Couldn't start $component in the bubble", it)
                Toast.makeText(this, R.string.floating_failed, Toast.LENGTH_SHORT).show()
            }
        finish()
        with(FloatingWindows) { noAnimation() }
    }
}
