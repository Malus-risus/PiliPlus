package com.example.piliplus.core.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

class WebDavRepository(private val settings: SettingsRepository) {
    private val client = WebDavClient()
    val configuration: Flow<WebDavConfig> = settings.preferences.map { WebDavConfig.from(it) }
    val ready = settings.ready
    val storageError = settings.storageError
    val credentialError = settings.webDavCredentialError
    val currentConfiguration: WebDavConfig get() = WebDavConfig.from(settings.preferences.value)

    suspend fun saveConfiguration(config: WebDavConfig): WebDavConfig {
        val normalized = WebDavPaths.validate(config, allowEmptyUri = true)
        settings.setWebDavConfig(normalized)
        return normalized
    }

    /** Like Flutter init(), checking also creates missing directory components. */
    suspend fun checkConnection(config: WebDavConfig) {
        client.ensureDirectory(WebDavPaths.validate(config))
    }

    suspend fun backup(includeConnection: Boolean, device: WebDavDevice = WebDavDevice.PHONE): String {
        val snapshot = snapshot()
        val config = WebDavPaths.validate(WebDavConfig.from(snapshot))
        val data = withContext(Dispatchers.Default) {
            SettingsJsonCodec.encode(WebDavBackupPolicy.forUpload(snapshot, includeConnection)).also {
                require(it.toByteArray(Charsets.UTF_8).size <= JsonBackup.MAX_BYTES) { "设置备份超过 4 MiB" }
            }
        }
        client.ensureDirectory(config)
        client.upload(config, data, device)
        return WebDavPaths.file(config, device).toString()
    }

    suspend fun restore(includeConnection: Boolean, device: WebDavDevice = WebDavDevice.PHONE): String {
        val snapshot = snapshot()
        val config = WebDavPaths.validate(WebDavConfig.from(snapshot))
        client.ensureDirectory(config)
        val data = client.download(config, device)
        val imported = withContext(Dispatchers.Default) { SettingsJsonCodec.decode(data) }
        currentCoroutineContext().ensureActive()
        settings.importWebDavSettings(imported, includeConnection)
        return WebDavPaths.file(config, device).toString()
    }

    fun backupLocation(config: WebDavConfig, device: WebDavDevice = WebDavDevice.PHONE): String? =
        runCatching { WebDavPaths.file(WebDavPaths.validate(config), device).toString() }.getOrNull()

    private suspend fun snapshot(): AppPreferences {
        ready.first { it }
        check(storageError.value == null) { "本地设置未成功读取，请先恢复设置存储" }
        check(credentialError.value == null) { credentialError.value.orEmpty() }
        return settings.readSnapshot()
    }
}
