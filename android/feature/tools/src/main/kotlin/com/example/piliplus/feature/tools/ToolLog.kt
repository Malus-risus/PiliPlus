package com.example.piliplus.feature.tools

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class ToolLogEntry(val timestamp: Long, val component: String, val message: String)

/** Bounded persistent diagnostics. Cookie and token values are never written. */
object ToolLog {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private var file: File? = null
    private val mutableEntries = MutableStateFlow<List<ToolLogEntry>>(emptyList())
    val entries: StateFlow<List<ToolLogEntry>> = mutableEntries

    suspend fun initialize(context: Context) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            if (file == null) {
                file = File(context.applicationContext.filesDir, "compose-tools-logs.json")
                val restored = runCatching {
                    val array = JSONArray(file?.takeIf(File::exists)?.readText() ?: "[]")
                    (0 until array.length()).map { i -> array.getJSONObject(i).let { ToolLogEntry(it.getLong("timestamp"), it.getString("component"), it.getString("message")) } }
                }.getOrDefault(emptyList())
                mutableEntries.value = (mutableEntries.value + restored).sortedByDescending { it.timestamp }.take(500)
            }
        }
    }

    fun add(component: String, message: String) {
        val safe = message.replace(Regex("(?i)(SESSDATA|bili_jct|refresh_token|access_token|csrf)=([^&\\s;]+)"), "$1=[redacted]").take(2_000)
        synchronized(lock) { mutableEntries.value = (listOf(ToolLogEntry(System.currentTimeMillis(), component.take(64), safe)) + mutableEntries.value).take(500) }
        persist()
    }

    fun clear() {
        synchronized(lock) { mutableEntries.value = emptyList() }
        persist()
    }

    fun exportText(): String = entries.value.joinToString("\n") { "${java.time.Instant.ofEpochMilli(it.timestamp)} [${it.component}] ${it.message}" }

    private fun persist() {
        scope.launch {
            synchronized(lock) {
                val rows = JSONArray()
                mutableEntries.value.forEach { rows.put(JSONObject().put("timestamp", it.timestamp).put("component", it.component).put("message", it.message)) }
                runCatching { file?.writeText(rows.toString()) }
            }
        }
    }
}
