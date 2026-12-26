package com.example.piliplus.core.data

import com.google.protobuf.ByteString
import com.google.protobuf.CodedOutputStream
import com.google.protobuf.UnknownFieldSet
import java.io.ByteArrayOutputStream

internal data class ReplyEnvelope(
    val rows: List<ByteArray>,
    val root: ByteArray?,
    val pinned: ByteArray?,
    val count: Long?,
    val upMid: Long,
    val end: Boolean,
    val offset: String,
    val foldText: String?,
    val fold: ByteArray?,
    val title: String?,
    val inputDisabled: Boolean,
    val hint: String?,
)

internal object ReplyWire {
    fun request(
        method: String, oid: Long, type: Int, root: Long, target: Long, sort: Int,
        offset: String?, fold: ByteArray?,
    ): ByteArray {
        val bytes = ByteArrayOutputStream()
        val output = CodedOutputStream.newInstance(bytes)
        output.writeInt64(1, oid)
        output.writeInt64(2, type.toLong())
        fun pagination(field: Int) {
            if (offset != null) output.writeByteArray(field, grpcProto(2 to offset))
        }
        when (method) {
            "MainList" -> {
                require(sort in 0..1)
                if (target != 0L) output.writeInt64(6, target)
                output.writeEnum(9, sort + 2)
                pagination(10)
            }
            "DetailList" -> {
                require(sort in 0..1)
                output.writeInt64(3, root)
                output.writeInt64(4, target)
                output.writeEnum(6, 0) // DetailListScene.REPLY
                output.writeEnum(7, sort + 2)
                pagination(8)
            }
            "DialogList" -> {
                output.writeInt64(3, root)
                output.writeInt64(4, target)
                pagination(6)
            }
            "FoldList" -> {
                val token = requireNotNull(fold)
                UnknownFieldSet.parseFrom(token).validatePagination()
                output.writeByteArray(4, token)
            }
            else -> throw IllegalArgumentException("Unknown reply method: $method")
        }
        output.flush()
        return bytes.toByteArray()
    }

    fun parse(method: String, data: ByteArray): ReplyEnvelope {
        val pageField = when (method) {
            "MainList" -> 20
            "DetailList" -> 8
            "DialogList" -> 5
            "FoldList" -> 2
            else -> throw IllegalArgumentException("Unknown reply method: $method")
        }
        val response = UnknownFieldSet.parseFrom(data)
        val subject = response.message(when (method) {
            "MainList" -> 3
            "FoldList" -> 4
            else -> 2
        })
        val root = if (method == "DetailList") response.message(3) else null
        val rows = when (method) {
            "MainList" -> response.blobs(2)
            "DialogList" -> response.blobs(3)
            "FoldList" -> response.blobs(1)
            else -> root?.blobs(1).orEmpty()
        }
        val cards = when (method) {
            "MainList" -> response.blobs(27)
            "DetailList" -> response.blobs(11)
            else -> emptyList()
        }
        val card = cards.asSequence().map { UnknownFieldSet.parseFrom(it) }.firstOrNull { it.number(1) == 2L }
        val fold = card?.message(5)
        val token = fold?.blob(2)
        if (token != null) UnknownFieldSet.parseFrom(token).validatePagination()
        val page = response.message(pageField)
        page?.text(2)
        page?.text(3)
        val folded = method == "FoldList"
        return ReplyEnvelope(
            rows = rows.map { it.toByteArray() },
            root = root?.toBuilder()?.clearField(1)?.build()?.toByteArray(),
            pinned = if (method == "MainList") response.blob(4)?.toByteArray() else null,
            count = when (method) {
                "MainList" -> subject?.number(16)
                "DetailList" -> root?.number(11)
                else -> null
            },
            upMid = subject?.number(1) ?: 0L,
            end = folded || (response.message(1)?.number(4) ?: 0L) != 0L,
            offset = page?.text(1).orEmpty(),
            foldText = fold?.text(1),
            fold = token?.toByteArray(),
            title = if (folded) response.text(3) else subject?.text(17),
            inputDisabled = (subject?.number(13) ?: 0L) != 0L,
            hint = subject?.text(14),
        )
    }

    private fun UnknownFieldSet.validatePagination() {
        val size = number(1)
        require(size == null || size in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong())
        text(2)
        number(3)
    }

    private fun UnknownFieldSet.checkedField(index: Int): UnknownFieldSet.Field = getField(index).also {
        require(it.fixed32List.isEmpty() && it.fixed64List.isEmpty() && it.groupList.isEmpty())
    }

    private fun UnknownFieldSet.number(index: Int): Long? {
        val field = checkedField(index)
        require(field.lengthDelimitedList.isEmpty())
        return field.varintList.lastOrNull()
    }

    private fun UnknownFieldSet.blobs(index: Int): List<ByteString> {
        val field = checkedField(index)
        require(field.varintList.isEmpty())
        return field.lengthDelimitedList
    }

    private fun UnknownFieldSet.blob(index: Int): ByteString? = blobs(index).lastOrNull()

    private fun UnknownFieldSet.message(index: Int): UnknownFieldSet? =
        blob(index)?.let { UnknownFieldSet.parseFrom(it) }

    private fun UnknownFieldSet.text(index: Int): String? = blob(index)?.let {
        require(it.isValidUtf8())
        it.toStringUtf8()
    }
}
