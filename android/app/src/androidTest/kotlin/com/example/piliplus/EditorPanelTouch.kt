package com.example.piliplus

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.res.Resources
import android.graphics.Rect
import android.graphics.Region
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.matcher.ViewMatchers.isRoot

// Compose can be idle while Android is still resizing the editor or its picker window.
@OptIn(ExperimentalTestApi::class)
internal fun ComposeTestRule.tapEditorTarget(target: SemanticsNodeInteraction, withIme: Boolean) =
    withInteractiveWindows { automation ->
        val checkHint = withIme && Build.VERSION.SDK_INT == 26
        if (checkHint) {
            val info = checkNotNull(automation.serviceInfo)
            info.flags = info.flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            automation.serviceInfo = info
        }
        var dismissedHintWindow: Int? = null
        var previous: Triple<Int, Offset, Rect?>? = null
        // On API 26 the IME can still intercept DOWN after two identical accessibility snapshots.
        val settleMs = Resources.getSystem().getInteger(android.R.integer.config_shortAnimTime)
        var unchangedSince = 0L
        var lastSample = ""
        var rejectedDowns = 0
        fun tapWhenStable(): Boolean {
            val node = target.fetchSemanticsNode()
            val center = node.positionOnScreen + (node.boundsInRoot.center - node.positionInRoot)
            val windows = automation.windows
            val focused = windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused }
            val ime = windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            val keyboard = ime?.let { window -> Rect().also(window::getBoundsInScreen) }
            val x = center.x.toInt()
            val y = center.y.toInt()
            val imeCoversTarget = keyboard?.contains(x, y) == true
            val imeRoot = if (checkHint && imeCoversTarget) ime.root else null
            val close = imeRoot?.accessPointsHintCloseButton()
            if (close != null) {
                if (close.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    dismissedHintWindow = close.windowId
                    Log.i("EditorTouch", "dismissed IME access points hint")
                }
                previous = null
                return false
            }
            // API 26 can retain the hint's window bounds after the control disappears.
            val insideEditor = imeRoot != null && imeRoot.windowId == dismissedHintWindow &&
                focusedEditorFrame()?.contains(x, y) == true
            val covered = (imeCoversTarget && !insideEditor) || (Build.VERSION.SDK_INT >= 33 && focused != null &&
                windows.any { it.type == AccessibilityWindowInfo.TYPE_SYSTEM && it.layer > focused.layer &&
                    Region().also(it::getRegionInScreen).contains(x, y) })
            val current = if (focused != null && !node.boundsInRoot.isEmpty && (keyboard != null) == withIme && !covered) {
                Triple(focused.id, center, keyboard)
            } else null
            val now = SystemClock.uptimeMillis()
            val stable = current != null && previous == current && now - unchangedSince >= settleMs
            if (previous != current) unchangedSince = now
            previous = current
            val app = focused?.let { window -> Rect().also(window::getBoundsInScreen) }
            lastSample = "focused=${focused?.id} app=$app target=$center bounds=${node.boundsInRoot} " +
                "ime=$keyboard covered=$covered insideEditor=$insideEditor stableMs=${if (current == null) 0L else now - unchangedSince}"
            if (!stable) return false
            target.assertIsDisplayed()
            if (tryScreenTap(center.x, center.y)) return true
            // Android 8 can still route DOWN to the IME despite stable accessibility bounds.
            rejectedDowns++
            previous = null
            return false
        }
        try {
            // Android 13+ can keep the clipboard preview over the toolbar for six seconds.
            waitUntil("stable unobstructed editor tap with IME visible=$withIme", 10_000, ::tapWhenStable)
        } catch (timeout: ComposeTimeoutException) {
            val fields = runCatching { onAllNodes(hasSetTextAction() and isFocused()).fetchSemanticsNodes().size }
            Log.i("EditorTouch", "timed out $lastSample focusedFields=${fields.getOrNull()} rejectedDowns=$rejectedDowns")
            runCatching { focusedEditorFrame(log = true) }.onFailure {
                Log.i("EditorTouch", "insets unavailable: ${it.javaClass.simpleName}")
            }
            throw timeout
        }
        Log.i("EditorTouch", "window, target and IME=$previous rejectedDowns=$rejectedDowns")
        waitForIdle()
    }

private fun AccessibilityNodeInfo.accessPointsHintCloseButton(): AccessibilityNodeInfo? {
    if (viewIdResourceName?.substringAfterLast('/') == "access_points_hint_close_button" &&
        isVisibleToUser && isEnabled && isClickable) {
        return this
    }
    return (0 until childCount).firstNotNullOfOrNull { getChild(it)?.accessPointsHintCloseButton() }
}

private fun focusedEditorFrame(log: Boolean = false): Rect? {
    var visible: Rect? = null
    onView(isRoot()).check { view, error ->
        if (error != null) throw error
        checkNotNull(view)
        val frame = Rect().also(view::getWindowVisibleDisplayFrame)
        val inset = ViewCompat.getRootWindowInsets(view)?.getInsets(WindowInsetsCompat.Type.ime())?.bottom
        if (view.hasWindowFocus() && (inset ?: 0) > 0) visible = frame
        if (log) Log.i("EditorTouch", "focused=${view.hasWindowFocus()} visible=$frame imeBottom=$inset")
    }
    return visible
}

internal fun ComposeTestRule.openEditorPanel(button: SemanticsNodeInteraction) {
    tapEditorTarget(button, withIme = true)
    val backToInput = onAllNodesWithContentDescription("输入")
    var opened = false
    try {
        waitUntil("panel replaces the keyboard toolbar button", 5_000) {
            backToInput.fetchSemanticsNodes().isNotEmpty()
        }
        opened = true
        withInteractiveWindows { automation ->
            waitUntil("editor IME dismissed after opening the panel", 5_000) {
                automation.windows.none { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            }
        }
        check(backToInput.fetchSemanticsNodes().isNotEmpty()) { "Editor switched back before the IME disappeared" }
    } finally {
        val focused = onAllNodes(hasSetTextAction() and isFocused()).fetchSemanticsNodes().size
        val inputs = backToInput.fetchSemanticsNodes().map { it.boundsInWindow }
        Log.i("EditorTouch", "panel observed=$opened focused fields=$focused return-to-keyboard buttons=$inputs")
    }
}
