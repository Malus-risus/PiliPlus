package com.example.piliplus.feature.player

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.verify.domain.DomainVerificationManager
import android.content.pm.verify.domain.DomainVerificationUserState
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.roundToLong

internal fun Context.copyPlayerText(value: String) {
    getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(null, value))
}

internal fun Context.sharePlayerText(value: String) {
    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, value), null))
}

internal fun Context.openPlayerExternalUrl(url: String): String? = try {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    val verified = if (Build.VERSION.SDK_INT >= 31) {
        val state = runCatching {
            getSystemService(DomainVerificationManager::class.java)
                ?.getDomainVerificationUserState(packageName)?.hostToStateMap?.get("*.bilibili.com")
        }.getOrNull()
        state == DomainVerificationUserState.DOMAIN_STATE_VERIFIED || state == DomainVerificationUserState.DOMAIN_STATE_SELECTED
    } else false
    if (!verified) {
        startActivity(intent)
        null
    } else {
        val external = packageManager.queryIntentActivities(intent, 0).mapNotNull { result ->
            val info = result.activityInfo
            if (info.packageName == packageName) null else Intent(intent).setComponent(ComponentName(info.packageName, info.name))
        }
        when (external.size) {
            0 -> "package not found"
            1 -> { startActivity(external.single()); null }
            else -> {
                startActivity(Intent.createChooser(external.first(), null)
                    .putExtra(Intent.EXTRA_INITIAL_INTENTS, external.drop(1).toTypedArray())
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                null
            }
        }
    }
} catch (exception: Exception) {
    exception.toString()
}

internal fun mediaCount(count: Long): String {
    if (count < 10000) return count.toString()
    val divisor = if (count >= 100000000) 100000000 else 10000
    val scaled = (count * 10.0 / divisor).roundToLong() / 10.0
    return scaled.toString().removeSuffix(".0") + if (divisor == 10000) "万" else "亿"
}

internal fun mediaDate(timestamp: Long, now: ZonedDateTime = ZonedDateTime.now()): String {
    if (timestamp <= 0) return ""
    val date = Instant.ofEpochSecond(timestamp.coerceAtMost(253402300799)).atZone(now.zone)
    val minutes = ChronoUnit.MINUTES.between(date, now)
    val days = ChronoUnit.DAYS.between(date.toLocalDate(), now.toLocalDate())
    return when {
        minutes < 1 -> "刚刚"
        minutes < 60 -> "${minutes}分钟前"
        minutes < 1440 -> "${minutes / 60}小时前"
        days == 1L -> "昨天 " + date.format(DateTimeFormatter.ofPattern("HH:mm"))
        days < 4 -> "${days}天前"
        else -> date.format(DateTimeFormatter.ofPattern(if (date.year == now.year) "MM-dd" else "yyyy-MM-dd HH:mm"))
    }
}

@Composable
internal fun PlayerArtwork(url: String, onClose: () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val gestures = rememberTransformableState { zoom, pan, _ ->
        scale = (scale * zoom).coerceIn(1f, 6f)
        offset = if (scale == 1f) Offset.Zero else offset + pan
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        AsyncImage(https(url), "封面", Modifier.fillMaxSize().background(Color.Black).clickable(onClick = onClose)
            .transformable(gestures).graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            })
    }
}
