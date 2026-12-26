package com.example.piliplus.feature.account

import android.content.ContentResolver
import android.content.ContentValues
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.ui.graphics.asImageBitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal suspend fun loginQr(ticket: QrTicket): LoginQr = withContext(Dispatchers.Default) {
    // The RepaintBoundary is 200dp at 3x, including 8dp of white padding.
    val matrix = QRCodeWriter().encode(ticket.url, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 0))
    val pixels = IntArray(600 * 600) { index ->
        val x = index % 600 - 24
        val y = index / 600 - 24
        if (x in 0..551 && y in 0..551 && matrix[x * matrix.width / 552, y * matrix.height / 552]) {
            0xff212121.toInt()
        } else android.graphics.Color.WHITE
    }
    val suffix = Integer.toHexString(ticket.authCode.hashCode())
    LoginQr(ticket.url, Bitmap.createBitmap(pixels, 600, 600, Bitmap.Config.ARGB_8888), "PiliPlus_loginQRCode_$suffix.png")
}

internal class LoginQr(val url: String, private val bitmap: Bitmap, private val name: String) {
    val image = bitmap.asImageBitmap()

    suspend fun png(): ByteArray = withContext(Dispatchers.Default) {
        ByteArrayOutputStream().use {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            it.toByteArray()
        }
    }

    @Suppress("DEPRECATION")
    suspend fun save(resolver: ContentResolver, bytes: ByteArray) = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/PiliPlus")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            } else {
                val folder = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "PiliPlus")
                check(folder.isDirectory || folder.mkdirs())
                val target = generateSequence(0) { it + 1 }.map { index ->
                    File(folder, if (index == 0) name else "${name.removeSuffix(".png")} ($index).png")
                }.first { !it.exists() }
                put(MediaStore.Images.Media.DATA, target.absolutePath)
            }
        }
        val uri = checkNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
        try {
            checkNotNull(resolver.openOutputStream(uri)).use { it.write(bytes) }
            if (Build.VERSION.SDK_INT >= 29) {
                val published = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                check(resolver.update(uri, published, null, null) == 1)
            }
        } catch (error: Exception) {
            resolver.delete(uri, null, null)
            throw error
        }
    }
}
