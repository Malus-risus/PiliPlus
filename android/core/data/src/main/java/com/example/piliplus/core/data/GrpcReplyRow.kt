package com.example.piliplus.core.data

import com.example.piliplus.core.network.obj
import kotlinx.serialization.json.*

/** Add REST aliases without converting JsonFormat's string-encoded int64s. */
internal fun grpcReplyRow(row: JsonObject, upMid: Long): JsonObject = row.extend {
    optional("rpid", row["id"])
    optional("rpid_str", row["id"])
    optional("root_str", row["root"])
    optional("parent_str", row["parent"])
    optional("dialog_str", row["dialog"])
    optional("rcount", row["count"])

    val old = row.obj("member")
    val member = row.obj("memberV2")
    val mid = row["mid"] ?: member.obj("basic")["mid"] ?: old["mid"]
    optional("mid", mid)
    optional("member", replyMember(old, member, mid, upMid))
    (row["parentReplyMember"] as? JsonObject)?.let { parent ->
        put("parent_reply_member", parent.extend { optional("uname", parent["name"]) })
    }
    (row["replyControl"] as? JsonObject)?.let { control ->
        optional("action", control["action"])
        put("reply_control", control.extend {
            optional("up_like", control["upLike"])
            optional("up_reply", control["upReply"])
            optional("is_up_top", control["isUpTop"])
            optional("is_note", control["isNote"])
            optional("is_note_v2", control["isNoteV2"])
            optional("time_desc", control["timeDesc"])
            (control["voteOption"] as? JsonObject)?.let { vote ->
                put("vote_option", vote.extend { optional("label_kind", vote["labelKind"]) })
            }
        })
        (control["cardLabels"] as? JsonArray)?.let { labels ->
            put("card_label", JsonArray(labels.map { label ->
                label.jsonObject.extend { optional("text_content", label.jsonObject["textContent"]) }
            }))
        }
    }
    (row["content"] as? JsonObject)?.let { put("content", replyContent(it, upMid)) }
    (row["replies"] as? JsonArray)?.let { replies ->
        put("replies", JsonArray(replies.map { grpcReplyRow(it.jsonObject, upMid) }))
    }
}

private fun replyMember(old: JsonObject, member: JsonObject, mid: JsonElement?, upMid: Long): JsonObject = old.extend {
    val basic = member.obj("basic")
    optional("mid", old["mid"] ?: mid)
    optional("uname", basic["name"] ?: old["name"])
    optional("avatar", basic["face"] ?: old["face"])
    if (upMid > 0 && (mid as? JsonPrimitive)?.longOrNull == upMid) put("is_up", true)
    optional("is_senior_member", member.obj("senior")["isSeniorMember"] ?: old["isSeniorMember"])
    (basic["level"] ?: old["level"])?.let { put("level_info", buildJsonObject { put("current_level", it) }) }
    (member.obj("official")["verifyType"] ?: old["officialVerifyType"])?.let {
        put("official_verify", buildJsonObject { put("type", it) })
    }
    val vip = member.obj("vip")
    optional("vip", buildJsonObject {
        optional("vipStatus", vip["status"] ?: old["vipStatus"])
        optional("vipType", vip["type"] ?: old["vipType"])
    })
    val medal = member.obj("medal")
    optional("fans_detail", buildJsonObject {
        optional("medal_name", medal["name"] ?: old["fansMedalName"])
        optional("level", medal["level"] ?: old["fansMedalLevel"])
        optional("medal_color_start", medal["colorStart"] ?: old["fansMedalColor"])
        optional("medal_color_name", medal["colorName"] ?: old["fansMedalColorName"])
    })
    val garb = member.obj("garb")
    (garb["pendantImage"] ?: old["garbPendantImage"])?.let {
        put("pendant", buildJsonObject { put("image", it) })
    }
    val card = buildJsonObject {
        optional("image", garb["cardImage"] ?: old["garbCardImage"])
        optional("fan", buildJsonObject {
            val number = garb["cardNumber"] ?: old["garbCardNumber"]
            if (number != null) put("is_fan", true)
            optional("num_str", number)
            optional("name", garb["fanNumPrefix"])
            optional("color", garb["cardFanColor"] ?: old["garbCardFanColor"])
        })
    }
    if (card.isNotEmpty()) put("user_sailing", buildJsonObject { put("cardbg", card) })
}

private fun replyContent(content: JsonObject, upMid: Long): JsonObject = content.extend {
    optional("at_name_to_mid", content["atNameToMid"])
    optional("topics_uri", content["topics"])
    (content["members"] as? JsonObject)?.let { members ->
        // ReplyTree looks up missing parents by the original map key, then by mid.
        put("members", JsonObject(members.mapValues { (_, value) ->
            replyMember(value.jsonObject, JsonObject(emptyMap()), value.jsonObject["mid"], upMid)
        }))
    }
    (content["pictures"] as? JsonArray)?.let { pictures ->
        put("pictures", JsonArray(pictures.map { value ->
            val picture = value.jsonObject
            picture.extend {
                optional("img_src", picture["imgSrc"])
                optional("img_width", picture["imgWidth"])
                optional("img_height", picture["imgHeight"])
                optional("img_size", picture["imgSize"])
            }
        }))
    }
    (content["emotes"] as? JsonObject)?.let { emotes ->
        put("emote", JsonObject(emotes.mapValues { (_, value) ->
            value.jsonObject.extend {
                value.jsonObject["size"]?.let { put("meta", buildJsonObject { put("size", it) }) }
            }
        }))
    }
    (content["urls"] as? JsonObject)?.let { urls ->
        put("jump_url", JsonObject(urls.mapValues { (_, value) ->
            val link = value.jsonObject
            link.extend {
                optional("prefix_icon", link["prefixIcon"])
                optional("app_url_schema", link["appUrlSchema"])
                optional("click_report", link["clickReport"])
                (link["extra"] as? JsonObject)?.let { extra ->
                    put("extra", extra.extend {
                        optional("is_word_search", extra["isWordSearch"])
                        optional("goods_cm_control", extra["goodsCmControl"])
                        optional("goods_item_id", extra["goodsItemId"])
                        optional("goods_prefetched_cache", extra["goodsPrefetchedCache"])
                    })
                }
            }
        }))
    }
}

private inline fun JsonObject.extend(block: JsonObjectBuilder.() -> Unit) = buildJsonObject {
    this@extend.forEach { (key, value) -> put(key, value) }
    block()
}

private fun JsonObjectBuilder.optional(key: String, value: JsonElement?) {
    if (value != null && (value !is JsonObject || value.isNotEmpty())) put(key, value)
}
