package com.example.piliplus.feature.player

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.util.Rational
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionToken
import com.example.piliplus.core.network.BiliRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@UnstableApi
internal object PlaybackTransport {
    private val currentOwner = MutableStateFlow<String?>(null)
    val owners: StateFlow<String?> = currentOwner
    var ownerToken: String?
        get() = currentOwner.value
        set(value) { currentOwner.value = value }
    var baselineBrightness: Float? = null
    @Volatile var headers: Map<String, String> = mapOf("Referer" to "https://www.bilibili.com/", "User-Agent" to "Mozilla/5.0")
    @Volatile var offlineOnly: Boolean = false
    @Volatile var stopAtMs: Long = 0
    @Volatile var repository: BiliRepository? = null
    @Volatile var progressStore: PlaybackProgressStore? = null
    fun factory(context: Context): DefaultMediaSourceFactory {
        val upstream = DataSource.Factory {
            DefaultDataSource(context, DefaultHttpDataSource.Factory().setDefaultRequestProperties(headers)
                .setConnectTimeoutMs(15_000).setReadTimeoutMs(30_000).createDataSource())
        }
        val online = CacheDataSource.Factory().setCache(OfflineDownloads.streamCache(context))
            .setUpstreamDataSourceFactory(upstream).setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        val offline = CacheDataSource.Factory().setCache(OfflineDownloads.cache(context))
            .setUpstreamDataSourceFactory(null).setCacheWriteDataSinkFactory(null)
        return DefaultMediaSourceFactory(DataSource.Factory { if (offlineOnly) offline.createDataSource() else online.createDataSource() })
    }
}

/** Playback belongs to a foreground media session, so PiP and background audio retain the same player. */
@UnstableApi
class PiliPlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    override fun onCreate() {
        super.onCreate()
        val player = ExoPlayer.Builder(this).setMediaSourceFactory(PlaybackTransport.factory(this)).build().apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            setHandleAudioBecomingNoisy(true)
            setWakeMode(C.WAKE_MODE_NETWORK)
        }
        session = MediaSession.Builder(this, player).setCallback(object : MediaSession.Callback {
            override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult =
                if (controller.packageName == packageName || controller.isTrusted) super.onConnect(session, controller)
                else MediaSession.ConnectionResult.reject()
        }).build()
        serviceScope.launch {
            var ticks = 0
            var startedMediaId: String? = null
            var startedAt = System.currentTimeMillis() / 1000
            while (isActive) {
                delay(5000)
                val current = session?.player ?: continue
                if (PlaybackTransport.stopAtMs > 0 && System.currentTimeMillis() >= PlaybackTransport.stopAtMs) { current.pause(); PlaybackTransport.stopAtMs = 0 }
                if (PlaybackTransport.offlineOnly) continue
                val item = current.currentMediaItem ?: continue
                val metadata = item.mediaMetadata
                val extras = metadata.extras ?: continue
                val bvid = extras.getString("bvid").orEmpty()
                val cid = extras.getLong("cid")
                if (bvid.isBlank() || cid <= 0) continue
                val playbackId = "$bvid-$cid"
                if (playbackId != startedMediaId) {
                    startedMediaId = playbackId; startedAt = System.currentTimeMillis() / 1000; ticks = 0
                }
                val progress = item.progressForPersistence(current.currentPosition, current.duration) ?: continue
                val playingAtSnapshot = current.isPlaying
                val position = PlaybackPosition(bvid, cid, progress.positionMs, progress.durationMs, metadata.title?.toString().orEmpty(), extras.getString("cover").orEmpty())
                getSharedPreferences("playback-progress", Context.MODE_PRIVATE).edit().putLong("$bvid-$cid", position.positionMs).apply()
                try {
                    PlaybackTransport.progressStore?.let { PlaybackProgressSaves.write(it, position) }
                    if (++ticks % 6 == 0 && playingAtSnapshot) PlaybackTransport.repository?.heartbeat(
                        bvid, cid, position.positionMs / 1000, startedAt,
                        epId = extras.getLong("episodeId").takeIf { it > 0 },
                        seasonId = extras.getLong("seasonId").takeIf { it > 0 },
                    )
                } catch (error: Exception) { if (error is kotlinx.coroutines.CancellationException) throw error }
            }
        }
    }
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session
    override fun onTaskRemoved(rootIntent: android.content.Intent?) {
        if (session?.player?.playWhenReady != true) stopSelf()
    }
    override fun onDestroy() {
        serviceScope.cancel()
        session?.let { it.player.release(); it.release() }
        session = null
        super.onDestroy()
    }
}

@UnstableApi
internal suspend fun mediaController(context: Context): MediaController = suspendCancellableCoroutine { continuation ->
    val future = MediaController.Builder(context, SessionToken(context, ComponentName(context, PiliPlaybackService::class.java))).buildAsync()
    continuation.invokeOnCancellation { MediaController.releaseFuture(future) }
    future.addListener({
        try {
            val controller = future.get()
            if (continuation.isActive) continuation.resume(controller) else controller.release()
        } catch (error: Exception) { if (continuation.isActive) continuation.resumeWithException(error) }
    }, ContextCompat.getMainExecutor(context))
}

internal fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

/** Returns false on devices without PiP; the caller keeps the normal player visible. */
fun enterPlayerPip(context: Context, width: Int = 16, height: Int = 9): Boolean {
    val activity = context.activity() ?: return false
    if (!activity.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return false
    return runCatching {
        activity.enterPictureInPictureMode(PictureInPictureParams.Builder()
            .setAspectRatio(Rational(width.coerceAtLeast(1), height.coerceAtLeast(1))).build())
    }.getOrDefault(false)
}
