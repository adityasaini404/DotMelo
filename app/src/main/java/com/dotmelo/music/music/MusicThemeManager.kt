package com.dotmelo.music.music

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import androidx.core.graphics.ColorUtils
import com.google.android.material.loadingindicator.LoadingIndicator
import com.google.android.material.progressindicator.LinearProgressIndicator

data class M3ColorTokens(
    val primary: Int,
    val onPrimary: Int,
    val primaryContainer: Int,
    val onPrimaryContainer: Int,
    val secondaryContainer: Int,
    val onSecondaryContainer: Int,
    val surfaceContainerLow: Int,
    val surfaceContainer: Int,
    val surfaceContainerHigh: Int,
    val surfaceContainerHighest: Int,
    val outlineVariant: Int
)

data class MusicTheme(
    val id: String,
    val name: String,
    val tagline: String,
    val bgTopColor: Int,
    val bgBottomColor: Int,
    val surfaceColor: Int,
    val elevatedColor: Int,
    val accentColor: Int,
    val accentEndColor: Int,
    val strokeColor: Int,
    val primaryTextColor: Int,
    val mutedTextColor: Int,
    val isLight: Boolean = false,
    val isNothingMono: Boolean = false,
    val isGlass: Boolean = false,
    val modeBadge: String = "DARK",
    val uiArchitecture: String = "apple_music"
)

object MusicThemeManager {

    private const val PREFS_NAME = "nexplay_music_prefs"
    private const val KEY_THEME = "music_theme_id"
    private const val KEY_QUALITY = "music_audio_quality"          // auto | 320 | 160 | 96
    private const val KEY_PLAYER_STYLE = "music_player_style"    // vinyl_turntable | arc_dial | m3_expressive_full | liquid_glass | nothing_dots | ...
    private const val KEY_CONTROL_LAYER_STYLE = "music_control_layer_style" // auto | pill_expressive | vertical_rail | classic_dock | dots_console
    private const val KEY_SEEKBAR_STYLE = "music_seekbar_style"  // m3_wavy | m3_pill | apple_bar | nothing_dots
    private const val KEY_AUTO_LYRICS = "music_auto_lyrics"
    private const val KEY_HAPTICS = "music_haptics_enabled"
    private const val KEY_EQ_PRESET = "music_dsp_eq_preset"        // 0..5
    private const val KEY_BASS_BOOST = "music_dsp_bass_boost"      // 0..1000
    private const val KEY_BOTTOM_STYLE = "music_bottom_nav_style"  // echo_orb | signature | liquid_glass | aurora_pill | dynamic_pill | edge_dock | minimal | neo_split | monolith_bar
    private const val KEY_SEASONAL_EFFECT = "music_seasonal_effect" // off | snow | bubbles | autumn | petals | rain | fireflies
    private const val KEY_DYNAMIC_ART = "music_dynamic_artwork"
    private const val KEY_VIDEO_QUALITY = "music_video_quality"      // auto | 1080 | 720 | 480 | 360
    private const val KEY_WIFI_ONLY_DL = "music_wifi_only_dl"
    private const val KEY_RESUME_SESSION = "music_resume_last_session"
    private const val KEY_AUTOPLAY_SIMILAR = "music_autoplay_similar"
    private const val KEY_REDUCED_MOTION = "music_reduced_motion"
    private const val KEY_REDUCED_TRANSPARENCY = "music_reduced_transparency"
    private const val KEY_LIQUID_GLASS = "music_liquid_glass_beta"
    private const val KEY_SHOW_CODEC = "music_show_codec_badge"
    private const val KEY_SWIPE_LYRICS_CHANGE = "music_swipe_lyrics_track"
    private const val KEY_VIDEO_BG = "music_video_bg_enabled"
    private const val KEY_LYRICS_STYLE = "music_lyrics_style"
    private const val KEY_LOUDNESS_BOOST = "music_dsp_loudness_boost" // 0..1000 mB
    private const val KEY_CROSSFADE_SEC = "music_crossfade_sec"     // 0 | 2 | 4 | 6
    private const val KEY_ACTIVE_MUSIC_APP = "music_active_app"       // jiosaavn | youtube | spotify
    private const val KEY_ACCENT_OVERRIDE = "music_accent_override"
    private const val KEY_WAVY_PLAY_PAUSE = "music_wavy_play_pause"
    private const val KEY_THUMB_CORNER_DP = "music_thumb_corner_dp"
    private const val KEY_ROTATING_ART = "music_rotating_art"
    private const val KEY_MINI_BG_STYLE = "music_mini_bg_style"       // follow | dynamic | glass | oled
    private const val KEY_LYRICS_ALIGN = "music_lyrics_align"         // left | center | right
    private const val KEY_HOME_LAYOUT = "music_home_layout"      // nothing_os | apple_music | spotify | jiosaavn | youtube_music | material_you
    private const val KEY_APPEARANCE_MODE = "music_appearance_mode" // dark | light | system
    private const val KEY_MUSIC_LANGUAGE = "music_language_id"   // all | hindi | english | punjabi | tamil | telugu | marathi | bengali | bhojpuri
    private const val KEY_MUSIC_LANGUAGES = "music_languages_set"
    private const val KEY_LANGUAGE_CHOSEN = "music_language_chosen"
    private const val KEY_CUSTOM_THEME_ON = "music_custom_theme_on"
    private const val KEY_CUSTOM_BG = "music_custom_bg"
    private const val KEY_CUSTOM_ACCENT = "music_custom_accent"
    private const val KEY_CUSTOM_LIGHT = "music_custom_light"
    private const val KEY_SHOW_HERO = "music_home_show_hero"
    private const val KEY_SHOW_QUICK_DIAL = "music_home_show_quick_dial"
    private const val KEY_SHOW_RECENT = "music_home_show_recent"
    private const val KEY_STEREO_WIDTH = "music_dsp_stereo_width"
    private const val KEY_PLAYBACK_PITCH = "music_dsp_pitch"
    private const val KEY_SPONSOR_BLOCK = "music_sponsor_block"
    private const val KEY_REELS_LOOP = "music_reels_loop"
    private const val KEY_REELS_MUTED = "music_reels_muted"
    private const val KEY_REELS_AUTO_NEXT = "music_reels_auto_next"
    private const val KEY_REELS_SPEED = "music_reels_speed"
    private const val KEY_DATA_SAVER = "music_data_saver"
    private const val KEY_PARTY_NOTIFS = "music_party_notifs"
    private const val KEY_PRIVACY_INCOGNITO = "music_privacy_incognito"
    private const val KEY_PUSH_NOTIFS = "music_push_notifications_enabled"
    private const val KEY_MUSIC_DIGEST_NOTIFS = "music_digest_alerts_enabled"
    private const val KEY_THEME_PLAYER_BIND = "music_bind_theme_player"

    val accentColorSwatches = listOf(
        0 to "Nothing Red",
        Color.parseColor("#D71921") to "Red",
        Color.parseColor("#FFFFFF") to "Pure White",
        Color.parseColor("#1ED760") to "Spotify",
        Color.parseColor("#3B82F6") to "Cobalt",
        Color.parseColor("#A855F7") to "Violet",
        Color.parseColor("#F59E0B") to "Gold",
        Color.parseColor("#C8F526") to "Lime"
    )

    val seasonalEffects = listOf(
        "off" to "Off",
        "fireflies" to "Dot Fireflies",
        "starlight" to "Starlight Dust",
        "aurora" to "Aurora Bokeh Orbs",
        "snow" to "Winter Snow",
        "sakura" to "Sakura Blossom Breeze",
        "bubbles" to "Floating Bubbles",
        "autumn" to "Autumn Leaves",
        "petals" to "Spring Petals",
        "embers" to "Concert Stage Embers",
        "rain" to "Monsoon Mist"
    )

    val musicBottomStyles = listOf(
        "echo_orb" to "Expressive Pill + Orb",
        "minimal" to "Nothing Dots",
        "signature" to "Glow Dock",
        "liquid_glass" to "Liquid Glass",
        "aurora_pill" to "Aurora Wave",
        "dynamic_pill" to "Compact Pill",
        "edge_dock" to "Studio Edge",
        "neo_split" to "Neo Accent Dock",
        "monolith_bar" to "Monolith Full Bar"
    )

    val lyricsStyles = listOf(
        "apple_float" to "Apple Sing Glow",
        "spotify_bold" to "Spotify Bold",
        "glass_halo" to "Glass Prism",
        "typewriter_mono" to "Nothing Mono",
        "karaoke_glow" to "Karaoke Pill",
        "cinema_sub" to "Cinema Sub"
    )

    val nowPlayingStyles = listOf(
        "nothing_dots" to "Dot Console",
        "material_you" to "Material 3 Studio",
        "vinyl_turntable" to "Turntable Studio",
        "arc_dial" to "Arc Horizon",
        "liquid_glass" to "Liquid Glass"
    )

    val controlLayerStyles = listOf(
        "auto" to "Auto Match Stage",
        "pill_expressive" to "M3 3-Pill",
        "vertical_rail" to "Side Rail",
        "classic_dock" to "Studio Deck",
        "dots_console" to "Dot Console"
    )

    val themes: List<MusicTheme> = listOf(
        MusicTheme(
            id = "nothing_dots",
            name = "Nothing Dark",
            tagline = "AMOLED Black • White & Red Dot-Matrix OS",
            bgTopColor = Color.parseColor("#000000"),
            bgBottomColor = Color.parseColor("#050506"),
            surfaceColor = Color.parseColor("#0E0E11"),
            elevatedColor = Color.parseColor("#18181D"),
            accentColor = Color.parseColor("#D71921"),
            accentEndColor = Color.parseColor("#FF2E37"),
            strokeColor = Color.parseColor("#27272E"),
            primaryTextColor = Color.parseColor("#FFFFFF"),
            mutedTextColor = Color.parseColor("#8E8E98"),
            isNothingMono = true,
            modeBadge = "DARK DOTS",
            uiArchitecture = "nothing_dots"
        ),
        MusicTheme(
            id = "nothing_light",
            name = "Nothing Light",
            tagline = "Paper White • Ink Black & Red Dot-Matrix OS",
            bgTopColor = Color.parseColor("#F5F5F7"),
            bgBottomColor = Color.parseColor("#ECECF0"),
            surfaceColor = Color.parseColor("#FFFFFF"),
            elevatedColor = Color.parseColor("#E6E6EC"),
            accentColor = Color.parseColor("#D71921"),
            accentEndColor = Color.parseColor("#B9151C"),
            strokeColor = Color.parseColor("#D4D4DE"),
            primaryTextColor = Color.parseColor("#0A0A0C"),
            mutedTextColor = Color.parseColor("#5C5C66"),
            isLight = true,
            isNothingMono = true,
            modeBadge = "LIGHT DOTS",
            uiArchitecture = "nothing_dots"
        ),
        MusicTheme(
            id = "material_you_dark",
            name = "Material UI Dark",
            tagline = "Play Store Material 3 • Dynamic Tonal Cobalt & Slate",
            bgTopColor = Color.parseColor("#111318"),
            bgBottomColor = Color.parseColor("#171A22"),
            surfaceColor = Color.parseColor("#1E232D"),
            elevatedColor = Color.parseColor("#28303F"),
            accentColor = Color.parseColor("#A8C7FA"),
            accentEndColor = Color.parseColor("#6B9EFF"),
            strokeColor = Color.parseColor("#2F384A"),
            primaryTextColor = Color.parseColor("#E3E2E6"),
            mutedTextColor = Color.parseColor("#9AA0AD"),
            modeBadge = "M3 DARK",
            uiArchitecture = "material_you"
        ),
        MusicTheme(
            id = "material_you_light",
            name = "Material UI Light",
            tagline = "Play Store Material 3 • Crisp Tonal Sky & Deep Blue",
            bgTopColor = Color.parseColor("#F5F8FD"),
            bgBottomColor = Color.parseColor("#EAF0FA"),
            surfaceColor = Color.parseColor("#FFFFFF"),
            elevatedColor = Color.parseColor("#D3E3FD"),
            accentColor = Color.parseColor("#0B57D0"),
            accentEndColor = Color.parseColor("#1B6EF3"),
            strokeColor = Color.parseColor("#D7E0EE"),
            primaryTextColor = Color.parseColor("#1F1F1F"),
            mutedTextColor = Color.parseColor("#444746"),
            isLight = true,
            modeBadge = "M3 LIGHT",
            uiArchitecture = "material_you"
        ),
        MusicTheme(
            id = "liquid_glass_dark",
            name = "Liquid Glass Dark",
            tagline = "Spatial Frosted Glass • Deep Obsidian & Luminous Cyan",
            bgTopColor = Color.parseColor("#050914"),
            bgBottomColor = Color.parseColor("#0E1226"),
            surfaceColor = Color.parseColor("#131C33"),
            elevatedColor = Color.parseColor("#1E2C4D"),
            accentColor = Color.parseColor("#38BDF8"),
            accentEndColor = Color.parseColor("#A855F7"),
            strokeColor = Color.parseColor("#42628F"),
            primaryTextColor = Color.parseColor("#F8FAFC"),
            mutedTextColor = Color.parseColor("#9DB4D4"),
            isGlass = true,
            modeBadge = "GLASS DARK",
            uiArchitecture = "liquid_glass"
        ),
        MusicTheme(
            id = "liquid_glass_light",
            name = "Liquid Glass Light",
            tagline = "Crystal Frosted Glass • Icy Satin & Sapphire Rim",
            bgTopColor = Color.parseColor("#E9F0FC"),
            bgBottomColor = Color.parseColor("#F3F6FE"),
            surfaceColor = Color.parseColor("#FFFFFF"),
            elevatedColor = Color.parseColor("#DCE8FA"),
            accentColor = Color.parseColor("#0284C7"),
            accentEndColor = Color.parseColor("#6366F1"),
            strokeColor = Color.parseColor("#B8CCF0"),
            primaryTextColor = Color.parseColor("#0F172A"),
            mutedTextColor = Color.parseColor("#475569"),
            isLight = true,
            isGlass = true,
            modeBadge = "GLASS LIGHT",
            uiArchitecture = "liquid_glass"
        )
    )

    val appLayouts = listOf(
        Triple("nothing_os", "DotMatrix OS", "Nothing OS • Black, White & Red Dot-Matrix (Dark & Light)"),
        Triple("material_you", "Material UI", "Google Play Material 3 • Expressive Tonal & Shapes (Dark & Light)"),
        Triple("liquid_glass", "Liquid Glass", "Translucent Frosted Glass • Specular Glow & Depth (Dark & Light)")
    )

    val musicLanguages = listOf(
        Triple("all", "All Languages (India + Global)", "Hindi, English, Punjabi & Trending"),
        Triple("hindi", "Hindi • हिन्दी", "Bollywood, Indie & Romantic Hits"),
        Triple("punjabi", "Punjabi • ਪੰਜਾਬੀ", "Bhangra, Hip-Hop & Urban Beats"),
        Triple("english", "English", "Global Pop, Hip-Hop & Chill"),
        Triple("bhojpuri", "Bhojpuri • भोजपुरी", "Trending Bhojpuri & Folk Hits"),
        Triple("haryanvi", "Haryanvi • हरियाणवी", "Desi Beats & Trending Hits"),
        Triple("tamil", "Tamil • தமிழ்", "Kollywood, Anirudh & Melody"),
        Triple("telugu", "Telugu • తెలుగు", "Tollywood, Mass Beats & OST"),
        Triple("marathi", "Marathi • मराठी", "Marathi Pop, Natya & Classics"),
        Triple("bengali", "Bengali • বাংলা", "Tollywood, Rabindra & Indie"),
        Triple("gujarati", "Gujarati • ગુજરાતી", "Garba, Sugam & Modern Pop"),
        Triple("kannada", "Kannada • ಕನ್ನಡ", "Sandalwood & Kannada Hits"),
        Triple("malayalam", "Malayalam • മലയാളം", "Mollywood & Melodic Vibes"),
        Triple("odia", "Odia • ଓଡ଼ିଆ", "Ollywood & Odia Melodies"),
        Triple("assamese", "Assamese • অসমীয়া", "Bihu, Indie & Zubeen Classics"),
        Triple("rajasthani", "Rajasthani • राजस्थानी", "Folk, Marwari & Sufi Beats"),
        Triple("urdu", "Urdu • اُردو / Sufi", "Ghazal, Qawwali & Sufi Classics")
    )

    fun getAppearanceMode(ctx: Context): String =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_APPEARANCE_MODE, "dark") ?: "dark"

    fun setAppearanceMode(ctx: Context, mode: String) {
        val clean = when (mode) {
            "light", "system" -> mode
            else -> "dark"
        }
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_APPEARANCE_MODE, clean).apply()
    }

    fun getHomeLayout(ctx: Context): String {
        val raw = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_HOME_LAYOUT, "nothing_os") ?: "nothing_os"
        return when (raw) {
            "nothing_os", "material_you", "liquid_glass" -> raw
            "apple_music", "spotify", "jiosaavn", "youtube_music" -> raw
            else -> "nothing_os"
        }
    }

    fun setHomeLayout(ctx: Context, layoutId: String) {
        val clean = when (layoutId) {
            "material_you", "liquid_glass", "nothing_os" -> layoutId
            else -> "nothing_os"
        }
        val edit = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_HOME_LAYOUT, clean)
        when (clean) {
            "material_you" -> {
                edit.putString(KEY_SEEKBAR_STYLE, "m3_wavy")
                edit.putString(KEY_PLAYER_STYLE, "material_you")
                edit.putString(KEY_BOTTOM_STYLE, "echo_orb")
                edit.putString(KEY_LYRICS_STYLE, "apple_float")
            }
            "liquid_glass" -> {
                edit.putString(KEY_SEEKBAR_STYLE, "apple_bar")
                edit.putString(KEY_PLAYER_STYLE, "liquid_glass")
                edit.putString(KEY_BOTTOM_STYLE, "liquid_glass")
                edit.putString(KEY_LYRICS_STYLE, "glass_halo")
            }
            else -> {
                edit.putString(KEY_SEEKBAR_STYLE, "nothing_dots")
                edit.putString(KEY_PLAYER_STYLE, "nothing_dots")
                edit.putString(KEY_BOTTOM_STYLE, "minimal")
                edit.putString(KEY_LYRICS_STYLE, "typewriter_mono")
            }
        }
        edit.apply()
    }

    fun getMusicLanguages(ctx: Context): Set<String> {
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val set = prefs.getStringSet(KEY_MUSIC_LANGUAGES, null)
        if (!set.isNullOrEmpty()) return set
        val single = prefs.getString(KEY_MUSIC_LANGUAGE, "all") ?: "all"
        return setOf(single)
    }

    fun setMusicLanguages(ctx: Context, langs: Set<String>) {
        val clean = if (langs.isEmpty() || langs.contains("all")) setOf("all") else langs
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putStringSet(KEY_MUSIC_LANGUAGES, clean)
            .putString(KEY_MUSIC_LANGUAGE, clean.firstOrNull() ?: "all")
            .putBoolean(KEY_LANGUAGE_CHOSEN, true)
            .apply()
    }

    fun getMusicLanguage(ctx: Context): String =
        getMusicLanguages(ctx).firstOrNull() ?: "all"

    fun setMusicLanguage(ctx: Context, langId: String) {
        setMusicLanguages(ctx, setOf(langId))
    }

    fun hasChosenLanguage(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_LANGUAGE_CHOSEN, false)

    fun isCustomThemeEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_CUSTOM_THEME_ON, false)

    fun setCustomTheme(ctx: Context, bgColor: Int, accentColor: Int, isLight: Boolean) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_CUSTOM_THEME_ON, true)
            .putInt(KEY_CUSTOM_BG, bgColor)
            .putInt(KEY_CUSTOM_ACCENT, accentColor)
            .putBoolean(KEY_CUSTOM_LIGHT, isLight)
            .putString(KEY_APPEARANCE_MODE, if (isLight) "light" else "dark")
            .apply()
    }

    fun clearCustomTheme(ctx: Context) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_CUSTOM_THEME_ON, false).apply()
    }

    fun current(ctx: Context): MusicTheme {
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_CUSTOM_THEME_ON, false)) {
            val bg = prefs.getInt(KEY_CUSTOM_BG, Color.BLACK)
            val acc = prefs.getInt(KEY_CUSTOM_ACCENT, Color.parseColor("#D71921"))
            val isLight = prefs.getBoolean(KEY_CUSTOM_LIGHT, false)
            val surface = ColorUtils.blendARGB(bg, if (isLight) Color.WHITE else Color.WHITE, if (isLight) 0.65f else 0.06f)
            val elevated = ColorUtils.blendARGB(bg, if (isLight) Color.BLACK else Color.WHITE, if (isLight) 0.06f else 0.12f)
            val stroke = ColorUtils.blendARGB(bg, if (isLight) Color.BLACK else Color.WHITE, 0.18f)
            return MusicTheme(
                id = "custom_user",
                name = "Custom Theme",
                tagline = "User Created Studio Theme",
                bgTopColor = bg,
                bgBottomColor = ColorUtils.blendARGB(bg, acc, 0.06f),
                surfaceColor = surface,
                elevatedColor = elevated,
                accentColor = acc,
                accentEndColor = ColorUtils.blendARGB(acc, Color.BLACK, 0.2f),
                strokeColor = stroke,
                primaryTextColor = if (isLight) Color.parseColor("#0A0A0C") else Color.WHITE,
                mutedTextColor = if (isLight) Color.parseColor("#5C5C66") else Color.parseColor("#9A9AA6"),
                isLight = isLight,
                isNothingMono = getHomeLayout(ctx) == "nothing_os",
                modeBadge = "CUSTOM",
                uiArchitecture = if (getHomeLayout(ctx) == "nothing_os") "nothing_dots" else getHomeLayout(ctx)
            )
        }
        val appearance = getAppearanceMode(ctx)
        val isLight = when (appearance) {
            "light" -> true
            "system" -> (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) != Configuration.UI_MODE_NIGHT_YES
            else -> false
        }
        val layout = getHomeLayout(ctx)
        val base = buildThemeFor(layout, isLight)
        val override = getAccentColorOverride(ctx)
        return if (override != 0 && !base.isNothingMono) {
            base.copy(
                accentColor = override,
                accentEndColor = ColorUtils.blendARGB(override, Color.BLACK, 0.22f)
            )
        } else {
            base
        }
    }

    private fun buildThemeFor(layout: String, isLight: Boolean): MusicTheme {
        val (accent, accentEnd, label) = when (layout) {
            "liquid_glass" -> if (isLight) {
                Triple(Color.parseColor("#0284C7"), Color.parseColor("#6366F1"), "GLASS LIGHT")
            } else {
                Triple(Color.parseColor("#38BDF8"), Color.parseColor("#A855F7"), "GLASS DARK")
            }
            "material_you" -> if (isLight) {
                Triple(Color.parseColor("#0B57D0"), Color.parseColor("#1B6EF3"), "M3 LIGHT")
            } else {
                Triple(Color.parseColor("#A8C7FA"), Color.parseColor("#6B9EFF"), "M3 DARK")
            }
            "apple_music" -> Triple(Color.parseColor("#FA243C"), Color.parseColor("#D61830"), if (isLight) "GLASS LIGHT" else "GLASS DARK")
            "spotify" -> Triple(Color.parseColor("#1ED760"), Color.parseColor("#169C46"), "SPOTIFY")
            "jiosaavn" -> Triple(Color.parseColor("#2BC5B4"), Color.parseColor("#199E8F"), "SAAVN")
            "youtube_music" -> Triple(Color.parseColor("#FF0033"), Color.parseColor("#C90028"), "YOUTUBE")
            else -> Triple(Color.parseColor("#D71921"), Color.parseColor("#FF2E37"), if (isLight) "LIGHT DOTS" else "DARK DOTS")
        }
        val isNothing = layout == "nothing_os"
        val isGlass = layout == "liquid_glass" || layout == "apple_music"
        val isMaterial = layout == "material_you"
        val arch = when {
            isNothing -> "nothing_dots"
            isGlass -> "liquid_glass"
            else -> layout
        }
        return if (isLight) {
            MusicTheme(
                id = "${layout}_light",
                name = appLayouts.firstOrNull { it.first == layout }?.second ?: "DotMelo",
                tagline = when {
                    isNothing -> "Paper White • Ink Black & Red Dot-Matrix"
                    isGlass -> "Crystal Frost • Translucent Glass & Sapphire"
                    else -> "Play Store Material 3 • Crisp Tonal Surface"
                },
                bgTopColor = when {
                    isMaterial -> Color.parseColor("#F5F8FD")
                    isGlass -> Color.parseColor("#E9F0FC")
                    else -> Color.parseColor("#F5F5F7")
                },
                bgBottomColor = when {
                    isMaterial -> Color.parseColor("#EAF0FA")
                    isGlass -> Color.parseColor("#F3F6FE")
                    else -> Color.parseColor("#ECECF0")
                },
                surfaceColor = Color.parseColor("#FFFFFF"),
                elevatedColor = when {
                    isMaterial -> Color.parseColor("#D3E3FD")
                    isGlass -> Color.parseColor("#DCE8FA")
                    else -> Color.parseColor("#EAEAEF")
                },
                accentColor = accent,
                accentEndColor = accentEnd,
                strokeColor = when {
                    isMaterial -> Color.parseColor("#D7E0EE")
                    isGlass -> Color.parseColor("#B8CCF0")
                    else -> Color.parseColor("#D4D4DE")
                },
                primaryTextColor = Color.parseColor("#0F172A"),
                mutedTextColor = if (isMaterial) Color.parseColor("#444746") else Color.parseColor("#5C5C66"),
                isLight = true,
                isNothingMono = isNothing,
                isGlass = isGlass,
                modeBadge = label,
                uiArchitecture = arch
            )
        } else {
            MusicTheme(
                id = "${layout}_dark",
                name = appLayouts.firstOrNull { it.first == layout }?.second ?: "DotMelo",
                tagline = when {
                    isNothing -> "AMOLED Black • White & Red Dot-Matrix"
                    isGlass -> "Obsidian Frost • Translucent Cyan-Violet"
                    else -> "Material 3 Dark • Dynamic Tonal Cobalt"
                },
                bgTopColor = when {
                    isMaterial -> Color.parseColor("#111318")
                    isGlass -> Color.parseColor("#050914")
                    layout == "spotify" -> Color.parseColor("#0B0D0C")
                    layout == "jiosaavn" -> Color.parseColor("#071012")
                    else -> Color.parseColor("#000000")
                },
                bgBottomColor = when {
                    isMaterial -> Color.parseColor("#171A22")
                    isGlass -> Color.parseColor("#0E1226")
                    layout == "spotify" -> Color.parseColor("#121614")
                    layout == "jiosaavn" -> Color.parseColor("#0C191B")
                    else -> Color.parseColor("#050506")
                },
                surfaceColor = when {
                    isMaterial -> Color.parseColor("#1E232D")
                    isGlass -> Color.parseColor("#131C33")
                    layout == "spotify" -> Color.parseColor("#141816")
                    else -> Color.parseColor("#0E0E11")
                },
                elevatedColor = when {
                    isMaterial -> Color.parseColor("#28303F")
                    isGlass -> Color.parseColor("#1E2C4D")
                    layout == "spotify" -> Color.parseColor("#1F2522")
                    else -> Color.parseColor("#18181D")
                },
                accentColor = accent,
                accentEndColor = accentEnd,
                strokeColor = when {
                    isMaterial -> Color.parseColor("#2F384A")
                    isGlass -> Color.parseColor("#42628F")
                    else -> Color.parseColor("#27272E")
                },
                primaryTextColor = Color.parseColor("#FFFFFF"),
                mutedTextColor = if (isGlass) Color.parseColor("#9DB4D4") else Color.parseColor("#9AA0AD"),
                isLight = false,
                isNothingMono = isNothing,
                isGlass = isGlass,
                modeBadge = label,
                uiArchitecture = arch
            )
        }
    }

    fun toggleNothingDarkLight(ctx: Context): MusicTheme {
        val cur = current(ctx)
        setAppearanceMode(ctx, if (cur.isLight) "dark" else "light")
        return current(ctx)
    }

    fun getAccentColorOverride(ctx: Context): Int =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getInt(KEY_ACCENT_OVERRIDE, 0)

    fun setAccentColorOverride(ctx: Context, color: Int) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt(KEY_ACCENT_OVERRIDE, color).apply()
    }

    fun isWavyPlayPause(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_WAVY_PLAY_PAUSE, true)

    fun setWavyPlayPause(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_WAVY_PLAY_PAUSE, enabled).apply()
    }

    fun getThumbCornerDp(ctx: Context): Int =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getInt(KEY_THUMB_CORNER_DP, 24)

    fun setThumbCornerDp(ctx: Context, dpVal: Int) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt(KEY_THUMB_CORNER_DP, dpVal.coerceIn(4, 34)).apply()
    }

    fun isRotatingArt(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_ROTATING_ART, true)

    fun setRotatingArt(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ROTATING_ART, enabled).apply()
    }

    fun getMiniBgStyle(ctx: Context): String =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_MINI_BG_STYLE, "follow") ?: "follow"

    fun setMiniBgStyle(ctx: Context, style: String) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_MINI_BG_STYLE, style).apply()
    }

    fun getLyricsAlign(ctx: Context): String =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_LYRICS_ALIGN, "left") ?: "left"

    fun setLyricsAlign(ctx: Context, align: String) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_LYRICS_ALIGN, align).apply()
    }

    fun isShowHeroCarousel(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_SHOW_HERO, true)

    fun setShowHeroCarousel(ctx: Context, show: Boolean) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_SHOW_HERO, show).apply()
    }

    fun isShowQuickDial(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_SHOW_QUICK_DIAL, true)

    fun setShowQuickDial(ctx: Context, show: Boolean) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_SHOW_QUICK_DIAL, show).apply()
    }

    fun isShowRecentStrip(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_SHOW_RECENT, true)

    fun setShowRecentStrip(ctx: Context, show: Boolean) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_SHOW_RECENT, show).apply()
    }

    fun rawThemeId(ctx: Context): String =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_THEME, "nothing_dots") ?: "nothing_dots"

    fun isDynamicArtworkColors(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_DYNAMIC_ART, true)

    fun setDynamicArtworkColors(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_DYNAMIC_ART, enabled).apply()
    }

    fun getPreferredVideoQuality(ctx: Context): String =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_VIDEO_QUALITY, "auto") ?: "auto"

    fun setPreferredVideoQuality(ctx: Context, quality: String) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString(KEY_VIDEO_QUALITY, quality).apply()
    }

    fun isWifiOnlyDownloads(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_WIFI_ONLY_DL, false)

    fun setWifiOnlyDownloads(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_WIFI_ONLY_DL, enabled).apply()
    }

    fun isResumeLastSession(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_RESUME_SESSION, true)

    fun setResumeLastSession(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_RESUME_SESSION, enabled).apply()
    }

    fun isAutoplaySimilar(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_AUTOPLAY_SIMILAR, true)

    fun setAutoplaySimilar(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_AUTOPLAY_SIMILAR, enabled).apply()
    }

    fun isReducedMotion(ctx: Context): Boolean {
        if (ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_REDUCED_MOTION, false)) {
            return true
        }
        return runCatching {
            android.provider.Settings.Global.getFloat(
                ctx.contentResolver,
                android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
                1.0f
            ) == 0f
        }.getOrDefault(false)
    }

    fun setReducedMotion(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_REDUCED_MOTION, enabled).apply()
    }

    fun isReducedTransparency(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_REDUCED_TRANSPARENCY, false)

    fun setReducedTransparency(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_REDUCED_TRANSPARENCY, enabled).apply()
    }

    fun isLiquidGlassEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_LIQUID_GLASS, true)

    fun setLiquidGlassEnabled(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_LIQUID_GLASS, enabled).apply()
    }

    fun isShowCodecBadge(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_SHOW_CODEC, true)

    fun setShowCodecBadge(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_SHOW_CODEC, enabled).apply()
    }

    fun isSwipeToChangeSong(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_SWIPE_LYRICS_CHANGE, true)

    fun setSwipeToChangeSong(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_SWIPE_LYRICS_CHANGE, enabled).apply()
    }

    fun isVideoBgEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_VIDEO_BG, true)

    fun setVideoBgEnabled(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_VIDEO_BG, enabled).apply()
    }

    fun setTheme(ctx: Context, themeId: String) {
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val matched = themes.firstOrNull { it.id == themeId }
        val edit = prefs.edit()
            .putString(KEY_THEME, themeId)
            .putBoolean(KEY_CUSTOM_THEME_ON, false)
        when {
            themeId == "follow_system" -> {
                edit.putString(KEY_APPEARANCE_MODE, "system")
            }
            matched != null -> {
                edit.putString(KEY_APPEARANCE_MODE, if (matched.isLight) "light" else "dark")
                val layoutId = when (matched.uiArchitecture) {
                    "material_you" -> "material_you"
                    "liquid_glass" -> "liquid_glass"
                    else -> "nothing_os"
                }
                edit.putString(KEY_HOME_LAYOUT, layoutId)
                when (layoutId) {
                    "material_you" -> {
                        edit.putString(KEY_PLAYER_STYLE, "material_you")
                        edit.putString(KEY_BOTTOM_STYLE, "echo_orb")
                        edit.putString(KEY_SEEKBAR_STYLE, "m3_wavy")
                        edit.putString(KEY_LYRICS_STYLE, "apple_float")
                    }
                    "liquid_glass" -> {
                        edit.putString(KEY_PLAYER_STYLE, "liquid_glass")
                        edit.putString(KEY_BOTTOM_STYLE, "liquid_glass")
                        edit.putString(KEY_SEEKBAR_STYLE, "apple_bar")
                        edit.putString(KEY_LYRICS_STYLE, "glass_halo")
                    }
                    else -> {
                        edit.putString(KEY_PLAYER_STYLE, "nothing_dots")
                        edit.putString(KEY_BOTTOM_STYLE, "minimal")
                        edit.putString(KEY_SEEKBAR_STYLE, "nothing_dots")
                        edit.putString(KEY_LYRICS_STYLE, "typewriter_mono")
                    }
                }
            }
        }
        edit.apply()
    }

    fun isThemeBoundToPlayer(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_THEME_PLAYER_BIND, true)

    fun setThemeBoundToPlayer(ctx: Context, bound: Boolean) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_THEME_PLAYER_BIND, bound).apply()
    }

    fun getAudioQuality(ctx: Context): String =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_QUALITY, "auto") ?: "auto"

    fun setAudioQuality(ctx: Context, quality: String) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_QUALITY, quality).apply()
    }

    fun getPlayerStyle(ctx: Context): String {
        val raw = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_PLAYER_STYLE, "nothing_dots") ?: "nothing_dots"
        return when (raw) {
            "vinyl_turntable", "vinyl_studio", "vinyl_pop", "echo_vinyl", "cassette_retro" -> "vinyl_turntable"
            "arc_dial" -> "arc_dial"
            "m3_expressive_full", "material_you" -> "material_you"
            "liquid_glass", "ember_glass", "minimal_slate", "violet_halo",
            "apple_music", "cinema_stage", "jiohotstar", "netflix_noir", "amazon_music",
            "youtube_music", "magazine_editorial", "spatial_3d", "minimal_simple",
            "spectrum_aura", "material_mist", "spotify", "spotify_card", "jiosaavn", "aurora_disc" -> "liquid_glass"
            "nothing_dots", "lime_volt", "volt_neon", "nothing_mono", "nothing_os" -> "nothing_dots"
            else -> "nothing_dots"
        }
    }

    fun setPlayerStyle(ctx: Context, style: String) {
        val clean = when (style) {
            "vinyl_turntable", "arc_dial", "material_you", "liquid_glass", "nothing_dots" -> style
            "m3_expressive_full" -> "material_you"
            "vinyl_studio" -> "vinyl_turntable"
            "ember_glass", "minimal_slate", "violet_halo" -> "liquid_glass"
            else -> "nothing_dots"
        }
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val edit = prefs.edit().putString(KEY_PLAYER_STYLE, clean)
        if (isThemeBoundToPlayer(ctx)) {
            when (clean) {
                "material_you" -> {
                    if (!isCustomThemeEnabled(ctx)) edit.putString(KEY_HOME_LAYOUT, "material_you")
                    edit.putString(KEY_SEEKBAR_STYLE, "m3_wavy")
                    edit.putString(KEY_BOTTOM_STYLE, "echo_orb")
                    edit.putString(KEY_LYRICS_STYLE, "apple_float")
                }
                "liquid_glass" -> {
                    if (!isCustomThemeEnabled(ctx)) edit.putString(KEY_HOME_LAYOUT, "liquid_glass")
                    edit.putString(KEY_SEEKBAR_STYLE, "apple_bar")
                    edit.putString(KEY_BOTTOM_STYLE, "liquid_glass")
                    edit.putString(KEY_LYRICS_STYLE, "glass_halo")
                }
                "nothing_dots" -> {
                    if (!isCustomThemeEnabled(ctx)) edit.putString(KEY_HOME_LAYOUT, "nothing_os")
                    edit.putString(KEY_SEEKBAR_STYLE, "nothing_dots")
                    edit.putString(KEY_BOTTOM_STYLE, "minimal")
                    edit.putString(KEY_LYRICS_STYLE, "typewriter_mono")
                }
                "vinyl_turntable" -> {
                    edit.putString(KEY_SEEKBAR_STYLE, "apple_bar")
                    edit.putString(KEY_LYRICS_STYLE, "apple_float")
                }
                "arc_dial" -> {
                    edit.putString(KEY_SEEKBAR_STYLE, "m3_wavy")
                    edit.putString(KEY_LYRICS_STYLE, "apple_float")
                }
            }
        }
        edit.apply()
    }

    fun getControlLayerStyle(ctx: Context): String =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_CONTROL_LAYER_STYLE, "auto") ?: "auto"

    fun setControlLayerStyle(ctx: Context, style: String) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_CONTROL_LAYER_STYLE, style).apply()
    }

    fun resolvedControlLayer(ctx: Context, playerStyle: String = getPlayerStyle(ctx)): String {
        val explicit = getControlLayerStyle(ctx)
        if (explicit != "auto" && controlLayerStyles.any { it.first == explicit }) return explicit
        return when (playerStyle) {
            "vinyl_turntable", "arc_dial" -> "vertical_rail"
            "material_you" -> "pill_expressive"
            "nothing_dots" -> "dots_console"
            else -> "classic_dock"
        }
    }

    fun getSeekBarStyle(ctx: Context): String =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_SEEKBAR_STYLE, "nothing_dots") ?: "nothing_dots"

    fun setSeekBarStyle(ctx: Context, style: String) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_SEEKBAR_STYLE, style).apply()
    }

    fun getLyricsStyle(ctx: Context): String =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_LYRICS_STYLE, "typewriter_mono") ?: "typewriter_mono"

    fun setLyricsStyle(ctx: Context, style: String) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_LYRICS_STYLE, style).apply()
    }

    fun getAutoLyrics(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_AUTO_LYRICS, true)

    fun setAutoLyrics(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_AUTO_LYRICS, enabled).apply()
    }

    fun getHapticsEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_HAPTICS, true)

    fun setHapticsEnabled(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_HAPTICS, enabled).apply()
    }

    fun getEqPreset(ctx: Context): Int =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getInt(KEY_EQ_PRESET, 0)

    fun setEqPreset(ctx: Context, preset: Int) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt(KEY_EQ_PRESET, preset).apply()
    }

    fun getBassBoost(ctx: Context): Int =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getInt(KEY_BASS_BOOST, 220)

    fun setBassBoost(ctx: Context, strength: Int) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt(KEY_BASS_BOOST, strength.coerceIn(0, 1000)).apply()
    }

    fun getLoudnessBoost(ctx: Context): Int =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getInt(KEY_LOUDNESS_BOOST, 180)

    fun setLoudnessBoost(ctx: Context, millibels: Int) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt(KEY_LOUDNESS_BOOST, millibels.coerceIn(0, 1000)).apply()
    }

    fun getCrossfadeSec(ctx: Context): Int =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getInt(KEY_CROSSFADE_SEC, 2)

    fun setCrossfadeSec(ctx: Context, sec: Int) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt(KEY_CROSSFADE_SEC, sec.coerceIn(0, 8)).apply()
    }

    fun getStereoWidth(ctx: Context): Float =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getFloat(KEY_STEREO_WIDTH, 1.0f).coerceIn(1.0f, 2.0f)

    fun setStereoWidth(ctx: Context, width: Float) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putFloat(KEY_STEREO_WIDTH, width.coerceIn(1.0f, 2.0f)).apply()
    }

    fun getPlaybackPitch(ctx: Context): Float =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getFloat(KEY_PLAYBACK_PITCH, 1.0f).coerceIn(0.6f, 1.5f)

    fun setPlaybackPitch(ctx: Context, pitch: Float) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putFloat(KEY_PLAYBACK_PITCH, pitch.coerceIn(0.6f, 1.5f)).apply()
    }

    fun isSponsorBlockEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_SPONSOR_BLOCK, true)

    fun setSponsorBlockEnabled(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_SPONSOR_BLOCK, enabled).apply()
    }

    fun isReelsLoopEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_REELS_LOOP, true)

    fun setReelsLoopEnabled(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_REELS_LOOP, enabled).apply()
    }

    fun isReelsMuted(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_REELS_MUTED, false)

    fun setReelsMuted(ctx: Context, muted: Boolean) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_REELS_MUTED, muted).apply()
    }

    fun isReelsAutoplayNext(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_REELS_AUTO_NEXT, false)

    fun setReelsAutoplayNext(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_REELS_AUTO_NEXT, enabled).apply()
    }

    fun getReelsSpeed(ctx: Context): Float =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getFloat(KEY_REELS_SPEED, 1.0f).coerceIn(0.5f, 2.0f)

    fun setReelsSpeed(ctx: Context, speed: Float) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putFloat(KEY_REELS_SPEED, speed.coerceIn(0.5f, 2.0f)).apply()
    }

    fun isDataSaverEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_DATA_SAVER, false)

    fun setDataSaverEnabled(ctx: Context, enabled: Boolean) {
        val edit = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_DATA_SAVER, enabled)
        if (enabled) {
            edit.putString(KEY_QUALITY, "160").putString(KEY_VIDEO_QUALITY, "480").putBoolean(KEY_WIFI_ONLY_DL, true)
        }
        edit.apply()
    }

    fun isPartyNotificationsEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_PARTY_NOTIFS, true)

    fun setPartyNotificationsEnabled(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_PARTY_NOTIFS, enabled).apply()
    }

    fun isIncognitoHistoryPaused(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_PRIVACY_INCOGNITO, false)

    fun setIncognitoHistoryPaused(ctx: Context, paused: Boolean) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_PRIVACY_INCOGNITO, paused).apply()
    }

    fun isPushNotificationsEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_PUSH_NOTIFS, true)

    fun setPushNotificationsEnabled(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_PUSH_NOTIFS, enabled).apply()
    }

    fun isMusicDigestAlertsEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_MUSIC_DIGEST_NOTIFS, true)

    fun setMusicDigestAlertsEnabled(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_MUSIC_DIGEST_NOTIFS, enabled).apply()
    }

    fun getActiveMusicApp(ctx: Context): String {
        val v = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_ACTIVE_MUSIC_APP, "jiosaavn") ?: "jiosaavn"
        return when (v) {
            "youtube" -> "youtube"
            "spotify" -> "spotify"
            else -> "jiosaavn"
        }
    }

    fun setActiveMusicApp(ctx: Context, appId: String) {
        val clean = when (appId) {
            "youtube" -> "youtube"
            "spotify" -> "spotify"
            else -> "jiosaavn"
        }
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_ACTIVE_MUSIC_APP, clean).apply()
    }

    fun getMusicBottomStyle(ctx: Context): String =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_BOTTOM_STYLE, "echo_orb") ?: "echo_orb"

    fun setMusicBottomStyle(ctx: Context, style: String) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_BOTTOM_STYLE, style).apply()
    }

    fun getSeasonalEffect(ctx: Context): String =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_SEASONAL_EFFECT, "fireflies") ?: "fireflies"

    fun setSeasonalEffect(ctx: Context, effect: String) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_SEASONAL_EFFECT, effect).apply()
    }

    fun screenBackgroundDrawable(theme: MusicTheme): Drawable {
        if (theme.isNothingMono) {
            return GradientDrawable().apply { setColor(theme.bgTopColor) }
        }
        if (theme.isGlass) {
            return GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                if (theme.isLight) {
                    intArrayOf(
                        Color.parseColor("#E6F0FF"),
                        Color.parseColor("#F5EDFF"),
                        Color.parseColor("#EEF6FF"),
                        Color.parseColor("#E2ECF8")
                    )
                } else {
                    intArrayOf(
                        ColorUtils.blendARGB(theme.bgTopColor, Color.parseColor("#2563EB"), 0.24f),
                        ColorUtils.blendARGB(theme.bgTopColor, Color.parseColor("#0B1120"), 0.65f),
                        ColorUtils.blendARGB(theme.bgBottomColor, Color.parseColor("#7C3AED"), 0.18f),
                        theme.bgBottomColor
                    )
                }
            )
        }
        return GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(theme.bgTopColor, theme.bgBottomColor)
        )
    }

    fun cardDrawable(theme: MusicTheme, radiusDp: Float, density: Float, highlighted: Boolean = false): GradientDrawable {
        if (theme.isGlass) {
            val top = if (theme.isLight) {
                Color.parseColor("#DCFFFFFF")
            } else {
                ColorUtils.setAlphaComponent(ColorUtils.blendARGB(theme.elevatedColor, Color.WHITE, 0.24f), 146)
            }
            val mid = if (theme.isLight) {
                Color.parseColor("#A6F1F7FF")
            } else {
                ColorUtils.setAlphaComponent(theme.surfaceColor, 118)
            }
            val bottom = if (theme.isLight) {
                Color.parseColor("#C8E7F1FC")
            } else {
                ColorUtils.setAlphaComponent(ColorUtils.blendARGB(theme.surfaceColor, Color.BLACK, 0.15f), 156)
            }
            val rim = if (highlighted) {
                theme.accentColor
            } else if (theme.isLight) {
                Color.parseColor("#F8FFFFFF")
            } else {
                Color.parseColor("#78FFFFFF")
            }
            return GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(top, mid, bottom)).apply {
                cornerRadius = radiusDp * density
                setStroke(((if (highlighted) 1.7f else 1.25f) * density).toInt().coerceAtLeast(1), rim)
            }
        }

        if (theme.uiArchitecture == "material_you") {
            val t = m3Tokens(theme)
            val fill = if (highlighted) t.primaryContainer else t.surfaceContainerHigh
            val stroke = if (highlighted) theme.accentColor else t.outlineVariant
            return GradientDrawable().apply {
                setColor(fill)
                cornerRadius = (radiusDp + 4f) * density
                setStroke(((if (highlighted) 1.6f else 1f) * density).toInt().coerceAtLeast(1), stroke)
            }
        }

        val fill = if (theme.isNothingMono) {
            theme.surfaceColor
        } else if (theme.isLight) {
            ColorUtils.setAlphaComponent(theme.surfaceColor, 245)
        } else {
            ColorUtils.setAlphaComponent(theme.surfaceColor, 232)
        }
        val stroke = if (highlighted) theme.accentColor else theme.strokeColor
        val strokeW = (if (highlighted) 1.5f else 1f) * density
        return GradientDrawable().apply {
            setColor(fill)
            cornerRadius = radiusDp * density
            setStroke(strokeW.toInt().coerceAtLeast(1), stroke)
        }
    }

    fun playButtonDrawable(theme: MusicTheme, radiusDp: Float, density: Float): Drawable {
        return when {
            theme.isNothingMono -> DotBorderDrawable(
                fillColor = if (theme.isLight) Color.parseColor("#0A0A0C") else Color.WHITE,
                dotStrokeColor = Color.parseColor("#D71921"),
                radiusDp = radiusDp,
                density = density,
                dotSizeDp = 1.9f,
                dotGapDp = 3.5f
            )
            theme.isGlass -> GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(
                    ColorUtils.blendARGB(theme.accentColor, Color.WHITE, 0.25f),
                    theme.accentEndColor
                )
            ).apply {
                cornerRadius = radiusDp * density
                setStroke((1.5f * density).toInt().coerceAtLeast(1), Color.parseColor("#AAFFFFFF"))
            }
            theme.uiArchitecture == "material_you" -> PolygonCookieDrawable(
                fillColor = theme.accentColor,
                strokeColor = ColorUtils.setAlphaComponent(Color.WHITE, if (theme.isLight) 96 else 44),
                strokeWidthPx = 1.4f * density,
                sides = 12,
                indent = 0.068f
            )
            else -> ctaDrawable(theme, radiusDp, density)
        }
    }

    fun playButtonIconColor(theme: MusicTheme): Int {
        return when {
            theme.isNothingMono -> if (theme.isLight) Color.WHITE else Color.BLACK
            else -> ctaTextColor(theme)
        }
    }

    fun m3Tokens(theme: MusicTheme): M3ColorTokens {
        val onPrimary = ctaTextColor(theme)
        val primaryContainer = ColorUtils.blendARGB(
            theme.surfaceColor,
            theme.accentColor,
            if (theme.isLight) 0.18f else 0.28f
        )
        val onPrimaryContainer = if (theme.isLight) {
            ColorUtils.blendARGB(theme.accentColor, Color.BLACK, 0.42f)
        } else {
            ColorUtils.blendARGB(theme.accentColor, Color.WHITE, 0.72f)
        }
        val secondaryContainer = ColorUtils.blendARGB(
            theme.elevatedColor,
            theme.accentEndColor,
            if (theme.isLight) 0.16f else 0.22f
        )
        val surfaceLow = ColorUtils.blendARGB(theme.bgTopColor, theme.surfaceColor, 0.55f)
        val surfaceHigh = ColorUtils.blendARGB(theme.surfaceColor, theme.elevatedColor, 0.48f)
        val surfaceHighest = ColorUtils.blendARGB(theme.elevatedColor, theme.accentColor, 0.08f)
        val outlineVar = ColorUtils.setAlphaComponent(theme.strokeColor, if (theme.isLight) 140 else 115)
        return M3ColorTokens(
            primary = theme.accentColor,
            onPrimary = onPrimary,
            primaryContainer = primaryContainer,
            onPrimaryContainer = onPrimaryContainer,
            secondaryContainer = secondaryContainer,
            onSecondaryContainer = theme.primaryTextColor,
            surfaceContainerLow = surfaceLow,
            surfaceContainer = theme.surfaceColor,
            surfaceContainerHigh = surfaceHigh,
            surfaceContainerHighest = surfaceHighest,
            outlineVariant = outlineVar
        )
    }

    fun styleLoader(pb: android.widget.ProgressBar, theme: MusicTheme, dp: Float) {
        pb.indeterminateTintList = ColorStateList.valueOf(theme.accentColor)
        pb.background = when {
            theme.uiArchitecture == "material_you" -> pillDrawable(
                m3Tokens(theme).primaryContainer, Color.TRANSPARENT, 24f, dp
            )
            theme.isGlass -> pillDrawable(
                ColorUtils.setAlphaComponent(theme.surfaceColor, 175),
                Color.parseColor("#66FFFFFF"),
                24f,
                dp
            )
            else -> null
        }
    }

    fun styleLoader(loader: LoadingIndicator, theme: MusicTheme, dp: Float) {
        styleExpressiveLoader(loader, theme, dp)
    }

    fun styleExpressiveLoader(loader: LoadingIndicator, theme: MusicTheme, dp: Float) {
        val t = m3Tokens(theme)
        loader.setIndicatorColor(theme.accentColor, theme.accentEndColor)
        loader.containerColor = when {
            theme.isNothingMono -> Color.TRANSPARENT
            theme.isGlass -> ColorUtils.setAlphaComponent(theme.surfaceColor, if (theme.isLight) 205 else 175)
            else -> t.primaryContainer
        }
        if (loader.indicatorSize <= 0) {
            loader.indicatorSize = (28 * dp).toInt()
        }
        if (!theme.isNothingMono) {
            loader.containerWidth = (44 * dp).toInt()
            loader.containerHeight = (44 * dp).toInt()
        }
    }

    fun createExpressiveLoader(ctx: Context, theme: MusicTheme, sizeDp: Int = 40): LoadingIndicator {
        val dp = ctx.resources.displayMetrics.density
        return LoadingIndicator(ctx).apply {
            indicatorSize = ((sizeDp * 0.64f) * dp).toInt().coerceAtLeast((18 * dp).toInt())
            containerWidth = (sizeDp * dp).toInt()
            containerHeight = (sizeDp * dp).toInt()
            styleExpressiveLoader(this, theme, dp)
        }
    }

    fun styleLinearProgress(
        bar: LinearProgressIndicator,
        theme: MusicTheme,
        dp: Float,
        forceWavy: Boolean = false
    ) {
        bar.setIndicatorColor(theme.accentColor, theme.accentEndColor)
        bar.trackColor = ColorUtils.setAlphaComponent(theme.primaryTextColor, if (theme.isLight) 36 else 52)
        bar.trackThickness = (if (forceWavy || theme.uiArchitecture == "material_you") 5f else 4f).let { (it * dp).toInt() }
        bar.trackCornerRadius = (4 * dp).toInt()
        bar.indicatorTrackGapSize = (4 * dp).toInt()
        bar.trackStopIndicatorSize = (4 * dp).toInt()
        val useWavy = !theme.isNothingMono && (forceWavy || theme.uiArchitecture == "material_you" || getSeekBarStyle(bar.context) == "m3_wavy")
        bar.waveAmplitude = if (useWavy) (2.6f * dp).toInt() else 0
        bar.setWavelength((22 * dp).toInt())
        bar.waveSpeed = (20 * dp).toInt()
    }

    fun createLinearProgress(
        ctx: Context,
        theme: MusicTheme,
        indeterminate: Boolean = false,
        forceWavy: Boolean = false
    ): LinearProgressIndicator {
        val dp = ctx.resources.displayMetrics.density
        return LinearProgressIndicator(ctx).apply {
            isIndeterminate = indeterminate
            max = 100
            styleLinearProgress(this, theme, dp, forceWavy)
        }
    }

    fun pillDrawable(fill: Int, stroke: Int, radiusDp: Float, density: Float): GradientDrawable {
        return GradientDrawable().apply {
            setColor(fill)
            cornerRadius = radiusDp * density
            if (stroke != Color.TRANSPARENT) {
                setStroke((1f * density).toInt().coerceAtLeast(1), stroke)
            }
        }
    }

    fun ctaDrawable(theme: MusicTheme, radiusDp: Float, density: Float): GradientDrawable {
        return if (theme.isNothingMono) {
            GradientDrawable().apply {
                setColor(theme.accentColor)
                cornerRadius = radiusDp * density
            }
        } else {
            GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(theme.accentColor, theme.accentEndColor)
            ).apply {
                cornerRadius = radiusDp * density
            }
        }
    }

    fun dotCardDrawable(theme: MusicTheme, radiusDp: Float, density: Float, highlighted: Boolean = false): Drawable {
        val stroke = if (highlighted) theme.accentColor else theme.strokeColor
        val dotCol = if (theme.isLight) Color.parseColor("#0A0A0C") else Color.WHITE
        return DotGridCardDrawable(theme.surfaceColor, stroke, dotCol, radiusDp, density)
    }

    fun glassSurfaceDrawable(
        theme: MusicTheme,
        radiusDp: Float,
        density: Float,
        highlighted: Boolean = false,
        variant: GlassVariant = GlassVariant.SURFACE,
        ctx: Context? = null
    ): Drawable = LiquidGlassDrawable(
        theme = theme,
        radiusDp = radiusDp,
        density = density,
        highlighted = highlighted,
        variant = variant,
        reducedTransparency = ctx?.let { isReducedTransparency(it) } ?: false
    )

    fun expressiveSurfaceDrawable(
        theme: MusicTheme,
        radiusDp: Float,
        density: Float,
        highlighted: Boolean = false,
        variant: GlassVariant = GlassVariant.SURFACE,
        ctx: Context? = null
    ): Drawable {
        return when {
            theme.isNothingMono -> dotCardDrawable(theme, radiusDp, density, highlighted)
            theme.isGlass -> glassSurfaceDrawable(theme, radiusDp, density, highlighted, variant, ctx)
            else -> cardDrawable(theme, radiusDp, density, highlighted)
        }
    }

    fun modalColor(theme: MusicTheme): Int = theme.surfaceColor

    fun ctaTextColor(theme: MusicTheme): Int {
        val luminance = ColorUtils.calculateLuminance(theme.accentColor)
        return if (theme.uiArchitecture == "lime_volt" || luminance > 0.50) Color.BLACK else Color.WHITE
    }
}
