package com.example.piliplus

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.UiAutomation
import android.graphics.Point
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.example.piliplus.core.designsystem.PiliPlusTheme
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.piliplus.core.designsystem.AlertDialog
import com.example.piliplus.core.designsystem.BindModalSheetFeedback
import com.example.piliplus.core.designsystem.Dialog
import com.example.piliplus.core.designsystem.RootFeedbackHost
import com.example.piliplus.core.designsystem.RootFeedbackState
import com.example.piliplus.core.designsystem.rememberRootFeedbackState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.roundToInt

private const val InputTag = "feedback-underlying-input"
private const val DialogInputTag = "feedback-dialog-input"
private const val DialogActionTag = "feedback-dialog-action"

@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalTestApi::class, ExperimentalMaterial3Api::class)
class RootFeedbackHostTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>(
        effectContext = object : MotionDurationScale {
            override val scaleFactor: Float = 1f
        },
    )

    private lateinit var feedback: RootFeedbackState
    private var toastColor = 0
    private var loadingColor = 0
    private lateinit var pageView: View
    private lateinit var accountDialogView: View

    private var accountDialogVisible by mutableStateOf(false)
    private var useBasicDialog by mutableStateOf(false)
    private var useSheet by mutableStateOf(false)
    private var page by mutableStateOf(0)
    private var inputText by mutableStateOf("")
    private var dialogInputText by mutableStateOf("")
    private var inputFocused = false
    private var dialogInputFocused = false
    private var confirmCount = 0
    private var dialogActionCount = 0
    private var pageClickCount = 0
    private var pageBackCount = 0

    @Before
    fun showFixture() {
        compose.activityRule.scenario.onActivity { activity ->
            activity.setContent {
                MaterialTheme {
                    val currentFeedback = rememberRootFeedbackState()
                    val toastBackground = MaterialTheme.colorScheme.primaryContainer.toArgb()
                    val loadingBackground = PiliPlusTheme.surfaces.dialogBackgroundColor.toArgb()
                    val view = LocalView.current
                    SideEffect {
                        feedback = currentFeedback
                        toastColor = toastBackground
                        loadingColor = loadingBackground
                        pageView = view
                    }
                    RootFeedbackHost(currentFeedback) {
                        BackHandler { pageBackCount++ }
                        key(page) {
                            Box(
                                Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center,
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(16.dp),
                                ) {
                                    Text("Page $page")
                                    TextField(
                                        value = inputText,
                                        onValueChange = { inputText = it },
                                        label = { Text("Underlying input") },
                                        modifier = Modifier
                                            .testTag(InputTag)
                                            .onFocusChanged { inputFocused = it.isFocused },
                                    )
                                    TextButton(onClick = { pageClickCount++ }) {
                                        Text("Page action")
                                    }
                                }
                            }
                        }
                        if (accountDialogVisible) {
                            if (useSheet) {
                                ModalBottomSheet(onDismissRequest = { accountDialogVisible = false }) {
                                    BindModalSheetFeedback()
                                    DialogBody()
                                    ConfirmButton()
                                }
                            } else if (useBasicDialog) {
                                Dialog(onDismissRequest = { accountDialogVisible = false }) {
                                    Surface(color = DialogColor) {
                                        Column(Modifier.padding(24.dp)) {
                                            Text("Account dialog")
                                            DialogBody()
                                            ConfirmButton()
                                        }
                                    }
                                }
                            } else {
                                AlertDialog(
                                    onDismissRequest = { accountDialogVisible = false },
                                    title = { Text("Account dialog") },
                                    text = { DialogBody() },
                                    confirmButton = { ConfirmButton() },
                                    containerColor = DialogColor,
                                )
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    @Composable
    private fun DialogBody() {
        val view = LocalView.current
        SideEffect { accountDialogView = view }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Account action")
            TextButton(
                onClick = { dialogActionCount++ },
                modifier = Modifier.testTag(DialogActionTag),
            ) {
                Text("Dialog action")
            }
            TextField(
                value = dialogInputText,
                onValueChange = { dialogInputText = it },
                label = { Text("Dialog editor") },
                modifier = Modifier
                    .testTag(DialogInputTag)
                    .onFocusChanged { dialogInputFocused = it.isFocused },
            )
        }
    }

    @Composable
    private fun ConfirmButton() {
        val view = LocalView.current
        SideEffect { accountDialogView = view }
        TextButton(
            onClick = {
                confirmCount++
                accountDialogVisible = false
            },
        ) {
            Text("Confirm account action")
        }
    }

    @After
    fun restoreClockAndIme() {
        compose.mainClock.autoAdvance = true
        compose.activityRule.scenario.onActivity { activity ->
            val owner = if (::accountDialogView.isInitialized &&
                accountDialogView.isAttachedToWindow
            ) accountDialogView else activity.window.decorView
            activity.getSystemService(InputMethodManager::class.java)
                .hideSoftInputFromWindow(owner.windowToken, 0)
        }
    }

    @Test
    fun toastKeepsUnderlyingEditorFocusImeAndRealTyping() {
        focusEditor(compose.onNodeWithTag(InputTag), pageView) { inputFocused }
        compose.runOnIdle { feedback.showNotice("Typing notice") }
        compose.mainClock.advanceTimeBy(250)
        compose.runOnIdle {
            assertTrue(inputFocused)
            assertTrue(pageView.hasWindowFocus())
        }
        assertTrue(imeVisible(pageView))

        InstrumentationRegistry.getInstrumentation().sendStringSync("x")
        compose.mainClock.advanceTimeBy(32)
        compose.runOnIdle { assertEquals("x", inputText) }
        compose.onNodeWithText("Typing notice").assertExists()
    }

    @Test
    fun identicalToastRefreshSurvivesRouteReplacementAndClosingRefreshDoesNotReviveIt() {
        compose.runOnIdle { feedback.showNotice("Same notice") }
        compose.mainClock.advanceTimeBy(1_700)
        compose.runOnIdle {
            feedback.showNotice("Same notice")
            page = 1
        }
        compose.mainClock.advanceTimeBy(1_700)
        compose.onNodeWithText("Page 1").assertExists()
        compose.onNodeWithText("Same notice").assertExists()

        compose.mainClock.advanceTimeBy(350)
        compose.runOnIdle { feedback.showNotice("Updated while closing") }
        compose.mainClock.advanceTimeBy(32)
        compose.onNodeWithText("Updated while closing").assertExists()
        compose.mainClock.advanceTimeBy(250)
        compose.onNodeWithText("Updated while closing").assertDoesNotExist()
    }

    @Test
    fun laterAlertDialogDoesNotCoverOrDimToastAndItsConfirmationReceivesNativeTouches() {
        compose.runOnIdle { feedback.showNotice("Layered feedback") }
        compose.mainClock.advanceTimeBy(250)
        val sample = feedbackBackgroundSamplePoint("Layered feedback", toastColor)
        val beforeDialog = screenPixel(sample)

        showAccountDialog()
        awaitFeedbackPixel(sample, beforeDialog)
        assertEquals(
            "A later native dialog must leave the toast background unchanged",
            beforeDialog,
            screenPixel(sample),
        )
        tapAccountConfirm()
        compose.mainClock.advanceTimeBy(32)
        compose.runOnIdle {
            assertEquals(1, confirmCount)
            assertFalse(accountDialogVisible)
        }
        compose.onNodeWithText("Layered feedback").assertExists()
        compose.onNodeWithText("Page 0").assertExists()
    }

    @Test
    fun lateReportCannotDismissTheNextLoadingWindowOrClearItsBackCallback() {
        showAccountDialog()
        val finishReport = compose.runOnIdle { feedback.beginRemoteLoading() }
        compose.mainClock.advanceTimeBy(250)
        pressBackThroughWindowManager()
        compose.mainClock.advanceTimeBy(250)
        var dismissals = 0
        compose.runOnIdle {
            assertFalse(feedback.loadingIsExist)
            feedback.showLoading("第二项操作") { dismissals++ }
        }
        compose.mainClock.advanceTimeBy(250)
        compose.runOnIdle { finishReport() }
        compose.mainClock.advanceTimeBy(250)
        compose.onNodeWithText("第二项操作").assertExists()
        compose.runOnIdle {
            assertTrue(feedback.loadingIsExist)
            assertEquals(0, dismissals)
        }
        pressBackThroughWindowManager()
        compose.mainClock.advanceTimeBy(250)
        compose.runOnIdle {
            assertEquals(1, dismissals)
            assertFalse(feedback.loadingIsExist)
            assertTrue(accountDialogVisible)
        }
    }

    @Test
    fun sameTurnLoadingDismissRetainsTheNativeTouchMaskFor200Millis() {
        showAccountDialog()
        compose.runOnIdle {
            feedback.setRemoteLoading(true)
            feedback.setRemoteLoading(false)
        }
        compose.mainClock.advanceTimeBy(32)
        assertLoadingClosing()
        tapAccountConfirm()
        compose.runOnIdle {
            assertEquals(0, confirmCount)
            assertTrue(accountDialogVisible)
        }
        compose.mainClock.advanceTimeBy(250)
        compose.onNodeWithText("loading...").assertDoesNotExist()
        tapAccountConfirm()
        compose.runOnIdle { assertEquals(1, confirmCount) }
    }

    @Test
    fun loadingBlocksDialogAndPageTouchesWhileFirstAndSecondNativeBackKeepTheirOrder() {
        showAccountDialog()
        compose.runOnIdle { feedback.setRemoteLoading(true) }
        compose.mainClock.advanceTimeBy(250)
        tapAccountConfirm()
        compose.runOnIdle { assertEquals(0, confirmCount) }

        pressBackThroughWindowManager()
        assertLoadingClosing()
        tapAccountConfirm()
        compose.runOnIdle {
            assertEquals(0, confirmCount)
            assertTrue(accountDialogVisible)
        }

        // No Compose frame separates these Back events and callback enablement.
        pressBackThroughWindowManager()
        compose.mainClock.advanceTimeBy(32)
        compose.runOnIdle {
            assertFalse(accountDialogVisible)
            assertEquals(0, pageBackCount)
        }
        compose.onNodeWithText("Account dialog").assertDoesNotExist()
        compose.onNodeWithText("loading...").assertExists()
        tapThroughWindowManager(compose.onNodeWithText("Page action"), pageView)
        compose.runOnIdle { assertEquals(0, pageClickCount) }

        compose.mainClock.advanceTimeBy(250)
        compose.onNodeWithText("loading...").assertDoesNotExist()
        tapThroughWindowManager(compose.onNodeWithText("Page action"), pageView)
        compose.runOnIdle { assertEquals(1, pageClickCount) }
    }

    @Test
    fun onlyUserDismissalCallsTheLoadingOwner() {
        var dismissals = 0
        compose.runOnIdle { feedback.showLoading(onUserDismiss = { dismissals++ }) }
        compose.mainClock.advanceTimeBy(250)
        compose.runOnIdle { feedback.setRemoteLoading(false) }
        compose.mainClock.advanceTimeBy(250)
        compose.runOnIdle { assertEquals(0, dismissals) }

        compose.runOnIdle { feedback.showLoading(onUserDismiss = { dismissals++ }) }
        compose.mainClock.advanceTimeBy(250)
        pressBackThroughWindowManager()
        compose.runOnIdle { assertEquals(1, dismissals) }
        compose.mainClock.advanceTimeBy(250)
        compose.onNodeWithText("loading...").assertDoesNotExist()
    }

    @Test
    fun publishingBlocksSheetTouchesUntilLoadingIsDismissed() {
        compose.runOnIdle {
            useSheet = true
            accountDialogVisible = true
        }
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithText("Confirm account action").assertExists()
        compose.runOnIdle { feedback.setRemoteLoading(true) }
        compose.mainClock.advanceTimeBy(250)
        tapAccountConfirm()
        compose.runOnIdle {
            assertEquals(0, confirmCount)
            assertTrue(accountDialogVisible)
            feedback.setRemoteLoading(false)
        }
        compose.mainClock.advanceTimeBy(250)
        tapAccountConfirm()
        compose.runOnIdle {
            assertEquals(1, confirmCount)
            assertFalse(accountDialogVisible)
        }
    }

    @Test
    fun laterBasicDialogStaysBelowLoadingAndBackClosesLoadingFirst() {
        compose.runOnIdle {
            useBasicDialog = true
            feedback.setRemoteLoading(true)
        }
        compose.mainClock.advanceTimeBy(250)
        val sample = feedbackBackgroundSamplePoint("loading...", loadingColor)
        val beforeDialog = screenPixel(sample)

        showAccountDialog()
        awaitFeedbackPixel(sample, beforeDialog)
        assertEquals(
            "The later green native dialog must not replace or dim the loading body",
            beforeDialog,
            screenPixel(sample),
        )
        tapAccountConfirm()
        compose.runOnIdle {
            assertEquals(0, confirmCount)
            assertTrue(accountDialogVisible)
        }
        pressBackThroughWindowManager()
        compose.mainClock.advanceTimeBy(32)
        assertLoadingClosing()
        compose.runOnIdle { assertTrue(accountDialogVisible) }

        compose.mainClock.advanceTimeBy(250)
        tapAccountConfirm()
        compose.runOnIdle {
            assertEquals(1, confirmCount)
            assertFalse(accountDialogVisible)
            assertEquals(0, pageBackCount)
        }
    }

    @Test
    fun resourceLoadingUsesItsMessageWithoutChangingTheNextDefault() {
        compose.runOnIdle { feedback.showLoading("资源获取中") }
        compose.mainClock.advanceTimeBy(250)
        compose.onNodeWithText("资源获取中").assertExists()
        compose.runOnIdle { feedback.setRemoteLoading(false) }
        compose.mainClock.advanceTimeBy(250)
        compose.runOnIdle { feedback.setRemoteLoading(true) }
        compose.mainClock.advanceTimeBy(250)
        compose.onNodeWithText("资源获取中").assertDoesNotExist()
        compose.onNodeWithText("loading...").assertExists()
    }

    @Test
    fun loadingPreservesNativeDialogEditorFocusTypingAndImeAboveItsWindow() {
        showAccountDialog()
        focusEditor(compose.onNodeWithTag(DialogInputTag), accountDialogView) {
            dialogInputFocused
        }
        val editorView = accountDialogView
        compose.runOnIdle { feedback.setRemoteLoading(true) }
        compose.mainClock.advanceTimeBy(250)
        compose.runOnIdle {
            assertSame(editorView, accountDialogView)
            assertTrue(dialogInputFocused)
            assertTrue(editorView.hasWindowFocus())
        }
        assertTrue(imeVisible(editorView))
        InstrumentationRegistry.getInstrumentation().sendStringSync("y")
        compose.mainClock.advanceTimeBy(32)
        compose.runOnIdle { assertEquals("y", dialogInputText) }

        val imeBounds = assertImeAboveLoading()
        val action = compose.onNodeWithTag(DialogActionTag)
        val actionPoint = screenCenter(action, accountDialogView)
        assertTrue(
            "The blocked action must be above the IME, outside its touch area",
            actionPoint.y < imeBounds.top,
        )
        tapThroughWindowManager(action, accountDialogView)
        compose.runOnIdle { assertEquals(0, dialogActionCount) }
    }

    @Test
    fun reopeningLoadingDuringDismissRetainsTheSourceStaleClearOrdering() {
        compose.runOnIdle { feedback.setRemoteLoading(true) }
        compose.mainClock.advanceTimeBy(250)
        compose.runOnIdle { feedback.setRemoteLoading(false) }
        compose.mainClock.advanceTimeBy(32)
        assertLoadingClosing()
        compose.runOnIdle { feedback.setRemoteLoading(true) }
        compose.mainClock.advanceTimeBy(32)
        compose.onNodeWithText("loading...").assertExists()
        compose.runOnIdle { assertTrue(feedback.loadingIsExist) }

        compose.mainClock.advanceTimeBy(200)
        compose.onNodeWithText("loading...").assertDoesNotExist()
        compose.runOnIdle {
            assertTrue(feedback.loadingIsExist)
            feedback.setRemoteLoading(false)
            assertFalse(feedback.loadingIsExist)
        }
    }

    private fun showAccountDialog() {
        compose.runOnIdle { accountDialogVisible = true }
        compose.mainClock.advanceTimeBy(50)
        compose.onNodeWithText("Account dialog").assertExists()
    }

    private fun assertLoadingClosing() {
        compose.runOnIdle { assertFalse(feedback.loadingIsExist) }
        compose.onNodeWithText("loading...").assertExists()
    }

    private fun focusEditor(
        node: SemanticsNodeInteraction,
        ownerView: View,
        isFocused: () -> Boolean,
    ) {
        tapThroughWindowManager(node, ownerView)
        compose.mainClock.advanceTimeBy(32)
        compose.runOnIdle {
            assertTrue(isFocused())
            assertTrue(ownerView.hasWindowFocus())
            compose.activity.getSystemService(InputMethodManager::class.java)
                .showSoftInput(ownerView, InputMethodManager.SHOW_IMPLICIT)
        }
        compose.waitUntil(timeoutMillis = 5_000) { imeVisible(ownerView) }
    }

    private fun tapAccountConfirm() = tapThroughWindowManager(
        compose.onNodeWithText("Confirm account action"),
        accountDialogView,
    )

    private fun screenCenter(node: SemanticsNodeInteraction, ownerView: View): Point {
        val center = node.fetchSemanticsNode().boundsInRoot.center
        val location = IntArray(2)
        compose.runOnIdle { ownerView.getLocationOnScreen(location) }
        return Point(
            (location[0] + center.x).roundToInt(),
            (location[1] + center.y).roundToInt(),
        )
    }

    private fun tapThroughWindowManager(node: SemanticsNodeInteraction, ownerView: View) {
        val point = screenCenter(node, ownerView)
        assertTrue("Android rejected the touch down", tryScreenTap(point.x.toFloat(), point.y.toFloat()))
        compose.waitForIdle()
    }

    private fun pressBackThroughWindowManager() {
        InstrumentationRegistry.getInstrumentation()
            .sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
    }

    private fun imeVisible(ownerView: View): Boolean {
        var visible = false
        compose.activityRule.scenario.onActivity {
            visible = ViewCompat.getRootWindowInsets(ownerView)
                ?.isVisible(WindowInsetsCompat.Type.ime()) == true
        }
        // Before API 30 a floating dialog can keep its bounds while the IME is visible.
        return visible || (Build.VERSION.SDK_INT < 30 && withInteractiveWindows { automation ->
            automation.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        })
    }

    private fun feedbackBackgroundSamplePoint(message: String, expected: Int): Point {
        // The feedback window fills the screen, including the system bar areas.
        val bounds = compose.onNodeWithText(message).fetchSemanticsNode().boundsInWindow
        val density = compose.activity.resources.displayMetrics.density
        val point = Point(bounds.center.x.roundToInt(), (bounds.bottom + 5f * density).roundToInt())
        awaitFeedbackPixel(point, expected)
        return point
    }

    private fun awaitFeedbackPixel(point: Point, expected: Int) {
        // Raising above a native dialog detaches and reattaches the overlay surface.
        compose.waitUntil(timeoutMillis = 5_000) { screenPixel(point) == expected }
    }

    // Compose exposes virtual children that the platform text search can miss.
    private fun android.view.accessibility.AccessibilityNodeInfo.containsLoading(): Boolean {
        if (text?.toString() == "loading...") return true
        return (0 until childCount).any { getChild(it)?.containsLoading() == true }
    }

    private fun assertImeAboveLoading(): Rect = withInteractiveWindows { automation ->
        var imeWindow: AccessibilityWindowInfo? = null
        var loadingWindow: AccessibilityWindowInfo? = null
        compose.waitUntil(timeoutMillis = 5_000) {
            val windows = automation.windows
            imeWindow = windows.filter { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
                .maxByOrNull { it.layer }
            loadingWindow = windows.firstOrNull { window ->
                window.root?.containsLoading() == true
            }
            imeWindow != null && loadingWindow != null
        }
        val ime = checkNotNull(imeWindow)
        val loading = checkNotNull(loadingWindow)
        assertTrue(
            "The native IME must be above the loading application window",
            ime.layer > loading.layer,
        )
        Rect().also {
            ime.getBoundsInScreen(it)
            assertFalse(it.isEmpty)
        }
    }

    private fun screenPixel(point: Point): Int {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.waitForIdleSync()
        val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        return try {
            assertTrue(point.x in 0 until bitmap.width)
            assertTrue(point.y in 0 until bitmap.height)
            bitmap.getPixel(point.x, point.y)
        } finally {
            bitmap.recycle()
        }
    }

    private companion object {
        val DialogColor = Color(0xFF20A020)
    }
}

internal fun tryScreenTap(x: Float, y: Float): Boolean {
    val now = SystemClock.uptimeMillis()
    val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0)
    val up = MotionEvent.obtain(now, now + 10, MotionEvent.ACTION_UP, x, y, 0)
    down.source = InputDevice.SOURCE_TOUCHSCREEN
    up.source = InputDevice.SOURCE_TOUCHSCREEN
    try {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        // Only a rejected DOWN guarantees the app has not started handling a gesture.
        try {
            instrumentation.sendPointerSync(down)
        } catch (_: SecurityException) {
            return false
        }
        instrumentation.sendPointerSync(up)
        return true
    } finally {
        down.recycle()
        up.recycle()
    }
}

internal fun <T> withInteractiveWindows(block: (UiAutomation) -> T): T {
    val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
    val info = checkNotNull(automation.serviceInfo)
    val originalFlags = info.flags
    info.flags = originalFlags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
    automation.serviceInfo = info
    return try {
        block(automation)
    } finally {
        val restored = checkNotNull(automation.serviceInfo)
        restored.flags = originalFlags
        automation.serviceInfo = restored
    }
}

