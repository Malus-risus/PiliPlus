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
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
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
    var history: PlaybackHistory? = null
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

internal class PlaybackPause(private val sampledMs: Long) {
    val positionMs = CompletableDeferred<Long>()
    fun complete(settledMs: Long? = null) = positionMs.complete(settledMs ?: sampledMs)
}

@UnstableApi
internal class PlaybackHistory(
    private val store: PlaybackProgressStore?, val repository: BiliRepository?, previous: PlaybackHistory? = null,
) {
    private val id = java.util.UUID.randomUUID().toString()
    val clock = PlaybackHeartbeat()
    // Reconfiguring the same paused position changes the media tag, not the owner of the last sample.
    private var idleOwner: PlaybackProgressStore? = previous?.idleOwner ?: store?.bind()
    private var idleSave: Deferred<Unit>? = previous?.idleSave
    private var pause: PlaybackPause? = previous?.pause
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val pausedMs: Long? get() = pause?.positionMs?.takeIf { it.isCompleted }?.getCompleted()

    fun resumeSampling() {
        pause?.complete()
        pause = null
        idleOwner = null
        idleSave = null
    }

    fun beginPause(sampledMs: Long) = PlaybackPause(sampledMs).also { pause = it }

    fun heartbeatSeconds(
        progress: PlaybackProgressSnapshot, report: (PlaybackHeartbeat, PlaybackProgressSnapshot) -> Long?,
    ): (suspend () -> Long?)? {
        val pending = pause
        if (pending == null) {
            val seconds = report(clock, progress) ?: return null
            return { seconds }
        }
        return { report(clock, progress.copy(positionMs = pending.positionMs.await())) }
    }

    // Controllers can leave or change source long after the last pause, seek or completion.
    fun save(position: PlaybackPosition, playing: Boolean): Deferred<Unit>? {
        val target = store ?: return null
        if (playing) return PlaybackProgressSaves.save(target, position)
        idleSave?.takeUnless { it.isCancelled }?.let { return it }
        val owner = idleOwner ?: target.bind().also { idleOwner = it }
        return PlaybackProgressSaves.save(target, position, owner, pause?.positionMs).also { idleSave = it }
    }

    fun tag(item: MediaItem): MediaItem {
        val extras = android.os.Bundle(item.mediaMetadata.extras ?: android.os.Bundle())
        extras.putString("historySession", id)
        return item.buildUpon().setMediaMetadata(item.mediaMetadata.buildUpon().setExtras(extras).build()).build()
    }

    fun owns(item: MediaItem): Boolean = item.mediaMetadata.extras?.getString("historySession") == id
}

@UnstableApi
internal fun Player.continuingHistory(previousPosition: Long?): PlaybackHistory? {
    if (previousPosition == null || isPlaying) return null
    val item = currentMediaItem ?: return null
    return PlaybackTransport.history?.takeIf { it.owns(item) }
}

@UnstableApi
internal fun Player.recordProgress(
    saveLocal: Boolean = false,
    report: ((PlaybackHeartbeat, PlaybackProgressSnapshot) -> Long?)? = null,
): Deferred<Unit>? {
    if (PlaybackTransport.offlineOnly) return null
    val item = currentMediaItem ?: return null
    val history = PlaybackTransport.history?.takeIf { it.owns(item) } ?: return null
    if (history.repository == null && !saveLocal) return null
    val extras = item.mediaMetadata.extras ?: return null
    val bvid = extras.getString("bvid").orEmpty()
    val cid = extras.getLong("cid")
    if (bvid.isBlank() || cid <= 0) return null
    val progress = progressForPersistence() ?: return null
    if (saveLocal && !isPlaying) PiliPlaybackService.onIdleSample?.invoke(this, progress.positionMs)
    val seconds = if (history.repository != null && report != null) history.heartbeatSeconds(progress, report) else null
    val save = if (saveLocal) history.save(PlaybackPosition(bvid, cid, progress.positionMs, progress.durationMs,
        item.mediaMetadata.title?.toString().orEmpty(), extras.getString("cover").orEmpty()), isPlaying) else null
    if (seconds != null) PlaybackProgressSaves.sample(save) {
        history.repository?.heartbeat(
            bvid, cid, playedSeconds = seconds,
            epId = extras.getLong("episodeId").takeIf { it > 0 },
            seasonId = extras.getLong("seasonId").takeIf { it > 0 },
            pugvAid = extras.getLong("pugvAid").takeIf { it > 0 },
        )
    }
    return save
}

/** Playback belongs to a foreground media session, so PiP and background audio retain the same player. */
@UnstableApi
class PiliPlaybackService : MediaSessionService() {
    companion object {
        @set:androidx.annotation.VisibleForTesting
        var onIdleSample: ((Player, Long) -> Unit)? = null
    }

    private var session: MediaSession? = null
    private var pendingPause: PlaybackPause? = null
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
        player.addListener(object : Player.Listener {
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                if (reason != Player.DISCONTINUITY_REASON_SEEK) return
                val item = newPosition.mediaItem ?: return
                val history = PlaybackTransport.history?.takeIf { it.owns(item) } ?: return
                history.resumeSampling()
                item.globalPlaybackPositionMs(newPosition.positionMs)?.let(history.clock::seek)
                if (!player.playWhenReady) player.recordProgress(saveLocal = true)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                val item = player.currentMediaItem ?: return
                val history = PlaybackTransport.history?.takeIf { it.owns(item) } ?: return
                if (isPlaying) {
                    history.resumeSampling()
                    player.recordProgress { clock, progress -> clock.playing(progress.positionMs, resumed = true) }
                } else if (player.playbackState == Player.STATE_READY) {
                    pendingPause?.complete()
                    val pause = history.beginPause(player.progressForPersistence()?.positionMs ?: return)
                    pendingPause = pause
                    val index = player.currentMediaItemIndex
                    // Media3 masks pause immediately. Sample after the playback thread acknowledges it.
                    player.createMessage { _, _ ->
                        if (!pause.positionMs.isCompleted) {
                            val sameItem = player.currentMediaItemIndex == index &&
                                player.currentMediaItem?.let(history::owns) == true
                            pause.complete(if (sameItem && !player.isPlaying && player.playbackState == Player.STATE_READY)
                                player.progressForPersistence()?.positionMs else null)
                        }
                    }.setLooper(player.applicationLooper).send()
                    player.recordProgress(saveLocal = true)
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED && player.currentMediaItemIndex == player.mediaItemCount - 1) {
                    player.recordProgress(saveLocal = true) { clock, _ -> clock.complete() }
                }
            }
        })
        serviceScope.launch {
            var nextSave = android.os.SystemClock.elapsedRealtime() + 5_000
            while (isActive) {
                delay(if (player.isPlaying) (500 / player.playbackParameters.speed).toLong().coerceIn(100, 500) else 1_000)
                val now = android.os.SystemClock.elapsedRealtime()
                val saveLocal = now >= nextSave
                if (saveLocal) {
                    nextSave = now + 5_000
                    if (PlaybackTransport.stopAtMs > 0 && System.currentTimeMillis() >= PlaybackTransport.stopAtMs) {
                        player.pause()
                        PlaybackTransport.stopAtMs = 0
                    }
                }
                if (player.isPlaying) player.recordProgress(saveLocal) { clock, progress ->
                    clock.playing(progress.positionMs)
                }
            }
        }
    }
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session
    override fun onTaskRemoved(rootIntent: android.content.Intent?) {
        if (session?.player?.playWhenReady != true) stopSelf()
    }
    override fun onDestroy() {
        // Release can discard undelivered messages. Let the queued write use its original sample.
        pendingPause?.complete()
        serviceScope.cancel()
        session?.let { it.player.release(); it.release() }
        session = null
        super.onDestroy()
    }
}

@UnstableApi
internal suspend fun mediaController(context: Context): MediaController = withContext(Dispatchers.Main.immediate) {
    suspendCancellableCoroutine { continuation ->
        val future = MediaController.Builder(context, SessionToken(context, ComponentName(context, PiliPlaybackService::class.java))).buildAsync()
        continuation.invokeOnCancellation { MediaController.releaseFuture(future) }
        future.addListener({
            try {
                val controller = future.get()
                if (continuation.isActive) continuation.resume(controller) else controller.release()
            } catch (error: Exception) { if (continuation.isActive) continuation.resumeWithException(error) }
        }, ContextCompat.getMainExecutor(context))
    }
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
