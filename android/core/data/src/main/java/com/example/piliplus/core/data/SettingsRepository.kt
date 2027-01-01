package com.example.piliplus.core.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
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
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

private val Context.piliSettings by preferencesDataStore("pili_settings")

// Older native installs stored these Flutter localCache entries in setting_json.
private val localCacheKeys = setOf("blackMids", "historyPause")
private val legacySettingsBoxes = setOf("setting", "video")
private val legacySettingsSources = legacySettingsBoxes + "localcache.buvid"
private const val danmakuRulesSource = "localcache.danmakuFilterRules"
private const val pendingDanmakuRulesSource = "$danmakuRulesSource.pending"

fun generateBuvid(bytes: ByteArray = ByteArray(16).also(SecureRandom()::nextBytes)): String {
    require(bytes.size == 16) { "buvid 随机字节长度必须为 16" }
    val hex = bytes.joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }.uppercase()
    return "XY${hex[2]}${hex[12]}${hex[22]}$hex"
}

private fun JsonObject.withoutLocalCache() = JsonObject(this - localCacheKeys - "danmakuFilterRules")

/** The original Flutter backup shape is preserved, including unknown settings. */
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
        return AppPreferences(migrateLegacySetting(setting.withoutLocalCache()), video.withoutLocalCache())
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
            put("setting", preferences.setting.withoutLocalCache())
            put("video", preferences.video.withoutLocalCache())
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
    private val store: DataStore<Preferences>,
    scope: CoroutineScope,
) {
    constructor(
        context: Context,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    ) : this(context.applicationContext.piliSettings, scope)

    private val settingKey = stringPreferencesKey("setting_json")
    private val videoKey = stringPreferencesKey("video_json")
    private val localCacheKey = stringPreferencesKey("local_cache_json")
    private val videoDanmakuRulesKey = stringPreferencesKey("video_danmaku_rules")
    private val legacyImportsKey = stringSetPreferencesKey("legacy_settings_imports")
    private val webDavPasswordKey = stringPreferencesKey("webdav_password_aes_v1")
    private val unreadableSettings = "读取设置失败，请导入有效的设置备份恢复"
    private val webDavEncryption = WebDavCredentialEncryption()
    private val publicationMutex = Mutex()
    private val pauseRequests = AtomicLong()
    private var pauseReadsThrough = 0L
    private var pauseTogglesThrough = 0L
    private var pendingPublication: Preferences? = null
    private var pendingBlocked: Set<Long>? = null
    private val _preferences = MutableStateFlow(AppPreferences())
    val preferences: StateFlow<AppPreferences> = _preferences.asStateFlow()
    // A successful restore or reset retires drafts, even when the new values equal the old ones.
    private val _settingsGeneration = MutableStateFlow(0L)
    val settingsGeneration: StateFlow<Long> = _settingsGeneration.asStateFlow()
    private val _videoDanmakuRules = MutableStateFlow(emptyList<DanmakuRule>())
    val videoDanmakuRules: StateFlow<List<DanmakuRule>> = _videoDanmakuRules.asStateFlow()
    @Volatile var videoDanmakuRulesGeneration = 0L
        private set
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
                            val resolved = resolvePublication(data)
                            val current = if (resolved[localCacheKey] == null && resolved[settingKey] != null) {
                                store.edit { migrateLocalCache(it) }
                            } else resolved
                            publishSnapshot(current)
                            try { migrateWebDavPassword(current) }
                            catch (cancelled: CancellationException) { throw cancelled }
                            catch (_: Exception) { _webDavCredentialError.value = "无法保护 WebDAV 密码，请重新保存配置" }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            _storageError.value = unreadableSettings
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

    suspend fun deviceBuvid(): String {
        ready.first { it }
        storageError.value?.let { throw IllegalStateException(it) }
        // The player may have a separate observer. Prefer the latest committed setting, even if empty.
        AppPreferences(settingForEdit(store.data.first())).buvid?.let { return it }
        val saved = editBox(PreferenceBox.SETTING, preservePassword = true) { current ->
            if (AppPreferences(current).buvid != null) current
            else JsonObject(current + ("buvid" to JsonPrimitive(generateBuvid())))
        }
        return checkNotNull(saved.buvid)
    }

    suspend fun set(key: String, value: JsonElement, box: PreferenceBox = PreferenceBox.SETTING) =
        setAll(mapOf(key to value), box)

    suspend fun setAll(
        entries: Map<String, JsonElement>,
        box: PreferenceBox = PreferenceBox.SETTING,
        generation: Long = settingsGeneration.value,
    ) {
        val values = entries.toMap()
        if (values.isEmpty()) return
        require(values.keys.none { it in localCacheKeys || it == "danmakuFilterRules" })
        editBox(box, preservePassword = true, generation = generation) { mergeSettingEntries(it, values) }
    }

    suspend fun reset(key: String, box: PreferenceBox = PreferenceBox.SETTING) {
        require(key !in localCacheKeys && key != "danmakuFilterRules")
        editBox(box, preservePassword = key != "webdavPassword", generation = settingsGeneration.value) { JsonObject(it - key) }
    }

    suspend fun clearQuickFavorite(id: Long, generation: Long, ownsMain: () -> Boolean) {
        editBox(PreferenceBox.SETTING, preservePassword = true, generation = generation) { current ->
            if (ownsMain() && AppPreferences(current).long("quickFavId") == id) JsonObject(current - "quickFavId")
            else current
        }
    }

    private suspend fun editBox(
        box: PreferenceBox,
        preservePassword: Boolean,
        generation: Long? = null,
        edit: (JsonObject) -> JsonObject,
    ): AppPreferences {
        val target = if (box == PreferenceBox.SETTING) settingKey else videoKey
        return publicationMutex.withLock {
            if (generation != null && generation != settingsGeneration.value) return@withLock preferences.value
            withContext(Dispatchers.IO) {
                val saved = store.edit { prefs ->
                    val source = if (box == PreferenceBox.SETTING) settingForEdit(prefs) else parse(prefs[target], box)
                    val updated = edit(source)
                    if (box == PreferenceBox.SETTING) writeSetting(prefs, updated, preservePassword = preservePassword)
                    else prefs[target] = updated.toString()
                }
                publishEdited(saved)
                preferences.value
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

    suspend fun disableUnavailableDynamicColor() {
        publicationMutex.withLock {
            var changed = false
            val saved = try {
                store.edit { prefs ->
                    val current = settingForRead(prefs) ?: return@edit
                    if (!AppPreferences(current).dynamicColor) return@edit
                    // Leave credential migration independent of the palette fallback.
                    prefs[settingKey] = JsonObject(current + ("dynamicColor" to JsonPrimitive(false))).toString()
                    changed = true
                }
            } catch (error: IOException) {
                if (changed) throw error
                return@withLock
            }
            if (changed) publishEdited(saved)
        }
    }

    // Flutter filters against the live set, then saves it with the loaded online rows on page close.
    private val _blacklistGeneration = MutableStateFlow(0L)
    val blacklistGeneration = _blacklistGeneration.asStateFlow()

    private fun JsonObject.withBlocked(mids: Set<Long>) =
        JsonObject(this + ("blackMids" to JsonArray(mids.map(::JsonPrimitive))))

    suspend fun editBlockedUsers(generation: Long, add: Set<Long> = emptySet(), remove: Long? = null) {
        ready.first { it }
        publicationMutex.withLock {
            if (generation != blacklistGeneration.value) return
            val prefs = preferences.value
            val mids = if (remove == null) prefs.blackMids + add else prefs.blackMids - remove
            pendingBlocked = mids
            _preferences.value = prefs.copy(setting = prefs.setting.withBlocked(mids))
        }
    }

    suspend fun finishBlacklist(generation: Long, online: Set<Long>, isCurrent: () -> Boolean) {
        writeBlockedUsers(generation) { local -> if (isCurrent()) local + online else local }
    }

    suspend fun blockUser(mid: Long) {
        require(mid > 0) { "用户标识缺失" }
        writeBlockedUsers { it + mid }
    }

    suspend fun setUserBlocked(mid: Long, blocked: Boolean, generation: Long, isCurrent: () -> Boolean) {
        require(mid > 0) { "用户标识缺失" }
        writeBlockedUsers(generation, isCurrent = isCurrent) { if (blocked) it + mid else it - mid }
    }

    suspend fun restoreBlockedUsers(mids: JsonArray) {
        val ids = mids.map {
            requireNotNull((it as? JsonPrimitive)?.takeUnless { id -> id.isString }?.longOrNull) { "黑名单数据格式不正确" }
        }.toSet()
        writeBlockedUsers(restore = true) { ids }
    }

    // One historical localcache marker covers both the cache and the older device ID fallback.
    private fun sourcesForHiveBox(box: String) =
        if (box == "localcache") setOf("localcache", "localcache.buvid") else setOf(box)

    internal suspend fun hasLegacyImport(box: String): Boolean =
        store.data.first()[legacyImportsKey].orEmpty().containsAll(sourcesForHiveBox(box))

    internal suspend fun rememberLegacyImport(box: String) {
        publicationMutex.withLock {
            store.edit { it[legacyImportsKey] = it[legacyImportsKey].orEmpty() + sourcesForHiveBox(box) }
        }
    }

    internal suspend fun importLegacyLocalCache(values: JsonObject) {
        val cache = values.filterKeys { it in localCacheKeys }
        if (cache.isNotEmpty()) editLegacy("localcache") { prefs ->
            val existing = parse(prefs[localCacheKey], PreferenceBox.VIDEO)
            prefs[localCacheKey] = JsonObject(cache + existing).toString()
        }
        // buvid moved to the Flutter settings box; the other entries remain independent.
        values["buvid"]?.let { buvid ->
            importLegacyPreferences(JsonObject(mapOf("buvid" to buvid)), PreferenceBox.SETTING, "localcache.buvid")
        }
    }

    private fun readVideoDanmakuRules(data: Preferences): List<DanmakuRule>? =
        data[videoDanmakuRulesKey]?.let { Json.decodeFromString<List<DanmakuRule>>(it) }

    internal suspend fun prepareVideoDanmakuRulesImport(hasUnmarkedHive: Boolean) {
        if (!hasUnmarkedHive) return
        publicationMutex.withLock {
            store.edit { prefs ->
                val done = prefs[legacyImportsKey].orEmpty()
                // A historical box receipt can also mean reset. Only reserve a known pending import.
                if ("localcache" !in done && danmakuRulesSource !in done && prefs[videoDanmakuRulesKey] == null) {
                    prefs[legacyImportsKey] = done + pendingDanmakuRulesSource
                }
            }
        }
    }

    internal suspend fun importVideoDanmakuRules(
        readSources: (canReadHive: Boolean) -> List<DanmakuRule>?,
    ) = publicationMutex.withLock {
        val saved = store.edit { prefs ->
            val done = prefs[legacyImportsKey].orEmpty()
            if (danmakuRulesSource in done) return@edit
            if (prefs[videoDanmakuRulesKey] == null) {
                readSources(pendingDanmakuRulesSource in done)?.let {
                    prefs[videoDanmakuRulesKey] = Json.encodeToString(it)
                }
            }
            prefs[legacyImportsKey] = done - pendingDanmakuRulesSource + danmakuRulesSource
        }
        publishEdited(saved)
    }

    suspend fun replaceVideoDanmakuRules(generation: Long, rules: List<DanmakuRule>) {
        publicationMutex.withLock {
            if (generation != videoDanmakuRulesGeneration) return
            val saved = store.edit { prefs ->
                prefs[videoDanmakuRulesKey] = Json.encodeToString(rules)
                prefs[legacyImportsKey] = prefs[legacyImportsKey].orEmpty() - pendingDanmakuRulesSource + danmakuRulesSource
            }
            publishEdited(saved)
        }
    }

    internal suspend fun updateHistoryPause(
        toggle: Boolean, isCurrent: () -> Boolean, roleChanges: Mutex, request: suspend () -> Boolean,
    ): Boolean? {
        val ticket = pauseRequests.incrementAndGet()
        if (!isCurrent()) return null
        val paused = request()
        // Even a GET started during the POST can still reflect the previous server value.
        val readCutoff = if (toggle) pauseRequests.get() else ticket
        return publicationMutex.withLock {
            val cutoff = if (toggle) pauseTogglesThrough else pauseReadsThrough
            if (ticket <= cutoff) return@withLock null
            // A switch that wins the lock retires the response. Otherwise publish before switching.
            roleChanges.withLock {
                withContext(NonCancellable) {
                    var applied = false
                    val saved = store.edit { prefs ->
                        if (!isCurrent()) return@edit
                        migrateLocalCache(prefs)
                        val cache = parse(prefs[localCacheKey], PreferenceBox.VIDEO)
                        prefs[localCacheKey] = JsonObject(cache + ("historyPause" to JsonPrimitive(paused))).toString()
                        applied = true
                    }
                    if (!applied) return@withContext null
                    if (toggle) pauseTogglesThrough = ticket
                    pauseReadsThrough = maxOf(pauseReadsThrough, readCutoff)
                    publishEdited(saved)
                    paused
                }
            }
        }
    }

    private suspend fun writeBlockedUsers(
        generation: Long? = null, restore: Boolean = false, isCurrent: () -> Boolean = { true },
        transform: (Set<Long>) -> Set<Long>,
    ) = withContext(Dispatchers.IO) {
        publicationMutex.withLock {
            if (generation != null && generation != blacklistGeneration.value) return@withLock
            var applied = false
            val saved = store.edit { prefs ->
                if (!isCurrent()) return@edit
                applied = true
                migrateLocalCache(prefs)
                val cache = parse(prefs[localCacheKey], PreferenceBox.VIDEO)
                val mids = pendingBlocked ?: AppPreferences(setting = cache).blackMids
                prefs[localCacheKey] = cache.withBlocked(transform(mids)).toString()
            }
            if (!applied) return@withLock
            pendingBlocked = null
            if (restore) _blacklistGeneration.value++
            publishEdited(saved)
        }
    }

    internal suspend fun importLegacyPreferences(values: JsonObject, box: PreferenceBox) =
        importLegacyPreferences(values, box, if (box == PreferenceBox.SETTING) "setting" else "video")

    private suspend fun importLegacyPreferences(values: JsonObject, box: PreferenceBox, source: String) =
        editLegacy(source) { prefs ->
            val target = if (box == PreferenceBox.SETTING) settingKey else videoKey
            val current = if (box == PreferenceBox.SETTING) settingForEdit(prefs) else parse(prefs[target], box).withoutLocalCache()
            val merged = SettingsJsonCodec.mergeLegacyPreferences(
                current, values.withoutLocalCache(), box == PreferenceBox.SETTING && prefs[webDavPasswordKey] != null,
            )
            if (merged != current) {
                if (box == PreferenceBox.VIDEO) prefs[target] = merged.toString()
                else writeSetting(prefs, merged, preservePassword = true)
            }
        }

    private suspend fun editLegacy(source: String, apply: (MutablePreferences) -> Unit) {
        publicationMutex.withLock {
            val saved = store.edit { prefs ->
                val done = prefs[legacyImportsKey].orEmpty()
                if (source in done) return@edit
                migrateLocalCache(prefs)
                apply(prefs)
                // The old external marker may fail after this transaction commits.
                prefs[legacyImportsKey] = done + source
            }
            publishEdited(saved)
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

    internal suspend fun importWebDavSettings(imported: AppPreferences) = replaceSettings(imported)

    internal suspend fun webDavBackupSnapshot(): AppPreferences = readWebDavPreferences(includeVideo = true)

    // Restore replaces the video box; it does not need to decode it.
    internal suspend fun webDavRestoreConfiguration(): WebDavConfig =
        WebDavConfig.from(readWebDavPreferences(includeVideo = false))

    private suspend fun readWebDavPreferences(includeVideo: Boolean): AppPreferences = withContext(Dispatchers.IO) {
        ready.first { it }
        publicationMutex.withLock {
            val stored = store.data.first()
            check(webDavCredentialError.value == null) { webDavCredentialError.value.orEmpty() }
            val setting = readSetting(stored, strictCredentials = true)
            if (!includeVideo) return@withLock AppPreferences(setting = setting)
            val video = try { parse(stored[videoKey], PreferenceBox.VIDEO) }
            catch (error: IllegalArgumentException) { throw IllegalStateException(unreadableSettings, error) }
            AppPreferences(setting, video)
        }
    }

    /** Replace the exportable settings in both boxes, including absent connection keys. */
    private suspend fun replaceSettings(imported: AppPreferences, reset: Boolean = false) = withContext(Dispatchers.IO) {
        publicationMutex.withLock {
            val saved = store.edit { prefs ->
                migrateLocalCache(prefs)
                writeSetting(prefs, imported.setting, preservePassword = false)
                prefs[videoKey] = imported.video.toString()
                // A replacement, even an empty box, supersedes pending Hive values in the same commit.
                val retired = if (reset) legacySettingsSources else legacySettingsBoxes
                prefs[legacyImportsKey] = prefs[legacyImportsKey].orEmpty() + retired
            }
            _settingsGeneration.value++
            publishEdited(saved)
        }
    }

    private fun migrateLocalCache(prefs: MutablePreferences) {
        if (prefs[localCacheKey] != null) return
        val setting = settingForRead(prefs) ?: return
        val stored = setting.filterKeys { it in localCacheKeys }
        if (stored.isEmpty()) return
        prefs[localCacheKey] = JsonObject(stored).toString()
        prefs[settingKey] = setting.withoutLocalCache().toString()
    }

    /** Validation completes before either box changes; both keys use one transaction. */
    suspend fun importJson(text: String) {
        val imported = withContext(Dispatchers.Default) { SettingsJsonCodec.decode(text) }
        replaceSettings(imported)
    }

    fun exportJson(): String = SettingsJsonCodec.encode(preferences.value)

    suspend fun resetSettings() = replaceSettings(AppPreferences(), reset = true)

    /** Full reset also clears the independent local cache. */
    suspend fun resetAll() {
        val pauseCutoff = pauseRequests.get()
        publicationMutex.withLock {
            val saved = store.edit {
                it.remove(settingKey)
                it.remove(videoKey)
                it.remove(localCacheKey)
                it.remove(videoDanmakuRulesKey)
                it.remove(webDavPasswordKey)
                // A reset supersedes even legacy imports that never reached their first commit.
                it[legacyImportsKey] = legacySettingsSources + setOf("localcache", danmakuRulesSource)
            }
            pendingBlocked = null
            pauseReadsThrough = maxOf(pauseReadsThrough, pauseCutoff)
            pauseTogglesThrough = maxOf(pauseTogglesThrough, pauseCutoff)
            _blacklistGeneration.value++
            videoDanmakuRulesGeneration++
            _settingsGeneration.value++
            publishEdited(saved)
        }
    }

    // Flutter uses case-sensitive matching only until this filter is edited or the app restarts.
    private fun publishSnapshot(data: Preferences, fromSelection: Boolean = false) {
        try { _videoDanmakuRules.value = readVideoDanmakuRules(data).orEmpty() }
        catch (_: IllegalArgumentException) { /* Keep the last readable snapshot; unrelated settings can still change. */ }
        val previous = _preferences.value
        val setting = try { readSetting(data) } catch (_: IllegalArgumentException) { null }
        val cache = try { parse(data[localCacheKey], PreferenceBox.VIDEO) }
        catch (_: IllegalArgumentException) { null }
        val combined = JsonObject((setting ?: previous.setting).withoutLocalCache() +
            (cache ?: previous.setting).filterKeys { it in localCacheKeys })
        val keepCase = previous.replyFilterCaseSensitive && combined["banWordForReply"] == previous.setting["banWordForReply"]
        val video = try { parse(data[videoKey], PreferenceBox.VIDEO) }
        catch (_: IllegalArgumentException) { null }
        val readable = setting != null && video != null && cache != null
        if (!readable) _storageError.value = unreadableSettings
        val active = pendingBlocked?.let { combined.withBlocked(it) } ?: combined
        _preferences.value = AppPreferences(active, video ?: previous.video, fromSelection || keepCase)
        if (readable) _storageError.value = null
    }

    /** Called under publicationMutex after the DataStore transaction succeeds. */
    private fun publishEdited(data: Preferences, fromSelection: Boolean = false) {
        pendingPublication = data
        publishSnapshot(data, fromSelection)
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

    private fun settingForRead(prefs: Preferences): JsonObject? = try { parse(prefs[settingKey]) }
    catch (_: IllegalArgumentException) { null }

    private suspend fun migrateWebDavPassword(prefs: Preferences) {
        if (settingForRead(prefs)?.containsKey("webdavPassword") != true) return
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
