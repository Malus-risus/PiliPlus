package com.example.piliplus.feature.player

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.data.PreferenceBox
import com.example.piliplus.core.data.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.floatOrNull

internal fun Context.playerOnWifi(): Boolean {
    val connectivity = getSystemService(android.net.ConnectivityManager::class.java) ?: return false
    return connectivity.getNetworkCapabilities(connectivity.activeNetwork)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true
}

internal fun PlayerPreferences.withSettings(saved: AppPreferences, live: Boolean = false): PlayerPreferences = copy(
    speed = saved.double("playSpeedDefault", speed.toDouble(), PreferenceBox.VIDEO).coerceIn(0.25, 4.0).toFloat(),
    longPressSpeed = saved.double("longPressSpeedDefault", longPressSpeed.toDouble(), PreferenceBox.VIDEO).coerceIn(0.25, 4.0).toFloat(),
    repeatMode = saved.int("playRepeat", repeatMode, PreferenceBox.VIDEO),
    speeds = (saved.value("speedsList", PreferenceBox.VIDEO) as? JsonArray)
        ?.mapNotNull { (it as? JsonPrimitive)?.floatOrNull?.takeIf { speed -> speed.isFinite() && speed > 0 } }
        ?.takeIf { it.isNotEmpty() } ?: speeds,
    preferredCodecs = if (saved.value("preferCodecs") != null) saved.preferredCodecs else preferredCodecs,
    quickDoubleTap = saved.bool("enableQuickDouble", quickDoubleTap),
    seekStepSeconds = saved.int("fastForBackwardDuration", seekStepSeconds).coerceAtLeast(1),
    relativeSlide = saved.bool("useRelativeSlide", relativeSlide),
    slideDuration = saved.int("sliderDuration", slideDuration).coerceAtLeast(1),
    slideVolumeBrightness = saved.bool("enableSlideVolumeBrightness", slideVolumeBrightness),
    slideFullscreen = saved.bool("enableSlideFS", slideFullscreen),
    fullscreenGestureReverse = saved.bool("fullScreenGestureReverse", fullscreenGestureReverse),
    autoLongPressSpeed = saved.bool("enableAutoLongPressSpeed", autoLongPressSpeed),
    controlsDurationMs = if (saved.bool("enableLongShowControl")) 30_000 else controlsDurationMs,
    fullscreenMode = saved.int("fullScreenMode", fullscreenMode),
    showSeekPreview = saved.bool("showSeekPreview", showSeekPreview),
    backgroundPlay = saved.bool("continuePlayInBackground", backgroundPlay),
    coinWithLike = saved.bool("coinWithLike", coinWithLike),
    showDanmaku = saved.bool(if (live) "enableShowLiveDanmaku" else "enableShowDanmaku", showDanmaku),
    danmakuOpacity = saved.double("danmakuOpacity", danmakuOpacity.toDouble()).toFloat(),
    danmakuArea = saved.double("danmakuShowArea", danmakuArea.toDouble()).toFloat(),
    danmakuFontScale = saved.double("danmakuFontScale", danmakuFontScale.toDouble()).toFloat(),
    danmakuFullscreenFontScale = saved.double("danmakuFontScaleFS", danmakuFullscreenFontScale.toDouble()).toFloat(),
    danmakuDurationMs = (saved.double("danmakuDuration", danmakuDurationMs / 1000.0) * 1000).toLong(),
    danmakuStaticDurationMs = (saved.double("danmakuStaticDuration", danmakuStaticDurationMs / 1000.0) * 1000).toLong(),
    danmakuLineHeight = saved.double("danmakuLineHeight", danmakuLineHeight.toDouble()).toFloat(),
    danmakuStrokeWidth = saved.double("danmakuStrokeWidth", danmakuStrokeWidth.toDouble()).toFloat(),
    danmakuBlockTypes = saved.indexList("danmakuBlockType", 8)?.toSet() ?: danmakuBlockTypes,
    danmakuWeight = saved.int("danmakuWeight", danmakuWeight).coerceIn(0, 11),
    danmakuFontWeight = saved.int("danmakuFontWeight", danmakuFontWeight).coerceIn(0, 8),
    danmakuStaticToScroll = saved.bool("danmakuStatic2Scroll", danmakuStaticToScroll),
    danmakuFixedVelocity = saved.bool("danmakuFixedV", danmakuFixedVelocity),
    danmakuMassive = saved.bool("danmakuMassiveMode", danmakuMassive),
)

/** Uses the data layer's shared DataStore; no second settings format is introduced. */
internal class PlayerSettingsViewModel(context: Context) : ViewModel() {
    private val settings = SettingsRepository(context.applicationContext, viewModelScope)
    val state = settings.preferences
    val ready = settings.ready
    private val deviceLock = Mutex()

    suspend fun audioBuvid(): String = deviceLock.withLock {
        ready.first { it }
        settings.storageError.value?.let { throw IllegalStateException(it) }
        state.value.string("buvid").ifBlank {
            val hex = ByteArray(16).also(java.security.SecureRandom()::nextBytes)
                .joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }.uppercase()
            val value = "XY${hex[2]}${hex[12]}${hex[22]}$hex"
            settings.set("buvid", JsonPrimitive(value))
            state.first { it.string("buvid").isNotEmpty() }
            value
        }
    }
    private val mutableError = MutableStateFlow<String?>(null)
    val error = mutableError.asStateFlow()

    fun set(key: String, value: JsonElement, box: PreferenceBox = PreferenceBox.SETTING) {
        save { settings.set(key, value, box) }
    }

    fun saveDanmaku(value: PlayerPreferences) = save {
        val values = mapOf(
            "danmakuOpacity" to JsonPrimitive(value.danmakuOpacity),
            "danmakuShowArea" to JsonPrimitive(value.danmakuArea),
            "danmakuFontScale" to JsonPrimitive(value.danmakuFontScale),
            "danmakuFontScaleFS" to JsonPrimitive(value.danmakuFullscreenFontScale),
            "danmakuDuration" to JsonPrimitive(value.danmakuDurationMs / 1000.0),
            "danmakuStaticDuration" to JsonPrimitive(value.danmakuStaticDurationMs / 1000.0),
            "danmakuLineHeight" to JsonPrimitive(value.danmakuLineHeight),
            "danmakuStrokeWidth" to JsonPrimitive(value.danmakuStrokeWidth),
            "danmakuBlockType" to JsonArray(value.danmakuBlockTypes.sorted().map(::JsonPrimitive)),
            "danmakuWeight" to JsonPrimitive(value.danmakuWeight),
            "danmakuFontWeight" to JsonPrimitive(value.danmakuFontWeight),
            "danmakuStatic2Scroll" to JsonPrimitive(value.danmakuStaticToScroll),
            "danmakuFixedV" to JsonPrimitive(value.danmakuFixedVelocity),
            "danmakuMassiveMode" to JsonPrimitive(value.danmakuMassive),
        )
        values.forEach { (key, entry) -> settings.set(key, entry) }
    }

    private fun save(block: suspend () -> Unit) {
        viewModelScope.launch {
            try { block(); mutableError.value = null }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { mutableError.value = failure.message ?: "保存设置失败" }
        }
    }

    fun clearError() { mutableError.value = null }

    companion object {
        fun factory(context: Context): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = PlayerSettingsViewModel(context) as T
        }
    }
}
