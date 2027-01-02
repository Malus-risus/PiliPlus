package com.example.piliplus.feature.tools

import android.content.Context
import android.os.Build
import com.example.piliplus.core.data.SettingsRepository
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class ToolLogEntry(
    val timestamp: Long,
    val component: String,
    val message: String,
    val stackTrace: String = "",
) {
    val dateTime: String get() = toolDateFormat.format(Instant.ofEpochMilli(timestamp))
    fun text() = listOf(dateTime, component.takeIf(String::isNotEmpty)?.let { "[$it] $message" } ?: message,
        stackTrace).filter(String::isNotBlank).joinToString("\n")
}

internal data class ToolLogInfo(
    val device: Map<String, String>,
    val application: Map<String, String>,
    val build: Map<String, String>,
) {
    fun text() = listOf(device, application, build).filter { it.isNotEmpty() }.joinToString("\n\n") { section ->
        section.entries.joinToString("\n") { "${it.key}: ${it.value}" }
    }
}

private val headers = Regex("""(?im)\b((?:set-cookie|cookie|authorization)\s*:\s*)[^\r\n]+""")
private val secrets = Regex("""(?i)\b(SESSDATA|bili_jct|DedeUserID(?:__ckMd5)?|refresh_token|access_token|(?:mobile_)?access_key|csrf(?:_token)?|auth_code|oauthKey|qrcode_key|password|token)(["']?\s*[:=]\s*["']?|%3D)[^&\s;"',}]+""")

internal fun safeLog(value: String) = value.replace(headers, "$1[redacted]").replace(secrets, "$1$2[redacted]")

internal fun logClipboard(text: String) = "```\n$text```"

internal fun parseToolLog(line: String): ToolLogEntry = try {
    val row = JSONObject(line)
    val raw = row.optString("dateTime").ifBlank { row.get("timestamp").toString() }
    val timestamp = raw.toLongOrNull() ?: runCatching { Instant.parse(raw).toEpochMilli() }.getOrElse {
        LocalDateTime.parse(raw.replace(' ', 'T')).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }
    val message = if (row.has("error")) row.getString("error") else row.getString("message")
    val stack = row.optString("stackTrace").takeUnless { it.isBlank() || it.trim() == "null" }.orEmpty()
    ToolLogEntry(timestamp, safeLog(row.optString("component")), safeLog(message), safeLog(stack))
} catch (error: Exception) {
    ToolLogEntry(System.currentTimeMillis(), "", "Parse log failed: ${error.javaClass.simpleName}\n\n\n${safeLog(line)}",
        error.stackTrace.joinToString("\n"))
}

/** Keep both prior formats intact until the user explicitly clears the log. */
internal class ToolLogStore(files: File, flutter: File) {
    private val reports = File(files, ".pili_logs.json")
    private val legacy = File(flutter, ".pili_logs.json")
    private val compose = File(files, "compose-tools-logs.json")

    fun read(): List<ToolLogEntry> = buildList<ToolLogEntry> {
        for (file in listOf(reports, legacy)) {
            if (file.isFile) addAll(file.readLines().asReversed().map(::parseToolLog))
        }
        if (compose.isFile) {
            val text = compose.readText()
            val rows = runCatching { JSONArray(text) }.getOrNull()
            if (rows == null) add(parseToolLog(text))
            else for (i in 0 until rows.length()) add(parseToolLog(rows.opt(i).toString()))
        }
    }.sortedByDescending { it.timestamp }

    fun append(entry: ToolLogEntry) {
        val row = JSONObject().put("dateTime", Instant.ofEpochMilli(entry.timestamp).toString())
            .put("component", entry.component).put("error", entry.message).put("stackTrace", entry.stackTrace)
        reports.appendText("$row\n")
    }

    fun clear() {
        for (file in listOf(reports, legacy, compose)) {
            if (file.isFile) file.writeText(if (file == compose) "[]" else "")
        }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
object ToolLog {
    private val worker = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + worker)
    private var store: ToolLogStore? = null
    private var preferences: SettingsRepository? = null
    private val mutableEntries = MutableStateFlow<List<ToolLogEntry>>(emptyList())
    val entries = mutableEntries.asStateFlow()
    internal var info: ToolLogInfo? = null
        private set

    suspend fun initialize(context: Context, settings: SettingsRepository? = null) = withContext(worker) {
        if (store != null) return@withContext
        val app = context.applicationContext
        val prefs = preferences ?: settings ?: SettingsRepository(app)
        preferences = prefs
        prefs.ready.first { it }
        if (store != null) return@withContext
        val files = ToolLogStore(app.filesDir, File(app.dataDir, "app_flutter"))
        val restored = files.read()
        val enabled = prefs.storageError.value == null && prefs.preferences.value.bool("enableLog", true)
        val pending = if (enabled) entries.value else emptyList()
        info = if (enabled) logInfo(app) else null
        store = files
        pending.asReversed().forEach { runCatching { files.append(it) } }
        mutableEntries.value = pending + restored
    }

    internal fun settings() = checkNotNull(preferences)

    fun add(component: String, message: String) = record(component, message, "")

    fun report(component: String, message: String, error: Throwable) =
        record(component, message, error.stackTraceToString())

    private fun record(component: String, message: String, stack: String) {
        scope.launch {
            val files = store
            if (files != null && info == null) return@launch
            val entry = ToolLogEntry(System.currentTimeMillis(), safeLog(component).take(64), safeLog(message), safeLog(stack))
            if (files != null) runCatching { files.append(entry) }
            mutableEntries.value = listOf(entry) + entries.value
        }
    }

    fun clear() {
        scope.launch { runCatching { clearLogs() } }
    }

    internal suspend fun clearLogs() = withContext(worker) {
        checkNotNull(store).clear()
        mutableEntries.value = emptyList()
    }

    fun exportText() = entries.value.joinToString("\n\n") { it.text() }

    @Suppress("DEPRECATION")
    private fun logInfo(context: Context): ToolLogInfo {
        val pkg = context.packageManager.getPackageInfo(context.packageName, 0)
        return ToolLogInfo(
            linkedMapOf("manufacturer" to Build.MANUFACTURER, "brand" to Build.BRAND, "model" to Build.MODEL,
                "device" to Build.DEVICE, "version.release" to Build.VERSION.RELEASE,
                "version.sdkInt" to Build.VERSION.SDK_INT.toString(), "supportedAbis" to Build.SUPPORTED_ABIS.joinToString()),
            linkedMapOf("appName" to context.applicationInfo.loadLabel(context.packageManager).toString(),
                "packageName" to pkg.packageName, "version" to pkg.versionName.orEmpty(),
                "buildNumber" to (if (Build.VERSION.SDK_INT >= 28) pkg.longVersionCode else pkg.versionCode.toLong()).toString()),
            buildMap {
                put("Build Time", toolDateFormat.format(Instant.ofEpochSecond(BuildConfig.BUILD_TIME)))
                if (BuildConfig.COMMIT_HASH.isNotBlank()) put("Commit Hash", BuildConfig.COMMIT_HASH)
            },
        )
    }
}
