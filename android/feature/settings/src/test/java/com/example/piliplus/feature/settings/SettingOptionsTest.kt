package com.example.piliplus.feature.settings

import com.example.piliplus.core.data.Account
import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.data.generateBuvid
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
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

    @Test
    fun settingsDialogRoutesCatchOnlyInPageDialogs() {
        assertEquals("systemProxySetting", settingsDialogRoute("/systemProxySetting"))
        assertEquals("dynamicPeriodSetting", settingsDialogRoute("dynamicPeriodSetting"))
        assertEquals("quickFavSetting", settingsDialogRoute("quickFavSetting"))
        assertNull(settingsDetailRoute("systemProxySetting"))
        assertNull(settingsDialogRoute("sponsorBlock"))
    }

    @Test
    fun springSuffixAndValidationMatchFlutter() {
        assertEquals("s", springSuffix(physical = false, index = 0))
        assertEquals("", springSuffix(physical = false, index = 1))
        assertEquals("", springSuffix(physical = true, index = 0))
        val values = springValue(listOf("1", "438.64908449286037", "41.88790204786391"))
        assertEquals(3, values.size)
        assertEquals(1.0, (values[0] as JsonPrimitive).content.toDouble(), 0.0)
        assertThrows(IllegalArgumentException::class.java) { springValue(listOf("0", "1", "1")) }
        assertThrows(IllegalArgumentException::class.java) { springValue(listOf("1", "0", "1")) }
        assertThrows(IllegalArgumentException::class.java) { springValue(listOf("1", "1", "-1")) }
        assertThrows(IllegalArgumentException::class.java) { springValue(listOf("NaN", "1", "1")) }
    }

    @Test
    fun normalizationDialogOpensFallbackOnlyForLoudnorm() {
        assertEquals("fallbackNormalization", normalizationKey(true))
        assertEquals("audioNormalization", normalizationKey(false))
        assertEquals(listOf("0", "1", "2", "custom", "3"), normalizationValues("custom", fallback = false))
        assertEquals(listOf("0", "1", "3"), normalizationValues("0", fallback = true))
        assertEquals("自定义参数", normalizationOptionTitle("3"))
        assertEquals("预设 loudnorm", normalizationOptionTitle("2"))
        assertTrue(normalizationNeedsFallback("2", fallback = false))
        assertTrue(normalizationNeedsFallback("loudnorm=I=-16", fallback = false, customInput = true))
        assertFalse(normalizationNeedsFallback("loudnorm=I=-16", fallback = true, customInput = true))
        assertFalse(normalizationNeedsFallback("dynaudnorm=g=5", fallback = false, customInput = true))
    }

    @Test
    fun favoriteFolderResponseParsingKeepsOrderAndDropsMalformedRows() {
        val data = JsonObject(mapOf("list" to JsonArray(listOf(
            JsonObject(mapOf("id" to JsonPrimitive(7L), "title" to JsonPrimitive("默认"))),
            JsonObject(mapOf("id" to JsonPrimitive(0), "title" to JsonPrimitive("无效"))),
            JsonObject(mapOf("title" to JsonPrimitive("缺少id"))),
            JsonObject(mapOf("id" to JsonPrimitive(9L), "title" to JsonPrimitive("稍后再看"))),
        ))))
        val folders = parseFavoriteFolders(data)
        assertEquals(listOf(7L, 9L), folders.map { it.id })
        assertEquals(listOf("默认", "稍后再看"), folders.map { it.title })
        assertTrue(parseFavoriteFolders(JsonObject(emptyMap())).isEmpty())
    }

    @Test
    fun buvidTargetsIncludeGlobalAndLoggedInAccountsInOrder() {
        val accounts = listOf(
            Account(id = "100", mid = 100L, name = "A"),
            Account(id = "200", mid = 200L, name = "B"),
        )
        val targets = buvidTargets("global", accounts, mapOf("100" to "one"))
        assertEquals(listOf(null, "100", "200"), targets.map { it.accountId })
        assertEquals(listOf(0L, 100L, 200L), targets.map { it.mid })
        assertEquals(listOf("global", "one", ""), targets.map { it.buvid })
    }

    @Test
    fun accountBuvidExportParsingDropsMissingAndMalformedValues() {
        val exported = """{"100":{"buvid":"abc","cookies":{"SESSDATA":"secret"}},"200":{"buvid":null},"300":{},"400":{"buvid":""}}"""
        assertEquals(mapOf("100" to "abc"), parseAccountBuvids(exported))
        assertEquals(emptyMap<String, String>(), parseAccountBuvids("not json"))
        assertEquals(emptyMap<String, String>(), parseAccountBuvids("[]"))
    }

    @Test
    fun buvidUpdatesKeepOnlyNonEmptyFieldsLikeFlutter() {
        val targets = listOf(
            BuvidTarget(null, 0L, "global"),
            BuvidTarget("100", 100L, ""),
            BuvidTarget("200", 200L, "account"),
        )
        assertEquals(listOf(null, "200"), buvidUpdates(targets).map { it.accountId })
    }

    @Test
    fun buvidInputFilterAndGeneratorMatchFlutter() {
        assertEquals("Abc-09_x", filterBuvidInput(" Abc-09_x中文! "))
        val bytes = ByteArray(16) { it.toByte() }
        val generated = generateBuvid(bytes)
        val hex = "000102030405060708090A0B0C0D0E0F"
        assertEquals("XY${hex[2]}${hex[12]}${hex[22]}$hex", generated)
        assertEquals(37, generated.length)
        assertTrue(generated.all { it in '0'..'9' || it in 'A'..'F' || it == 'X' || it == 'Y' })
        assertEquals("XY" + "0".repeat(35), generateBuvid(ByteArray(16)))
        assertThrows(IllegalArgumentException::class.java) { generateBuvid(ByteArray(15)) }
    }
}
