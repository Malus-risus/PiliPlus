package com.example.piliplus.feature.browse

import android.content.Context
import android.net.Uri
import com.example.piliplus.core.data.LocalHistoryRepository
import com.example.piliplus.core.data.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

internal data class SearchOptions(
    val record: Boolean = true,
    val suggestions: Boolean = true,
    val hot: Boolean = true,
    val discovery: Boolean = true,
)

internal fun decodeSearchHistory(input: String): List<String> {
    val array = Json.parseToJsonElement(input) as? JsonArray ?: error("需要字符串列表")
    return array.map {
        (it as? JsonPrimitive)?.takeIf { value -> value.isString }?.content ?: error("需要字符串列表")
    }
}

internal fun encodeSearchHistory(words: List<String>) = JsonArray(words.map { JsonPrimitive(it) }).toString()

internal interface SearchHistoryStore {
    val words: Flow<List<String>>
    fun acceptOperation(): SearchHistoryOperation
    suspend fun options(): SearchOptions
    suspend fun record(enabled: Boolean)
    suspend fun read(uri: Uri): String
    suspend fun write(uri: Uri, text: String)
}

internal interface SearchHistoryOperation {
    suspend fun add(word: String)
    suspend fun remove(word: String)
    suspend fun replace(words: List<String>)
}

internal class SearchHistoryRepository(
    private val context: Context,
    private val history: LocalHistoryRepository,
    private val settings: SettingsRepository,
) : SearchHistoryStore {
    override suspend fun options(): SearchOptions {
        settings.ready.first { it }
        settings.storageError.value?.let { error(it) }
        val preferences = settings.preferences.value
        return SearchOptions(preferences.recordSearchHistory, preferences.bool("searchSuggestion", true),
            preferences.bool("enableHotKey", true), preferences.bool("enableSearchRcmd", true))
    }

    override suspend fun record(enabled: Boolean) = settings.setBoolean("recordSearchHistory", enabled)

    override val words = history.searches.map { rows -> rows.map { it.term } }

    override fun acceptOperation(): SearchHistoryOperation = object : SearchHistoryOperation {
        private val ticket = history.acceptSearchOperation()

        override suspend fun add(word: String) {
            if (settings.storageError.value == null) history.addSearch(word, ticket)
        }

        override suspend fun remove(word: String) {
            history.deleteSearch(word, ticket)
        }

        override suspend fun replace(words: List<String>) {
            check(history.replaceSearches(words, ticket)) { "搜索记录已更改，已取消导入" }
        }
    }

    override suspend fun read(uri: Uri): String = withContext(Dispatchers.IO) {
        require(uri.scheme == "content")
        requireNotNull(context.contentResolver.openInputStream(uri)).bufferedReader().use { it.readText() }
    }

    override suspend fun write(uri: Uri, text: String) = withContext(Dispatchers.IO) {
        require(uri.scheme == "content")
        requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use { it.write(text) }
    }
}

// Standalone result and share screens can read the existing settings store.
internal object SearchDefaults {
    private var fallbackSettings: SettingsRepository? = null

    @Synchronized fun settings(context: Context): SettingsRepository =
        fallbackSettings ?: SettingsRepository(context).also { fallbackSettings = it }
}
