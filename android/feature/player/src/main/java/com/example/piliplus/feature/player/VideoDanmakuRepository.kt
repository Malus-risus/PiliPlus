package com.example.piliplus.feature.player

import android.content.Context
import androidx.media3.common.util.UnstableApi
import com.example.piliplus.core.data.Account
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.data.BiliGrpc
import com.example.piliplus.core.data.DanmakuRule
import com.example.piliplus.core.data.DanmakuRuleFilter
import com.example.piliplus.core.data.SessionRepository
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.data.grpcProto
import com.example.piliplus.core.data.videoUidHash
import com.example.piliplus.core.network.BiliRepository
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext

internal fun danmakuSegmentIndex(positionMs: Long): Long = positionMs / 360_000 + 1

/** Apply the current player filter once per incoming segment or downloaded file. */
class VideoDanmakuRepository(
    private val settings: SettingsRepository,
    private val sessions: SessionRepository,
) {
    internal val preferences = settings.preferences

    suspend fun segment(repository: BiliRepository, cid: Long, segment: Long): DanmakuSegment = withContext(Dispatchers.IO) {
        val reply = DanmakuCodec.segment(grpc(repository).dmSegment(cid, segment))
        reply.copy(entries = ingest(reply.entries))
    }

    suspend fun download(repository: BiliRepository, cid: Long, durationMs: Long): ByteArray = withContext(Dispatchers.IO) {
        require(cid > 0 && durationMs > 0) { "获取弹幕失败" }
        val grpc = grpc(repository)
        val last = danmakuSegmentIndex(durationMs - 1)
        val first = grpc.dmSegment(cid, 1)
        DanmakuCodec.segment(first)
        val output = ByteArrayOutputStream().apply { write(first) }
        for (batch in (2L..last).asSequence().chunked(4)) {
            val parts = batch.map { index -> async { grpc.dmSegment(cid, index) } }.awaitAll()
            for (part in parts) DanmakuCodec.segment(part) { output.write(grpcProto(1 to it)) }
        }
        output.toByteArray()
    }

    private fun grpc(repository: BiliRepository) = BiliGrpc(repository.api, settings::deviceBuvid)

    private suspend fun BiliGrpc.dmSegment(cid: Long, index: Long) = request(
        "bilibili.community.service.dm.v1.DM", "DmSegMobile", grpcProto(2 to cid, 3 to 1, 4 to index),
    )

    @UnstableApi
    suspend fun offline(context: Context, entry: OfflineDownload): List<Danmaku> = withContext(Dispatchers.IO) {
        try {
            val bytes = OfflineDownloads.readDanmaku(context, entry) ?: return@withContext emptyList()
            ingest(DanmakuCodec.protobuf(bytes))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            android.util.Log.w("VideoDanmaku", "无法读取离线弹幕")
            emptyList()
        }
    }

    private fun ingest(decoded: List<Danmaku>) = ingestVideoDanmaku(
        decoded, settings.videoDanmakuRules.value, sessions.roleAccounts.value[AccountRole.MAIN],
        preferences.value.bool("mergeDanmaku"),
    )
}

internal fun ingestVideoDanmaku(
    entries: List<Danmaku>,
    rules: List<DanmakuRule>,
    main: Account?,
    merge: Boolean,
): List<Danmaku> {
    val self = main?.takeIf { !it.needsLogin && it.mid > 0 }?.let { videoUidHash(it.mid.toString()) }
    val filter = DanmakuRuleFilter(rules)
    val result = ArrayList<Danmaku>(entries.size)
    val first = if (merge) mutableMapOf<String, Int>() else null
    for (item in entries) {
        if (item.midHash == self) {
            result.add(item.copy(isSelf = true))
            continue
        }
        // Flutter groups by raw text before filtering. A blocked first sender suppresses the group.
        if (first != null) {
            val index = first[item.text]
            if (index != null) {
                if (index >= 0) result[index] = result[index].copy(count = result[index].count + 1)
                continue
            }
        }
        val blocked = filter.blocks(item.text, item.midHash)
        first?.put(item.text, if (blocked) -1 else result.size)
        if (!blocked) result.add(item)
    }
    result.sortBy { it.timeMs }
    return result
}
