package com.example.piliplus.core.designsystem

import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowManager
import androidx.activity.OnBackPressedCallback
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.findViewTreeOnBackPressedDispatcherOwner
import androidx.activity.setViewTreeOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionContext
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCompositionContext
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.findViewTreeViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.compose.LocalSavedStateRegistryOwner
import androidx.savedstate.findViewTreeSavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import java.util.Collections
import java.util.IdentityHashMap

/**
 * Wrap the root app content so dialogs inherit the same feedback state and window registry.
 * The host adds no layout node to the Activity content.
 */
@Composable
fun RootFeedbackHost(
    state: RootFeedbackState,
    toastOpacity: Float = 1f,
    content: @Composable () -> Unit = {},
) {
    val rootView = LocalView.current
    val rootLifecycleOwner = rootView.findViewTreeLifecycleOwner() ?: LocalLifecycleOwner.current
    val rootSavedStateRegistryOwner =
        rootView.findViewTreeSavedStateRegistryOwner() ?: LocalSavedStateRegistryOwner.current
    val rootViewModelStoreOwner =
        rootView.findViewTreeViewModelStoreOwner() ?: LocalViewModelStoreOwner.current
    val rootBackDispatcherOwner =
        rootView.findViewTreeOnBackPressedDispatcherOwner() ?: LocalOnBackPressedDispatcherOwner.current
    val parentComposition = rememberCompositionContext()
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    // Flutter's viewPadding is stable across the IME and comes from the Activity.
    val viewPaddingBottom = WindowInsets.systemBars
        .union(WindowInsets.displayCutout)
        .getBottom(density)
    val toastBottom = with(density) { viewPaddingBottom.toDp() } + 30.dp
    val toast = state.toast
    val loading = state.loading
    val phases = loading?.let { key(it.id) { rememberRootLoadingPhases() } }
    val overlayContent = rememberUpdatedState<@Composable () -> Unit> {
        CompositionLocalProvider(LocalDensity provides density, LocalLayoutDirection provides layoutDirection) {
            RootFeedbackUi(toast, loading, phases, toastBottom, toastOpacity)
        }
    }
    val holder = remember(
        rootView,
        rootLifecycleOwner,
        rootSavedStateRegistryOwner,
        rootViewModelStoreOwner,
        rootBackDispatcherOwner,
        parentComposition,
    ) {
        RootFeedbackWindow(
            rootView = rootView,
            lifecycleOwner = rootLifecycleOwner,
            savedStateRegistryOwner = rootSavedStateRegistryOwner,
            viewModelStoreOwner = rootViewModelStoreOwner,
            backDispatcherOwner = rootBackDispatcherOwner,
            parentComposition = parentComposition,
            content = overlayContent,
        )
    }
    val registry = remember(state, holder) { RootFeedbackWindowRegistry(state, holder) }

    CompositionLocalProvider(LocalRootFeedbackRegistry provides registry) {
        content()
        RootLoadingBackHandler(state)
    }

    DisposableEffect(holder, registry) {
        holder.start()
        onDispose {
            registry.clear()
            holder.dispose()
        }
    }
    SideEffect {
        holder.update(
            visible = toast != null || loading != null,
            blocksTouches = loading != null,
        )
    }
}

internal val LocalRootFeedbackRegistry =
    staticCompositionLocalOf<RootFeedbackWindowRegistry?> { null }

internal class RootFeedbackWindowRegistry(
    val state: RootFeedbackState,
    private val holder: RootFeedbackWindow,
) {
    private val dialogs = Collections.newSetFromMap(IdentityHashMap<Window, Boolean>())

    fun nativeDialogShown(window: Window) {
        if (dialogs.add(window)) holder.raiseAboveNativeDialog()
    }

    fun nativeDialogDisposed(window: Window) {
        dialogs.remove(window)
    }

    fun clear() {
        dialogs.clear()
    }
}

@Composable
internal fun RootLoadingBackHandler(state: RootFeedbackState, dialogWindow: Window? = null) {
    val owner = if (dialogWindow == null) {
        LocalOnBackPressedDispatcherOwner.current
    } else {
        dialogWindow.callback as? OnBackPressedDispatcherOwner
    }
    val dispatcher = owner?.onBackPressedDispatcher ?: return
    val lifecycleOwner = (dialogWindow?.callback as? LifecycleOwner) ?: LocalLifecycleOwner.current
    val callback = remember(state, dispatcher) {
        object : OnBackPressedCallback(state.loadingIsExist) {
            override fun handleOnBackPressed() {
                if (state.loadingIsExist) {
                    state.dismissLoading()
                } else {
                    isEnabled = false
                    try {
                        dispatcher.onBackPressed()
                    } finally {
                        isEnabled = state.loadingIsExist
                    }
                }
            }
        }
    }
    DisposableEffect(state, dispatcher, lifecycleOwner, callback) {
        dispatcher.addCallback(lifecycleOwner, callback)
        state.registerLoadingBackCallback(callback)
        onDispose {
            state.unregisterLoadingBackCallback(callback)
            callback.remove()
        }
    }
}

/** Own one application window; never borrow a dialog token or recreate its composition. */
internal class RootFeedbackWindow(
    private val rootView: View,
    private val lifecycleOwner: LifecycleOwner,
    savedStateRegistryOwner: SavedStateRegistryOwner,
    viewModelStoreOwner: ViewModelStoreOwner?,
    backDispatcherOwner: OnBackPressedDispatcherOwner?,
    parentComposition: CompositionContext,
    content: State<@Composable () -> Unit>,
) {
    private val windowManager = checkNotNull(
        rootView.context.getSystemService(WindowManager::class.java),
    )
    private val view = ComposeView(rootView.context).apply {
        setViewTreeLifecycleOwner(lifecycleOwner)
        setViewTreeViewModelStoreOwner(viewModelStoreOwner)
        setViewTreeSavedStateRegistryOwner(savedStateRegistryOwner)
        backDispatcherOwner?.let(::setViewTreeOnBackPressedDispatcherOwner)
        setViewCompositionStrategy(
            ViewCompositionStrategy.DisposeOnLifecycleDestroyed(lifecycleOwner.lifecycle),
        )
        setParentCompositionContext(parentComposition)
        setContent { content.value() }
    }
    private val parameters = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_APPLICATION,
        baseFlags,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        dimAmount = 0f
        windowAnimations = 0
        softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED or
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        setTitle("PiliPlus")
        if (Build.VERSION.SDK_INT >= 28) {
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30) {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        if (Build.VERSION.SDK_INT >= 30) setFitInsetsTypes(0)
    }
    private var visible = false
    private var blocksTouches = false
    private var added = false
    private var disposed = false
    private val rootAttachment = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) = syncWindow()
        override fun onViewDetachedFromWindow(view: View) = removeWindow()
    }

    fun start() {
        rootView.addOnAttachStateChangeListener(rootAttachment)
    }

    fun update(visible: Boolean, blocksTouches: Boolean) {
        this.visible = visible
        this.blocksTouches = blocksTouches
        syncWindow()
    }

    fun raiseAboveNativeDialog() {
        if (!added) return
        // Stock Dialog.show has completed before the wrapper's outer SideEffect.
        removeWindow()
        syncWindow()
    }

    private fun syncWindow() {
        if (disposed) return
        if (!visible || !rootView.isAttachedToWindow ||
            lifecycleOwner.lifecycle.currentState == Lifecycle.State.DESTROYED
        ) {
            removeWindow()
            return
        }
        // TYPE_APPLICATION needs the Activity token, not the ViewRoot token used for subwindows.
        val root = rootView.rootView.layoutParams as? WindowManager.LayoutParams ?: return
        parameters.token = root.token ?: return
        parameters.flags = baseFlags or
            (root.flags and WindowManager.LayoutParams.FLAG_SECURE) or
            if (blocksTouches) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        view.layoutDirection = rootView.layoutDirection
        @Suppress("DEPRECATION")
        view.systemUiVisibility = rootView.rootView.systemUiVisibility or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        if (added) {
            windowManager.updateViewLayout(view, parameters)
        } else {
            windowManager.addView(view, parameters)
            added = true
        }
    }

    private fun removeWindow() {
        if (!added) return
        windowManager.removeViewImmediate(view)
        added = false
    }

    fun dispose() {
        disposed = true
        rootView.removeOnAttachStateChangeListener(rootAttachment)
        removeWindow()
        view.disposeComposition()
    }

    private companion object {
        // Nonfocusable plus ALT_FOCUSABLE_IM preserves editor focus and draws below the IME.
        const val baseFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
    }
}

