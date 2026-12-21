package com.example.piliplus.core.data

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.decodeFromString

@Serializable
enum class SettingKind { BOOLEAN, INTEGER, DECIMAL, TEXT, JSON }

@Serializable
data class SettingDescriptor(
    val symbol: String,
    val key: String,
    val box: PreferenceBox,
    val category: String,
    val label: String,
    val description: String,
    val kind: SettingKind,
    val defaultValue: JsonElement? = null,
    val source: String,
    val desktopOnly: Boolean = false,
)

object SettingsCatalog {
    fun read(context: Context): List<SettingDescriptor> = context.assets.open("legacy_settings.json").bufferedReader().use {
        Json { ignoreUnknownKeys = true }.decodeFromString<List<SettingDescriptor>>(it.readText().removePrefix("\uFEFF"))
    }
}
