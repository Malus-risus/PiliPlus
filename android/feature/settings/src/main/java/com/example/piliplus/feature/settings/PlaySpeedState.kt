package com.example.piliplus.feature.settings

import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.data.PreferenceBox
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

internal data class SpeedChange(val key: String, val value: JsonElement?)

internal data class PlaySpeedState(
    val normal: Double = 1.0,
    val longPress: Double = 3.0,
    val automatic: Boolean = false,
    val speeds: List<Double> = defaultSpeeds,
) {
    fun add(input: String): SpeedChange {
        val speed = input.toDoubleOrNull()
        require(speed != null && speed.isFinite() && speed >= 0.0) {
            "FormatException: Invalid double\n$input"
        }
        require(speed !in speeds) { "该倍速已存在" }
        return speedList((speeds + speed).sorted())
    }

    fun delete(speed: Double): SpeedChange {
        require(speed != 1.0 && speed != normal && speed != longPress) { "不支持删除默认倍速" }
        return speedList(speeds - speed)
    }

    fun setDefault(speed: Double, forLongPress: Boolean): SpeedChange {
        require(speed in speeds && !(forLongPress && automatic))
        return SpeedChange(if (forLongPress) "longPressSpeedDefault" else "playSpeedDefault", JsonPrimitive(speed))
    }

    private fun speedList(values: List<Double>) = SpeedChange("speedsList", JsonArray(values.map { JsonPrimitive(it) }))

    companion object {
        val defaultSpeeds = listOf(0.5, 0.75, 1.0, 1.25, 1.5, 1.75, 2.0, 3.0)
        val reset = SpeedChange("speedsList", null)

        fun from(preferences: AppPreferences) = PlaySpeedState(
            normal = preferences.double("playSpeedDefault", 1.0, PreferenceBox.VIDEO),
            longPress = preferences.double("longPressSpeedDefault", 3.0, PreferenceBox.VIDEO),
            automatic = preferences.bool("enableAutoLongPressSpeed"),
            speeds = (preferences.video["speedsList"] as? JsonArray)?.mapNotNull {
                (it as? JsonPrimitive)?.doubleOrNull?.takeIf(Double::isFinite)
            } ?: defaultSpeeds,
        )
    }
}
