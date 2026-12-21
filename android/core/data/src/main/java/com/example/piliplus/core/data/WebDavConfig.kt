package com.example.piliplus.core.data

import kotlinx.serialization.json.JsonObject

enum class WebDavDevice(val fileName: String) {
    PHONE("piliplus_settings_phone.json"),
    TABLET("piliplus_settings_pad.json"),
}

data class WebDavConfig(
    val uri: String = "",
    val username: String = "",
    val password: String = "",
    val directory: String = "/",
) {
    override fun toString(): String = "WebDavConfig(uri=$uri, username=$username, password=<redacted>, directory=$directory)"

    companion object {
        internal val keys = setOf("webdavUri", "webdavUsername", "webdavPassword", "webdavDirectory")

        fun from(preferences: AppPreferences): WebDavConfig = WebDavConfig(
            preferences.string("webdavUri"),
            preferences.string("webdavUsername"),
            preferences.string("webdavPassword"),
            preferences.string("webdavDirectory", "/"),
        )
    }
}

/** The upstream JSON shape stays unchanged; including connection credentials is explicit. */
internal object WebDavBackupPolicy {
    fun forUpload(preferences: AppPreferences, includeConnection: Boolean): AppPreferences =
        if (includeConnection) preferences else preferences.copy(setting = JsonObject(preferences.setting - WebDavConfig.keys))

    fun forRestore(imported: AppPreferences, current: AppPreferences, includeConnection: Boolean): AppPreferences {
        val currentConnection = current.setting.filterKeys { it in WebDavConfig.keys }
        val restored = if (includeConnection) imported.setting else imported.setting - WebDavConfig.keys
        return imported.copy(setting = JsonObject(currentConnection + restored))
    }
}
