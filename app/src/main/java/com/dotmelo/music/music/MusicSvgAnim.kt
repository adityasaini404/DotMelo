package com.dotmelo.music.music

import android.graphics.drawable.Animatable
import android.widget.ImageView
import com.dotmelo.music.R

/**
 * Helper for triggering native Material 3 Symbols AnimatedVectorDrawable SVG animations
 * safely across API 23..37 while honoring reduced-motion user preferences.
 */
object MusicSvgAnim {

    private const val TAG_KEY_PLAY_STATE = -109481201

    fun setPlayPauseIcon(imageView: ImageView, isPlaying: Boolean, animateTransition: Boolean = true) {
        val prevState = imageView.getTag(TAG_KEY_PLAY_STATE) as? Boolean
        imageView.setTag(TAG_KEY_PLAY_STATE, isPlaying)

        val reduced = MusicThemeManager.isReducedMotion(imageView.context)
        if (!animateTransition || reduced || prevState == null || prevState == isPlaying) {
            imageView.setImageResource(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play_arrow_solid)
            return
        }
        val avdRes = if (isPlaying) R.drawable.avd_play_to_pause else R.drawable.avd_pause_to_play
        imageView.setImageResource(avdRes)
        val drw = imageView.drawable
        if (drw is Animatable) {
            drw.start()
        }
    }

    fun playHeartPulse(imageView: ImageView, liked: Boolean) {
        if (!liked || MusicThemeManager.isReducedMotion(imageView.context)) {
            imageView.setImageResource(if (liked) R.drawable.ic_heart else R.drawable.ic_heart_outline)
            return
        }
        imageView.setImageResource(R.drawable.avd_heart_pulse)
        (imageView.drawable as? Animatable)?.start()
    }

    fun playDownloadArrow(imageView: ImageView) {
        if (MusicThemeManager.isReducedMotion(imageView.context)) return
        imageView.setImageResource(R.drawable.avd_download_anim)
        (imageView.drawable as? Animatable)?.start()
    }

    fun playRefreshSpin(imageView: ImageView) {
        if (MusicThemeManager.isReducedMotion(imageView.context)) return
        imageView.setImageResource(R.drawable.avd_refresh_spin)
        (imageView.drawable as? Animatable)?.start()
    }

    fun setPlayingEqualizer(imageView: ImageView, isPlaying: Boolean) {
        if (!isPlaying || MusicThemeManager.isReducedMotion(imageView.context)) {
            (imageView.drawable as? Animatable)?.stop()
            imageView.setImageResource(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play_arrow_solid)
            return
        }
        val cur = imageView.drawable
        if (cur is Animatable && cur.isRunning) return
        imageView.setImageResource(R.drawable.avd_equalizer_bars)
        (imageView.drawable as? Animatable)?.start()
    }
}
