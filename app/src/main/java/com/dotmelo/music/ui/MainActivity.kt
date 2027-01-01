package com.dotmelo.music.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.palette.graphics.Palette
import coil.load
import com.dotmelo.music.R
import com.dotmelo.music.databinding.ActivityMainBinding
import com.dotmelo.music.music.DotBorderDrawable
import com.dotmelo.music.music.GlassVariant
import com.dotmelo.music.music.LiquidGlassDrawable
import com.dotmelo.music.music.LiquidGlassNavBar
import com.dotmelo.music.music.LiquidSpring
import com.dotmelo.music.music.MusicHaptics
import com.dotmelo.music.music.MusicPlayerController
import com.dotmelo.music.music.MusicSvgAnim
import com.dotmelo.music.music.MusicTheme
import com.dotmelo.music.music.MusicThemeManager
import com.dotmelo.music.music.NowPlayingSheet
import com.dotmelo.music.music.PolygonCookieDrawable
import com.dotmelo.music.utils.AppUpdateManager
import com.dotmelo.music.utils.RemoteConfigAndPushManager
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var suppressNavListener: Boolean = false
    private var lastHomeBackPressMs: Long = 0L
    private var lastNavBottomInset: Int = 0
    private var lastTopStatusInset: Int = 0
    private var miniDynamicAccent: Int = 0
    private var currentMusicSection: String = "discover"
    private var previousSectionBeforeSearch: String = "discover"
    private var searchMorphDriver: LiquidSpring.FloatSpringDriver? = null
    private var pendingNotifPermCallback: ((Boolean) -> Unit)? = null

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        pendingNotifPermCallback?.invoke(granted)
        pendingNotifPermCallback = null
    }

    fun requestPushNotificationPermission(onResult: (Boolean) -> Unit) {
        if (RemoteConfigAndPushManager.hasNotificationPermission(this)) {
            onResult(true)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pendingNotifPermCallback = onResult
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            onResult(true)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.modeSwitchEdgeBtn.visibility = View.GONE

        ViewCompat.setOnApplyWindowInsetsListener(binding.main) { _, insets ->
            lastNavBottomInset = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            lastTopStatusInset = insets.getInsets(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout()).top
            applyThemeChrome()
            insets
        }
        ViewCompat.requestApplyInsets(binding.root)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            val prefs = getSharedPreferences("nexplay_settings", MODE_PRIVATE)
            if (!prefs.getBoolean("asked_notif_perm", false)) {
                prefs.edit().putBoolean("asked_notif_perm", true).apply()
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        RemoteConfigAndPushManager.ensureChannels(this)
        val cachedMaint = RemoteConfigAndPushManager.getCachedMaintenance(this)
        if (cachedMaint.enabled) {
            MaintenanceActivity.launch(this, cachedMaint, previewMode = false)
            finish()
            return
        }

        setupBottomNav()
        setupMiniPlayer()
        switchToMusicMode("discover")
        applyThemeChrome()
        handleDeepLinkIntent(intent)

        lifecycleScope.launch {
            val remoteCfg = RemoteConfigAndPushManager.checkRemoteConfig(this@MainActivity, force = true)
            if (remoteCfg?.maintenance?.enabled == true && !isFinishing && !isDestroyed) {
                MaintenanceActivity.launch(this@MainActivity, remoteCfg.maintenance, previewMode = false)
                finish()
                return@launch
            }
            val update = AppUpdateManager.checkForUpdate(this@MainActivity, force = false)
            if (update != null && !isFinishing && !isDestroyed) {
                AppUpdateManager.showUpdateDialog(this@MainActivity, update)
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val frag = supportFragmentManager.findFragmentByTag("music") as? MusicFragment
                if (frag != null && frag.handleBackPress()) return
                if (currentMusicSection == "search") {
                    closeSearchMorph()
                    return
                }
                if (currentMusicSection != "discover") {
                    switchToMusicMode("discover")
                    return
                }
                val now = SystemClock.elapsedRealtime()
                if (now - lastHomeBackPressMs < 1800L) {
                    finish()
                } else {
                    lastHomeBackPressMs = now
                    Toast.makeText(this@MainActivity, "Press back again to exit DotMelo", Toast.LENGTH_SHORT).show()
                }
            }
        })
    }

    override fun onResume() {
        super.onResume()
        if (::binding.isInitialized) {
            applyThemeChrome()
        }
        lifecycleScope.launch {
            val remoteCfg = RemoteConfigAndPushManager.checkRemoteConfig(this@MainActivity, force = false)
            if (remoteCfg?.maintenance?.enabled == true && !isFinishing && !isDestroyed) {
                MaintenanceActivity.launch(this@MainActivity, remoteCfg.maintenance, previewMode = false)
                finish()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleDeepLinkIntent(intent)
    }

    private fun handleDeepLinkIntent(inIntent: Intent?) {
        val pushSection = inIntent?.getStringExtra(RemoteConfigAndPushManager.EXTRA_PUSH_SECTION)
        if (!pushSection.isNullOrBlank()) {
            val cleanSection = when (pushSection) {
                "search", "library", "downloads", "settings" -> pushSection
                else -> "discover"
            }
            switchToMusicMode(cleanSection)
            val pushQuery = inIntent.getStringExtra(RemoteConfigAndPushManager.EXTRA_PUSH_QUERY).orEmpty().trim()
            if (cleanSection == "search" && pushQuery.isNotBlank()) {
                binding.root.post {
                    val frag = supportFragmentManager.findFragmentByTag("music") as? MusicFragment
                    frag?.openSearchWithQuery(pushQuery)
                }
            }
        }

        val data = inIntent?.data ?: return
        val rawParty = when {
            data.scheme.equals("dotmelo", true) && data.host.equals("party", true) ->
                data.getQueryParameter("code") ?: data.lastPathSegment
            else ->
                data.getQueryParameter("party") ?: data.getQueryParameter("code")
        }.orEmpty().filter { it.isDigit() }
        if (rawParty.length != 4) return

        switchToMusicMode("discover")
        com.dotmelo.music.music.DotWaveDialogs.showGuestJoinPartyDialog(
            ctx = this,
            initialRoomCode = rawParty,
            lockRoomCode = true
        ) { guestName, _ ->
            com.dotmelo.music.music.PartyRoomManager.joinParty(this, rawParty, guestName) { _, msg ->
                if (!isFinishing && !isDestroyed) {
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                }
            }
            if (!isFinishing && !isDestroyed) {
                com.dotmelo.music.music.PartyActivity.launch(this)
            }
        }
    }

    private fun setupBottomNav() {
        LiquidSpring.attachGlassTouchPhysics(binding.orbSearchBtn, pressScale = 0.90f) {
            MusicHaptics.confirm(it)
            if (currentMusicSection == "search") {
                closeSearchMorph()
            } else {
                openSearchMorph()
            }
        }
        binding.bottomNav.setOnItemSelectedListener { item ->
            if (suppressNavListener) return@setOnItemSelectedListener true
            MusicHaptics.tick(binding.bottomNav)
            animateBottomNavSelection(item.itemId)
            when (item.itemId) {
                R.id.nav_music_discover -> showMusicSection("discover")
                R.id.nav_music_search -> showMusicSection("search")
                R.id.nav_music_library -> showMusicSection("library")
                R.id.nav_music_downloads -> showMusicSection("downloads")
                R.id.nav_music_settings -> showMusicSection("settings")
                else -> showMusicSection("discover")
            }
            true
        }
        setupStatusPillObserver()
    }

    private fun openSearchMorph() {
        if (currentMusicSection != "search") {
            previousSectionBeforeSearch = currentMusicSection
        }
        val mt = MusicThemeManager.current(this)
        val reducedMotion = MusicThemeManager.isReducedMotion(this)
        if (reducedMotion || (!mt.isGlass && MusicThemeManager.getMusicBottomStyle(this) != "liquid_glass")) {
            switchToMusicMode("search")
            binding.root.post {
                (supportFragmentManager.findFragmentByTag("music") as? MusicFragment)?.focusSearchBarImmediately()
            }
            return
        }

        val dp = resources.displayMetrics.density
        val rootW = binding.main.width.coerceAtLeast(320)
        val startX = if (binding.orbSearchBtn.visibility == View.VISIBLE) binding.orbSearchBtn.x else (rootW - 70 * dp)
        val startY = if (binding.orbSearchBtn.visibility == View.VISIBLE) binding.orbSearchBtn.y else (binding.main.height - 76 * dp)
        val startW = binding.orbSearchBtn.width.takeIf { it > 0 }?.toFloat() ?: (56 * dp)
        val startH = binding.orbSearchBtn.height.takeIf { it > 0 }?.toFloat() ?: (56 * dp)

        val targetX = 16f * dp
        val targetY = lastTopStatusInset + 64f * dp
        val targetW = (rootW - 32f * dp).coerceAtLeast(200f)
        val targetH = 48f * dp

        binding.glassSearchMorphOverlay.removeAllViews()
        val morphPill = View(this).apply {
            background = LiquidGlassDrawable(
                theme = mt,
                radiusDp = 28f,
                density = dp,
                highlighted = true,
                variant = GlassVariant.SEARCH_FIELD,
                reducedTransparency = MusicThemeManager.isReducedTransparency(this@MainActivity)
            )
        }
        binding.glassSearchMorphOverlay.addView(morphPill, android.widget.FrameLayout.LayoutParams(startW.toInt(), startH.toInt()))
        binding.glassSearchMorphOverlay.visibility = View.VISIBLE

        searchMorphDriver?.cancel()
        searchMorphDriver = LiquidSpring.FloatSpringDriver(this, 0f, LiquidSpring.SPEC_MENU) { f, _ ->
            val t = f.coerceIn(0f, 1.05f)
            val cw = startW + (targetW - startW) * t
            val ch = startH + (targetH - startH) * t
            morphPill.layoutParams = (morphPill.layoutParams as android.widget.FrameLayout.LayoutParams).apply {
                width = cw.toInt().coerceAtLeast(1)
                height = ch.toInt().coerceAtLeast(1)
            }
            morphPill.x = startX + (targetX - startX) * t
            morphPill.y = startY + (targetY - startY) * t
            binding.navDockSlot.scaleX = 1f - 0.04f * t.coerceIn(0f, 1f)
            binding.navDockSlot.scaleY = 1f - 0.04f * t.coerceIn(0f, 1f)
            binding.navDockSlot.alpha = 1f - 0.45f * t.coerceIn(0f, 1f)

            if (f >= 0.96f) {
                searchMorphDriver?.cancel()
                binding.glassSearchMorphOverlay.visibility = View.GONE
                binding.navDockSlot.scaleX = 1f
                binding.navDockSlot.scaleY = 1f
                binding.navDockSlot.alpha = 1f
                (supportFragmentManager.findFragmentByTag("music") as? MusicFragment)?.focusSearchBarImmediately()
            }
        }
        switchToMusicMode("search")
        searchMorphDriver?.animateTo(1f)
    }

    private fun closeSearchMorph() {
        val targetBack = previousSectionBeforeSearch.takeIf { it != "search" } ?: "discover"
        val imm = getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
        currentFocus?.let { imm?.hideSoftInputFromWindow(it.windowToken, 0) }

        val mt = MusicThemeManager.current(this)
        if (MusicThemeManager.isReducedMotion(this) || (!mt.isGlass && MusicThemeManager.getMusicBottomStyle(this) != "liquid_glass")) {
            switchToMusicMode(targetBack)
            return
        }

        val dp = resources.displayMetrics.density
        val rootW = binding.main.width.coerceAtLeast(320)
        val endX = if (binding.orbSearchBtn.visibility == View.VISIBLE) binding.orbSearchBtn.x else (rootW - 70 * dp)
        val endY = if (binding.orbSearchBtn.visibility == View.VISIBLE) binding.orbSearchBtn.y else (binding.main.height - 76 * dp)
        val endW = binding.orbSearchBtn.width.takeIf { it > 0 }?.toFloat() ?: (56 * dp)
        val endH = binding.orbSearchBtn.height.takeIf { it > 0 }?.toFloat() ?: (56 * dp)

        val startX = 16f * dp
        val startY = lastTopStatusInset + 64f * dp
        val startW = (rootW - 32f * dp).coerceAtLeast(200f)
        val startH = 48f * dp

        binding.glassSearchMorphOverlay.removeAllViews()
        val morphPill = View(this).apply {
            background = LiquidGlassDrawable(
                theme = mt,
                radiusDp = 24f,
                density = dp,
                highlighted = false,
                variant = GlassVariant.SEARCH_FIELD,
                reducedTransparency = MusicThemeManager.isReducedTransparency(this@MainActivity)
            )
        }
        binding.glassSearchMorphOverlay.addView(morphPill, android.widget.FrameLayout.LayoutParams(startW.toInt(), startH.toInt()))
        binding.glassSearchMorphOverlay.visibility = View.VISIBLE

        searchMorphDriver?.cancel()
        searchMorphDriver = LiquidSpring.FloatSpringDriver(this, 0f, LiquidSpring.SPEC_MENU) { f, _ ->
            val t = f.coerceIn(0f, 1.05f)
            val cw = startW + (endW - startW) * t
            val ch = startH + (endH - startH) * t
            morphPill.layoutParams = (morphPill.layoutParams as android.widget.FrameLayout.LayoutParams).apply {
                width = cw.toInt().coerceAtLeast(1)
                height = ch.toInt().coerceAtLeast(1)
            }
            morphPill.x = startX + (endX - startX) * t
            morphPill.y = startY + (endY - startY) * t
            binding.navDockSlot.scaleX = 0.96f + 0.04f * t.coerceIn(0f, 1f)
            binding.navDockSlot.scaleY = 0.96f + 0.04f * t.coerceIn(0f, 1f)
            binding.navDockSlot.alpha = 0.55f + 0.45f * t.coerceIn(0f, 1f)
            if (f >= 0.96f) {
                searchMorphDriver?.cancel()
                binding.glassSearchMorphOverlay.visibility = View.GONE
                binding.navDockSlot.scaleX = 1f
                binding.navDockSlot.scaleY = 1f
                binding.navDockSlot.alpha = 1f
            }
        }
        switchToMusicMode(targetBack)
        searchMorphDriver?.animateTo(1f)
    }

    private fun setupStatusPillObserver() {
        lifecycleScope.launch {
            com.dotmelo.music.download.OfflineDownloadManager.itemsFlow.collectLatest { items ->
                refreshDynamicStatusPill(items, com.dotmelo.music.music.PartyRoomManager.roomState.value)
            }
        }
        lifecycleScope.launch {
            com.dotmelo.music.music.PartyRoomManager.roomState.collectLatest { party ->
                refreshDynamicStatusPill(com.dotmelo.music.download.OfflineDownloadManager.itemsFlow.value, party)
            }
        }
    }

    private fun refreshDynamicStatusPill(
        dlItems: List<com.dotmelo.music.download.OfflineMediaItem>,
        party: com.dotmelo.music.music.PartyRoomState
    ) {
        if (!::binding.isInitialized) return
        val mt = MusicThemeManager.current(this)
        val showPill = mt.isGlass || MusicThemeManager.getMusicBottomStyle(this) == "liquid_glass"
        if (!showPill) {
            binding.liquidStatusPill.visibility = View.GONE
            return
        }
        val activeDls = dlItems.filter {
            it.status == com.dotmelo.music.download.DownloadStatus.DOWNLOADING ||
                it.status == com.dotmelo.music.download.DownloadStatus.QUEUED
        }
        when {
            activeDls.isNotEmpty() -> {
                val lead = activeDls.first()
                val avgPct = (activeDls.sumOf { it.progress } / activeDls.size.coerceAtLeast(1)).coerceIn(0, 100)
                binding.liquidStatusPill.setState(
                    visible = true,
                    dotColor = mt.accentColor,
                    compactText = "⬇ ${activeDls.size} • $avgPct%",
                    detailText = "Downloading '${lead.title}' ($avgPct%)",
                    actionLabel = "Open Vault",
                    onAction = { switchToMusicMode("downloads") }
                )
            }
            party.active -> {
                binding.liquidStatusPill.setState(
                    visible = true,
                    dotColor = android.graphics.Color.parseColor("#10B981"),
                    compactText = "● Party #${party.roomCode}",
                    detailText = if (party.isHost) "Hosting synced room (${party.participants.size.coerceAtLeast(1)} online)" else "Synced to ${party.hostName}",
                    actionLabel = "Open Party",
                    onAction = { com.dotmelo.music.music.PartyActivity.launch(this) }
                )
            }
            else -> binding.liquidStatusPill.visibility = View.GONE
        }
    }

    private fun animateBottomNavSelection(itemId: Int) {
        val tabView = binding.bottomNav.findViewById<View>(itemId) ?: return
        val dp = resources.displayMetrics.density
        val style = MusicThemeManager.getMusicBottomStyle(this)
        tabView.animate().cancel()
        tabView.rotation = 0f
        tabView.translationY = 0f
        tabView.scaleX = 1f
        tabView.scaleY = 1f
        tabView.alpha = 1f
        when (style) {
            "echo_orb" -> {
                tabView.scaleX = 0.82f
                tabView.scaleY = 0.90f
                tabView.animate().scaleX(1.06f).scaleY(1.04f).setDuration(130L).withEndAction {
                    tabView.animate().scaleX(1f).scaleY(1f).setDuration(190L)
                        .setInterpolator(android.view.animation.OvershootInterpolator(2.0f)).start()
                }.start()
            }
            "minimal" -> {
                tabView.scaleX = 0.84f
                tabView.scaleY = 0.84f
                tabView.animate().scaleX(1f).scaleY(1f).setDuration(260L)
                    .setInterpolator(android.view.animation.OvershootInterpolator(2.2f)).start()
            }
            "signature" -> {
                tabView.animate().translationY(-5f * dp).scaleX(1.08f).scaleY(1.08f).setDuration(140L)
                    .withEndAction {
                        tabView.animate().translationY(0f).scaleX(1f).scaleY(1f).setDuration(180L).start()
                    }.start()
            }
            "liquid_glass" -> {
                tabView.scaleX = 1.18f
                tabView.scaleY = 0.86f
                tabView.animate().scaleX(1f).scaleY(1f).setDuration(280L)
                    .setInterpolator(android.view.animation.OvershootInterpolator(1.8f)).start()
            }
            "aurora_pill" -> {
                tabView.rotation = -10f
                tabView.scaleX = 1.10f
                tabView.scaleY = 1.10f
                tabView.animate().rotation(0f).scaleX(1f).scaleY(1f).setDuration(260L)
                    .setInterpolator(android.view.animation.OvershootInterpolator(1.5f)).start()
            }
            "dynamic_pill" -> {
                tabView.scaleX = 0.88f
                tabView.scaleY = 0.88f
                tabView.animate().scaleX(1.08f).scaleY(1.08f).setDuration(120L)
                    .withEndAction {
                        tabView.animate().scaleX(1f).scaleY(1f).setDuration(140L).start()
                    }.start()
            }
            "edge_dock" -> {
                tabView.translationY = 6f * dp
                tabView.alpha = 0.65f
                tabView.animate().translationY(0f).alpha(1f).setDuration(200L).start()
            }
            "neo_split" -> {
                tabView.scaleX = 1.15f
                tabView.scaleY = 1.15f
                tabView.animate().scaleX(1f).scaleY(1f).setDuration(180L).start()
            }
            else -> {
                tabView.alpha = 0.72f
                tabView.scaleX = 0.92f
                tabView.scaleY = 0.92f
                tabView.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180L).start()
            }
        }
    }

    private fun showMusicSection(section: String) {
        if (currentMusicSection != "search" && section == "search") {
            previousSectionBeforeSearch = currentMusicSection
        }
        currentMusicSection = section
        val frag = (supportFragmentManager.findFragmentByTag("music") as? MusicFragment)
            ?: MusicFragment().also {
                supportFragmentManager.beginTransaction()
                    .replace(R.id.fragmentContainer, it, "music")
                    .commitNow()
            }
        frag.setMusicSection(section)
    }

    fun switchToMusicMode(section: String = "discover") {
        val targetMenuId = when (section) {
            "search" -> R.id.nav_music_search
            "library" -> R.id.nav_music_library
            "downloads" -> R.id.nav_music_downloads
            "settings" -> R.id.nav_music_settings
            else -> R.id.nav_music_discover
        }
        suppressNavListener = true
        binding.bottomNav.selectedItemId = targetMenuId
        binding.liquidGlassNavBar.setSelectedMenuId(targetMenuId, animate = true)
        suppressNavListener = false
        showMusicSection(section)
    }

    fun openMusicSettingsSection() = switchToMusicMode("settings")
    fun openDownloadsSection() = switchToMusicMode("downloads")
    fun toggleAppMode() {
        Toast.makeText(this, "DotMelo • Nothing OS Edition", Toast.LENGTH_SHORT).show()
    }

    @Suppress("DEPRECATION")
    fun applyThemeChrome() {
        val density = resources.displayMetrics.density
        val mt = MusicThemeManager.current(this)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        val ctrl = WindowCompat.getInsetsController(window, window.decorView)
        ctrl.isAppearanceLightStatusBars = mt.isLight
        ctrl.isAppearanceLightNavigationBars = mt.isLight
        binding.main.background = MusicThemeManager.screenBackgroundDrawable(mt)
        binding.fragmentContainer.setBackgroundColor(Color.TRANSPARENT)

        val effectiveBottom = MusicThemeManager.getMusicBottomStyle(this)
        val useLiquidGlassNav = mt.isGlass || effectiveBottom == "liquid_glass"
        val isEchoOrb = effectiveBottom == "echo_orb" || useLiquidGlassNav
        binding.seasonalOverlay.setEffect(MusicThemeManager.getSeasonalEffect(this), mt.isLight)
        val m3 = MusicThemeManager.m3Tokens(mt)
        val isMaterialTheme = mt.uiArchitecture == "material_you"
        val liquidGlassOn = mt.isGlass || MusicThemeManager.isLiquidGlassEnabled(this)
        val hairlineRim = if (mt.isLight) Color.parseColor("#D4D4DE") else ColorUtils.setAlphaComponent(Color.WHITE, 36)

        binding.liquidGlassNavBar.visibility = if (useLiquidGlassNav) View.VISIBLE else View.GONE
        binding.bottomNav.visibility = if (useLiquidGlassNav) View.GONE else View.VISIBLE

        val glassTabs = mutableListOf(
            LiquidGlassNavBar.NavTab(R.id.nav_music_discover, "discover", "Home", R.drawable.ic_home),
            LiquidGlassNavBar.NavTab(R.id.nav_music_library, "library", "Library", R.drawable.ic_queue_music),
            LiquidGlassNavBar.NavTab(R.id.nav_music_downloads, "downloads", "Vault", R.drawable.ic_dl_arrow),
            LiquidGlassNavBar.NavTab(R.id.nav_music_settings, "settings", "Settings", R.drawable.ic_settings)
        )
        if (!isEchoOrb) {
            glassTabs.add(1, LiquidGlassNavBar.NavTab(R.id.nav_music_search, "search", "Search", R.drawable.ic_search_magnifier))
        }
        val activeTabId = when (currentMusicSection) {
            "library" -> R.id.nav_music_library
            "downloads" -> R.id.nav_music_downloads
            "settings" -> R.id.nav_music_settings
            "search" -> if (isEchoOrb) R.id.nav_music_discover else R.id.nav_music_search
            else -> R.id.nav_music_discover
        }
        binding.liquidGlassNavBar.configureTabs(glassTabs, activeTabId) { chosen ->
            if (chosen.sectionId == "search") {
                openSearchMorph()
            } else {
                switchToMusicMode(chosen.sectionId)
            }
        }
        val glassNavLp = binding.liquidGlassNavBar.layoutParams as? ViewGroup.MarginLayoutParams
        if (glassNavLp != null) {
            glassNavLp.marginStart = (14 * density).toInt()
            glassNavLp.marginEnd = (10 * density).toInt()
            glassNavLp.bottomMargin = lastNavBottomInset + (6 * density).toInt()
            binding.liquidGlassNavBar.layoutParams = glassNavLp
        }
        binding.liquidStatusPill.applyTheme(mt)
        refreshDynamicStatusPill(
            com.dotmelo.music.download.OfflineDownloadManager.itemsFlow.value,
            com.dotmelo.music.music.PartyRoomManager.roomState.value
        )

        binding.orbSearchBtn.visibility = if (isEchoOrb) View.VISIBLE else View.GONE
        binding.orbSearchBtn.imageTintList = ColorStateList.valueOf(
            if (isMaterialTheme) m3.onPrimaryContainer else mt.primaryTextColor
        )
        binding.orbSearchBtn.background = when {
            mt.isGlass || useLiquidGlassNav -> LiquidGlassDrawable(
                theme = mt,
                radiusDp = 30f,
                density = density,
                highlighted = currentMusicSection == "search",
                variant = GlassVariant.FAB,
                reducedTransparency = MusicThemeManager.isReducedTransparency(this)
            )
            isMaterialTheme -> GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(m3.primaryContainer)
                setStroke((1.1f * density).toInt().coerceAtLeast(1), ColorUtils.setAlphaComponent(mt.accentColor, 145))
            }
            else -> GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (mt.isLight) Color.parseColor("#F5FFFFFF") else ColorUtils.setAlphaComponent(mt.elevatedColor, 240))
                setStroke((1.1f * density).toInt().coerceAtLeast(1), if (mt.isLight) Color.parseColor("#DCDCE6") else ColorUtils.setAlphaComponent(Color.WHITE, 45))
            }
        }
        binding.bottomNav.menu.findItem(R.id.nav_music_search)?.isVisible = !isEchoOrb
        val orbLp = binding.orbSearchBtn.layoutParams as? ViewGroup.MarginLayoutParams
        if (orbLp != null) {
            orbLp.bottomMargin = lastNavBottomInset + (8 * density).toInt()
            binding.orbSearchBtn.layoutParams = orbLp
        }

        binding.bottomNav.labelVisibilityMode = com.google.android.material.navigation.NavigationBarView.LABEL_VISIBILITY_SELECTED
        binding.bottomNav.itemPaddingTop = (6 * density).toInt()
        binding.bottomNav.itemPaddingBottom = (6 * density).toInt()
        binding.bottomNav.itemIconSize = (22 * density).toInt()
        val padH = (10 * density).toInt()
        val padV = (6 * density).toInt()
        val lp = binding.bottomNav.layoutParams as? ViewGroup.MarginLayoutParams
        if (lp != null) {
            when (effectiveBottom) {
                "echo_orb" -> {
                    lp.marginStart = (14 * density).toInt()
                    lp.marginEnd = (10 * density).toInt()
                    lp.bottomMargin = lastNavBottomInset + (5 * density).toInt()
                    lp.height = (62 * density).toInt()
                    binding.bottomNav.setPadding(padH, padV, padH, padV)
                }
                "dynamic_pill" -> {
                    lp.marginStart = (22 * density).toInt()
                    lp.marginEnd = (22 * density).toInt()
                    lp.bottomMargin = lastNavBottomInset + (5 * density).toInt()
                    lp.height = (62 * density).toInt()
                    binding.bottomNav.setPadding(padH, padV, padH, padV)
                }
                "edge_dock", "monolith_bar" -> {
                    lp.marginStart = 0
                    lp.marginEnd = 0
                    lp.bottomMargin = 0
                    lp.height = (64 * density).toInt() + lastNavBottomInset
                    binding.bottomNav.setPadding(padH, padV, padH, padV + lastNavBottomInset)
                }
                else -> {
                    lp.marginStart = (14 * density).toInt()
                    lp.marginEnd = (14 * density).toInt()
                    lp.bottomMargin = lastNavBottomInset + (5 * density).toInt()
                    lp.height = (64 * density).toInt()
                    binding.bottomNav.setPadding(padH, padV, padH, padV)
                }
            }
            binding.bottomNav.layoutParams = lp
        }

        binding.bottomNav.isItemHorizontalTranslationEnabled = false
        binding.bottomNav.background = when {
            effectiveBottom == "liquid_glass" || mt.isGlass || (liquidGlassOn && effectiveBottom == "signature") ->
                LiquidGlassDrawable(mt, 30f, density, highlighted = false)
            isMaterialTheme -> GradientDrawable().apply {
                setColor(m3.surfaceContainerHigh)
                cornerRadius = 30f * density
                setStroke((1.1f * density).toInt().coerceAtLeast(1), m3.outlineVariant)
            }
            effectiveBottom == "echo_orb" -> GradientDrawable().apply {
                setColor(if (mt.isLight) Color.parseColor("#F5FFFFFF") else ColorUtils.setAlphaComponent(mt.elevatedColor, 240))
                cornerRadius = 31f * density
                setStroke((1.1f * density).toInt().coerceAtLeast(1), if (mt.isLight) Color.parseColor("#DCDCE6") else ColorUtils.setAlphaComponent(Color.WHITE, 45))
            }
            effectiveBottom == "neo_split" -> GradientDrawable().apply {
                setColor(mt.surfaceColor)
                cornerRadius = 16f * density
                setStroke((1.5f * density).toInt().coerceAtLeast(1), mt.accentColor)
            }
            effectiveBottom == "monolith_bar" -> GradientDrawable().apply {
                setColor(mt.bgTopColor)
                setStroke((1f * density).toInt().coerceAtLeast(1), mt.strokeColor)
            }
            mt.isNothingMono -> DotBorderDrawable(
                fillColor = mt.surfaceColor,
                dotStrokeColor = mt.strokeColor,
                radiusDp = 28f,
                density = density,
                dotSizeDp = 1.5f,
                dotGapDp = 3.6f
            )
            effectiveBottom == "aurora_pill" -> GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(
                    ColorUtils.setAlphaComponent(ColorUtils.blendARGB(mt.surfaceColor, mt.accentColor, 0.14f), 240),
                    ColorUtils.setAlphaComponent(ColorUtils.blendARGB(mt.elevatedColor, mt.accentEndColor, 0.14f), 240)
                )
            ).apply {
                cornerRadius = 30f * density
                setStroke((1f * density).toInt().coerceAtLeast(1), hairlineRim)
            }
            effectiveBottom == "edge_dock" -> GradientDrawable().apply {
                setColor(ColorUtils.setAlphaComponent(mt.surfaceColor, 246))
                val r = 20f * density
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                setStroke((1f * density).toInt().coerceAtLeast(1), hairlineRim)
            }
            else -> GradientDrawable().apply {
                setColor(ColorUtils.setAlphaComponent(mt.surfaceColor, 244))
                cornerRadius = 28f * density
                setStroke((1f * density).toInt().coerceAtLeast(1), hairlineRim)
            }
        }

        val navTint = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(
                if (isMaterialTheme) m3.onPrimaryContainer else mt.accentColor,
                mt.mutedTextColor
            )
        )
        binding.bottomNav.itemIconTintList = navTint
        binding.bottomNav.itemTextColor = navTint
        binding.bottomNav.itemActiveIndicatorColor = ColorStateList.valueOf(
            if (isMaterialTheme) m3.primaryContainer
            else ColorUtils.setAlphaComponent(mt.accentColor, if (mt.isLight) 42 else 56)
        )
        binding.bottomNav.isItemActiveIndicatorEnabled = isMaterialTheme || effectiveBottom != "monolith_bar"
        binding.bottomNav.elevation = if (isMaterialTheme) 22f * density else 18f * density

        applyMusicMiniPlayerTheme(mt, density)
        if (miniDynamicAccent != 0) applyDynamicMiniTint(miniDynamicAccent)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupMiniPlayer() {
        MusicPlayerController.init(this)
        MusicPlayerController.restoreLastSessionIfEmpty(this)
        val swipeSlop = ViewConfiguration.get(this).scaledTouchSlop
        var miniDownX = 0f
        var miniDownY = 0f
        var swipeAxis = 0
        binding.miniPlayerCard.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    miniDownX = ev.rawX
                    miniDownY = ev.rawY
                    swipeAxis = 0
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - miniDownX
                    val dy = ev.rawY - miniDownY
                    if (swipeAxis == 0 && (kotlin.math.abs(dx) > swipeSlop * 1.4f || kotlin.math.abs(dy) > swipeSlop * 1.4f)) {
                        swipeAxis = if (kotlin.math.abs(dy) > kotlin.math.abs(dx)) 2 else 1
                    }
                    when (swipeAxis) {
                        1 -> {
                            v.translationX = (dx * 0.45f).coerceIn(-120f, 120f)
                            true
                        }
                        2 -> {
                            if (dy < 0f) v.translationY = (dy * 0.35f).coerceIn(-90f, 0f)
                            true
                        }
                        else -> false
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val dx = ev.rawX - miniDownX
                    val dy = ev.rawY - miniDownY
                    v.animate().translationX(0f).translationY(0f).setDuration(180).start()
                    if (swipeAxis == 1) {
                        if (dx < -90f) {
                            MusicHaptics.confirm(v)
                            MusicPlayerController.skipNext()
                        } else if (dx > 90f) {
                            MusicHaptics.confirm(v)
                            MusicPlayerController.skipPrevious()
                        }
                        swipeAxis = 0
                        true
                    } else if (swipeAxis == 2) {
                        if (dy < -75f) {
                            MusicHaptics.confirm(v)
                            NowPlayingSheet.show(this, this)
                        }
                        swipeAxis = 0
                        true
                    } else false
                }
                else -> false
            }
        }
        binding.miniPlayerCard.setOnClickListener {
            MusicHaptics.tick(it)
            NowPlayingSheet.show(this, this)
        }
        binding.miniPrev.setOnClickListener {
            MusicHaptics.click(it)
            MusicPlayerController.skipPrevious()
        }
        binding.miniPlayPauseWrap.setOnClickListener {
            MusicHaptics.click(it)
            MusicPlayerController.togglePlayPause()
        }
        binding.miniPlayPause.setOnClickListener {
            MusicHaptics.click(it)
            MusicPlayerController.togglePlayPause()
        }
        binding.miniNext.setOnClickListener {
            MusicHaptics.click(it)
            MusicPlayerController.skipNext()
        }
        binding.miniClose.setOnClickListener {
            MusicHaptics.confirm(it)
            MusicPlayerController.stopAndClear()
        }

        var lastMiniArtUrl = ""
        lifecycleScope.launch {
            MusicPlayerController.state.collectLatest { st ->
                val tr = st.currentTrack
                if (tr == null) {
                    lastMiniArtUrl = ""
                    miniDynamicAccent = 0
                    binding.miniPlayerCard.visibility = View.GONE
                    return@collectLatest
                }
                binding.miniPlayerCard.visibility = View.VISIBLE
                binding.miniTitle.text = tr.title
                val partyInfo = com.dotmelo.music.music.PartyRoomManager.roomState.value
                binding.miniArtist.text = when {
                    st.isBuffering -> "Buffering stream..."
                    partyInfo.active -> "${tr.artist} • Party #${partyInfo.roomCode}"
                    st.videoOptions.isNotEmpty() -> "${tr.artist} • Video"
                    else -> tr.artist
                }
                MusicSvgAnim.setPlayPauseIcon(binding.miniPlayPause, st.isPlaying)
                val dur = st.durationMs.coerceAtLeast(1L)
                val progVal = ((st.positionMs * 1000L) / dur).toInt().coerceIn(0, 1000)
                binding.miniProgress.setProgressCompat(progVal, true)
                binding.miniArtRing.progress = progVal
                binding.miniWaveProgress.progress = progVal
                binding.miniWaveProgress.bufferedProgress = ((st.bufferedPositionMs * 1000L) / dur).toInt().coerceIn(0, 1000)
                binding.miniWaveProgress.isPlayingActive = st.isPlaying
                if (tr.imageUrl != lastMiniArtUrl) {
                    lastMiniArtUrl = tr.imageUrl
                    if (tr.imageUrl.isNotBlank()) {
                        binding.miniArt.imageTintList = null
                        binding.miniArt.load(tr.imageUrl) {
                            crossfade(true)
                            allowHardware(false)
                            placeholder(R.drawable.ic_music)
                            listener(onSuccess = { _, result ->
                                val bmp = (result.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
                                if (bmp != null && MusicThemeManager.isDynamicArtworkColors(this@MainActivity)) {
                                    Palette.from(bmp).generate { pal ->
                                        val tintCol = pal?.vibrantSwatch?.rgb
                                            ?: pal?.mutedSwatch?.rgb
                                            ?: pal?.dominantSwatch?.rgb
                                            ?: 0
                                        if (tintCol != 0 && !isFinishing && !isDestroyed) {
                                            miniDynamicAccent = tintCol
                                            applyDynamicMiniTint(tintCol)
                                        }
                                    }
                                }
                            })
                        }
                    } else {
                        miniDynamicAccent = 0
                        binding.miniArt.setImageResource(R.drawable.ic_music)
                        binding.miniArt.imageTintList = ColorStateList.valueOf(MusicThemeManager.current(this@MainActivity).accentColor)
                    }
                }
            }
        }
    }

    private fun applyDynamicMiniTint(artColor: Int) {
        val mt = MusicThemeManager.current(this)
        if (mt.isNothingMono) return
        val style = MusicThemeManager.getMiniBgStyle(this)
        if (style == "oled" || (!MusicThemeManager.isDynamicArtworkColors(this) && style != "dynamic")) return
        val density = resources.displayMetrics.density
        val isGlassMini = style == "glass" || mt.isGlass || (style == "follow" && MusicThemeManager.isLiquidGlassEnabled(this) && mt.uiArchitecture != "material_you")
        if (isGlassMini) {
            val tintedGlass = mt.copy(
                accentColor = artColor,
                surfaceColor = ColorUtils.blendARGB(mt.surfaceColor, artColor, if (mt.isLight) 0.10f else 0.18f)
            )
            binding.miniPlayerCard.background = LiquidGlassDrawable(
                theme = tintedGlass,
                radiusDp = 23f,
                density = density,
                highlighted = true,
                variant = GlassVariant.PLAYER_CONTROL,
                reducedTransparency = MusicThemeManager.isReducedTransparency(this)
            )
            return
        }
        val blendFill = ColorUtils.blendARGB(mt.surfaceColor, artColor, if (mt.isLight) 0.12f else 0.22f)
        val rim = ColorUtils.setAlphaComponent(artColor, if (mt.isLight) 140 else 175)
        binding.miniPlayerCard.background = GradientDrawable().apply {
            setColor(ColorUtils.setAlphaComponent(blendFill, if (mt.isLight) 246 else 238))
            cornerRadius = 23f * density
            setStroke((1.2f * density).toInt().coerceAtLeast(1), rim)
        }
    }

    private fun applyMusicMiniPlayerTheme(theme: MusicTheme, density: Float) {
        val miniStyle = MusicThemeManager.getMiniBgStyle(this)
        val isGlassMini = miniStyle == "glass" || theme.isGlass || (miniStyle == "follow" && MusicThemeManager.isLiquidGlassEnabled(this) && !theme.isNothingMono && theme.uiArchitecture != "material_you")

        binding.miniPlayerCard.background = when {
            miniStyle == "oled" -> MusicThemeManager.pillDrawable(Color.parseColor("#000000"), Color.parseColor("#2A2A32"), 23f, density)
            theme.isNothingMono -> MusicThemeManager.dotCardDrawable(theme, 18f, density, highlighted = true)
            isGlassMini -> LiquidGlassDrawable(
                theme = theme,
                radiusDp = 23f,
                density = density,
                highlighted = true,
                variant = GlassVariant.PLAYER_CONTROL,
                reducedTransparency = MusicThemeManager.isReducedTransparency(this)
            )
            else -> MusicThemeManager.cardDrawable(theme, 23f, density, highlighted = true)
        }
        binding.miniArtCard.strokeColor = ColorUtils.setAlphaComponent(theme.accentColor, 200)
        binding.miniArtRing.dotMatrixMode = theme.isNothingMono
        binding.miniArtRing.ringColor = theme.accentColor
        binding.miniArtRing.trackColor = ColorUtils.setAlphaComponent(theme.strokeColor, 190)
        binding.miniTitle.setTextColor(theme.primaryTextColor)
        binding.miniArtist.setTextColor(theme.mutedTextColor)
        binding.miniPrev.imageTintList = ColorStateList.valueOf(theme.primaryTextColor)
        binding.miniPrev.background = null
        val useCookieMini = MusicThemeManager.isWavyPlayPause(this) && !theme.isNothingMono
        binding.miniPlayPauseWrap.background = when {
            useCookieMini -> PolygonCookieDrawable(theme.accentColor, sides = 10, indent = 0.085f)
            theme.isNothingMono -> DotBorderDrawable(
                fillColor = if (theme.isLight) Color.parseColor("#0A0A0C") else Color.WHITE,
                dotStrokeColor = Color.parseColor("#D71921"),
                radiusDp = 17f,
                density = density,
                dotSizeDp = 1.6f,
                dotGapDp = 3.0f
            )
            else -> MusicThemeManager.ctaDrawable(theme, 17f, density)
        }
        binding.miniPlayPause.imageTintList = ColorStateList.valueOf(
            when {
                theme.isNothingMono -> if (theme.isLight) Color.WHITE else Color.BLACK
                else -> MusicThemeManager.ctaTextColor(theme)
            }
        )
        binding.miniNext.imageTintList = ColorStateList.valueOf(theme.primaryTextColor)
        binding.miniNext.background = null
        binding.miniClose.imageTintList = ColorStateList.valueOf(theme.mutedTextColor)
        MusicThemeManager.styleLinearProgress(binding.miniProgress, theme, density, forceWavy = theme.uiArchitecture == "material_you")
        binding.miniProgress.visibility = View.GONE
        val showMiniWave = theme.uiArchitecture == "material_you" || MusicThemeManager.getSeekBarStyle(this) == "m3_wavy"
        binding.miniWaveProgress.visibility = if (showMiniWave) View.VISIBLE else View.GONE
        binding.miniWaveProgress.compactMiniMode = true
        binding.miniWaveProgress.seekStyle = if (theme.isNothingMono) "nothing_dots" else "m3_wavy"
        binding.miniWaveProgress.activeColor = theme.accentColor
        binding.miniWaveProgress.trackColor = ColorUtils.setAlphaComponent(theme.primaryTextColor, 44)
        binding.miniWaveProgress.thumbColor = theme.accentColor
        binding.miniWaveProgress.onSeekListener = { prog, fromUser, isFinished ->
            if (fromUser && isFinished) {
                val dur = MusicPlayerController.state.value.durationMs
                if (dur > 0) MusicPlayerController.seekTo((dur * prog) / 1000L)
            }
        }
        binding.miniArtRing.visibility = if (showMiniWave) View.GONE else View.VISIBLE
        val lpArtCard = binding.miniArtCard.layoutParams as? ViewGroup.LayoutParams
        if (lpArtCard != null) {
            val sizePx = ((if (showMiniWave) 33 else 30) * density).toInt()
            lpArtCard.width = sizePx
            lpArtCard.height = sizePx
            binding.miniArtCard.layoutParams = lpArtCard
            binding.miniArtCard.radius = (if (theme.uiArchitecture == "material_you") 10f else if (theme.isNothingMono) 8f else 15f) * density
        }
    }
}
