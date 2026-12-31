package com.example.piliplus

import android.graphics.Rect
import android.util.Log
import android.view.accessibility.AccessibilityWindowInfo
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.performTouchInput

// Compose can be idle while Android is still resizing the editor or its picker window.
@OptIn(ExperimentalTestApi::class)
internal fun ComposeTestRule.tapEditorTarget(target: SemanticsNodeInteraction, withIme: Boolean) =
    withInteractiveWindows { automation ->
        var previous: Triple<Int, Offset, Rect?>? = null
        waitUntil("stable editor target with IME visible=$withIme", 5_000) {
            val node = target.fetchSemanticsNode()
            val center = node.positionOnScreen + (node.boundsInRoot.center - node.positionInRoot)
            val windows = automation.windows
            val focused = windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused }
            val keyboard = windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
                ?.let { window -> Rect().also(window::getBoundsInScreen) }
            val current = if (focused != null && !node.boundsInRoot.isEmpty && (keyboard != null) == withIme) {
                Triple(focused.id, center, keyboard)
            } else null
            val stable = current != null && previous == current
            previous = current
            stable
        }
        Log.i("EditorTouch", "window, target and IME=$previous")
        target.assertIsDisplayed().performTouchInput { click() }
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
