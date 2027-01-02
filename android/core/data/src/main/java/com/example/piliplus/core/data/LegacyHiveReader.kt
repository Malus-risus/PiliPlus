package com.example.piliplus.core.data

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.CodingErrorAction
import java.util.zip.CRC32
import kotlin.math.floor
import kotlin.math.roundToInt

data class LegacyHiveIssue(val offset: Long, val reason: String, val box: String = "")

class LegacyHiveBox(val entries: Map<Any, Any?>, val issues: List<LegacyHiveIssue>) {
    override fun toString(): String = "LegacyHiveBox(entries=" + entries.size + ", issues=" + issues + ")"
}

/** Generated adapters retain unknown fields so a newer record does not lose data. */
data class LegacyHiveObject(val typeId: Int, val fields: Map<Int, Any?>) {
    override fun toString(): String = "LegacyHiveObject(typeId=" + typeId + ", fields=" + fields.keys + ")"
}

data class LegacyHiveDateTime(val epochMillis: Long, val isUtc: Boolean = false, val microseconds: Int = 0)
data class LegacyHiveDuration(val microseconds: Long)
data class LegacyHiveAccountType(val index: Int)
data class LegacyHiveRuleFilter(val words: List<String>, val regexes: List<String>, val userHashes: Set<String>)
data class LegacyHiveReferences(val box: String, val keys: List<Any>)

/**
 * Unencrypted Hive 2.x / Hive CE 2.25.0 frames from lib/utils/storage.dart.
 * Length and CRC are uint32 LE; CRC covers the length, key and value, excluding itself.
 * Hive's int and int-list payloads are float64 LE, not raw two's-complement int64.
 */
object LegacyHiveReader {
    const val MAX_BOX_BYTES = 32 * 1024 * 1024
    const val MAX_FRAME_BYTES = 4 * 1024 * 1024
    const val MAX_ENTRIES = 100_000
    const val MAX_DEPTH = 32

    fun read(bytes: ByteArray): LegacyHiveBox {
        if (bytes.size > MAX_BOX_BYTES) return failure("Box exceeds the import size limit")
        return read(ByteArrayInputStream(bytes))
    }

    /** Does not close the caller's stream, and never allocates an unchecked frame length. */
    fun read(input: InputStream): LegacyHiveBox {
        val entries = linkedMapOf<Any, Any?>()
        val issues = mutableListOf<LegacyHiveIssue>()
        val header = ByteArray(4)
        var offset = 0L
        var frames = 0
        while (true) {
            try {
                val count = input.readFully(header, 0, header.size)
                if (count == 0) break
                if (count != 4) {
                    issues += LegacyHiveIssue(offset, "Truncated frame length")
                    break
                }
                val length = uint32(header, 0)
                if (length < 8) {
                    issues += LegacyHiveIssue(offset, "Invalid frame length")
                    break
                }
                if (length > MAX_FRAME_BYTES || offset + length > MAX_BOX_BYTES) {
                    issues += LegacyHiveIssue(offset, "Frame or box exceeds the import size limit")
                    break
                }
                if (++frames > MAX_ENTRIES) {
                    issues += LegacyHiveIssue(offset, "Box contains too many frames")
                    break
                }
                val frame = ByteArray(length.toInt())
                header.copyInto(frame)
                if (input.readFully(frame, 4, frame.size - 4) != frame.size - 4) {
                    issues += LegacyHiveIssue(offset, "Truncated frame")
                    break
                }
                val expected = uint32(frame, frame.size - 4)
                val actual = CRC32().apply { update(frame, 0, frame.size - 4) }.value
                if (actual != expected) {
                    // Hive also stops here: scanning arbitrary payload bytes can invent records.
                    issues += LegacyHiveIssue(offset, "CRC32 mismatch (or an encrypted box)")
                    break
                }
                try {
                    val reader = ValueReader(frame, 4, frame.size - 4)
                    val key = reader.key()
                    if (reader.remaining == 0) entries.remove(key)
                    else entries[key] = reader.value(0)
                    // Hive readFrame deliberately skips any trailing adapter bytes.
                } catch (error: IllegalArgumentException) {
                    issues += LegacyHiveIssue(offset, error.message ?: "Invalid frame value")
                }
                offset += length
            } catch (_: IOException) {
                issues += LegacyHiveIssue(offset, "Unable to read box")
                break
            }
        }
        return LegacyHiveBox(entries.toMap(), issues.toList())
    }

    private fun failure(reason: String) = LegacyHiveBox(emptyMap(), listOf(LegacyHiveIssue(0, reason)))

    private fun uint32(bytes: ByteArray, offset: Int): Long =
        ByteBuffer.wrap(bytes, offset, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xffffffffL

    private fun InputStream.readFully(buffer: ByteArray, start: Int, length: Int): Int {
        var count = 0
        while (count < length) {
            val read = read(buffer, start + count, length - count)
            if (read < 0) break
            if (read == 0) {
                val next = read()
                if (next < 0) break
                buffer[start + count++] = next.toByte()
            } else count += read
        }
        return count
    }

    private class ValueReader(private val bytes: ByteArray, private var offset: Int, private val limit: Int) {
        private var values = 0
        val remaining: Int get() = limit - offset

        private fun requireBytes(count: Int) {
            require(count >= 0 && count <= remaining) { "Value exceeds its frame boundary" }
        }

        private fun byte(): Int {
            requireBytes(1)
            return bytes[offset++].toInt() and 0xff
        }

        private fun word(): Int = byte() or (byte() shl 8)

        private fun unsignedInt(): Long {
            requireBytes(4)
            return uint32(bytes, offset).also { offset += 4 }
        }

        private fun count(minimumBytes: Int): Int {
            val count = unsignedInt()
            require(count <= MAX_ENTRIES && count * minimumBytes <= remaining.toLong()) {
                "Invalid or oversized collection"
            }
            return count.toInt()
        }

        private fun consume(count: Int = 1) {
            require(count <= MAX_ENTRIES - values) { "Frame contains too many values" }
            values += count
        }

        private fun string(length: Int): String {
            requireBytes(length)
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            return try {
                decoder.decode(ByteBuffer.wrap(bytes, offset, length)).toString().also { offset += length }
            } catch (_: java.nio.charset.CharacterCodingException) {
                throw IllegalArgumentException("Invalid UTF-8 string")
            }
        }

        private fun string(): String {
            val length = unsignedInt()
            require(length <= remaining) { "String exceeds its frame boundary" }
            return string(length.toInt())
        }

        private fun double(): Double {
            requireBytes(8)
            val number = ByteBuffer.wrap(bytes, offset, 8).order(ByteOrder.LITTLE_ENDIAN).double
            offset += 8
            require(number.isFinite()) { "Non-finite number" }
            return number
        }

        private fun integer(number: Double = double()): Long {
            require(number >= Long.MIN_VALUE.toDouble() && number < -Long.MIN_VALUE.toDouble()) {
                "Integer is outside int64 range"
            }
            return number.toLong()
        }

        private fun bool(): Boolean = byte() > 0

        fun key(): Any = when (byte()) {
            0 -> unsignedInt()
            1 -> string(byte())
            else -> throw IllegalArgumentException("Unsupported frame key type")
        }

        fun value(depth: Int): Any? {
            require(depth <= MAX_DEPTH) { "Value nesting exceeds the import limit" }
            consume()
            val first = byte()
            val type = if (first == 21) word() else first
            return when (type) {
                0 -> null
                1 -> integer()
                2 -> double()
                3 -> bool()
                4 -> string()
                5 -> {
                    val length = count(1)
                    consume(length)
                    bytes.copyOfRange(offset, offset + length).also { offset += length }
                }
                6 -> intList()
                7 -> doubleList()
                8 -> {
                    val length = count(1)
                    consume(length)
                    List(length) { bool() }
                }
                9 -> stringList()
                10 -> list(depth)
                11 -> map(depth)
                12 -> {
                    val length = count(2)
                    consume(length)
                    val box = string(byte())
                    LegacyHiveReferences(box, List(length) { key() })
                }
                13 -> intList().toSet()
                14 -> doubleList().toSet()
                15 -> stringList().toSet()
                16 -> LegacyHiveDateTime(integer())
                17 -> {
                    val number = string(byte())
                    require(Regex("-?[0-9]+").matches(number)) { "Invalid BigInt" }
                    BigInteger(number)
                }
                18 -> dateTime()
                19 -> list(depth).toSet()
                20 -> {
                    val value = double()
                    val millis = integer(value)
                    try {
                        LegacyHiveDuration(Math.addExact(Math.multiplyExact(millis, 1_000L), ((value - millis) * 1_000).roundToInt().toLong()))
                    } catch (_: ArithmeticException) {
                        throw IllegalArgumentException("Duration is outside int64 range")
                    }
                }
                // External adapter IDs have Hive's 32 reserved IDs added on disk.
                35, 36, 37, 41 -> {
                    val length = byte()
                    val fields = linkedMapOf<Int, Any?>()
                    repeat(length) { fields[byte()] = value(depth + 1) }
                    LegacyHiveObject(type - 32, fields.toMap())
                }
                40 -> map(depth) // BiliCookieJarAdapter writes an untagged map.
                42 -> LegacyHiveAccountType(byte().takeIf { it in 0..3 } ?: 0)
                43 -> intList().toSet() // SetIntAdapter writes an untagged int list.
                44 -> LegacyHiveRuleFilter(stringList(), stringList(), stringList().toSet())
                else -> throw IllegalArgumentException("Unsupported Hive adapter/type ID: " + type)
            }
        }

        private fun intList(): List<Long> {
            val length = count(8)
            consume(length)
            return List(length) { integer() }
        }

        private fun doubleList(): List<Double> {
            val length = count(8)
            consume(length)
            return List(length) { double() }
        }

        private fun stringList(): List<String> {
            val length = count(4)
            consume(length)
            return List(length) { string() }
        }

        private fun list(depth: Int): List<Any?> = List(count(1)) { value(depth + 1) }

        private fun map(depth: Int): Map<Any?, Any?> {
            val length = count(2)
            val result = linkedMapOf<Any?, Any?>()
            repeat(length) { result[value(depth + 1)] = value(depth + 1) }
            return result.toMap()
        }

        private fun dateTime(): LegacyHiveDateTime {
            val value = double()
            val utc = bool()
            var millis = integer(floor(value))
            var micros = ((value - floor(value)) * 1_000).roundToInt()
            if (micros == 1_000) {
                require(millis < Long.MAX_VALUE) { "DateTime is outside int64 range" }
                millis++
                micros = 0
            }
            require(millis in -8_640_000_000_000_000L..8_640_000_000_000_000L) { "Invalid DateTime" }
            return LegacyHiveDateTime(millis, utc, micros)
        }
    }
}
