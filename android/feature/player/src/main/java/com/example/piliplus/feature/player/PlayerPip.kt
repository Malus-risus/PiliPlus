package com.example.piliplus.feature.player

import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import android.os.Build
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi

/** Configure only while a video screen is mounted; audio and the home screen never enable PiP. */
@Composable
@UnstableApi
internal fun PlayerPipEffect(player: Player, enabled: Boolean, playing: Boolean, ownershipToken: String?, active: Boolean) {
    val activity = LocalContext.current.activity()
    DisposableEffect(activity, enabled, playing, active) {
        val supported = activity?.packageManager?.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) == true
        val leave = Runnable { activity?.let { if (enabled && (ownershipToken == null || PlaybackTransport.ownerToken == ownershipToken) && player.isPlaying && !it.isInPictureInPictureMode) enterPlayerPip(it) } }
        if (supported && activity != null && active) {
            if (Build.VERSION.SDK_INT >= 31) {
                runCatching { activity.setPictureInPictureParams(PictureInPictureParams.Builder()
                    .setAspectRatio(Rational(16, 9)).setAutoEnterEnabled(enabled && playing).build()) }
            } else (activity as? ComponentActivity)?.addOnUserLeaveHintListener(leave)
        }
        onDispose {
            (activity as? ComponentActivity)?.removeOnUserLeaveHintListener(leave)
            if (supported && activity != null && Build.VERSION.SDK_INT >= 31 && (ownershipToken == null || PlaybackTransport.ownerToken == ownershipToken)) {
                runCatching { activity.setPictureInPictureParams(PictureInPictureParams.Builder().setAutoEnterEnabled(false).build()) }
            }
        }
    }
}
