package com.example.piliplus.core.network

import java.security.MessageDigest

/** Ported from lib/utils/wbi_sign.dart and lib/utils/app_sign.dart at the migration baseline. */
object WbiSigner {
    private val permutation = intArrayOf(
        46, 47, 18, 2, 53, 8, 23, 32, 15, 50, 10, 31, 58, 3, 45, 35,
        27, 43, 5, 49, 33, 9, 42, 19, 29, 28, 14, 39, 12, 38, 41, 13,
    )
    private val forbidden = Regex("[!'()*]")

    fun mixinKey(imgKey: String, subKey: String): String {
        val source = imgKey + subKey
        require(source.length >= 59) { "WBI image keys are incomplete" }
        return permutation.map { source[it] }.joinToString("")
    }

    fun sign(parameters: Map<String, Any?>, mixinKey: String, timestampSeconds: Long): Map<String, String> {
        require(mixinKey.length == 32) { "WBI mixin key must contain 32 characters" }
        val values = stringify(parameters).toMutableMap().apply {
            remove("w_rid")
            this["wts"] = timestampSeconds.toString()
        }
        val canonical = values.toSortedMap().entries.joinToString("&") {
            "${dartEncodeComponent(it.key)}=${dartEncodeComponent(it.value.replace(forbidden, ""))}"
        }
        values["w_rid"] = md5(canonical + mixinKey)
        return values
    }
}

object AppSigner {
    // These are the public client signing identifiers used by the existing Flutter source.
    const val APP_KEY = "dfca71928277209b"
    const val APP_SECRET = "b5475a8825547a4fc26c7d518eaaa02e"

    /** Map compatibility API; repeated keys require [signEntries] to avoid query flattening. */
    fun sign(
        parameters: Map<String, Any?>,
        timestampSeconds: Long,
        appKey: String = APP_KEY,
        appSecret: String = APP_SECRET,
    ): Map<String, String> = buildMap {
        signEntries(parameters, timestampSeconds, appKey, appSecret).forEach { (key, value) ->
            require(!containsKey(key)) {
                "Repeated App parameters cannot be represented by a Map; use AppSigner.signEntries()"
            }
            put(key, value)
        }
    }

    /** Sorts keys while retaining Dart Iterable<String> order and duplicates. Values remain unencoded. */
    fun signEntries(
        parameters: Map<String, Any?>,
        timestampSeconds: Long,
        appKey: String = APP_KEY,
        appSecret: String = APP_SECRET,
    ): List<Pair<String, String>> {
        val values = parameters.toMutableMap().apply {
            remove("sign")
            this["appkey"] = appKey
            this["ts"] = timestampSeconds.toString()
        }
        val entries = parameterEntries(values.toSortedMap())
        val canonical = entries.joinToString("&") { (key, value) ->
            "${dartEncodeComponent(key)}=${dartEncodeComponent(value)}"
        }
        return entries + ("sign" to md5(canonical + appSecret))
    }
}

internal fun stringify(parameters: Map<String, Any?>): Map<String, String> = buildMap {
    parameters.forEach { (key, value) -> if (value != null) put(key, value.toString()) }
}

/** Expands string iterables without sorting or collapsing repeated query and form fields. */
internal fun parameterEntries(parameters: Map<String, Any?>): List<Pair<String, String>> = buildList {
    parameters.forEach { (key, value) ->
        if (value == null) return@forEach
        val repeated = (value as? Iterable<*>)?.toList()
        if (repeated != null && repeated.all { it is String }) {
            repeated.forEach { add(key to (it as String)) }
        } else {
            add(key to value.toString())
        }
    }
}

/** Dart Uri.encodeComponent preserves !'()*~ and encodes spaces as %20, never +. */
internal fun dartEncodeComponent(value: String): String = buildString {
    value.toByteArray(Charsets.UTF_8).forEach { byte ->
        val unsigned = byte.toInt() and 0xff
        val character = unsigned.toChar()
        if (unsigned in 65..90 || unsigned in 97..122 || unsigned in 48..57 || character in "-_.!~*'()") {
            append(character)
        } else {
            append('%')
            append("0123456789ABCDEF"[unsigned shr 4])
            append("0123456789ABCDEF"[unsigned and 15])
        }
    }
}

internal fun md5(value: String): String = MessageDigest.getInstance("MD5")
    .digest(value.toByteArray(Charsets.UTF_8))
    .joinToString("") { "%02x".format(it.toInt() and 0xff) }
