package com.example.piliplus.core.designsystem

import androidx.activity.OnBackPressedCallback
import androidx.annotation.MainThread
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlin.math.roundToInt

internal const val FeedbackFadeMillis = 200
private const val ToastDisplayMillis = 2_000L

/** Transient feedback belongs to the Activity composition, outside routes and dialogs. */
@Stable
class RootFeedbackState internal constructor(private val scope: CoroutineScope) {
    internal var toast by mutableStateOf<RootToastFeedback?>(null)
        private set
    internal var loading by mutableStateOf<RootLoadingFeedback?>(null)
        private set
    var loadingIsExist by mutableStateOf(false)
        private set

    private val loadingBackCallbacks = mutableSetOf<OnBackPressedCallback>()
    private var nextLoadingId = 0L
    private var canDismissLoading = false
    private var pendingLoadingDismiss = false
    private var leastLoadingTimer: Job? = null

    @MainThread
    fun showNotice(message: String) {
        // SmartDialog onlyRefresh also refreshes a toast that is already closing.
        val current = toast ?: RootToastFeedback(message).also { fresh ->
            toast = fresh
            fresh.animation = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                fresh.alpha.animateTo(
                    1f,
                    tween(FeedbackFadeMillis, easing = LinearEasing),
                )
            }
        }
        current.message = message
        current.timer?.cancel()
        current.timer = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            delay(ToastDisplayMillis)
            dismissToast(current)
        }
    }

    @MainThread
    fun setRemoteLoading(visible: Boolean) {
        if (visible) showLoading() else {
            loading?.onUserDismiss = null
            requestLoadingDismiss()
        }
    }

    /** A late response may dismiss only the loading window opened for its request. */
    @MainThread
    fun beginRemoteLoading(message: String = "loading..."): () -> Unit {
        showLoading(message)
        val opened = loading
        return { if (loading === opened) setRemoteLoading(false) }
    }

    @MainThread
    internal fun dismissLoading() {
        if (!loadingIsExist) return
        val current = loading
        val onUserDismiss = current?.onUserDismiss
        current?.onUserDismiss = null
        requestLoadingDismiss()
        onUserDismiss?.invoke()
    }

    internal fun registerLoadingBackCallback(callback: OnBackPressedCallback) {
        loadingBackCallbacks += callback
        callback.isEnabled = loadingIsExist
    }

    internal fun unregisterLoadingBackCallback(callback: OnBackPressedCallback) {
        loadingBackCallbacks -= callback
    }

    private fun updateLoadingIsExist(visible: Boolean) {
        loadingIsExist = visible
        // A second Back can arrive before Compose applies an enabled-state change.
        loadingBackCallbacks.forEach { it.isEnabled = visible }
    }

    private fun dismissToast(current: RootToastFeedback) {
        if (current.closed || current.closing) return
        current.closing = true
        current.timer?.cancel()
        current.animation?.cancel()
        current.animation = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            current.alpha.animateTo(
                0f,
                tween(reverseMillis(current.alpha.value), easing = LinearEasing),
            )
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            // The reverse duration scales with alpha; overlay retention stays 200ms.
            delay(FeedbackFadeMillis.toLong())
            current.closed = true
            current.timer?.cancel()
            if (toast === current) toast = null
        }
    }

    @MainThread
    fun showLoading(message: String = "loading...", onUserDismiss: (() -> Unit)? = null) {
        val skipOpenAnimation = loadingIsExist
        updateLoadingIsExist(true)
        canDismissLoading = false
        pendingLoadingDismiss = false
        leastLoadingTimer?.cancel()
        loading?.animation?.cancel()

        // CustomLoading uses reuse:false, giving every show a new controller.
        val fresh = RootLoadingFeedback(
            ++nextLoadingId,
            if (skipOpenAnimation) 1f else 0f,
            message,
            onUserDismiss,
        )
        loading = fresh
        if (!skipOpenAnimation) {
            fresh.animation = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                fresh.alpha.animateTo(
                    1f,
                    tween(FeedbackFadeMillis, easing = LinearEasing),
                )
            }
        }

        // The source's zero leastLoadingTime still defers dismissal for a timer turn.
        leastLoadingTimer = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            yield()
            canDismissLoading = true
            if (pendingLoadingDismiss) {
                pendingLoadingDismiss = false
                beginLoadingDismiss()
            }
        }
    }

    private fun requestLoadingDismiss() {
        if (!loadingIsExist) return
        if (canDismissLoading) {
            beginLoadingDismiss()
        } else {
            pendingLoadingDismiss = true
        }
    }

    private fun beginLoadingDismiss() {
        canDismissLoading = false
        updateLoadingIsExist(false)
        val current = loading ?: return
        current.animation?.cancel()
        current.animation = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            current.alpha.animateTo(
                0f,
                tween(reverseMillis(current.alpha.value), easing = LinearEasing),
            )
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            delay(FeedbackFadeMillis.toLong())
            // MainDialog.dismiss clears its current widget, including a newer show.
            loading?.animation?.cancel()
            loading = null
        }
    }
}

internal class RootToastFeedback(message: String) {
    var message by mutableStateOf(message)
    val alpha = Animatable(0f)
    var timer: Job? = null
    var animation: Job? = null
    var closing = false
    var closed = false
}

internal class RootLoadingFeedback(
    val id: Long,
    initialAlpha: Float,
    val message: String,
    var onUserDismiss: (() -> Unit)?,
) {
    val alpha = Animatable(initialAlpha)
    var animation: Job? = null
}

private fun reverseMillis(alpha: Float): Int =
    (FeedbackFadeMillis * alpha).roundToInt().coerceIn(0, FeedbackFadeMillis)

@Composable
fun rememberRootFeedbackState(): RootFeedbackState {
    val scope = rememberCoroutineScope()
    return remember(scope) { RootFeedbackState(scope) }
}

