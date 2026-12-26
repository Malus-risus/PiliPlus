package com.example.piliplus.core.data

import com.google.protobuf.AnyProto
import com.google.protobuf.DescriptorProtos.FileDescriptorSet
import com.google.protobuf.Descriptors.FileDescriptor
import com.google.protobuf.DynamicMessage
import com.google.protobuf.util.JsonFormat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

/** ReplyInfo and its referenced types from the Flutter 72422c23 gRPC descriptors. */
internal object SavedReplyCodec {
    private val schema by lazy {
        val files = mutableMapOf("google/protobuf/any.proto" to AnyProto.getDescriptor())
        val stream = checkNotNull(javaClass.getResourceAsStream("/piliplus/reply.desc"))
        val descriptors = stream.use { FileDescriptorSet.parseFrom(it) }
        for (file in descriptors.fileList) {
            val dependencies = file.dependencyList.map { files.getValue(it) }.toTypedArray()
            files[file.name] = FileDescriptor.buildFrom(file, dependencies)
        }
        checkNotNull(files.getValue("bilibili/main/community/reply/v1.proto").findMessageTypeByName("ReplyInfo"))
    }

    fun fromPostedReply(reply: JsonObject): SavedReply {
        val member = reply.getValue("member").jsonObject
        val content = reply.getValue("content").jsonObject
        val converted = buildJsonObject {
            reply.forEach { (key, value) ->
                if (key !in setOf("trackInfo", "track_info", "unknownFields")) put(key, value)
            }
            put("id", reply["rpid"] ?: reply.getValue("rpid_str"))
            put("member", buildJsonObject {
                member.forEach { (key, value) -> put(key, value) }
                member["uname"]?.let { put("name", it) }
                member["avatar"]?.let { put("face", it) }
                (member["level_info"] as? JsonObject)?.get("current_level")?.let { put("level", it) }
                (member["vip"] as? JsonObject)?.let { vip ->
                    vip["vipStatus"]?.let { put("vipStatus", it) }
                    vip["vipType"]?.let { put("vipType", it) }
                }
                (member["official_verify"] as? JsonObject)?.get("type")?.let { put("officialVerifyType", it) }
            })
            put("content", buildJsonObject {
                content.forEach { (key, value) -> if (key != "members" && key != "emote") put(key, value) }
                (content["emote"] as? JsonObject)?.let { emotes ->
                    put("emotes", JsonObject(emotes.mapValues { (_, value) ->
                        val emote = value.jsonObject
                        val size = (emote["meta"] as? JsonObject)?.get("size")
                        if (size == null) emote else JsonObject(emote + ("size" to size))
                    }))
                }
            })
        }
        return encode(converted, fromServer = true)
    }

    fun records(values: JsonArray): List<SavedReply> {
        // Validate the complete batch before Room writes any records.
        val records = linkedMapOf<String, SavedReply>()
        for (value in values) {
            val row = encode(value.jsonObject)
            records[row.storageKey] = row
        }
        return records.values.toList()
    }

    fun encode(value: JsonObject, fromServer: Boolean = false): SavedReply {
        val id = requireNotNull((value["id"] as? JsonPrimitive)?.longOrNull).also { require(it > 0) }
        val builder = DynamicMessage.newBuilder(schema)
        val parser = JsonFormat.parser()
        (if (fromServer) parser.ignoringUnknownFields() else parser).merge(value.toString(), builder)
        val bytes = builder.build().toByteArray()
        return SavedReply(id.toString(), bytes, replyCreationTime(bytes))
    }

    fun decode(record: SavedReply): JsonObject = decodeReply(record.proto)

    fun decodeReply(bytes: ByteArray): JsonObject {
        val message = DynamicMessage.parseFrom(schema, bytes)
        return Json.parseToJsonElement(JsonFormat.printer().omittingInsignificantWhitespace().print(message)).jsonObject
    }
}
