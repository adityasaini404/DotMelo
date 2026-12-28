package com.dotmelo.music.utils

import android.app.Dialog
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import com.dotmelo.music.BuildConfig
import com.dotmelo.music.music.DotGridCardDrawable
import com.dotmelo.music.music.MusicHaptics
import com.dotmelo.music.music.MusicThemeManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject

/**
 * Checks GitHub Releases (`adityasaini404/DotMelo`) for newer app versions and lets users
 * download the matching ABI APK directly or open the release notes inside DotMelo.
 */
object AppUpdateManager {

    private const val REPO_API = "https://api.github.com/repos/adityasaini404/DotMelo/releases/latest"
    private const val RELEASES_WEB = "https://github.com/adityasaini404/DotMelo/releases/latest"
    private const val PREFS = "dotmelo_updater_prefs"
    private const val KEY_LAST_CHECK_MS = "last_update_check_ms"
    private const val KEY_SKIPPED_TAG = "skipped_version_tag"
    private const val CHECK_INTERVAL_MS = 12 * 60 * 60 * 1000L

    data class ReleaseInfo(
        val tagName: String,
        val title: String,
        val changelog: String,
        val releaseUrl: String,
        val apkUrl: String,
        val apkName: String,
        val apkSizeBytes: Long
    )

    suspend fun checkForUpdate(
        context: Context,
        force: Boolean = false
    ): ReleaseInfo? = withContext(Dispatchers.IO) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (!force && now - prefs.getLong(KEY_LAST_CHECK_MS, 0L) < CHECK_INTERVAL_MS) {
            return@withContext null
        }

        val bodyStr = runCatching {
            val req = Request.Builder()
                .url(REPO_API)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "DotMelo-Android/${BuildConfig.VERSION_NAME}")
                .build()
            NetClient.httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching ""
                resp.body?.string().orEmpty()
            }
        }.getOrDefault("")
        if (bodyStr.isBlank()) return@withContext null

        prefs.edit().putLong(KEY_LAST_CHECK_MS, now).apply()

        val json = runCatching { JSONObject(bodyStr) }.getOrNull() ?: return@withContext null
        if (json.optBoolean("draft", false)) return@withContext null

        val tag = json.optString("tag_name").trim()
        if (tag.isBlank()) return@withContext null
        if (!isNewerVersion(tag, BuildConfig.VERSION_NAME)) return@withContext null

        val skipped = prefs.getString(KEY_SKIPPED_TAG, "").orEmpty()
        if (!force && skipped == tag) return@withContext null

        val title = json.optString("name").trim().ifBlank { "DotMelo $tag" }
        val changelog = json.optString("body").trim().ifBlank { "Bug fixes, faster video loading & UI improvements." }
        val htmlUrl = json.optString("html_url").trim().ifBlank { RELEASES_WEB }

        val assets = json.optJSONArray("assets")
        val apks = mutableListOf<Triple<String, String, Long>>()
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                val n = a.optString("name")
                val u = a.optString("browser_download_url")
                val sz = a.optLong("size", 0L)
                if (n.endsWith(".apk", ignoreCase = true) && u.startsWith("http", true)) {
                    apks.add(Triple(n, u, sz))
                }
            }
        }

        val primaryAbi = Build.SUPPORTED_ABIS.firstOrNull()?.lowercase().orEmpty()
        val picked = apks.firstOrNull { (n, _, _) ->
            primaryAbi.isNotBlank() && n.lowercase().contains(primaryAbi)
        } ?: apks.firstOrNull { (n, _, _) ->
            n.lowercase().contains("universal")
        } ?: apks.firstOrNull()

        ReleaseInfo(
            tagName = tag,
            title = title,
            changelog = changelog,
            releaseUrl = htmlUrl,
            apkUrl = picked?.second ?: htmlUrl,
            apkName = picked?.first ?: "DotMelo-$tag.apk",
            apkSizeBytes = picked?.third ?: 0L
        )
    }

    fun isNewerVersion(remoteTag: String, currentVersion: String): Boolean {
        fun parseParts(v: String): List<Int> =
            v.trim().removePrefix("v").removePrefix("V")
                .substringBefore("-")
                .split(".")
                .map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }

        val r = parseParts(remoteTag)
        val c = parseParts(currentVersion)
        val maxLen = maxOf(r.size, c.size)
        for (i in 0 until maxLen) {
            val rv = r.getOrElse(i) { 0 }
            val cv = c.getOrElse(i) { 0 }
            if (rv != cv) return rv > cv
        }
        return false
    }

    fun showUpdateDialog(ctx: Context, info: ReleaseInfo) {
        val theme = MusicThemeManager.current(ctx)
        val dp = ctx.resources.displayMetrics.density
        val dialog = Dialog(ctx)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (18 * dp).toInt(), (20 * dp).toInt(), (18 * dp).toInt())
            background = if (theme.isNothingMono) {
                DotGridCardDrawable(theme.surfaceColor, theme.accentColor, theme.primaryTextColor, 22f, dp)
            } else {
                MusicThemeManager.cardDrawable(theme, 24f, dp, highlighted = true).apply {
                    setColor(theme.surfaceColor)
                }
            }
        }

        val badgeRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * dp).toInt() }
        }
        badgeRow.addView(TextView(ctx).apply {
            text = "NEW UPDATE • ${info.tagName.uppercase()}"
            textSize = 10.5f
            letterSpacing = 0.08f
            setTypeface(null, Typeface.BOLD)
            setTextColor(MusicThemeManager.ctaTextColor(theme))
            setPadding((10 * dp).toInt(), (5 * dp).toInt(), (10 * dp).toInt(), (5 * dp).toInt())
            background = MusicThemeManager.ctaDrawable(theme, 12f, dp)
        })
        badgeRow.addView(View(ctx).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        badgeRow.addView(TextView(ctx).apply {
            text = "Installed: v${BuildConfig.VERSION_NAME}"
            textSize = 11f
            setTextColor(theme.mutedTextColor)
        })
        card.addView(badgeRow)

        card.addView(TextView(ctx).apply {
            text = info.title
            textSize = 19f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
        })

        val sizeLabel = if (info.apkSizeBytes > 0L) {
            val mb = info.apkSizeBytes / (1024.0 * 1024.0)
            String.format("%s • %.1f MB", info.apkName, mb)
        } else {
            info.apkName
        }
        card.addView(TextView(ctx).apply {
            text = sizeLabel
            textSize = 11.5f
            setTextColor(theme.accentColor)
            setPadding(0, (3 * dp).toInt(), 0, (10 * dp).toInt())
        })

        val notesScroll = ScrollView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (170 * dp).toInt()
            ).apply { bottomMargin = (14 * dp).toInt() }
            background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
            setPadding((12 * dp).toInt(), (10 * dp).toInt(), (12 * dp).toInt(), (10 * dp).toInt())
        }
        notesScroll.addView(TextView(ctx).apply {
            text = info.changelog
                .replace("###", "")
                .replace("##", "")
                .replace("**", "")
                .trim()
            textSize = 12.5f
            setLineSpacing(4f, 1f)
            setTextColor(theme.primaryTextColor)
        })
        card.addView(notesScroll)

        val downloadBtn = TextView(ctx).apply {
            text = if (info.apkUrl.endsWith(".apk", true)) "⬇ Download Update APK" else "↗ Open Release Page"
            gravity = Gravity.CENTER
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(MusicThemeManager.ctaTextColor(theme))
            background = MusicThemeManager.ctaDrawable(theme, 16f, dp)
            setPadding((16 * dp).toInt(), (13 * dp).toInt(), (16 * dp).toInt(), (13 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (8 * dp).toInt() }
            setOnClickListener {
                MusicHaptics.confirm(it)
                dialog.dismiss()
                triggerApkDownload(ctx, info)
            }
        }
        card.addView(downloadBtn)

        val secondaryRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val skipBtn = TextView(ctx).apply {
            text = "Skip ${info.tagName}"
            gravity = Gravity.CENTER
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.mutedTextColor)
            background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
            setPadding((12 * dp).toInt(), (11 * dp).toInt(), (12 * dp).toInt(), (11 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (8 * dp).toInt()
            }
            setOnClickListener {
                MusicHaptics.tick(it)
                ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putString(KEY_SKIPPED_TAG, info.tagName).apply()
                dialog.dismiss()
            }
        }
        val laterBtn = TextView(ctx).apply {
            text = "Later"
            gravity = Gravity.CENTER
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
            background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
            setPadding((12 * dp).toInt(), (11 * dp).toInt(), (12 * dp).toInt(), (11 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                MusicHaptics.tick(it)
                dialog.dismiss()
            }
        }
        secondaryRow.addView(skipBtn)
        secondaryRow.addView(laterBtn)
        card.addView(secondaryRow)

        val wrapper = LinearLayout(ctx).apply {
            setPadding((18 * dp).toInt(), (18 * dp).toInt(), (18 * dp).toInt(), (18 * dp).toInt())
            addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        dialog.setContentView(wrapper)
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        dialog.show()
    }

    private fun triggerApkDownload(ctx: Context, info: ReleaseInfo) {
        if (info.apkUrl.endsWith(".apk", true)) {
            val enqueued = runCatching {
                val dm = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                val req = DownloadManager.Request(Uri.parse(info.apkUrl))
                    .setTitle(info.title)
                    .setDescription("Downloading ${info.apkName}...")
                    .setMimeType("application/vnd.android.package-archive")
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, info.apkName)
                dm.enqueue(req)
                true
            }.getOrDefault(false)
            if (enqueued) {
                Toast.makeText(ctx, "Downloading ${info.apkName} in Downloads…", Toast.LENGTH_LONG).show()
                return
            }
        }
        runCatching {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(info.releaseUrl)))
        }.onFailure {
            Toast.makeText(ctx, "Open: ${info.releaseUrl}", Toast.LENGTH_LONG).show()
        }
    }
}
