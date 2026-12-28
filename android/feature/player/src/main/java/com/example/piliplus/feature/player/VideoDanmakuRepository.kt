package com.example.piliplus.feature.player

import android.content.Context
import androidx.media3.common.util.UnstableApi
import com.example.piliplus.core.data.Account
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.data.DanmakuRule
import com.example.piliplus.core.data.DanmakuRuleFilter
import com.example.piliplus.core.data.SessionRepository
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.data.videoUidHash
import com.example.piliplus.core.network.BiliRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Apply the current player filter once per incoming segment or downloaded file. */
class VideoDanmakuRepository(
    private val settings: SettingsRepository,
    private val sessions: SessionRepository,
) {
    internal val preferences = settings.preferences

    suspend fun segment(repository: BiliRepository, cid: Long, segment: Long): List<Danmaku> = withContext(Dispatchers.IO) {
        val decoded = try {
            DanmakuCodec.protobuf(repository.api.raw("https://api.bilibili.com/x/v2/dm/web/seg.so",
                mapOf("type" to 1, "oid" to cid, "segment_index" to segment)))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            DanmakuCodec.xml(repository.api.raw("https://comment.bilibili.com/$cid.xml"))
        }
        ingest(decoded)
    }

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
