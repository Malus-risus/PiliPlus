package com.example.piliplus.core.network

import okhttp3.Cookie

/** A session is supplied by core:data. Network code never owns persisted credentials. */
interface NetworkSession {
    fun cookieHeader(url: String): String?
    val csrf: String?
    val accessKey: String?
    fun csrfFor(url: String): String? = csrf
    fun accessKeyFor(url: String): String? = accessKey

    /** App device ID for this request's account. An explicit empty value is distinct from absence. */
    suspend fun buvidFor(url: String): String? = null

    /** Pins identity for a request and redirects; implementations should retain mutable cookie state for that identity. */
    fun bind(url: String): NetworkSession = this
    fun onCookies(url: String, cookies: List<Cookie>)
    fun onAuthenticationExpired() {}
}

object AnonymousSession : NetworkSession {
    override fun cookieHeader(url: String): String? = null
    override val csrf: String? = null
    override val accessKey: String? = null
    override fun onCookies(url: String, cookies: List<Cookie>) = Unit
}
