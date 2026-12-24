package com.example.piliplus.feature.settings

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Xml
import androidx.compose.ui.text.font.FontFamily
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.data.SettingsRepository
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.xmlpull.v1.XmlPullParser

internal data class FontSelection(val name: String? = null, val weight: Int = 3, val scale: Double = 1.0) {
    val label: String get() = name?.substringAfterLast('/') ?: "默认"

    fun changes(previous: AppPreferences) = mapOf<String, JsonElement>(
        "appFontWeightV2" to JsonPrimitive(weight),
        "textScale" to JsonPrimitive(scale),
        "appFont" to (name?.let { JsonPrimitive(it) } ?: JsonNull),
    ).filter { (key, value) -> (previous.value(key) ?: JsonNull) != value }

    companion object {
        fun from(preferences: AppPreferences) = FontSelection(
            preferences.string("appFont").ifEmpty { null },
            preferences.fontWeight,
            preferences.double("textScale", 1.0).coerceIn(0.85, 1.6),
        )
    }
}

internal data class FontSettingsState(
    val selection: FontSelection = FontSelection(),
    val system: List<String> = emptyList(),
    val savedCustom: String? = null,
    val custom: Map<String, Typeface> = emptyMap(),
    val ready: Boolean = false,
    val importing: Boolean = false,
    val saving: Boolean = false,
    val saved: Boolean = false,
    val message: String? = null,
) {
    fun remove(name: String) = copy(
        selection = if (selection.name == name) selection.copy(name = null) else selection,
        custom = custom - name,
    )
}

internal fun importedFontName(name: String, timestamp: Long): String {
    val file = File(name)
    require(file.extension.lowercase() in listOf("ttf", "ttc", "otf") && file.nameWithoutExtension.isNotBlank()) {
        "无法加载字体"
    }
    return "$timestamp/${file.nameWithoutExtension}"
}

private fun systemFontNames(): List<String> = buildSet {
    for (path in listOf("/system/etc/fonts.xml", "/product/etc/fonts_customization.xml")) {
        val file = File(path)
        if (!file.canRead()) continue
        file.inputStream().use { input ->
            val parser = Xml.newPullParser()
            parser.setInput(input, null)
            while (parser.next() != XmlPullParser.END_DOCUMENT) {
                if (parser.eventType == XmlPullParser.START_TAG && (parser.name == "family" || parser.name == "alias")) {
                    parser.getAttributeValue(null, "name")?.let { add(it) }
                }
            }
        }
    }
}.toList()

private fun Context.fontFile() = File(filesDir, SettingsArchiveCodec.FONT_FILE)

/** Apply the returned family to app typography when the persisted appFont changes. */
suspend fun loadAppFontFamily(context: Context, name: String): FontFamily? = withContext(Dispatchers.IO) {
    when {
        name.isEmpty() -> null
        '/' !in name -> Typeface.create(name, Typeface.NORMAL)
        else -> runCatching { Typeface.Builder(context.fontFile()).build() }.getOrNull()
    }?.let { FontFamily(it) }
}

internal class FontSettingsViewModel(
    private val context: Context,
    private val settings: SettingsRepository,
) : ViewModel() {
    private val mutable = MutableStateFlow(FontSettingsState())
    val state = mutable.asStateFlow()
    private val imports = mutableMapOf<String, File>()
    private var job: Job? = null

    fun open() {
        if (job != null) return
        job = viewModelScope.launch {
            settings.ready.first { it }
            val selection = FontSelection.from(settings.preferences.value)
            val custom = selection.name?.takeIf { '/' in it }
            val initial = withContext(Dispatchers.IO) {
                val face = custom?.let { runCatching { Typeface.Builder(context.fontFile()).build() }.getOrNull() }
                val system = runCatching { systemFontNames() }.getOrDefault(emptyList())
                FontSettingsState(
                    selection = if (custom != null && face == null) selection.copy(name = null) else selection,
                    savedCustom = custom?.takeIf { face != null },
                    custom = if (custom != null && face != null) mapOf(custom to face) else emptyMap(),
                    system = system,
                    ready = true,
                    message = when {
                        system.isEmpty() -> "加载系统字体失败"
                        custom != null && face == null -> "无法加载字体"
                        else -> null
                    },
                )
            }
            mutable.value = initial
            if (custom != null && initial.selection.name == null) settings.reset("appFont")
        }
    }

    fun select(selection: FontSelection) {
        mutable.update { it.copy(selection = selection) }
    }

    fun remove(name: String) {
        val file = imports.remove(name) ?: return
        mutable.update { it.remove(name) }
        viewModelScope.launch(Dispatchers.IO) { file.delete() }
    }

    fun importFont(uri: Uri) {
        mutable.update { it.copy(importing = true) }
        job = viewModelScope.launch {
            val file = File(context.cacheDir, "font-${java.util.UUID.randomUUID()}")
            try {
                val (name, face) = withContext(Dispatchers.IO) {
                    require(uri.scheme == "content") { "无法加载字体" }
                    val resolver = context.contentResolver
                    val displayName = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    } ?: error("无法获取字体名")
                    val name = importedFontName(displayName, System.currentTimeMillis())
                    checkNotNull(resolver.openInputStream(uri)).use { input ->
                        file.outputStream().use { output ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            var size = 0L
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                size += count
                                require(size <= SettingsArchiveCodec.MAX_BYTES) { "字体文件过大" }
                                output.write(buffer, 0, count)
                            }
                        }
                    }
                    name to checkNotNull(Typeface.Builder(file).build()) { "无法加载字体" }
                }
                imports[name] = file
                mutable.update { it.copy(selection = it.selection.copy(name = name), custom = it.custom + (name to face)) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutable.update { it.copy(message = error.message ?: "无法加载字体") }
            } finally {
                if (file !in imports.values) withContext(NonCancellable + Dispatchers.IO) { file.delete() }
                mutable.update { it.copy(importing = false) }
            }
        }
    }

    fun save() {
        val current = mutable.value
        if (!current.ready || current.importing || current.saving) return
        mutable.update { it.copy(saving = true) }
        val selection = current.selection
        val source = imports[selection.name]
        job = viewModelScope.launch {
            try {
                withContext(Dispatchers.IO + NonCancellable) {
                    persist(selection, source)
                }
                mutable.update { it.copy(saved = true) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutable.update { it.copy(saving = false, message = error.message ?: "设置保存失败") }
            }
        }
    }

    private suspend fun persist(selection: FontSelection, source: File?) {
        val previous = settings.preferences.value
        val changes = selection.changes(previous)
        val target = context.fontFile()
        val replacing = source != null || ("appFont" in changes && selection.name?.contains('/') != true)
        val backup = if (replacing && target.isFile) File(context.filesDir, "font-${java.util.UUID.randomUUID()}.bak") else null
        val written = mutableListOf<String>()
        if (backup != null) Files.move(target.toPath(), backup.toPath(), StandardCopyOption.ATOMIC_MOVE)
        try {
            if (source != null) Files.copy(source.toPath(), target.toPath())
            for ((key, value) in changes) {
                settings.set(key, value)
                written.add(key)
            }
        } catch (failure: Exception) {
            if (backup != null) Files.move(backup.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            else if (source != null) target.delete()
            for (key in written.asReversed()) {
                val before = previous.value(key)
                if (before == null) settings.reset(key) else settings.set(key, before)
            }
            throw failure
        }
        backup?.delete()
    }

    fun consumeMessage() = mutable.update { it.copy(message = null) }

    fun close() {
        job?.cancel()
        job = null
        val files = imports.values.toList()
        imports.clear()
        mutable.value = FontSettingsState()
        viewModelScope.launch(Dispatchers.IO) { files.forEach { it.delete() } }
    }

    override fun onCleared() {
        imports.values.forEach { it.delete() }
    }
}


