package com.dotmelo.music.music

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.dotmelo.music.R
import com.dotmelo.music.databinding.ItemMusicArtistBinding
import com.dotmelo.music.databinding.ItemMusicCollectionBinding
import com.dotmelo.music.databinding.ItemMusicHeroBinding
import com.dotmelo.music.databinding.ItemMusicTrackBinding
import com.dotmelo.music.databinding.ItemMusicVideoBinding

internal fun ImageView.loadHdArtwork(rawUrl: String, placeholderRes: Int, fallbackTintColor: Int) {
    val clean = rawUrl.trim()
        .replace("http://", "https://")
        .replace("50x50", "500x500")
        .replace("150x150", "500x500")
        .replace("100x100bb", "800x800bb")
        .replace("200x200bb", "800x800bb")
        .replace(Regex("""=[ws]\d+(?:-h\d+)?[^&?]*"""), "=w1000-h1000-l90-rj")
        .replace("/default.jpg", "/maxresdefault.jpg")
        .replace("/mqdefault.jpg", "/maxresdefault.jpg")
        .replace("/hqdefault.jpg", "/maxresdefault.jpg")
    if (clean.isBlank()) {
        setImageResource(placeholderRes)
        imageTintList = ColorStateList.valueOf(fallbackTintColor)
        return
    }
    imageTintList = null
    load(clean) {
        crossfade(true)
        placeholder(placeholderRes)
        error(placeholderRes)
        listener(
            onError = { _, _ ->
                val downgrade = when {
                    clean.contains("maxresdefault.jpg", true) -> clean.replace("maxresdefault.jpg", "sddefault.jpg")
                    clean.contains("sddefault.jpg", true) -> clean.replace("sddefault.jpg", "hqdefault.jpg")
                    else -> null
                }
                if (!downgrade.isNullOrBlank() && downgrade != clean) {
                    post {
                        load(downgrade) {
                            crossfade(true)
                            placeholder(placeholderRes)
                            error(placeholderRes)
                        }
                    }
                }
            }
        )
    }
}

private fun animateMusicItemEntrance(view: View, position: Int, lastAnimatedPos: Int): Int {
    if (position <= lastAnimatedPos) {
        view.animate().cancel()
        view.alpha = 1f
        view.translationY = 0f
        view.scaleX = 1f
        view.scaleY = 1f
        return lastAnimatedPos
    }
    val ctx = view.context
    if (MusicThemeManager.isReducedMotion(ctx)) {
        view.alpha = 1f
        view.translationY = 0f
        view.scaleX = 1f
        view.scaleY = 1f
        return position
    }
    val dp = ctx.resources.displayMetrics.density
    view.animate().cancel()
    view.alpha = 0f
    view.translationY = 14f * dp
    view.scaleX = 0.96f
    view.scaleY = 0.96f
    view.animate()
        .alpha(1f)
        .translationY(0f)
        .scaleX(1f)
        .scaleY(1f)
        .setStartDelay((position.coerceAtMost(5) * 26L))
        .setDuration(240L)
        .start()
    return position
}

class MusicArtistAdapter(
    private var items: List<MusicArtist>,
    private val onClick: (MusicArtist) -> Unit
) : RecyclerView.Adapter<MusicArtistAdapter.VH>() {

    private var lastAnimatedPos = -1
    inner class VH(val b: ItemMusicArtistBinding) : RecyclerView.ViewHolder(b.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemMusicArtistBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(b)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val artist = items[position]
        val ctx = holder.itemView.context
        val theme = MusicThemeManager.current(ctx)
        val dp = ctx.resources.displayMetrics.density
        holder.b.artistArtCard.radius = when (theme.uiArchitecture) {
            "nothing_dots" -> 12f * dp
            "material_you" -> 22f * dp
            else -> 42f * dp
        }
        holder.b.artistArtCard.strokeColor = when {
            theme.isNothingMono -> Color.parseColor("#D71921")
            theme.isGlass -> if (theme.isLight) Color.parseColor("#EEFFFFFF") else Color.parseColor("#88FFFFFF")
            theme.uiArchitecture == "material_you" -> ColorUtils.setAlphaComponent(theme.accentColor, 175)
            else -> theme.strokeColor
        }
        holder.b.artistName.text = artist.name
        holder.b.artistName.setTextColor(theme.primaryTextColor)
        holder.b.artistArt.loadHdArtwork(artist.imageUrl, R.drawable.ic_nexplay_music, theme.accentColor)
        holder.b.root.setOnClickListener {
            MusicHaptics.tick(it)
            onClick(artist)
        }
        lastAnimatedPos = animateMusicItemEntrance(holder.itemView, position, lastAnimatedPos)
    }

    override fun getItemCount(): Int = items.size

    fun update(newItems: List<MusicArtist>) {
        lastAnimatedPos = -1
        items = newItems
        notifyDataSetChanged()
    }
}

class MusicHeroAdapter(
    private var items: List<MusicTrack>,
    private val onClick: (MusicTrack, Int) -> Unit
) : RecyclerView.Adapter<MusicHeroAdapter.VH>() {

    inner class VH(val b: ItemMusicHeroBinding) : RecyclerView.ViewHolder(b.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemMusicHeroBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(b)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        if (items.isEmpty()) return
        val realPos = ((position % items.size) + items.size) % items.size
        val item = items[realPos]
        val ctx = holder.itemView.context
        val theme = MusicThemeManager.current(ctx)
        val dp = ctx.resources.displayMetrics.density

        holder.b.heroCard.radius = when (theme.uiArchitecture) {
            "nothing_dots" -> 18f * dp
            "material_you" -> 28f * dp
            else -> 26f * dp
        }
        holder.b.heroCard.strokeColor = when {
            theme.isNothingMono -> theme.strokeColor
            theme.isGlass -> Color.parseColor("#80FFFFFF")
            theme.uiArchitecture == "material_you" -> ColorUtils.setAlphaComponent(theme.accentColor, 120)
            else -> ColorUtils.setAlphaComponent(theme.strokeColor, 175)
        }
        holder.b.heroScrim.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                Color.TRANSPARENT,
                if (theme.uiArchitecture == "material_you") ColorUtils.setAlphaComponent(Color.parseColor("#081226"), 145) else Color.parseColor("#7A06080E"),
                if (theme.uiArchitecture == "material_you") ColorUtils.setAlphaComponent(Color.parseColor("#081226"), 238) else Color.parseColor("#ED06080E")
            )
        )
        holder.b.heroBadge.background = GradientDrawable().apply {
            cornerRadius = 12f * dp
            setColor(
                if (theme.uiArchitecture == "material_you") ColorUtils.setAlphaComponent(theme.accentColor, 225)
                else Color.parseColor("#8C060912")
            )
            setStroke((1f * dp).toInt().coerceAtLeast(1), ColorUtils.setAlphaComponent(theme.accentColor, 165))
        }
        holder.b.heroBadge.setTextColor(
            if (theme.uiArchitecture == "material_you") MusicThemeManager.ctaTextColor(theme) else Color.WHITE
        )
        holder.b.heroBadge.text = when {
            theme.isNothingMono -> "DOTMELO • ${item.displayQualityBadge()}"
            theme.uiArchitecture == "material_you" -> "M3 STUDIO • ${item.displayQualityBadge()}"
            else -> "FEATURED • ${item.displayQualityBadge()}"
        }
        holder.b.heroDurationBadge.background = GradientDrawable().apply {
            cornerRadius = 12f * dp
            setColor(Color.parseColor("#80060912"))
            setStroke((1f * dp).toInt().coerceAtLeast(1), Color.parseColor("#4DFFFFFF"))
        }
        holder.b.heroDurationBadge.text = if (item.durationSec > 0) item.formattedDuration() else "HD"
        holder.b.heroTitle.text = item.title
        holder.b.heroArtist.text = item.artist
        holder.b.heroPlayWrap.background = MusicThemeManager.playButtonDrawable(theme, 23f, dp)
        holder.b.heroPlayIcon.imageTintList = ColorStateList.valueOf(MusicThemeManager.playButtonIconColor(theme))

        holder.b.heroArt.loadHdArtwork(item.imageUrl, R.drawable.ic_music, theme.accentColor)
        holder.b.root.setOnClickListener {
            MusicHaptics.tick(it)
            onClick(item, realPos)
        }
    }

    override fun getItemCount(): Int = if (items.size <= 1) items.size else 2000

    fun realCount(): Int = items.size

    fun update(newItems: List<MusicTrack>) {
        if (items.size == newItems.size && items.indices.all { items[it].id == newItems[it].id }) {
            items = newItems
            return
        }
        items = newItems
        notifyDataSetChanged()
    }
}

class MusicCollectionAdapter(
    private var items: List<MusicCollection>,
    private val onClick: (MusicCollection) -> Unit
) : RecyclerView.Adapter<MusicCollectionAdapter.VH>() {

    private var lastAnimatedPos = -1
    inner class VH(val b: ItemMusicCollectionBinding) : RecyclerView.ViewHolder(b.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemMusicCollectionBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(b)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        val ctx = holder.itemView.context
        val theme = MusicThemeManager.current(ctx)
        val dp = ctx.resources.displayMetrics.density

        holder.b.collectionArtCard.radius = when (theme.uiArchitecture) {
            "nothing_dots" -> 10f * dp
            "material_you" -> 22f * dp
            else -> 18f * dp
        }
        holder.b.collectionArtCard.strokeColor = if (theme.isGlass) Color.parseColor("#66FFFFFF") else theme.strokeColor
        holder.b.collectionPlayBadge.background = MusicThemeManager.playButtonDrawable(theme, 18f, dp)
        holder.b.collectionTitle.text = item.title
        holder.b.collectionTitle.setTextColor(theme.primaryTextColor)
        holder.b.collectionSub.text = item.subtitle.ifBlank { item.type.uppercase() }
        holder.b.collectionSub.setTextColor(theme.mutedTextColor)

        holder.b.collectionArt.loadHdArtwork(item.imageUrl, R.drawable.ic_music, theme.accentColor)
        holder.b.root.setOnClickListener {
            MusicHaptics.tick(it)
            onClick(item)
        }
        lastAnimatedPos = animateMusicItemEntrance(holder.itemView, position, lastAnimatedPos)
    }

    override fun getItemCount(): Int = items.size

    fun update(newItems: List<MusicCollection>) {
        lastAnimatedPos = -1
        items = newItems
        notifyDataSetChanged()
    }
}

class MusicVideoAdapter(
    private var items: List<MusicTrack>,
    private val onClick: (MusicTrack, Int) -> Unit
) : RecyclerView.Adapter<MusicVideoAdapter.VH>() {

    private var lastAnimatedPos = -1
    inner class VH(val b: ItemMusicVideoBinding) : RecyclerView.ViewHolder(b.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemMusicVideoBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(b)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        val ctx = holder.itemView.context
        val theme = MusicThemeManager.current(ctx)
        val dp = ctx.resources.displayMetrics.density

        holder.b.videoCard.setCardBackgroundColor(theme.surfaceColor)
        holder.b.videoCard.strokeColor = theme.strokeColor
        holder.b.videoTitle.text = item.title
        holder.b.videoTitle.setTextColor(theme.primaryTextColor)
        holder.b.videoArtist.text = item.artist
        holder.b.videoArtist.setTextColor(theme.mutedTextColor)
        holder.b.videoPlayBadge.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(ColorUtils.setAlphaComponent(theme.accentColor, 224))
        }
        holder.b.videoDurBadge.text = if (item.durationSec > 0) item.formattedDuration() else "VIDEO"
        holder.b.videoDurBadge.background = GradientDrawable().apply {
            cornerRadius = 6f * dp
            setColor(Color.parseColor("#B3000000"))
        }
        holder.b.videoThumb.loadHdArtwork(item.imageUrl, R.drawable.ic_music, theme.accentColor)
        holder.b.root.setOnClickListener { onClick(item, position) }
        lastAnimatedPos = animateMusicItemEntrance(holder.itemView, position, lastAnimatedPos)
    }

    override fun getItemCount(): Int = items.size

    fun update(newItems: List<MusicTrack>) {
        lastAnimatedPos = -1
        items = newItems
        notifyDataSetChanged()
    }
}

class MusicTrackAdapter(
    private var items: List<MusicTrack>,
    private val onPlayClick: (MusicTrack, Int) -> Unit,
    private val onLikeClick: (MusicTrack) -> Unit,
    private val onDownloadClick: (MusicTrack) -> Unit,
    private val onDeleteClick: ((MusicTrack) -> Unit)? = null,
    private val onMoreClick: ((MusicTrack) -> Unit)? = null,
    private val isQueueMode: Boolean = false,
    private val onRemoveAt: ((Int) -> Unit)? = null
) : RecyclerView.Adapter<MusicTrackAdapter.VH>() {

    private var activeTrackId: String = ""
    private var isPlayingNow: Boolean = false
    private var likedIds: Set<String> = emptySet()
    private var lastAnimatedPos = -1

    inner class VH(val b: ItemMusicTrackBinding) : RecyclerView.ViewHolder(b.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemMusicTrackBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(b)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val track = items[position]
        val ctx = holder.itemView.context
        val theme = MusicThemeManager.current(ctx)
        val dp = ctx.resources.displayMetrics.density
        val isActive = track.id == activeTrackId
        val isLiked = likedIds.contains(track.id)

        holder.b.trackCard.radius = when (theme.uiArchitecture) {
            "nothing_dots" -> 12f * dp
            "material_you" -> 22f * dp
            else -> 18f * dp
        }
        holder.b.trackCard.cardElevation = if (theme.uiArchitecture == "material_you") (if (isActive) 4f * dp else 1.5f * dp) else 0f
        holder.b.trackCard.setCardBackgroundColor(
            when {
                isActive -> ColorUtils.blendARGB(theme.surfaceColor, theme.accentColor, if (theme.isLight) 0.16f else 0.24f)
                theme.isGlass -> ColorUtils.setAlphaComponent(theme.surfaceColor, if (theme.isLight) 216 else 168)
                else -> ColorUtils.setAlphaComponent(theme.surfaceColor, if (theme.isLight) 252 else 230)
            }
        )
        holder.b.trackCard.strokeColor = when {
            isActive -> theme.accentColor
            theme.isGlass -> if (theme.isLight) Color.parseColor("#DDFFFFFF") else Color.parseColor("#52FFFFFF")
            theme.uiArchitecture == "material_you" -> ColorUtils.setAlphaComponent(theme.strokeColor, 110)
            else -> theme.strokeColor
        }
        holder.b.trackCard.strokeWidth = ((if (isActive) 1.5f else 1f) * dp).toInt().coerceAtLeast(1)
        holder.b.trackTitle.typeface = if (theme.isNothingMono) android.graphics.Typeface.MONOSPACE else android.graphics.Typeface.DEFAULT_BOLD

        holder.b.trackTitle.text = track.title
        holder.b.trackTitle.setTextColor(if (isActive) theme.accentColor else theme.primaryTextColor)
        holder.b.trackArtist.text = if (track.album.isNotBlank() && !track.album.equals(track.title, true)) {
            "${track.artist}  •  ${track.album}"
        } else {
            track.artist
        }
        holder.b.trackArtist.setTextColor(theme.mutedTextColor)

        val badgeText = track.displayQualityBadge()
        holder.b.trackBadge.text = badgeText
        holder.b.trackBadge.setTextColor(if (isActive) theme.accentColor else theme.mutedTextColor)
        holder.b.trackBadge.background = MusicThemeManager.pillDrawable(
            ColorUtils.setAlphaComponent(theme.accentColor, if (isActive) 45 else 24),
            ColorUtils.setAlphaComponent(theme.strokeColor, 140),
            8f,
            dp
        )

        holder.b.trackDuration.text = if (track.durationSec > 0) track.formattedDuration() else ""
        holder.b.trackDuration.setTextColor(theme.mutedTextColor)

        holder.b.trackPlayingIcon.visibility = if (isActive) View.VISIBLE else View.GONE
        holder.b.trackPlayingIcon.setImageResource(
            if (isActive && isPlayingNow) R.drawable.ic_pause else R.drawable.ic_play_arrow_solid
        )
        holder.b.trackPlayingIcon.imageTintList = ColorStateList.valueOf(MusicThemeManager.playButtonIconColor(theme))
        holder.b.trackPlayingIcon.background = MusicThemeManager.playButtonDrawable(theme, 16f, dp)
        holder.b.trackPlayingIcon.clearAnimation()
        if (isActive && isPlayingNow) {
            holder.b.trackPlayingIcon.animate()
                .scaleX(1.1f).scaleY(1.1f)
                .setDuration(550L)
                .withEndAction {
                    holder.b.trackPlayingIcon.animate().scaleX(1f).scaleY(1f).setDuration(550L).start()
                }.start()
        } else {
            holder.b.trackPlayingIcon.scaleX = 1f
            holder.b.trackPlayingIcon.scaleY = 1f
        }

        holder.b.trackArt.loadHdArtwork(track.imageUrl, R.drawable.ic_music, theme.accentColor)

        holder.b.trackLikeBtn.visibility = if (isQueueMode) View.GONE else View.VISIBLE
        holder.b.trackLikeBtn.setImageResource(if (isLiked) R.drawable.ic_heart else R.drawable.ic_heart_outline)
        holder.b.trackLikeBtn.imageTintList = ColorStateList.valueOf(
            if (isLiked) (if (theme.isNothingMono) Color.parseColor("#D71921") else Color.parseColor("#EC4899"))
            else theme.mutedTextColor
        )

        holder.b.trackDownloadBtn.visibility = if (isQueueMode || track.localUri.isNotBlank()) View.GONE else View.VISIBLE
        holder.b.trackDownloadBtn.imageTintList = ColorStateList.valueOf(theme.mutedTextColor)

        val canDelete = if (isQueueMode) (!isActive && onRemoveAt != null) else (track.id.startsWith("offline_") && onDeleteClick != null)
        holder.b.trackDeleteBtn.visibility = if (canDelete) View.VISIBLE else View.GONE
        holder.b.trackDeleteBtn.setImageResource(if (isQueueMode) R.drawable.ic_close else R.drawable.ic_delete_bin)
        holder.b.trackDeleteBtn.imageTintList = ColorStateList.valueOf(
            if (isQueueMode) theme.mutedTextColor else Color.parseColor("#EF4444")
        )

        holder.b.trackMoreBtn.visibility = if (onMoreClick != null) View.VISIBLE else View.GONE
        holder.b.trackMoreBtn.imageTintList = ColorStateList.valueOf(theme.mutedTextColor)

        holder.b.root.setOnClickListener {
            MusicHaptics.tick(it)
            val pos = holder.bindingAdapterPosition
            if (pos >= 0) onPlayClick(items.getOrNull(pos) ?: track, pos)
        }
        holder.b.root.setOnLongClickListener {
            MusicHaptics.confirm(it)
            onMoreClick?.invoke(track)
            onMoreClick != null
        }
        holder.b.trackLikeBtn.setOnClickListener {
            MusicHaptics.click(it)
            onLikeClick(track)
        }
        holder.b.trackDownloadBtn.setOnClickListener {
            MusicHaptics.click(it)
            onDownloadClick(track)
        }
        holder.b.trackDeleteBtn.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (isQueueMode && pos >= 0) {
                onRemoveAt?.invoke(pos)
            } else {
                onDeleteClick?.invoke(track)
            }
        }
        holder.b.trackMoreBtn.setOnClickListener { onMoreClick?.invoke(track) }
        if (!isQueueMode) {
            lastAnimatedPos = animateMusicItemEntrance(holder.itemView, position, lastAnimatedPos)
        }
    }

    override fun getItemCount(): Int = items.size

    fun update(newItems: List<MusicTrack>) {
        if (items.size == newItems.size && items.indices.all { items[it].id == newItems[it].id }) {
            items = newItems
            return
        }
        lastAnimatedPos = -1
        items = newItems
        notifyDataSetChanged()
    }

    fun moveLocal(from: Int, to: Int) {
        if (from !in items.indices || to !in items.indices || from == to) return
        val mutable = items.toMutableList()
        val moved = mutable.removeAt(from)
        mutable.add(to, moved)
        items = mutable
        notifyItemMoved(from, to)
    }

    fun updatePlaybackMeta(trackId: String, playing: Boolean, liked: Set<String>) {
        val changed = trackId != activeTrackId || playing != isPlayingNow || liked != likedIds
        activeTrackId = trackId
        isPlayingNow = playing
        likedIds = liked
        if (changed) notifyDataSetChanged()
    }
}
