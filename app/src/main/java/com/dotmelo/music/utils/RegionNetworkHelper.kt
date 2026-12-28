package com.dotmelo.music.utils

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.telephony.TelephonyManager
import java.util.Locale
import java.util.TimeZone

/**
 * Automatically detects the user's region/country (SIM / Network / Locale / TimeZone)
 * and live connection speed so DotMelo tailors discovery charts and adaptive bitrates
 * smoothly anywhere in the world on Wi-Fi, 5G, 4G, or weak cellular links.
 */
object RegionNetworkHelper {

    private const val PREFS_NAME = "nexplay_music_prefs"
    private const val KEY_REGION_OVERRIDE = "music_region_country" // "auto" or ISO 2-letter code

    enum class SpeedTier(val label: String, val preferredAudioQuality: String, val maxVideoHeight: Int, val prewarmCount: Int) {
        FAST("HD Ultra (Wi-Fi / 5G)", "320", 1080, 3),
        BALANCED("Balanced (4G / LTE)", "160", 720, 2),
        SAVER("Data Saver (Weak / 3G)", "96", 480, 1)
    }

    val supportedRegions = listOf(
        "auto" to "Auto (Detect Location)",
        "in" to "India (IN)",
        "us" to "United States (US)",
        "gb" to "United Kingdom (UK)",
        "ca" to "Canada (CA)",
        "au" to "Australia (AU)",
        "ae" to "UAE / Middle East (AE)",
        "pk" to "Pakistan (PK)",
        "bd" to "Bangladesh (BD)",
        "np" to "Nepal (NP)",
        "sg" to "Singapore (SG)",
        "de" to "Germany (DE)",
        "jp" to "Japan (JP)"
    )

    private val supportedCountryCodes = setOf(
        "in", "us", "gb", "ca", "au", "ae", "pk", "bd", "np", "sg", "de", "jp", "fr", "br", "id", "my"
    )

    fun getManualRegion(ctx: Context): String {
        return ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_REGION_OVERRIDE, "auto")?.lowercase(Locale.ROOT) ?: "auto"
    }

    fun setManualRegion(ctx: Context, code: String) {
        val clean = code.trim().lowercase(Locale.ROOT).ifBlank { "auto" }
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_REGION_OVERRIDE, clean).apply()
    }

    /**
     * Returns lowercase 2-letter country code (`in`, `us`, `gb`, etc.) for Apple/iTunes/YouTube discovery.
     */
    fun getCountryCode(ctx: Context?): String {
        if (ctx != null) {
            val override = getManualRegion(ctx)
            if (override != "auto" && override.length == 2) return override

            val tm = runCatching { ctx.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager }.getOrNull()
            val netIso = tm?.networkCountryIso?.trim()?.lowercase(Locale.ROOT).orEmpty()
            if (netIso.length == 2 && netIso != "xx") return normalizeCountry(netIso)

            val simIso = tm?.simCountryIso?.trim()?.lowercase(Locale.ROOT).orEmpty()
            if (simIso.length == 2 && simIso != "xx") return normalizeCountry(simIso)
        }

        val locIso = Locale.getDefault().country.trim().lowercase(Locale.ROOT)
        if (locIso.length == 2) return normalizeCountry(locIso)

        val tz = TimeZone.getDefault().id
        return when {
            tz.contains("Kolkata", true) || tz.contains("Calcutta", true) -> "in"
            tz.contains("Karachi", true) -> "pk"
            tz.contains("Dhaka", true) -> "bd"
            tz.contains("Kathmandu", true) -> "np"
            tz.contains("Dubai", true) -> "ae"
            tz.contains("London", true) -> "gb"
            tz.contains("Toronto", true) || tz.contains("Vancouver", true) -> "ca"
            tz.contains("Sydney", true) || tz.contains("Melbourne", true) -> "au"
            tz.contains("Tokyo", true) -> "jp"
            tz.startsWith("America/", true) -> "us"
            else -> "in"
        }
    }

    private fun normalizeCountry(iso: String): String {
        val clean = iso.lowercase(Locale.ROOT)
        return if (clean.length == 2 && clean.all { it in 'a'..'z' }) clean else "in"
    }

    fun getAppleStorefrontCode(ctx: Context?): String {
        val code = getCountryCode(ctx)
        return if (code in supportedCountryCodes) code else "us"
    }

    fun isSouthAsianRegion(ctx: Context?): Boolean {
        return getCountryCode(ctx) in setOf("in", "pk", "bd", "np", "lk", "ae")
    }

    fun getDefaultTrendingMoodQuery(ctx: Context?): String {
        val code = getCountryCode(ctx)
        return when (code) {
            "in" -> "Trending Bollywood Hindi Songs 2026"
            "pk" -> "Trending Hindi Urdu Coke Studio Hits 2026"
            "bd" -> "Trending Bengali Hindi Hits 2026"
            "np" -> "Trending Nepali Hindi Hits 2026"
            "ae" -> "Trending Arabic English Hindi Hits 2026"
            else -> "Top Global Pop Hits 2026"
        }
    }

    fun getRegionDisplayLabel(ctx: Context): String {
        val code = getCountryCode(ctx).uppercase(Locale.ROOT)
        val tier = getSpeedTier(ctx)
        return "$code • ${tier.label}"
    }

    fun getSpeedTier(ctx: Context): SpeedTier {
        return runCatching {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return SpeedTier.FAST
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val net = cm.activeNetwork ?: return SpeedTier.BALANCED
                val caps = cm.getNetworkCapabilities(net) ?: return SpeedTier.BALANCED
                val unmetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                val isWifiOrEth = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                val downKbps = caps.linkDownstreamBandwidthKbps
                when {
                    isWifiOrEth && (downKbps <= 0 || downKbps >= 3500) -> SpeedTier.FAST
                    downKbps in 1..1400 -> SpeedTier.SAVER
                    downKbps >= 8000 -> SpeedTier.FAST
                    unmetered && downKbps >= 2500 -> SpeedTier.FAST
                    downKbps in 1401..7999 -> SpeedTier.BALANCED
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> SpeedTier.BALANCED
                    else -> SpeedTier.FAST
                }
            } else {
                @Suppress("DEPRECATION")
                val info = cm.activeNetworkInfo
                if (info?.type == ConnectivityManager.TYPE_WIFI) SpeedTier.FAST else SpeedTier.BALANCED
            }
        }.getOrDefault(SpeedTier.FAST)
    }

    fun resolveEffectiveAudioQuality(ctx: Context, savedQuality: String): String {
        if (savedQuality != "auto") return savedQuality
        return getSpeedTier(ctx).preferredAudioQuality
    }
}
