package com.dotmelo.music.music

import android.content.Context
import androidx.lifecycle.LifecycleOwner

/**
 * Bridge forwarding all Listening Party entry points cleanly into the dedicated PartyActivity studio.
 */
object PartyDialogs {
    @Suppress("UNUSED_PARAMETER")
    fun showPartySheet(ctx: Context, owner: LifecycleOwner) {
        PartyActivity.launch(ctx)
    }
}
