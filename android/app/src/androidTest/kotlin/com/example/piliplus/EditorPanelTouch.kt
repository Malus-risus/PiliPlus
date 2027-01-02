package com.example.piliplus

import android.content.res.Resources
import android.graphics.Rect
import android.graphics.Region
import android.os.Build
import android.os.SystemClock
import android.util.Log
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

// Compose can be idle while Android is still resizing the editor or its picker window.
@OptIn(ExperimentalTestApi::class)
internal fun ComposeTestRule.tapEditorTarget(target: SemanticsNodeInteraction, withIme: Boolean) =
    withInteractiveWindows { automation ->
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
            val keyboard = windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
                ?.let { window -> Rect().also(window::getBoundsInScreen) }
            val x = center.x.toInt()
            val y = center.y.toInt()
            val covered = keyboard?.contains(x, y) == true || (Build.VERSION.SDK_INT >= 33 && focused != null &&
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
                "ime=$keyboard covered=$covered stableMs=${if (current == null) 0L else now - unchangedSince}"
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
            throw timeout
        }
        Log.i("EditorTouch", "window, target and IME=$previous rejectedDowns=$rejectedDowns")
        waitForIdle()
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
