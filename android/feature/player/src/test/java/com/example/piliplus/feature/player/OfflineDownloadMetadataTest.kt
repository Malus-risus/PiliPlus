package com.example.piliplus.feature.player

import java.io.File
import java.io.IOException
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OfflineDownloadMetadataTest {
    @get:Rule val temporary = TemporaryFolder()

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    @Test fun reopeningPreparationKeepsOnlyTheSelectedCourseAndOptionsUntilHandoff() {
        val course = PlaybackSource("BV17x411w7KC", 202, 11, "课程", "cover", 361_000, emptyList(), emptyList(),
            seasonId = 88, pageTitle = "第二集", sortKey = 1, pugvAid = 170001)
        val dir = File(temporary.root, course.downloadId)
        val data = preparationData(course, 80, 30280, listOf("avc", "hev"), false, 1_700_000_000_000)
        saveOfflineSidecar(dir, data)
        val row = requireNotNull(readPreparation(File(dir.path)))
        assertEquals(PreparationStatus.WAITING, row.preparationStatus)
        assertEquals(361_000L, row.durationMs)
        assertEquals("第二集", row.pageTitle)
        val stored = row.sidecar.obj("preparation")
        assertEquals(80L, stored.number("quality"))
        assertEquals(30280L, stored.number("audioQuality"))
        assertEquals(listOf("avc", "hev"), stored.getValue("preferredCodecs").jsonArray.map { it.jsonPrimitive.content })
        assertEquals(JsonPrimitive(false), stored["cachePlayInfo"])
        val stream = downloadSource(stored, buildJsonObject { putJsonObject("dash") { put("duration", 20) } })
        assertEquals(course.bvid, stream.bvid)
        assertEquals(course.cid, stream.cid)
        assertEquals(course.episodeId, stream.episodeId)
        assertEquals(course.seasonId, stream.seasonId)
        assertEquals(course.pugvAid, stream.pugvAid)
        assertEquals(20_000L, stream.durationMs)
        saveOfflineSidecar(dir, buildJsonObject { put("preparation", JsonNull) }, mapOf("danmaku.pb" to byteArrayOf(1)))
        assertNull(readPreparation(File(dir.path)))
        assertEquals(361_000L, requireNotNull(readOfflineSidecar(dir)).number("totalTimeMilli"))
        assertArrayEquals(byteArrayOf(1), File(dir, "danmaku.pb").readBytes())
    }

    @Test fun replacingOwnedDanmakuDoesNotRewriteItsRegistration() {
        val dir = File(temporary.root, "BV1fixture-42")
        val identity = buildJsonObject { put("cid", 42L); put("bvid", "BV1fixture") }
        saveOfflineSidecar(dir, identity, mapOf("danmaku.pb" to byteArrayOf(1)))
        val entry = File(dir, "entry.json")
        val registered = entry.readText()
        assertTrue(entry.setLastModified(1_700_000_000_000L))
        val originalTime = entry.lastModified()

        saveOfflineSidecar(dir, identity, mapOf("danmaku.pb" to byteArrayOf(2)))

        assertArrayEquals(byteArrayOf(2), File(dir, "danmaku.pb").readBytes())
        assertEquals(registered, entry.readText())
        assertEquals(originalTime, entry.lastModified())
    }

    @Test fun missingOwnedSidecarFileCanBeRecreatedAndRegistered() {
        val dir = File(temporary.root, "BV1fixture-42")
        val identity = buildJsonObject { put("cid", 42L); put("bvid", "BV1fixture") }
        saveOfflineSidecar(dir, identity, mapOf("danmaku.pb" to byteArrayOf(1)))
        assertTrue(File(dir, "danmaku.pb").delete())

        saveOfflineSidecar(dir, identity, mapOf("danmaku.pb" to byteArrayOf(2)))

        assertArrayEquals(byteArrayOf(2), File(dir, "danmaku.pb").readBytes())
        assertEquals(setOf("danmaku.pb"), readOfflineSidecar(dir)?.get("files")?.jsonArray?.map { it.jsonPrimitive.content }?.toSet())
    }

    @Test fun firstRegistrationFailureRemovesPublishedFilesAndAllowsRetry() {
        val dir = File(temporary.root, "BV1fixture-42")
        val identity = buildJsonObject { put("cid", 42L); put("bvid", "BV1fixture") }
        val files = mapOf("danmaku.pb" to byteArrayOf(1), "subtitles/1.subtitle" to byteArrayOf(2))
        val rejected = IOException("entry registration failed")

        val failure = runCatching {
            saveOfflineSidecar(dir, identity, files) { entry, _ ->
                assertEquals(File(dir, "entry.json"), entry)
                assertFalse(entry.exists())
                for ((path, bytes) in files) assertArrayEquals(bytes, File(dir, path).readBytes())
                throw rejected
            }
        }.exceptionOrNull()
        assertSame(rejected, failure)
        assertFalse(dir.exists())

        saveOfflineSidecar(dir, identity, files)
        assertEquals(JsonArray(files.keys.map(::JsonPrimitive)), readOfflineSidecar(dir)?.get("files"))
        for ((path, bytes) in files) assertArrayEquals(bytes, File(dir, path).readBytes())
    }

    @Test fun failedRegistrationOfNewFilesPreservesExistingSidecar() {
        val dir = File(temporary.root, "BV1fixture-42")
        val identity = buildJsonObject { put("cid", 42L); put("bvid", "BV1fixture") }
        val danmaku = byteArrayOf(1)
        saveOfflineSidecar(dir, identity, mapOf("danmaku.pb" to danmaku))
        val previous = File(dir, "entry.json").readBytes()
        val files = mapOf("subtitles/1.subtitle" to byteArrayOf(2))
        val rejected = IOException("entry registration failed")

        val failure = runCatching {
            saveOfflineSidecar(dir, identity, files) { _, _ ->
                assertTrue(File(dir, "subtitles/1.subtitle").isFile)
                throw rejected
            }
        }.exceptionOrNull()
        assertSame(rejected, failure)
        assertArrayEquals(previous, File(dir, "entry.json").readBytes())
        assertArrayEquals(danmaku, File(dir, "danmaku.pb").readBytes())
        assertFalse(File(dir, "subtitles").exists())

        saveOfflineSidecar(dir, identity, files)
        assertTrue(File(dir, "subtitles/1.subtitle").isFile)
    }

    @Test fun failedMixedRegistrationRestoresReplacedOwnedFilesAndRemovesNewFiles() {
        val dir = File(temporary.root, "BV1fixture-42")
        val identity = buildJsonObject { put("cid", 42L); put("bvid", "BV1fixture") }
        val oldDanmaku = byteArrayOf(1)
        saveOfflineSidecar(dir, identity, mapOf("danmaku.pb" to oldDanmaku))
        val oldEntry = File(dir, "entry.json").readBytes()
        val rejected = IOException("entry registration failed")
        val failure = runCatching { saveOfflineSidecar(dir, identity, mapOf("danmaku.pb" to byteArrayOf(2), "subtitles/1.subtitle" to byteArrayOf(3))) { _, _ -> throw rejected } }.exceptionOrNull()
        assertSame(rejected, failure)
        assertArrayEquals(oldEntry, File(dir, "entry.json").readBytes())
        assertArrayEquals(oldDanmaku, File(dir, "danmaku.pb").readBytes())
        assertFalse(File(dir, "subtitles/1.subtitle").exists())
        assertFalse(File(dir, "subtitles").exists())
        saveOfflineSidecar(dir, identity, mapOf("danmaku.pb" to byteArrayOf(2), "subtitles/1.subtitle" to byteArrayOf(3)))
        assertArrayEquals(byteArrayOf(2), File(dir, "danmaku.pb").readBytes())
        assertTrue(File(dir, "subtitles/1.subtitle").isFile)
    }
    @Test fun separatePagesKeepTheirMediaTitlePageTitleAndCollectionIdentity() {
        val source = PlaybackSource("BV1fixture", 42, title = "视频标题", durationMs = 20_000, video = emptyList(), audio = emptyList(),
            progressive = listOf("https://media.invalid/1.mp4", "https://media.invalid/2.mp4"), progressiveDurationsMs = listOf(8000, 12000),
            videoTitle = "原始视频标题", pageTitle = "第二P", sortKey = 2, ownerName = "UP主", collectionId = 99, collectionTitle = "合集", collectionCover = "https://media.invalid/cover.jpg")
        val metadata = offlineDownloadMetadata(source, 80, 30251, listOf("AVC"), 1, 2, 64)
        assertEquals("原始视频标题", metadata.text("videoTitle"))
        assertEquals("第二P", metadata.text("pageTitle"))
        assertEquals("BV1fixture-42", metadata.text("group"))
        assertEquals(2L, metadata.number("sortKey"))
        assertEquals(99L, metadata.number("collectionId"))
        assertEquals(64L, metadata.number("videoQuality"))
        assertEquals(80L, metadata.number("quality"))
        assertEquals(listOf(8000L, 12000L), (metadata["progressiveDurationsMs"] as JsonArray).map { it.jsonPrimitive.long })
        assertEquals("BV1fixture", offlinePageId(source.bvid, null, source.downloadId))
        assertEquals("BV1fixture", offlinePageId(source.bvid, null, source.copy(cid = 84).downloadId))
        assertEquals("ss9", offlinePageId("", 9, "ep1-42"))
        assertEquals("ep1-42", offlinePageId("", null, "ep1-42"))
    }

    @Test fun courseRetriesCanDistinguishPugvFromRegularEpisodes() {
        val course = PlaybackSource("", 22, episodeId = 12, seasonId = 34, pugvAid = 56, title = "课程",
            durationMs = 20_000, video = emptyList(), audio = emptyList())
        val metadata = offlineDownloadMetadata(course, 80, 30280, emptyList(), 0, 1)
        assertEquals(56L, metadata.number("pugvAid"))
        assertEquals(12L, metadata.number("episodeId"))
        assertEquals(34L, metadata.number("seasonId"))
        assertFalse("pugvAid" in offlineDownloadMetadata(course.copy(pugvAid = null), 80, 30280, emptyList(), 0, 1))
    }

    @Test fun progressiveMetadataRetainsTheActualServerQuality() {
        val response = Json.parseToJsonElement("""{"quality":64,"timelength":20000,"durl":[{"url":"https://media.invalid/video.mp4","length":20000}]}""").jsonObject
        val source = PlaybackSource.parse("BV1fixture", 42, "Video", "", response, buildJsonObject {})
        assertEquals(64, source.videoQuality)
        val metadata = offlineDownloadMetadata(source, 80, 30280, emptyList(), 0, 1, source.videoQuality)
        assertEquals(80L, metadata.number("quality"))
        assertEquals(64L, metadata.number("videoQuality"))
    }

    @Test fun completionRequiresExactlyOneOfEverySegment() {
        assertTrue(completeOfflineParts(listOf(2, 0, 1), 3))
        assertTrue(completeOfflineParts(listOf(0), 1))
        assertFalse(completeOfflineParts(listOf(0, 0), 2))
        assertFalse(completeOfflineParts(listOf(0, 2), 3))
        assertFalse(completeOfflineParts(listOf(-1, 0), 2))
        assertFalse(completeOfflineParts(emptyList(), 0))
    }
}
