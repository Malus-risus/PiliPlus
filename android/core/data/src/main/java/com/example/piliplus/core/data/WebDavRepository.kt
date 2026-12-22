package com.example.piliplus.core.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

class WebDavRepository(private val settings: SettingsRepository) {
    val currentConfiguration: WebDavConfig get() = WebDavConfig.from(settings.preferences.value)

    suspend fun saveConfiguration(config: WebDavConfig): WebDavConfig {
        settings.setWebDavConfig(config)
        return config
    }

    suspend fun checkConnection(config: WebDavConfig) {
        connect(config, force = true)
    }

    suspend fun backup(device: WebDavDevice = WebDavDevice.PHONE) {
        val snapshot = snapshot()
        val configuration = WebDavConfig.from(snapshot)
        val data = SettingsJsonCodec.encode(snapshot)
        val connected = try {
            connect(configuration)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            throw Failure("备份失败，请检查配置: $error", error)
        }
        try {
            try {
                client.remove(connected, device)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Flutter ignores failure to remove the previous file.
            }
            client.upload(connected, data, device)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            throw Failure("备份失败: $error", error)
        }
    }

    suspend fun restore(device: WebDavDevice = WebDavDevice.PHONE) {
        val configuration = WebDavConfig.from(snapshot())
        val connected = try {
            connect(configuration)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            throw Failure("恢复失败，请检查配置: $error", error)
        }
        try {
            val data = client.download(connected, device)
            val imported = withContext(Dispatchers.Default) { SettingsJsonCodec.decodeWebDav(data) }
            currentCoroutineContext().ensureActive()
            settings.importWebDavSettings(imported)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            throw Failure("恢复失败: $error", error)
        }
    }

    private fun snapshot(): AppPreferences {
        check(settings.storageError.value == null) { "本地设置未成功读取，请先恢复设置存储" }
        check(settings.webDavCredentialError.value == null) { settings.webDavCredentialError.value.orEmpty() }
        return settings.preferences.value
    }

    private suspend fun connect(config: WebDavConfig, force: Boolean = false): WebDavConfig {
        val validated = WebDavPaths.validate(config)
        if (force || cachedConfiguration != config) {
            client.ensureDirectory(validated)
            cachedConfiguration = config
        }
        return validated
    }

    class Failure(val notice: String, cause: Throwable) : Exception(notice, cause)

    private companion object {
        val client = WebDavClient()
        @Volatile var cachedConfiguration: WebDavConfig? = null
    }
}
