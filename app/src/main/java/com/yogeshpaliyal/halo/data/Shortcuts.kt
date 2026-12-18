package com.yogeshpaliyal.halo.data

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import com.yogeshpaliyal.halo.R
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * A user-made item for the dial: a web link, or a shortcut that another app handed over
 * through Android's "add shortcut" screen (a contact to call, a bookmark, directions home…).
 * Stored as JSON; favourites refer to it as "shortcut:<id>".
 */
data class Shortcut(
    val id: String,
    val label: String,
    /** [Intent.toUri] of what opens; for links it's an ACTION_VIEW of [url]. */
    val intentUri: String,
    /** Set for links; null for app shortcuts. */
    val url: String? = null,
) {
    val key: String get() = Shortcuts.PREFIX + id
    val isLink: Boolean get() = url != null
}

object Shortcuts {
    const val PREFIX = "shortcut:"
    /** Upper bound so a stuck loop can't fill prefs; far more than the dial can show. */
    private const val MAX = 40

    fun isShortcutKey(key: String) = key.startsWith(PREFIX)

    fun all(context: Context): List<Shortcut> {
        val json = Prefs.shortcutsJson(context) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Shortcut(
                    id = o.getString("id"),
                    label = o.optString("label"),
                    intentUri = o.getString("intent"),
                    url = if (o.has("url")) o.getString("url") else null,
                )
            }
        }.getOrDefault(emptyList())
    }

    fun get(context: Context, key: String): Shortcut? =
        if (!isShortcutKey(key)) null else all(context).firstOrNull { it.key == key }

    private fun write(context: Context, list: List<Shortcut>) {
        val arr = JSONArray()
        list.forEach { s ->
            val o = JSONObject().put("id", s.id).put("label", s.label).put("intent", s.intentUri)
            s.url?.let { o.put("url", it) }
            arr.put(o)
        }
        Prefs.setShortcutsJson(context, arr.toString())
    }

    /**
     * Turns what the user typed into a link Halo can open: "example.com" becomes
     * "https://example.com". Null when it isn't a usable address.
     */
    fun normalizeUrl(input: String): String? {
        val text = input.trim()
        if (text.isEmpty() || text.any { it.isWhitespace() }) return null
        val withScheme = if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(text)) text else "https://$text"
        val uri = Uri.parse(withScheme)
        val scheme = uri.scheme?.lowercase() ?: return null
        // Only things a link should open. file: and content: could point into Halo's own storage.
        if (scheme !in ALLOWED_SCHEMES) return null
        if ((scheme == "http" || scheme == "https") && uri.host.isNullOrEmpty()) return null
        return withScheme
    }

    private val ALLOWED_SCHEMES = setOf("http", "https", "tel", "mailto", "sms", "smsto", "geo", "market")

    /** A label for a link when the user leaves the name blank: its host, without "www.". */
    fun defaultLinkLabel(url: String): String {
        val uri = Uri.parse(url)
        return uri.host?.removePrefix("www.")?.takeIf { it.isNotEmpty() } ?: uri.schemeSpecificPart.orEmpty().take(24)
    }

    /**
     * Saves a new or edited link and, if it's new, adds it to favourites when there's room.
     * Returns false when it was saved but favourites were already full.
     */
    fun saveLink(context: Context, id: String?, label: String, url: String): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        val shortcut = Shortcut(
            id = id ?: newId(),
            label = label.trim().ifEmpty { defaultLinkLabel(url) }.take(MAX_LABEL),
            intentUri = intent.toUri(Intent.URI_INTENT_SCHEME),
            url = url,
        )
        return save(context, shortcut)
    }

    /**
     * Saves a shortcut another app returned from its "add shortcut" screen. Some apps only hand
     * back something the home screen can use; [ShortcutResult] says which way it went.
     */
    fun saveFromApp(context: Context, data: Intent?, fallbackLabel: String): ShortcutResult {
        if (data == null) return ShortcutResult.CANCELLED
        @Suppress("DEPRECATION")
        val target: Intent? = if (Build.VERSION.SDK_INT >= 33) {
            data.getParcelableExtra(Intent.EXTRA_SHORTCUT_INTENT, Intent::class.java)
        } else {
            data.getParcelableExtra(Intent.EXTRA_SHORTCUT_INTENT)
        }
        if (target == null) {
            // Newer apps may only hand back a "pin request", which Android lets just the
            // default home app accept.
            return ShortcutResult.HOME_ONLY
        }
        val safe = sanitize(context, target) ?: return ShortcutResult.UNSUPPORTED
        @Suppress("DEPRECATION")
        val name = data.getStringExtra(Intent.EXTRA_SHORTCUT_NAME)?.trim().orEmpty()
            .ifEmpty { fallbackLabel }.ifEmpty { context.getString(R.string.tag_shortcut) }
        val id = newId()
        saveIcon(context, id, iconFromResult(context, data))
        val ok = save(context, Shortcut(id, name.take(MAX_LABEL), safe.toUri(Intent.URI_INTENT_SCHEME)))
        return if (ok) ShortcutResult.ADDED else ShortcutResult.ADDED_FAVORITES_FULL
    }

    fun rename(context: Context, key: String, label: String) {
        val s = get(context, key) ?: return
        val clean = label.trim()
        if (clean.isEmpty()) return
        save(context, s.copy(label = clean.take(MAX_LABEL)))
    }

    private fun save(context: Context, shortcut: Shortcut): Boolean {
        val list = all(context).toMutableList()
        val i = list.indexOfFirst { it.id == shortcut.id }
        if (i >= 0) list[i] = shortcut else {
            if (list.size >= MAX) list.removeAt(0)
            list += shortcut
        }
        write(context, list)
        val favs = Prefs.favorites(context)
        if (shortcut.key in favs) {
            Prefs.setFavorites(context, favs) // pings listeners so the dial reloads
            return true
        }
        if (i >= 0) return true // edited one that isn't a favourite: leave it that way
        if (favs.size >= Prefs.maxFavorites(context)) return false
        Prefs.setFavorites(context, favs + shortcut.key)
        return true
    }

    /** Deletes the shortcut, its icon and its favourite slot (and any folder or gesture use). */
    fun delete(context: Context, key: String) {
        val s = get(context, key) ?: return
        write(context, all(context).filterNot { it.key == key })
        iconFile(context, s.id).delete()
        Prefs.setFavorites(context, Prefs.favorites(context) - key)
        Folders.removeItem(context, key)
    }

    /** Opens [shortcut] from Halo's service. False (with a toast) if nothing can open it any more. */
    fun open(context: Context, shortcut: Shortcut): Boolean {
        val intent = runCatching { Intent.parseUri(shortcut.intentUri, Intent.URI_INTENT_SCHEME) }.getOrNull()
            ?.let { if (shortcut.isLink) it else sanitize(context, it) }
            ?: return failed(context)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            failed(context)
        } catch (_: SecurityException) {
            // The app pointed its shortcut at a screen only it (or the home app) may open.
            failed(context)
        }
    }

    private fun failed(context: Context): Boolean {
        Toast.makeText(context, R.string.shortcut_open_failed, Toast.LENGTH_SHORT).show()
        return false
    }

    /**
     * Another app's intent is launched with Halo's identity, so it must never reach Halo's own
     * screens, carry URI grants or hide a second intent in a selector.
     */
    private fun sanitize(context: Context, intent: Intent): Intent? {
        val copy = Intent(intent)
        copy.selector = null
        copy.flags = copy.flags and (
            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
            ).inv()
        copy.clipData = null
        val own = context.packageName
        if (copy.`package` == own || copy.component?.packageName == own) return null
        val resolved = context.packageManager.resolveActivity(copy, 0)?.activityInfo ?: return null
        if (resolved.packageName == own) return null
        return copy
    }

    // --- icons --------------------------------------------------------------------------

    /**
     * App shortcuts keep the icon their app gave (saved as a file). Links show the icon of the
     * app that opens them, so a YouTube link looks like YouTube; else a plain link icon.
     */
    fun icon(context: Context, shortcut: Shortcut): Drawable {
        if (!shortcut.isLink) {
            val file = iconFile(context, shortcut.id)
            BitmapFactory.decodeFile(file.path)?.let { return BitmapDrawable(context.resources, it) }
        }
        val intent = runCatching { Intent.parseUri(shortcut.intentUri, Intent.URI_INTENT_SCHEME) }.getOrNull()
        if (intent != null) {
            val info = context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo
            // "android" means the chooser: no single app opens it.
            if (info != null && info.packageName != "android" && info.packageName != context.packageName) {
                runCatching { context.packageManager.getApplicationIcon(info.packageName) }.getOrNull()?.let { return it }
            }
        }
        return ContextCompat.getDrawable(context, R.drawable.ic_action_link)!!
    }

    private fun iconFromResult(context: Context, data: Intent): Bitmap? {
        @Suppress("DEPRECATION")
        val bitmap: Bitmap? = if (Build.VERSION.SDK_INT >= 33) {
            data.getParcelableExtra(Intent.EXTRA_SHORTCUT_ICON, Bitmap::class.java)
        } else {
            data.getParcelableExtra(Intent.EXTRA_SHORTCUT_ICON)
        }
        if (bitmap != null) return bitmap
        @Suppress("DEPRECATION")
        val res: Intent.ShortcutIconResource? = if (Build.VERSION.SDK_INT >= 33) {
            data.getParcelableExtra(Intent.EXTRA_SHORTCUT_ICON_RESOURCE, Intent.ShortcutIconResource::class.java)
        } else {
            data.getParcelableExtra(Intent.EXTRA_SHORTCUT_ICON_RESOURCE)
        }
        res ?: return null
        return runCatching {
            val r = context.packageManager.getResourcesForApplication(res.packageName)
            val id = r.getIdentifier(res.resourceName, null, null)
            @Suppress("DEPRECATION")
            r.getDrawable(id).toBitmap(ICON_PX, ICON_PX)
        }.getOrNull()
    }

    private fun saveIcon(context: Context, id: String, bitmap: Bitmap?) {
        bitmap ?: return
        runCatching {
            val file = iconFile(context, id)
            file.parentFile?.mkdirs()
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private fun iconFile(context: Context, id: String) = File(File(context.filesDir, "shortcuts"), "$id.png")

    private fun newId() = UUID.randomUUID().toString().take(8)

    private const val MAX_LABEL = 32
    private const val ICON_PX = 192
}

/** What happened after another app's "add shortcut" screen closed. */
enum class ShortcutResult { ADDED, ADDED_FAVORITES_FULL, CANCELLED, HOME_ONLY, UNSUPPORTED }
