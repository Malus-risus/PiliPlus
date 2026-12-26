package com.example.piliplus.core.data

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

private val Context.piliSettings by preferencesDataStore("pili_settings")

/** The original Flutter backup shape is preserved, including unknown keys. */
object SettingsJsonCodec {
    val json = Json { prettyPrint = true; ignoreUnknownKeys = true }

    fun decode(text: String): AppPreferences {
        require(text.toByteArray(Charsets.UTF_8).size <= JsonBackup.MAX_BYTES) { "设置文件超过 4 MB" }
        return decodeWebDav(text)
    }

    fun decodeWebDav(text: String): AppPreferences {
        val document = json.parseToJsonElement(text.removePrefix("\uFEFF")) as? JsonObject
            ?: throw IllegalArgumentException("设置文件必须为 JSON 对象")
        val setting = document["setting"] as? JsonObject
            ?: throw IllegalArgumentException("缺少 setting 设置对象")
        val video = document["video"] as? JsonObject
            ?: throw IllegalArgumentException("缺少 video 播放设置对象")
        validate(setting, 0)
        validate(video, 0)
        return AppPreferences(migrateLegacySetting(setting), video)
    }

    internal fun migrateLegacySetting(setting: JsonObject): JsonObject {
        val legacy = (setting["appFontWeight"] as? JsonPrimitive)?.intOrNull ?: return setting
        return JsonObject(setting.toMutableMap().apply {
            remove("appFontWeight")
            if (!containsKey("appFontWeightV2")) {
                put("appFontWeightV2", JsonPrimitive(legacy.takeIf { it in 0..8 } ?: 3))
            }
        })
    }

    fun encode(preferences: AppPreferences): String = json.encodeToString(
        JsonObject.serializer(),
        buildJsonObject {
            put("setting", preferences.setting)
            put("video", preferences.video)
        },
    )

    internal fun mergeLegacyPreferences(
        native: JsonObject,
        legacy: JsonObject,
        hasEncryptedPassword: Boolean,
    ): JsonObject {
        // Never pair credentials from one connection with another connection's server.
        val keepConnection = hasEncryptedPassword || native.keys.any { it.startsWith("webdav") }
        val missing = legacy.filterKeys { key ->
            key !in native && !(keepConnection && key.startsWith("webdav")) &&
                !(key == "rcmdSource" && "appRcmd" in native)
        }
        validate(JsonObject(missing), 0)
        return JsonObject(native + missing)
    }

    internal fun validateEntries(entries: Map<String, JsonElement>) {
        validate(JsonObject(entries), 0)
    }

    private fun validate(element: JsonElement, depth: Int) {
        require(depth <= 32) { "设置 JSON 嵌套层数过多" }
        when (element) {
            is JsonObject -> element.forEach { (key, value) ->
                require(key.isNotBlank() && key.length <= 128) { "设置键名无效" }
                validate(value, depth + 1)
            }
            is JsonArray -> element.forEach { validate(it, depth + 1) }
            is JsonPrimitive -> Unit
        }
    }
}

internal fun validateSettingValue(key: String, value: JsonElement) {
    val primitive = value as? JsonPrimitive ?: return
    val number = primitive.content.toDoubleOrNull()
    if (number != null) {
        require(number.isFinite()) { "设置值必须是有限数字" }
        when (key) {
            "themeMode" -> require(number in 0.0..2.0 && number % 1.0 == 0.0) { "主题模式应为 0、1 或 2" }
            "playRepeat" -> require(number in 0.0..4.0 && number % 1.0 == 0.0) { "播放顺序应为 0 至 4" }
            "textScale", "uiScale" -> require(number in 0.6..2.5) { "缩放比例应为 0.6 至 2.5" }
            "playSpeedDefault", "longPressSpeedDefault" -> require(number in 0.25..4.0) { "倍速应为 0.25 至 4" }
            "danmakuOpacity", "danmakuShowArea", "subtitleBgOpaticy" -> require(number in 0.0..1.0) { "比例应为 0 至 1" }
            "bufferSize", "bufferSec", "liveBufferSize", "liveBufferSec", "maxCacheSize" -> require(number >= 0) { "设置值不可为负数" }
        }
    }
}

internal fun validateSettingEntries(entries: Map<String, JsonElement>) {
    entries.forEach { (key, value) ->
        require(key.isNotBlank() && key.length <= 128)
        validateSettingValue(key, value)
    }
    SettingsJsonCodec.validateEntries(entries)
}

internal fun mergeSettingEntries(current: JsonObject, entries: Map<String, JsonElement>): JsonObject {
    validateSettingEntries(entries)
    return JsonObject(current + entries)
}

class SettingsRepository(
    context: Context,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val store = context.applicationContext.piliSettings
    private val settingKey = stringPreferencesKey("setting_json")
    private val videoKey = stringPreferencesKey("video_json")
    private val webDavPasswordKey = stringPreferencesKey("webdav_password_aes_v1")
    private val webDavEncryption = WebDavCredentialEncryption()
    private val publicationMutex = Mutex()
    private var pendingPublication: Preferences? = null
    private val _preferences = MutableStateFlow(AppPreferences())
    val preferences: StateFlow<AppPreferences> = _preferences.asStateFlow()
    private val _ready = MutableStateFlow(false)
    /** Initial storage read finished; storageError distinguishes failure from success. */
    val ready: StateFlow<Boolean> = _ready.asStateFlow()
    private val _storageError = MutableStateFlow<String?>(null)
    val storageError: StateFlow<String?> = _storageError.asStateFlow()
    private val _webDavCredentialError = MutableStateFlow<String?>(null)
    val webDavCredentialError: StateFlow<String?> = _webDavCredentialError.asStateFlow()

    init {
        scope.launch {
            try {
                store.data.retryWhen { cause, attempt ->
                    if (cause is CancellationException) throw cause
                    if (cause !is IOException) return@retryWhen false
                    _storageError.value = "无法访问本地设置存储，正在重试"
                    _ready.value = true
                    delay((attempt.coerceAtMost(4L) + 1L) * 1_000L)
                    true
                }.collect { data ->
                    publicationMutex.withLock {
                        try {
                            val current = resolvePublication(data)
                            _preferences.value = snapshot(current)
                            try { migrateWebDavPassword(current) }
                            catch (cancelled: CancellationException) { throw cancelled }
                            catch (_: Exception) { _webDavCredentialError.value = "无法保护 WebDAV 密码，请重新保存配置" }
                            _storageError.value = null
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            _storageError.value = "读取设置失败，请导入有效的设置备份恢复"
                        }
                        _ready.value = true
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _storageError.value = "无法访问本地设置存储"
                _ready.value = true
            }
        }
    }

    suspend fun grpcBuvid(): String {
        ready.first { it }
        storageError.value?.let { throw IllegalStateException(it) }
        preferences.value.buvid?.takeIf(String::isNotBlank)?.let { return it }
        // Player and browse may initialize at the same time through separate repository instances.
        val saved = store.edit { prefs ->
            val current = settingForEdit(prefs)
            if (!AppPreferences(current).buvid.isNullOrBlank()) return@edit
            val hex = ByteArray(16).also(java.security.SecureRandom()::nextBytes)
                .joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }.uppercase()
            val value = "XY${hex[2]}${hex[12]}${hex[22]}$hex"
            writeSetting(prefs, JsonObject(current + ("buvid" to JsonPrimitive(value))), preservePassword = true)
        }
        return checkNotNull(AppPreferences(settingForEdit(saved)).buvid)
    }

    suspend fun set(key: String, value: JsonElement, box: PreferenceBox = PreferenceBox.SETTING) {
        require(key.isNotBlank() && key.length <= 128)
        validateSettingValue(key, value)
        val target = if (box == PreferenceBox.SETTING) settingKey else videoKey
        withContext(Dispatchers.IO) {
            store.edit { prefs ->
                val source = if (box == PreferenceBox.SETTING) settingForEdit(prefs) else parse(prefs[target], box)
                val updated = JsonObject(source.toMutableMap().apply { put(key, value) })
                if (box == PreferenceBox.SETTING) writeSetting(prefs, updated, preservePassword = true)
                else prefs[target] = updated.toString()
            }
        }
    }

    suspend fun setAll(entries: Map<String, JsonElement>, box: PreferenceBox = PreferenceBox.SETTING) {
        val values = entries.toMap()
        if (values.isEmpty()) return
        validateSettingEntries(values)
        val target = if (box == PreferenceBox.SETTING) settingKey else videoKey
        withContext(Dispatchers.IO) {
            publicationMutex.withLock {
                val saved = store.edit { prefs ->
                    val source = if (box == PreferenceBox.SETTING) settingForEdit(prefs) else parse(prefs[target], box)
                    val updated = mergeSettingEntries(source, values)
                    if (box == PreferenceBox.SETTING) writeSetting(prefs, updated, preservePassword = true)
                    else prefs[target] = updated.toString()
                }
                publishEdited(saved)
            }
        }
    }

    suspend fun addReplyFilter(previous: String, selection: String) = withContext(Dispatchers.IO) {
        val pattern = previous + replyFilterAddition(previous, selection)
        Regex(pattern)
        publicationMutex.withLock {
            val saved = store.edit { prefs ->
                val current = settingForEdit(prefs)
                check(AppPreferences(current).banWordForReply == previous) { "评论过滤已变更，请重新选择" }
                val updated = JsonObject(current + ("banWordForReply" to JsonPrimitive(pattern)))
                writeSetting(prefs, updated, preservePassword = true)
            }
            publishEdited(saved, fromSelection = true)
        }
    }

    suspend fun setBoolean(key: String, value: Boolean, box: PreferenceBox = PreferenceBox.SETTING) =
        set(key, JsonPrimitive(value), box)

    internal suspend fun importLegacyPreferences(values: JsonObject, box: PreferenceBox) {
        publicationMutex.withLock {
            check(storageError.value == null)
            val saved = store.edit { prefs ->
                val target = if (box == PreferenceBox.SETTING) settingKey else videoKey
                val current = if (box == PreferenceBox.SETTING) settingForEdit(prefs) else parse(prefs[target], box)
                val merged = SettingsJsonCodec.mergeLegacyPreferences(
                    current, values, box == PreferenceBox.SETTING && prefs[webDavPasswordKey] != null,
                )
                if (merged == current) return@edit
                if (box == PreferenceBox.VIDEO) prefs[target] = merged.toString()
                else writeSetting(prefs, merged, preservePassword = true)
            }
            publishEdited(saved)
        }
    }

    suspend fun reset(key: String, box: PreferenceBox = PreferenceBox.SETTING) {
        val target = if (box == PreferenceBox.SETTING) settingKey else videoKey
        withContext(Dispatchers.IO) {
            store.edit { prefs ->
                val source = if (box == PreferenceBox.SETTING) settingForEdit(prefs) else parse(prefs[target], box)
                val updated = JsonObject(source.toMutableMap().apply { remove(key) })
                if (box == PreferenceBox.SETTING) {
                    writeSetting(prefs, updated, preservePassword = key != "webdavPassword")
                } else prefs[target] = updated.toString()
            }
        }
    }

    internal suspend fun setWebDavConfig(config: WebDavConfig) = withContext(Dispatchers.IO) {
        publicationMutex.withLock {
            val saved = store.edit { prefs ->
                val updated = JsonObject(parse(prefs[settingKey]).toMutableMap().apply {
                    put("webdavUri", JsonPrimitive(config.uri))
                    put("webdavUsername", JsonPrimitive(config.username))
                    put("webdavPassword", JsonPrimitive(config.password))
                    put("webdavDirectory", JsonPrimitive(config.directory))
                })
                writeSetting(prefs, updated, preservePassword = false)
            }
            publishEdited(saved)
        }
    }

    /** A validated backup replaces both boxes, including absent connection keys. */
    internal suspend fun importWebDavSettings(imported: AppPreferences) = withContext(Dispatchers.IO) {
        publicationMutex.withLock {
            val saved = store.edit { prefs ->
                writeSetting(prefs, imported.setting, preservePassword = false)
                prefs[videoKey] = imported.video.toString()
            }
            publishEdited(saved)
        }
    }

    /** Validation completes before either box changes; both keys use one transaction. */
    suspend fun importJson(text: String) {
        val imported = withContext(Dispatchers.Default) { SettingsJsonCodec.decode(text) }
        importWebDavSettings(imported)
    }

    fun exportJson(): String = SettingsJsonCodec.encode(preferences.value)

    suspend fun resetAll() {
        store.edit { it.remove(settingKey); it.remove(videoKey); it.remove(webDavPasswordKey) }
    }

    // Flutter uses case-sensitive matching only until this filter is edited or the app restarts.
    private fun snapshot(data: Preferences, fromSelection: Boolean = false): AppPreferences {
        val previous = _preferences.value
        val setting = readSetting(data)
        val keepCase = previous.replyFilterCaseSensitive && setting["banWordForReply"] == previous.setting["banWordForReply"]
        return AppPreferences(setting, parse(data[videoKey], PreferenceBox.VIDEO), fromSelection || keepCase)
    }

    /** Called under publicationMutex after the DataStore transaction succeeds. */
    private fun publishEdited(data: Preferences, fromSelection: Boolean = false) {
        pendingPublication = data
        _preferences.value = snapshot(data, fromSelection)
        _storageError.value = null
        _ready.value = true
    }

    private suspend fun resolvePublication(data: Preferences): Preferences {
        val pending = pendingPublication ?: return data
        if (data == pending) {
            pendingPublication = null
            return data
        }
        val current = store.data.first()
        pendingPublication = current.takeUnless { it == data }
        return current
    }

    private fun readSetting(prefs: Preferences, strictCredentials: Boolean = false): JsonObject {
        val setting = parse(prefs[settingKey])
        val read = readWebDavPassword(setting, prefs[webDavPasswordKey], webDavEncryption::decrypt)
        _webDavCredentialError.value = read.error
        if (strictCredentials) check(read.error == null) { read.error.orEmpty() }
        return read.setting
    }

    private fun settingForEdit(prefs: Preferences): JsonObject {
        val setting = parse(prefs[settingKey])
        return if (prefs[webDavPasswordKey] != null) JsonObject(setting - "webdavPassword") else setting
    }

    private suspend fun migrateWebDavPassword(prefs: Preferences) {
        if (!parse(prefs[settingKey]).containsKey("webdavPassword")) return
        store.edit { current ->
            val setting = parse(current[settingKey])
            if (!setting.containsKey("webdavPassword")) return@edit
            if (current[webDavPasswordKey] == null) {
                current[webDavPasswordKey] = webDavEncryption.encrypt(passwordValue(setting.getValue("webdavPassword")))
            }
            current[settingKey] = JsonObject(setting - "webdavPassword").toString()
        }
    }

    private fun writeSetting(prefs: MutablePreferences, setting: JsonObject, preservePassword: Boolean) {
        val password = setting["webdavPassword"]
        if (password != null) prefs[webDavPasswordKey] = webDavEncryption.encrypt(passwordValue(password))
        else if (!preservePassword) prefs.remove(webDavPasswordKey)
        prefs[settingKey] = JsonObject(setting - "webdavPassword").toString()
    }

    private fun passwordValue(value: JsonElement): String {
        require(value is JsonPrimitive && value.isString) { "WebDAV 密码必须是文本" }
        return value.content
    }

    private fun parse(text: String?, box: PreferenceBox = PreferenceBox.SETTING): JsonObject {
        val document = text?.let { SettingsJsonCodec.json.parseToJsonElement(it).jsonObject }
            ?: JsonObject(emptyMap())
        return if (box == PreferenceBox.SETTING) SettingsJsonCodec.migrateLegacySetting(document) else document
    }
}
