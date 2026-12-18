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
 * one per app whose shortcut and bubble intent are the app's own launcher intent. SystemUI then
 * starts the app itself as a new document task inside the bubble: the same thing it does for
 * the launcher's "Bubble" option. This works on Android 11 and later, not only on Pixels.
 *
 * The user has to let Halo's conversations bubble (Settings > Notifications > Bubbles).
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
     * Apps whose main screen is "singleTask" or "singleInstance" (Telegram, for one) always
     * return to their own task. In a bubble that leaves an empty window behind, plus a second
     * bubble icon, so these open full screen instead.
     */
    fun opensOwnTask(context: Context, component: ComponentName): Boolean {
        val pm = context.packageManager
        var info = runCatching { pm.getActivityInfo(component, 0) }.getOrNull() ?: return false
        // Launcher icons are often an <activity-alias>: what counts is the activity it points to.
        info.targetActivity?.let { target ->
            runCatching { pm.getActivityInfo(ComponentName(component.packageName, target), 0) }
                .getOrNull()?.let { info = it }
        }
        return info.launchMode == ActivityInfo.LAUNCH_SINGLE_TASK ||
            info.launchMode == ActivityInfo.LAUNCH_SINGLE_INSTANCE ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                info.launchMode == ActivityInfo.LAUNCH_SINGLE_INSTANCE_PER_TASK)
    }

    /**
     * Clears bubbles Halo opened for apps that can't stay in one (from older versions, before
     * [opensOwnTask]); they were left behind as empty "ghost" bubbles.
     */
    fun removeGhosts(context: Context) {
        if (!supported) return
        val nm = context.getSystemService(NotificationManager::class.java)
        runCatching { nm.activeNotifications }.getOrDefault(emptyArray())
            .filter { it.notification.channelId == CHANNEL_ID }
            .forEach { sbn ->
                val component = sbn.notification.extras.getString(EXTRA_COMPONENT)
                    ?.let(ComponentName::unflattenFromString)
                    ?: context.packageManager.getLaunchIntentForPackage(
                        sbn.notification.shortcutId?.removePrefix(SHORTCUT_PREFIX) ?: return@forEach,
                    )?.component
                    ?: return@forEach
                if (opensOwnTask(context, component)) nm.cancel(sbn.tag, sbn.id)
            }
        // The conversation shortcuts behind those bubbles too: SystemUI keeps a bubble around
        // as long as its shortcut lives, even once the notification is gone.
        val sm = context.getSystemService(ShortcutManager::class.java)
        val stale = runCatching { sm.getShortcuts(ShortcutManager.FLAG_MATCH_DYNAMIC) }.getOrDefault(emptyList())
            .filter { it.id.startsWith(SHORTCUT_PREFIX) }
            .filter { sc ->
                val pkg = sc.id.removePrefix(SHORTCUT_PREFIX)
                val component = context.packageManager.getLaunchIntentForPackage(pkg)?.component
                component == null || opensOwnTask(context, component)
            }
            .map { it.id }
        removeShortcuts(context, stale)
    }

    private fun removeShortcuts(context: Context, ids: List<String>) {
        if (ids.isEmpty() || !supported) return
        val sm = context.getSystemService(ShortcutManager::class.java)
        runCatching { sm.removeLongLivedShortcuts(ids) }
        runCatching { sm.removeDynamicShortcuts(ids) }
    }

    private const val EXTRA_COMPONENT = "com.yogeshpaliyal.halo.FLOATING_COMPONENT"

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
        // Started by SystemUI straight into the bubble, like the launcher's own app bubbles do.
        val launchIntent = launchIntent(component)

        // A bubble has to belong to a conversation, and a conversation needs a long-lived shortcut.
        val shortcut = ShortcutInfo.Builder(context, shortcutId)
            .setShortLabel(label)
            .setLongLabel(label)
            .setIcon(icon)
            .setIntent(launchIntent)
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
        val pending = PendingIntent.getActivity(context, notificationId(component), launchIntent, flags)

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
            .addExtras(android.os.Bundle().apply { putString(EXTRA_COMPONENT, component.flattenToString()) })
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

    /** How many floating windows Halo has open (bubbles the user dragged away don't count). */
    fun openCount(context: Context): Int {
        if (!supported) return 0
        val nm = context.getSystemService(NotificationManager::class.java)
        return runCatching { nm.activeNotifications }.getOrDefault(emptyArray())
            .count { it.notification.channelId == CHANNEL_ID && (it.notification.flags and Notification.FLAG_BUBBLE) != 0 }
    }

    /** Closes every floating window Halo opened (removing a bubble's notification closes it). Returns how many. */
    fun closeAll(context: Context): Int {
        if (!supported) return 0
        val nm = context.getSystemService(NotificationManager::class.java)
        val ours = runCatching { nm.activeNotifications }.getOrDefault(emptyArray())
            .filter { it.notification.channelId == CHANNEL_ID }
        ours.forEach { nm.cancel(it.tag, it.id) }
        // Drop every floating-window shortcut as well, so no bubble can linger on without one.
        val sm = context.getSystemService(ShortcutManager::class.java)
        val ids = runCatching { sm.getShortcuts(ShortcutManager.FLAG_MATCH_DYNAMIC) }.getOrDefault(emptyList())
            .map { it.id }
            .filter { it.startsWith(SHORTCUT_PREFIX) }
        removeShortcuts(context, ids)
        return ours.size
    }

    /** The app's main screen as a new document, so each bubble gets a task of its own. */
    private fun launchIntent(component: ComponentName): Intent =
        Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(component)
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_NEW_DOCUMENT or
                    Intent.FLAG_ACTIVITY_MULTIPLE_TASK,
            )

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
