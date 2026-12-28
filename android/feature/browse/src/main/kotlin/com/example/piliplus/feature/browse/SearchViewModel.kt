package com.example.piliplus.feature.browse

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.piliplus.feature.tools.DeepLinkParser
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal typealias SearchTarget = Pair<String, Map<String, String>>
internal typealias SearchNavigate = (String, Map<String, String>) -> Unit

internal fun searchLink(text: String): SearchTarget? {
    // routePushFromUrl treats bare identifiers as keywords. The result panel performs AV/BV/CV jumps.
    val url = when {
        text.startsWith("//") -> "https:$text"
        "://" !in text -> "https://$text"
        text.startsWith("bilibili://browser") || text.startsWith("piliplus://") -> return null
        else -> text
    }
    val link = DeepLinkParser.parse(url) ?: return null
    if (link.route == "/webview" && link.arguments["resolveShortLink"] != "true") return null
    return link.route.removePrefix("/") to link.arguments.toMap()
}

internal fun searchAutoTarget(type: String, keyword: String, firstAid: String? = null): SearchTarget? {
    if (type == "article") {
        val id = Regex("""(?i)cv(?:id)?(\d+)""").matchEntire(keyword)?.groupValues?.get(1) ?: return null
        return "articlePage" to mapOf("id" to id, "cvid" to id, "type" to "read")
    }
    if (type != "all") return null
    if (firstAid != null && keyword.toLongOrNull()?.takeIf { it > 0 } == firstAid.toLongOrNull() &&
        firstAid.toLongOrNull() != null) return "video" to mapOf("aid" to firstAid)
    if (!Regex("""(?i)(av\d+|bv1[0-9a-z]{9})""").matches(keyword)) return null
    return DeepLinkParser.parse(keyword)?.let { "video" to it.arguments }
}

internal data class SearchState(
    val text: String = "",
    val hint: String? = null,
    val showUid: Boolean = false,
    val history: List<String> = emptyList(),
    val options: SearchOptions? = null,
    val suggestions: List<BrowseItem> = emptyList(),
    val hot: BrowseSection = BrowseSection("searchTrending"),
    val discovery: BrowseSection = BrowseSection("searchRecommend"),
    val notice: String? = null,
    val navigation: SearchTarget? = null,
    val preview: List<String>? = null,
    val inputError: String? = null,
    val entering: Boolean = false,
)

// Each result finds its originating input by tag, even with multiple search stacks.
internal class SearchSessions : ViewModel() {
    val inputs = mutableMapOf<String, SearchViewModel>()
}

internal class SearchViewModel(
    private val source: BrowseDataSource,
    private val history: SearchHistoryStore,
    private val sessions: SearchSessions,
    args: Map<String, String>,
    private val mid: Long?,
) : ViewModel() {
    private val tag = UUID.randomUUID().toString().take(6)
    private val mutable = MutableStateFlow(SearchState(args["text"].orEmpty(), args["hintText"]))
    val state = mutable.asStateFlow()
    private val edits = Mutex()
    private var suggestion: Job? = null
    private var hot: Job? = null
    private var discovery: Job? = null
    private var submitting = false
    var initIndex = 0

    init {
        sessions.inputs[tag] = this
        viewModelScope.launch {
            history.words.catch { failure ->
                if (failure !is Exception || failure is CancellationException) throw failure
                notice(failure.message ?: "操作失败，请重试")
            }.collect { words -> mutable.update { it.copy(history = words.toList()) } }
        }
        resume()
    }

    override fun onCleared() {
        sessions.inputs.remove(tag)
    }

    private fun edit(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                edits.withLock { block() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                notice(failure.message ?: "操作失败，请重试")
            }
        }
    }

    fun resume() = edit {
        val previous = state.value.options
        val options = history.options()
        mutable.update { it.copy(options = options) }
        if (options.hot && previous?.hot != true) refresh(true)
        if (options.discovery && previous?.discovery != true) refresh(false)
        if (!options.suggestions) clearSuggestions()
        else if (previous?.suggestions != true) suggest(immediate = true)
    }

    fun refresh(trending: Boolean) {
        if (trending) hot?.cancel() else discovery?.cancel()
        val section = if (trending) state.value.hot else state.value.discovery
        val params = if (trending) mapOf("limit" to "10") else emptyMap()
        val job = viewModelScope.launch {
            val result = try {
                val page = source.load(BrowseRequest(section.id, emptyMap(), params, 1, emptyMap(), mid))
                section.copy(items = page.items.map(::snapshotBrowseItem), error = null)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                section.copy(error = failure.message ?: "加载失败，请重试")
            }
            ensureActive()
            mutable.update { if (trending) it.copy(hot = result) else it.copy(discovery = result) }
        }
        if (trending) hot = job else discovery = job
    }

    private fun setText(text: String) {
        mutable.update { it.copy(text = text, showUid = text.isNotEmpty() && text.all { c -> c in '0'..'9' }) }
    }

    fun change(text: String) {
        setText(text)
        if (text.isEmpty()) clearSuggestions() else suggest(immediate = false)
    }

    private fun clearSuggestions() {
        suggestion?.cancel()
        mutable.update { it.copy(suggestions = emptyList()) }
    }

    fun editResultKeyword(keyword: String) {
        if (state.value.text == keyword) suggest(immediate = true)
    }

    private fun suggest(immediate: Boolean) {
        suggestion?.cancel()
        val text = state.value.text
        if (text.isEmpty() || state.value.options?.suggestions != true) return
        suggestion = viewModelScope.launch {
            if (!immediate) delay(200)
            val page = try {
                source.load(BrowseRequest("searchSuggest", emptyMap(), mapOf("term" to text), 1, emptyMap(), mid))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return@launch
            }
            ensureActive()
            if (page.items.isNotEmpty() && state.value.text == text)
                mutable.update { it.copy(suggestions = page.items.map(::snapshotBrowseItem)) }
        }
    }

    fun submit(word: String? = null, keepSuggestions: Boolean = false) {
        if (submitting || state.value.navigation != null) return
        val current = state.value
        val text = word ?: current.text.ifEmpty { current.hint.orEmpty() }
        if (text.isEmpty()) return
        if (word != null || current.text.isEmpty()) setText(text)
        if (word != null && !keepSuggestions) clearSuggestions()
        searchLink(text)?.let { target ->
            mutable.update { it.copy(navigation = target) }
            return
        }
        val operation = history.acceptOperation()
        submitting = true
        edit {
            try {
                operation.add(text)
                val args = mapOf("tag" to tag, "keyword" to text, "initIndex" to initIndex.toString(), "fromSearch" to "true")
                mutable.update { it.copy(navigation = "searchResult" to args) }
            } finally {
                submitting = false
            }
        }
    }

    fun toggleRecord() = edit {
        val options = state.value.options ?: return@edit
        history.record(!options.record)
        mutable.update { it.copy(options = options.copy(record = !options.record)) }
    }

    fun remove(word: String) {
        val operation = history.acceptOperation()
        edit { operation.remove(word) }
    }
    fun clearHistory() {
        val operation = history.acceptOperation()
        edit { operation.replace(emptyList()) }
    }
    fun notice(message: String?) = mutable.update { it.copy(notice = message) }
    fun navigated() = mutable.update { it.copy(navigation = null) }
    fun showInput(show: Boolean) = mutable.update { it.copy(entering = show, inputError = null, preview = null) }

    fun importText(text: String, preview: Boolean = false) {
        val operation = history.acceptOperation()
        edit { importText(text, preview, operation) }
    }

    private suspend fun importText(text: String, preview: Boolean, operation: SearchHistoryOperation) {
        val words = try {
            decodeSearchHistory(text)
        } catch (failure: Exception) {
            val error = "解析json失败：${failure.message}"
            if (state.value.entering) mutable.update { it.copy(inputError = error) } else notice(error)
            return
        }
        if (preview) mutable.update { it.copy(preview = words) } else replace(words, operation)
    }

    fun importFile(uri: Uri) {
        val operation = history.acceptOperation()
        edit {
            val text = history.read(uri)
            importText(text, false, operation)
        }
    }

    fun exportFile(uri: Uri) = edit {
        history.write(uri, encodeSearchHistory(history.words.first()))
        notice("已保存")
    }

    fun confirmPreview() {
        val operation = history.acceptOperation()
        edit { state.value.preview?.let { replace(it, operation) } }
    }

    private suspend fun replace(words: List<String>, operation: SearchHistoryOperation) {
        operation.replace(words)
        showInput(false)
        notice("导入成功")
    }
}
