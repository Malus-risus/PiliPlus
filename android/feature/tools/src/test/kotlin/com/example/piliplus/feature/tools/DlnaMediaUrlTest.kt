package com.example.piliplus.feature.tools

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Assert.assertEquals
import org.junit.Test

class DlnaMediaUrlTest {
    private val suffix = "/upgcxcode/a%2fb.m4s?token=a%2Bb%3D&part=one+two&part=two"

    @Test fun mirrorWithoutAnExplicitPortWinsAndUsesCdnPort443() {
        val mirror = "upos-sz-mirrorcos.bilivideo.com"
        val https = "https://$mirror$suffix"
        val data = mediaData(
            "https://$mirror:8443/upgcxcode/first.m4s",
            "https://$mirror:443/upgcxcode/second.m4s",
            https,
        )
        assertEquals("https://upos-sz-mirrorhw.bilivideo.com$suffix", dlnaMediaUrl(data, "hw"))
        assertEquals(https, dlnaMediaUrl(data))
        assertEquals(
            "http://upos-sz-mirrorhw.bilivideo.com:443$suffix",
            dlnaMediaUrl(mediaData("http://$mirror$suffix"), "hw"),
        )
    }

    @Test fun mcdnUpgcxcodeFallbackUsesCdnPort443BeforeResourceProxy() {
        val mcdnSuffix = "$suffix&os=mcdn"
        val data = mediaData(
            "https://upos-sz-mirrorcoso1.bilivideo.com/upgcxcode/first.m4s?os=mcdn",
            "https://edge.mcdn.bilivideo.com:8443$mcdnSuffix",
            "https://edge.mcdn.bilivideo.com:8443/v1/resource",
        )
        assertEquals("https://upos-sz-mirrorali.bilivideo.com$mcdnSuffix", dlnaMediaUrl(data))
        assertEquals("https://upos-sz-mirrorhw.bilivideo.com$mcdnSuffix", dlnaMediaUrl(data, "hw"))
    }

    private fun mediaData(url: String, vararg backups: String) = buildJsonObject {
        putJsonArray("durl") {
            addJsonObject {
                put("url", url)
                putJsonArray("backup_url") { backups.forEach { add(JsonPrimitive(it)) } }
            }
        }
    }
}
