package com.example.piliplus.feature.browse

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.example.piliplus.core.data.PiliDatabase
import com.example.piliplus.core.data.SearchHistory
import com.example.piliplus.core.data.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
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
    suspend fun options(): SearchOptions
    suspend fun record(enabled: Boolean)
    suspend fun words(): List<String>
    suspend fun add(word: String)
    suspend fun remove(word: String)
    suspend fun replace(words: List<String>)
    suspend fun read(uri: Uri): String
    suspend fun write(uri: Uri, text: String)
}

internal class SearchHistoryRepository(
    private val context: Context,
    private val database: PiliDatabase,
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

    private val dao = database.historyDao()
    override suspend fun words() = dao.searchHistory().first().map { it.term }

    override suspend fun add(word: String) {
        if (settings.preferences.value.recordSearchHistory && settings.storageError.value == null)
            dao.saveSearch(SearchHistory(word, System.currentTimeMillis()))
    }

    override suspend fun remove(word: String) = dao.deleteSearch(word)

    override suspend fun replace(words: List<String>) = database.withTransaction {
        dao.clearSearch()
        val now = System.currentTimeMillis()
        dao.importSearches(words.mapIndexed { index, word -> SearchHistory(word, now - index) })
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

// Standalone BrowseScreen callers use the same on-disk stores. AppGraph supplies its existing instances.
internal object SearchDefaults {
    private var fallbackSettings: SettingsRepository? = null
    private var fallbackDatabase: PiliDatabase? = null

    @Synchronized fun settings(context: Context): SettingsRepository =
        fallbackSettings ?: SettingsRepository(context).also { fallbackSettings = it }

    @Synchronized fun database(context: Context): PiliDatabase =
        fallbackDatabase ?: PiliDatabase.create(context).also { fallbackDatabase = it }
}
