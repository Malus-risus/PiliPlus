package com.example.piliplus.core.data

import java.io.ByteArrayOutputStream
import java.io.InputStream

/** Bounds the file before allocating its complete JSON text. The caller owns the stream. */
object JsonBackup {
    const val MAX_BYTES = 4 * 1024 * 1024

    fun readText(input: InputStream, maxBytes: Int = MAX_BYTES): String {
        require(maxBytes in 1..MAX_BYTES)
        val output = ByteArrayOutputStream(minOf(DEFAULT_BUFFER_SIZE, maxBytes))
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = input.read(buffer, 0, minOf(buffer.size, maxBytes - output.size() + 1))
            if (count < 0) break
            require(output.size() + count <= maxBytes) { "备份文件超过大小限制" }
            output.write(buffer, 0, count)
        }
        return output.toString(Charsets.UTF_8.name()).removePrefix("\uFEFF")
    }
}
