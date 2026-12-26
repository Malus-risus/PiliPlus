package com.example.piliplus.feature.player

/** Only a lifecycle pause may resume automatically; manual pauses remain paused. */
internal class BackgroundPlayback {
    private var pausedByLifecycle = false
    fun stop(playing: Boolean, background: Boolean, pip: Boolean, owner: Boolean): Boolean {
        if (owner && playing && !background && !pip) { pausedByLifecycle = true; return true }
        return false
    }
    fun start(owner: Boolean): Boolean {
        val resume = pausedByLifecycle && owner
        pausedByLifecycle = false
        return resume
    }
}
