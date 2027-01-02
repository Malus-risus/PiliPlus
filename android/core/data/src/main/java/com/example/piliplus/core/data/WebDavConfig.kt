package com.example.piliplus.core.data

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
        fun from(preferences: AppPreferences): WebDavConfig = WebDavConfig(
            preferences.string("webdavUri"),
            preferences.string("webdavUsername"),
            preferences.string("webdavPassword"),
            preferences.string("webdavDirectory", "/"),
        )
    }
}
