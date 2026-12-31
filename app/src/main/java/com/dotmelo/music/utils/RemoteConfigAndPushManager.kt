package com.dotmelo.music.utils

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.dotmelo.music.BuildConfig
import com.dotmelo.music.R
import com.dotmelo.music.music.MusicThemeManager
import com.dotmelo.music.ui.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Fetches lightweight remote app configuration (`docs/app-config.json` via GitHub Pages / GitHub Raw)
 * to control Maintenance Mode and deliver remote Android Push Notifications cleanly.
 */
object RemoteConfigAndPushManager {

    const val CHANNEL_PUSH_GENERAL = "dotmelo_push_general"
    const val CHANNEL_PUSH_MUSIC = "dotmelo_push_music"
    const val CHANNEL_PUSH_PARTY = "dotmelo_push_party"

    const val EXTRA_PUSH_SECTION = "extra_push_section"
    const val EXTRA_PUSH_QUERY = "extra_push_query"

    private const val PREFS = "dotmelo_remote_config_prefs"
    private const val KEY_LAST_FETCH_MS = "last_fetch_ms"
    private const val KEY_LAST_PUSH_ID = "last_delivered_push_id"
    private const val KEY_MAINT_ENABLED = "cached_maint_enabled"
    private const val KEY_MAINT_TITLE = "cached_maint_title"
    private const val KEY_MAINT_MSG = "cached_maint_msg"
    private const val KEY_MAINT_ETA = "cached_maint_eta"

    private const val CONFIG_PRIMARY = "https://adityasaini404.github.io/DotMelo/app-config.json"
    private const val CONFIG_FALLBACK = "https://raw.githubusercontent.com/adityasaini404/DotMelo/main/docs/app-config.json"
    private const val MIN_BACKGROUND_INTERVAL_MS = 4 * 60 * 1000L

    private val fastHttpClient: OkHttpClient by lazy {
        NetClient.httpClient.newBuilder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .build()
    }

    data class MaintenanceStatus(
        val enabled: Boolean = false,
        val title: String = "DotMelo is Under Maintenance",
        val message: String = "We are upgrading our music servers & streaming engine. Please try again after some hours!",
        val eta: String = "Back in a few hours",
        val allowOfflineVault: Boolean = false
    )

    data class RemotePushPayload(
        val id: String = "",
        val enabled: Boolean = false,
        val title: String = "",
        val body: String = "",
        val action: String = "discover",
        val query: String = ""
    )

    data class RemoteAppConfig(
        val maintenance: MaintenanceStatus = MaintenanceStatus(),
        val pushNotification: RemotePushPayload = RemotePushPayload()
    )

    fun parseConfig(rawJson: String): RemoteAppConfig? {
        if (rawJson.isBlank()) return null
        return runCatching {
            val root = JSONObject(rawJson)
            val maintObj = root.optJSONObject("maintenance")
            val maint = if (maintObj != null) {
                MaintenanceStatus(
                    enabled = maintObj.optBoolean("enabled", false),
                    title = maintObj.optString("title").trim()
                        .ifBlank { "DotMelo is Under Maintenance" },
                    message = maintObj.optString("message").trim()
                        .ifBlank { "Please try again after some hours while we upgrade DotMelo." },
                    eta = maintObj.optString("eta").trim()
                        .ifBlank { "Back in a few hours" },
                    allowOfflineVault = maintObj.optBoolean("allowOfflineVault", false)
                )
            } else {
                MaintenanceStatus()
            }

            val pushObj = root.optJSONObject("pushNotification")
            val push = if (pushObj != null) {
                RemotePushPayload(
                    id = pushObj.optString("id").trim(),
                    enabled = pushObj.optBoolean("enabled", false),
                    title = pushObj.optString("title").trim(),
                    body = pushObj.optString("body").trim(),
                    action = pushObj.optString("action", "discover").trim().ifBlank { "discover" },
                    query = pushObj.optString("query").trim()
                )
            } else {
                RemotePushPayload()
            }
            RemoteAppConfig(maintenance = maint, pushNotification = push)
        }.getOrNull()
    }

    fun ensureChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        val desired = listOf(
            NotificationChannel(
                CHANNEL_PUSH_GENERAL,
                "Announcements & Updates",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "App announcements, feature drops & release broadcasts"
            },
            NotificationChannel(
                CHANNEL_PUSH_MUSIC,
                "Music Mixes & Picks",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "New curated playlists and trending music alerts"
            },
            NotificationChannel(
                CHANNEL_PUSH_PARTY,
                "Listening Party Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Friend messages and song suggestions in active parties"
            }
        )
        desired.forEach { ch ->
            if (nm.getNotificationChannel(ch.id) == null) {
                nm.createNotificationChannel(ch)
            }
        }
    }

    fun getCachedMaintenance(ctx: Context): MaintenanceStatus {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return MaintenanceStatus(
            enabled = prefs.getBoolean(KEY_MAINT_ENABLED, false),
            title = prefs.getString(KEY_MAINT_TITLE, "DotMelo is Under Maintenance").orEmpty()
                .ifBlank { "DotMelo is Under Maintenance" },
            message = prefs.getString(
                KEY_MAINT_MSG,
                "We are upgrading our music servers & streaming engine. Please try again after some hours!"
            ).orEmpty(),
            eta = prefs.getString(KEY_MAINT_ETA, "Back in a few hours").orEmpty()
        )
    }

    suspend fun checkRemoteConfig(
        ctx: Context,
        force: Boolean = false
    ): RemoteAppConfig? = withContext(Dispatchers.IO) {
        ensureChannels(ctx)
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (!force && now - prefs.getLong(KEY_LAST_FETCH_MS, 0L) < MIN_BACKGROUND_INTERVAL_MS) {
            return@withContext null
        }

        val bust = now / 60_000L
        var parsed: RemoteAppConfig? = null
        for (base in listOf(CONFIG_PRIMARY, CONFIG_FALLBACK)) {
            val url = "$base?ts=$bust"
            val body = runCatching {
                val req = Request.Builder()
                    .url(url)
                    .header("Cache-Control", "no-cache")
                    .header("User-Agent", "DotMelo-Android/${BuildConfig.VERSION_NAME}")
                    .build()
                fastHttpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) "" else resp.body?.string().orEmpty()
                }
            }.getOrDefault("")
            parsed = parseConfig(body)
            if (parsed != null) break
        }
        val cfg = parsed ?: return@withContext null

        prefs.edit()
            .putLong(KEY_LAST_FETCH_MS, now)
            .putBoolean(KEY_MAINT_ENABLED, cfg.maintenance.enabled)
            .putString(KEY_MAINT_TITLE, cfg.maintenance.title)
            .putString(KEY_MAINT_MSG, cfg.maintenance.message)
            .putString(KEY_MAINT_ETA, cfg.maintenance.eta)
            .apply()

        maybeDeliverRemotePush(ctx, cfg.pushNotification)
        cfg
    }

    fun hasNotificationPermission(ctx: Context): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }

    private fun maybeDeliverRemotePush(ctx: Context, push: RemotePushPayload) {
        if (!push.enabled || push.id.isBlank() || push.title.isBlank()) return
        if (!MusicThemeManager.isPushNotificationsEnabled(ctx)) return
        if (!hasNotificationPermission(ctx)) return
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val lastId = prefs.getString(KEY_LAST_PUSH_ID, "").orEmpty()
        if (lastId == push.id) return
        if (postPushNotification(
                ctx = ctx,
                notifId = push.id.hashCode(),
                channelId = CHANNEL_PUSH_GENERAL,
                title = push.title,
                body = push.body,
                actionSection = push.action,
                query = push.query
            )
        ) {
            prefs.edit().putString(KEY_LAST_PUSH_ID, push.id).apply()
        }
    }

    fun sendTestPushNotification(ctx: Context): Boolean {
        ensureChannels(ctx)
        if (!hasNotificationPermission(ctx)) return false
        return postPushNotification(
            ctx = ctx,
            notifId = (System.currentTimeMillis() and 0x7FFFFFFF).toInt(),
            channelId = CHANNEL_PUSH_MUSIC,
            title = "DotMelo Push Alerts Ready ✦",
            body = "You'll receive instant alerts for new releases, Trending mixes & important DotMelo studio announcements.",
            actionSection = "discover",
            query = ""
        )
    }

    fun postPushNotification(
        ctx: Context,
        notifId: Int,
        channelId: String,
        title: String,
        body: String,
        actionSection: String = "discover",
        query: String = ""
    ): Boolean {
        ensureChannels(ctx)
        if (!hasNotificationPermission(ctx)) return false
        val tapIntent = Intent(ctx, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_PUSH_SECTION, actionSection)
            if (query.isNotBlank()) putExtra(EXTRA_PUSH_QUERY, query)
        }
        val pi = PendingIntent.getActivity(
            ctx,
            notifId,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val accent = MusicThemeManager.current(ctx).accentColor
        val notif = NotificationCompat.Builder(ctx, channelId)
            .setSmallIcon(R.drawable.ic_music)
            .setColor(accent)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(pi)
            .setPriority(
                if (channelId == CHANNEL_PUSH_MUSIC) NotificationCompat.PRIORITY_DEFAULT
                else NotificationCompat.PRIORITY_HIGH
            )
            .build()

        return runCatching {
            NotificationManagerCompat.from(ctx).notify(notifId, notif)
            true
        }.getOrDefault(false)
    }
}
