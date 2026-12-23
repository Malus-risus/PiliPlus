package com.example.piliplus.feature.settings

import com.example.piliplus.core.data.AppPreferences
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

class SettingOptionsTest {
    @Test
    fun multiChoiceValuesKeepFlutterStoredValuesAndLabels() {
        val audio = multiChoiceValues("audioOutput")
        assertEquals(listOf("opensles", "aaudio", "audiotrack"), audio.map { (it.value as JsonPrimitive).content })
        assertEquals(listOf("OpenSL ES", "AAudio", "AudioTrack"), audio.map { it.label })

        val decoders = multiChoiceValues("hardwareDecoding")
        assertEquals(32, decoders.size)
        assertEquals("auto-safe", (decoders[2].value as JsonPrimitive).content)
        assertEquals("auto-safe\n启用最佳解码器", decoders[2].label)

        val codecs = multiChoiceValues("preferCodecs")
        assertEquals(listOf("DVH1", "AV1", "HEVC", "AVC"), codecs.map { (it.value as JsonPrimitive).content })
    }

    @Test
    fun filterChoicesPreservePresetsCurrentSortingAndCustomEntry() {
        val choices = filterChoices("minLikeRatioForRecommend", 7, "%")
        assertEquals(listOf(0L, 1L, 2L, 3L, 4L, 7L, -1L), choices.map { (it.value as JsonPrimitive).content.toLong() })
        assertEquals(listOf("0 %", "1 %", "2 %", "3 %", "4 %", "7 %", "自定义"), choices.map { it.label })

        assertEquals(
            listOf(25L, 50L, 90L, 100L, -1L),
            filterChoices("sliderOffset", 90, "s").map { (it.value as JsonPrimitive).content.toLong() },
        )
        assertEquals(
            listOf(25L, 50L, 90L, 100L, -1L),
            filterChoices("sliderOffset", 90, "%").map { (it.value as JsonPrimitive).content.toLong() },
        )
    }

    @Test
    fun filterSuffixAndNormalizationCopyMatchFlutter() {
        assertEquals("%", filterSuffix("minLikeRatioForRecommend", AppPreferences()))
        assertEquals("s", filterSuffix("minDurationForRcmd", AppPreferences()))
        assertEquals("s", filterSuffix("sliderOffset", AppPreferences()))
        assertEquals(
            "%",
            filterSuffix("sliderOffset", AppPreferences(setting = JsonObject(mapOf("useRelativeSlide" to JsonPrimitive(true))))),
        )
        assertEquals("禁用", normalizationTitle("0"))
        assertEquals("预设 dynaudnorm", normalizationTitle("1"))
        assertEquals("预设 loudnorm", normalizationTitle("2"))
        assertEquals("custom", normalizationTitle("custom"))
    }

    @Test
    fun sliderSpecsMatchFlutterRangesAndSteps() {
        assertEquals(10f, sliderSpec("angleDegrees")!!.min)
        assertEquals(90f, sliderSpec("angleDegrees")!!.max)
        assertEquals(89, sliderSpec("angleDegrees")!!.steps)
        assertEquals(100f, sliderSpec("playerVolume")!!.min)
        assertEquals(300f, sliderSpec("playerVolume")!!.max)
        assertEquals(39, sliderSpec("playerVolume")!!.steps)
        assertEquals(0.5f, sliderSpec("uiScale")!!.min)
        assertEquals(2f, sliderSpec("uiScale")!!.max)
        assertEquals(29, sliderSpec("uiScale")!!.steps)
        assertEquals(null, sliderSpec("springDescription"))
    }
}


