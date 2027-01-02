package com.example.piliplus.feature.player

import android.graphics.Bitmap
import android.graphics.Rect as AndroidRect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.geometry.Rect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

private const val MAX_CAPTURE_PIXELS = 16_777_216L
private const val CENTER_TOLERANCE_PX = 2f
private const val CAPTURE_TIMEOUT_MS = 1_000L

internal fun uniqueCenteredSurfaceIndex(surfaceBounds: List<Rect>, bounds: Rect): Int? {
    if (!bounds.left.isFinite() || !bounds.top.isFinite() || !bounds.right.isFinite() || !bounds.bottom.isFinite() || bounds.width <= 0 || bounds.height <= 0) return null
    val matches = surfaceBounds.indices.filter { index ->
        val surface = surfaceBounds[index]
        val centerX = (surface.left + surface.right) / 2
        val centerY = (surface.top + surface.bottom) / 2
        surface.width > 0 && surface.height > 0 &&
            surface.left >= bounds.left && surface.top >= bounds.top &&
            surface.right <= bounds.right && surface.bottom <= bounds.bottom &&
            kotlin.math.abs(centerX - (bounds.left + bounds.right) / 2) <= CENTER_TOLERANCE_PX &&
            kotlin.math.abs(centerY - (bounds.top + bounds.bottom) / 2) <= CENTER_TOLERANCE_PX
    }
    return matches.singleOrNull()
}

internal fun isSafeFrameSize(width: Int, height: Int): Boolean =
    width > 0 && height > 0 && width.toLong() * height <= MAX_CAPTURE_PIXELS

internal suspend fun captureVideoFrame(root: View, bounds: Rect): Bitmap? = withContext(Dispatchers.Main.immediate) {
    if (!root.isAttachedToWindow || !root.isShown) return@withContext null
    val surfaces = mutableListOf<SurfaceView>()
    fun collect(view: View) {
        val visibleRect = AndroidRect()
        if (view is SurfaceView && view.isAttachedToWindow && view.isShown && view.alpha > 0f &&
            view.getLocalVisibleRect(visibleRect) && visibleRect.contains(view.width / 2, view.height / 2) && view.holder.surface.isValid
        ) {
            surfaces += view
        }
        if (view is ViewGroup) for (index in 0 until view.childCount) collect(view.getChildAt(index))
    }
    collect(root)
    val locations = surfaces.map { surface ->
        IntArray(2).also(surface::getLocationInWindow).let { (x, y) -> Rect(x.toFloat(), y.toFloat(), (x + surface.width).toFloat(), (y + surface.height).toFloat()) }
    }
    val surface = surfaces.getOrNull(uniqueCenteredSurfaceIndex(locations, bounds) ?: return@withContext null) ?: return@withContext null
    if (!isSafeFrameSize(surface.width, surface.height)) return@withContext null
    val bitmap = try { Bitmap.createBitmap(surface.width, surface.height, Bitmap.Config.ARGB_8888) }
    catch (_: OutOfMemoryError) { return@withContext null }
    withTimeoutOrNull(CAPTURE_TIMEOUT_MS) {
        suspendCancellableCoroutine<Bitmap?> { continuation ->
            // PixelCopy may still be writing when the caller times out. Recycle in its callback.
            try {
                if (!continuation.isActive) bitmap.recycle()
                else PixelCopy.request(surface, bitmap, { result ->
                    if (result == PixelCopy.SUCCESS && root.isAttachedToWindow && root.isShown && surface.isAttachedToWindow && surface.isShown && continuation.isActive) {
                        continuation.resume(bitmap) { _, copiedBitmap, _ -> copiedBitmap?.recycle() }
                    } else {
                        bitmap.recycle()
                        if (continuation.isActive) continuation.resume(null)
                    }
                }, Handler(Looper.getMainLooper()))
            } catch (_: RuntimeException) {
                bitmap.recycle()
                if (continuation.isActive) continuation.resume(null)
            }
        }
    }
}
