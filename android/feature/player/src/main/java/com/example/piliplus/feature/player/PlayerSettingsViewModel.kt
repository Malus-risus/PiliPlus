package com.example.piliplus.feature.player

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.data.DanmakuRuleFilter
import com.example.piliplus.core.data.PreferenceBox
import com.example.piliplus.core.data.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.floatOrNull

internal fun Context.playerOnWifi(): Boolean {
    val connectivity = getSystemService(android.net.ConnectivityManager::class.java) ?: return false
    return connectivity.getNetworkCapabilities(connectivity.activeNetwork)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true
}

private fun danmakuSwitch(live: Boolean) = if (live) "enableShowLiveDanmaku" else "enableShowDanmaku"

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
    showDanmaku = saved.bool(danmakuSwitch(live), showDanmaku),
).withDanmakuSettings(saved)

private fun PlayerPreferences.withDanmakuSettings(saved: AppPreferences): PlayerPreferences = copy(
    danmakuOpacity = saved.double("danmakuOpacity", danmakuOpacity.toDouble()).toFloat(),
    danmakuArea = saved.double("danmakuShowArea", danmakuArea.toDouble()).toFloat(),
    danmakuFontScale = saved.double("danmakuFontScale", danmakuFontScale.toDouble()).toFloat(),
    danmakuFullscreenFontScale = saved.double("danmakuFontScaleFS", danmakuFullscreenFontScale.toDouble()).toFloat(),
    danmakuDurationMs = (saved.double("danmakuDuration", danmakuDurationMs / 1000.0) * 1000).toLong(),
    danmakuStaticDurationMs = (saved.double("danmakuStaticDuration", danmakuStaticDurationMs / 1000.0) * 1000).toLong(),
    danmakuLineHeight = saved.double("danmakuLineHeight", danmakuLineHeight.toDouble()).toFloat(),
    danmakuStrokeWidth = saved.double(
        "strokeWidth", saved.double("danmakuStrokeWidth", danmakuStrokeWidth.toDouble()),
    ).toFloat(),
    danmakuBlockTypes = saved.indexList("danmakuBlockType", 8)?.toSet() ?: danmakuBlockTypes,
    danmakuWeight = saved.int("danmakuWeight", danmakuWeight).coerceIn(0, 11),
    danmakuFontWeight = saved.int("fontWeight", saved.int("danmakuFontWeight", danmakuFontWeight)).coerceIn(0, 8),
    danmakuStaticToScroll = saved.bool("danmakuStatic2Scroll", danmakuStaticToScroll),
    danmakuFixedVelocity = saved.bool("danmakuFixedV", danmakuFixedVelocity),
    danmakuMassive = saved.bool("danmakuMassiveMode", danmakuMassive),
)

private fun PlayerPreferences.danmakuEntries(): Map<String, JsonElement> = mapOf(
    "danmakuOpacity" to JsonPrimitive(danmakuOpacity),
    "danmakuShowArea" to JsonPrimitive(danmakuArea),
    "danmakuFontScale" to JsonPrimitive(danmakuFontScale),
    "danmakuFontScaleFS" to JsonPrimitive(danmakuFullscreenFontScale),
    "danmakuDuration" to JsonPrimitive(danmakuDurationMs / 1000.0),
    "danmakuStaticDuration" to JsonPrimitive(danmakuStaticDurationMs / 1000.0),
    "danmakuLineHeight" to JsonPrimitive(danmakuLineHeight),
    "strokeWidth" to JsonPrimitive(danmakuStrokeWidth),
    "danmakuBlockType" to JsonArray(danmakuBlockTypes.sorted().map(::JsonPrimitive)),
    "danmakuWeight" to JsonPrimitive(danmakuWeight),
    "fontWeight" to JsonPrimitive(danmakuFontWeight),
    "danmakuStatic2Scroll" to JsonPrimitive(danmakuStaticToScroll),
    "danmakuFixedV" to JsonPrimitive(danmakuFixedVelocity),
    "danmakuMassiveMode" to JsonPrimitive(danmakuMassive),
)

internal fun PlayerPreferences.danmakuChangesFrom(original: PlayerPreferences): Map<String, JsonElement> {
    val before = original.danmakuEntries()
    return danmakuEntries().filter { (key, value) -> before[key] != value }
}

internal data class DanmakuPanel(
    val generation: Long,
    val changes: Map<String, JsonElement> = emptyMap(),
    val visible: Boolean = true,
) {
    fun preview(saved: PlayerPreferences): PlayerPreferences =
        if (changes.isEmpty()) saved else saved.withDanmakuSettings(AppPreferences(JsonObject(changes)))
}

internal class PlayerSettingsViewModel(private val settings: SettingsRepository) : ViewModel() {
    val state = settings.preferences
    val ready = settings.ready
    private val mutablePanel = MutableStateFlow<DanmakuPanel?>(null)
    val panel = mutablePanel.asStateFlow()
    private var visibilityEdit = 0L
    private val mutableVisibility = MutableStateFlow<Boolean?>(null)
    val danmakuVisibility = mutableVisibility.asStateFlow()
    val ruleCount = settings.videoDanmakuRules.map { DanmakuRuleFilter(it).count }.flowOn(Dispatchers.Default)

    init {
        viewModelScope.launch {
            settings.settingsGeneration.collect { generation ->
                if (mutablePanel.value?.generation != generation) mutablePanel.value = null
                mutableVisibility.value = null
            }
        }
    }

    private val mutableError = MutableStateFlow<String?>(null)
    val error = mutableError.asStateFlow()

    fun set(key: String, value: JsonElement, box: PreferenceBox = PreferenceBox.SETTING) {
        save { settings.set(key, value, box) }
    }

    fun onInvalidQuickFavorite(ownsMain: () -> Boolean): (Long) -> Unit {
        val generation = settings.settingsGeneration.value
        return { id -> save { settings.clearQuickFavorite(id, generation, ownsMain) } }
    }

    fun setDanmakuVisibility(enabled: Boolean, live: Boolean, fromLiveInput: Boolean = false) {
        val edit = ++visibilityEdit
        mutableVisibility.value = enabled
        // Flutter's live input bar always persists its switch, even in temporary player mode.
        if (!fromLiveInput && state.value.bool("tempPlayerConf")) return
        val generation = settings.settingsGeneration.value
        save {
            try {
                withContext(NonCancellable) {
                    settings.setAll(mapOf(danmakuSwitch(live) to JsonPrimitive(enabled)), generation = generation)
                }
            } finally {
                if (visibilityEdit == edit) mutableVisibility.value = null
            }
        }
    }

    fun openDanmaku() {
        val generation = settings.settingsGeneration.value
        mutablePanel.value = mutablePanel.value?.takeIf { it.generation == generation }?.copy(visible = true)
            ?: DanmakuPanel(generation)
    }

    fun previewDanmaku(saved: PlayerPreferences, value: PlayerPreferences) {
        val current = mutablePanel.value?.takeIf { it.visible } ?: return
        mutablePanel.value = current.copy(changes = value.danmakuChangesFrom(saved))
    }

    fun closeDanmaku() {
        val current = mutablePanel.value?.takeIf { it.visible } ?: return
        if (current.changes.isEmpty()) {
            mutablePanel.value = null
            return
        }
        val closing = current.copy(visible = false)
        mutablePanel.value = closing
        save {
            try {
                // Opening the manager or leaving the player must not cancel an accepted dismissal.
                withContext(NonCancellable) { settings.setAll(closing.changes, generation = closing.generation) }
            } finally {
                if (mutablePanel.value === closing) mutablePanel.value = null
            }
        }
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
        fun factory(settings: SettingsRepository): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = PlayerSettingsViewModel(settings) as T
        }
    }
}
