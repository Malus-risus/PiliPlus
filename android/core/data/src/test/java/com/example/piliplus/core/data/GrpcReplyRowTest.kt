package com.example.piliplus.core.data

import com.example.piliplus.core.network.array
import com.example.piliplus.core.network.boolean
import com.example.piliplus.core.network.long
import com.example.piliplus.core.network.obj
import com.example.piliplus.core.network.string
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GrpcReplyRowTest {
    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject
    private fun decoded(text: String) = SavedReplyCodec.decode(SavedReplyCodec.encode(json(text)))

    @Test fun preservesInt64sAndMapsAuthorControlsAndParent() {
        val source = decoded("""{
            "id":"9223372036854775807","oid":"9007199254740999","mid":"9007199254740993",
            "root":"9007199254740994","parent":"9007199254740995","dialog":"9007199254740996",
            "like":"9007199254740997","count":"321","ctime":"1700000000","trackInfo":"keep",
            "member":{"name":"旧名","sex":"保留"},
            "memberV2":{"basic":{"name":"作者","face":"avatar","level":"6"},"senior":{"isSeniorMember":1},
                "official":{"verifyType":"1"},"vip":{"status":"1","type":"2"},
                "medal":{"name":"勋章","level":"12","colorStart":"123","colorName":"456"},
                "garb":{"pendantImage":"frame","cardImage":"card","fanNumPrefix":"粉丝",
                    "cardNumber":"0007","cardFanColor":"#112233"}},
            "replyControl":{"action":"1","location":"上海","isUpTop":true,"isNote":true,"isNoteV2":true,
                "voteOption":{"labelKind":"RED","desc":"选项"},"cardLabels":[{"textContent":"热评"}]},
            "parentReplyMember":{"mid":"9007199254740998","name":"曾用名"},
            "content":{"members":{"新名":{"mid":"9007199254740998","name":"新名","face":"parent"}}}
        }""")
        val row = grpcReplyRow(source, 9007199254740993L)
        assertEquals(Long.MAX_VALUE.toString(), row.string("rpid_str"))
        assertEquals(source["id"], row["rpid"])
        for (key in listOf("root", "parent", "dialog")) assertEquals(source[key], row["${key}_str"])
        for (key in listOf("oid", "like", "ctime", "trackInfo", "memberV2", "replyControl", "parentReplyMember")) {
            assertEquals(source[key], row[key])
        }
        assertEquals(321L, row.long("rcount"))
        val member = row.obj("member")
        assertEquals("旧名", member.string("name"))
        assertEquals("作者", member.string("uname"))
        assertEquals("avatar", member.string("avatar"))
        assertEquals(9007199254740993L, member.long("mid"))
        assertTrue(member.boolean("is_up"))
        assertFalse(grpcReplyRow(source, 9007199254740992L).obj("member").boolean("is_up"))
        assertTrue(member.boolean("is_senior_member"))
        assertEquals(6L, member.obj("level_info").long("current_level"))
        assertEquals(1L, member.obj("official_verify").long("type"))
        assertEquals(2L, member.obj("vip").long("vipType"))
        assertEquals(123L, member.obj("fans_detail").long("medal_color_start"))
        assertEquals("frame", member.obj("pendant").string("image"))
        val card = member.obj("user_sailing").obj("cardbg")
        assertEquals("card", card.string("image"))
        assertTrue(card.obj("fan").boolean("is_fan"))
        assertEquals("0007", card.obj("fan").string("num_str"))
        assertEquals(1L, row.long("action"))
        val control = row.obj("reply_control")
        assertEquals("上海", control.string("location"))
        assertTrue(control.boolean("is_up_top") && control.boolean("is_note") && control.boolean("is_note_v2"))
        assertEquals("RED", control.obj("vote_option").string("label_kind"))
        assertEquals("热评", row.array("card_label").single().jsonObject.string("text_content"))
        val parent = row.obj("parent_reply_member")
        assertEquals("曾用名", parent.string("uname"))
        val renamed = row.obj("content").obj("members").obj("新名")
        assertEquals(9007199254740998L, parent.long("mid"))
        assertEquals(parent["mid"], renamed["mid"])
        assertEquals("parent", renamed.string("avatar"))
    }

    @Test fun picturesEmotesAndLinksKeepOriginalMetadata() {
        val source = decoded("""{"id":"11","content":{
            "message":"@甲 [笑] #话题# 商品","atNameToMid":{"甲":"9007199254740993"},
            "pictures":[{"imgSrc":"a.jpg","imgWidth":640.5,"imgHeight":480},{"imgSrc":"b.jpg"}],
            "emotes":{"[笑]":{"size":"2","webpUrl":"smile.webp","jumpUrl":"link"}},
            "topics":{"话题":{"link":"topic"}},"urls":{"商品":{"prefixIcon":"icon","appUrlSchema":"app",
                "clickReport":"report","extra":{"isWordSearch":true,"goodsItemId":"9007199254740995"}}}
        }}""")
        val row = grpcReplyRow(source, 0)
        val content = row.obj("content")
        val pictures = content.array("pictures").map { it.jsonObject }
        assertEquals(listOf("a.jpg", "b.jpg"), pictures.map { it.string("img_src") })
        assertEquals("640.5", pictures.first().string("img_width"))
        assertEquals(pictures.first()["imgHeight"], pictures.first()["img_height"])
        assertFalse("img_width" in pictures.last())
        for (key in listOf("message", "atNameToMid", "emotes", "topics", "urls")) {
            assertEquals(source.obj("content")[key], content[key])
        }
        assertEquals(9007199254740993L, content.obj("at_name_to_mid").long("甲"))
        val emote = content.obj("emote").obj("[笑]")
        assertEquals(2L, emote.obj("meta").long("size"))
        assertEquals("smile.webp", emote.string("webpUrl"))
        val link = content.obj("jump_url").obj("商品")
        assertEquals("icon", link.string("prefix_icon"))
        assertEquals("app", link.string("app_url_schema"))
        assertEquals("report", link.string("click_report"))
        assertTrue(link.obj("extra").boolean("is_word_search"))
        assertEquals(9007199254740995L, link.obj("extra").long("goods_item_id"))
        assertTrue(ReplyFilter(AppPreferences(setting = json("""{"antiGoodsReply":true}"""))).blocked(row))
    }

    @Test fun missingFieldsStayAbsentAndLegacyMemberStillWorks() {
        val bare = grpcReplyRow(decoded("""{"id":"1"}"""), 0)
        assertEquals(json("""{"id":"1","rpid":"1","rpid_str":"1"}"""), bare)
        val row = grpcReplyRow(decoded("""{"id":"2","replyControl":{"action":"2"},
            "member":{"mid":"7","name":"甲","face":"a","level":"4","vipStatus":"1","vipType":"2",
                "fansMedalName":"牌","garbPendantImage":"frame","garbCardImage":"card"}}"""), 7)
        val member = row.obj("member")
        assertEquals(7L, row.long("mid"))
        assertTrue(member.boolean("is_up"))
        assertEquals("甲", member.string("uname"))
        assertEquals("a", member.string("avatar"))
        assertEquals(4L, member.obj("level_info").long("current_level"))
        assertEquals(1L, member.obj("vip").long("vipStatus"))
        assertEquals("牌", member.obj("fans_detail").string("medal_name"))
        assertFalse("official_verify" in member)
        assertFalse("fan" in member.obj("user_sailing").obj("cardbg"))
        assertEquals(2L, row.long("action"))
    }

    @Test fun nestedRowsUseTheSameUpMidAndFilterWithoutChangingTheSource() {
        val source = decoded("""{"id":"1","replies":[
            {"id":"2","memberV2":{"basic":{"mid":"9007199254740993"}}},
            {"id":"3","content":{"message":"@甲","atNameToMid":{"甲":"7"}}},
            {"id":"4","content":{"message":"@甲","atNameToMid":{"甲":"7"},"pictures":[{"imgSrc":"a"}]},
                "replies":[{"id":"5","mid":"7","memberV2":{"basic":{"name":"作者"}}}]},
            {"id":"6","content":{"message":"@甲","atNameToMid":{"甲":"7"},"emotes":{"[笑]":{"url":"a"}}}}
        ]}""")
        val row = grpcReplyRow(source, 7)
        val filter = ReplyFilter(AppPreferences(setting = json("""{"blackMids":[9007199254740993],
            "blockAtOnlyReply":true,"blockReplyAtCount":2}""")))
        val kept = requireNotNull(filter.visible(row)).array("replies")
        assertEquals(listOf("4", "6"), kept.map { it.jsonObject.string("rpid_str") })
        val nested = kept.first().jsonObject.array("replies").single().jsonObject
        assertEquals("5", nested.string("rpid_str"))
        assertTrue(nested.obj("member").boolean("is_up"))
        assertEquals(4, row.array("replies").size)
        assertFalse("rpid" in source.array("replies").first().jsonObject)
    }
}
