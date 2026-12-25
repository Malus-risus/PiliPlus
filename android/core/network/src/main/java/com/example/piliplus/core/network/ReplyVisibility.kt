package com.example.piliplus.core.network

import kotlinx.serialization.json.JsonObject

sealed interface ReplyVisibility {
    data object Public : ReplyVisibility
    data object AuthorOnly : ReplyVisibility
    data object Missing : ReplyVisibility
    data class Unavailable(val reason: String) : ReplyVisibility
}

/** Manual check from lib/utils/reply_utils.dart. Keep public reads separate from the user's session. */
suspend fun BiliRepository.checkReply(oid: Long, type: Int, id: Long, root: Long): ReplyVisibility {
    require(oid > 0 && type > 0 && id > 0 && root >= 0)
    val public = BiliRepository(api.anonymous())
    val account = api.boundTo(BiliEndpoints.replyReplyList)
    suspend fun thread(guest: Boolean, page: Int): JsonObject {
        val client = if (guest) public.api else account
        return client.get(BiliEndpoints.replyReplyList, buildMap<String, Any> {
            put("oid", oid)
            put("root", if (root == 0L) id else root)
            put("pn", page)
            put("type", type)
            put("sort", 1)
            if (!guest) account.session.csrf?.let { put("csrf", it) }
        })
    }
    fun JsonObject.ids() = array("replies").mapNotNull { (it as? JsonObject)?.long("rpid") }
    if (root == 0L) {
        if (id in public.replies(oid, type = type, sort = 0, offset = "").ids()) return ReplyVisibility.Public
        try {
            thread(false, 1)
        } catch (_: ApiException) {
            return ReplyVisibility.Missing
        }
        return try {
            thread(true, 1)
            ReplyVisibility.Public
        } catch (error: ApiException) {
            if (error.code == 12022) ReplyVisibility.AuthorOnly
            else ReplyVisibility.Unavailable(error.code.toString() + error.message)
        }
    }
    for (guest in listOf(true, false)) {
        var page = 1
        val seen = mutableSetOf<List<Long>>()
        while (true) {
            val ids = try { thread(guest, page++).ids() } catch (_: ApiException) { break }
            if (ids.isEmpty() || !seen.add(ids)) break
            if (id in ids) return if (guest) ReplyVisibility.Public else ReplyVisibility.AuthorOnly
        }
    }
    return ReplyVisibility.Missing
}
