package com.example.piliplus

import android.app.UiAutomation
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.view.KeyEvent
import android.view.accessibility.AccessibilityWindowInfo
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.platform.app.InstrumentationRegistry
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.feature.browse.BrowseScreen
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.roundToInt
import kotlinx.coroutines.runBlocking
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class ReplyImageEmoteScrollTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun imageEmotesStayWithTheirLinesWhenScrollingAndSendOriginalTokens() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val images = Files.createTempDirectory(instrumentation.targetContext.cacheDir.toPath(), "reply-emotes-").toFile()
        try {
            val firstImage = png(images, "first.png", Color.MAGENTA)
            val middleImage = png(images, "middle.png", Color.GREEN)
            val lastImage = png(images, "last.png", Color.CYAN)
            val submissions = CopyOnWriteArrayList<FormBody>()
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                val body = when (request.url.encodedPath) {
                    BiliEndpoints.replyList -> """{"code":0,"data":{"page":{"count":0},"replies":[]}}"""
                    BiliEndpoints.myEmote -> """{"code":0,"data":{"packages":[{"type":1,"url":"$firstImage","emote":[
                        {"text":"$FIRST","url":"$firstImage","meta":{"size":1}},
                        {"text":"$MIDDLE","url":"$middleImage","meta":{"size":1}},
                        {"text":"$LAST","url":"$lastImage","meta":{"size":1}}]}]}}"""
                    BiliEndpoints.replyAdd -> {
                        submissions.add(request.body as FormBody)
                        """{"code":0,"data":{}}"""
                    }
                    else -> error("Unexpected endpoint " + request.url.encodedPath)
                }
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                    .body(body.toResponseBody()).build()
            }.build()
            withIsolatedAppGraph(client) { graph ->
                graph.sessions.importAccounts("""{"100":{"name":"测试账号","accessKey":"fixture-image-emote-account",
                    "type":[0],"cookies":{"SESSDATA":"fixture-image-emote-cookie","bili_jct":"fixture-image-emote-csrf"}}}""")
                try {
                    compose.setContent {
                        PiliPlusTheme {
                            BrowseScreen("reply", mapOf("oid" to "123", "type" to "1"), { _, _ -> }, graph.api,
                                currentMid = 100L, showTopBar = false, showRouteLinks = false, videoReplies = true)
                        }
                    }
                    withInteractiveWindows { automation ->
                        fun awaitKeyboard(visible: Boolean) = compose.waitUntil(5_000) {
                            automation.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD } == visible
                        }
                        val input = compose.onNode(hasSetTextAction())
                        fun insertEmote(token: String) {
                            compose.openEditorPanel(compose.onNodeWithContentDescription("表情"))
                            awaitKeyboard(false)
                            val tile = hasContentDescription(token) and hasClickAction()
                            compose.waitUntil(5_000) { compose.onAllNodes(tile).fetchSemanticsNodes().size == 1 }
                            compose.onNode(tile).performTouchInput { click() }
                            compose.onNodeWithContentDescription("输入").performClick()
                            awaitKeyboard(true)
                            input.assertIsFocused()
                        }

                        compose.onNodeWithContentDescription("发表评论").performTouchInput { click() }
                        awaitKeyboard(true)
                        val firstLine = "Wide "
                        input.performTextInput(firstLine)
                        val wideLetter = textLayout(input).getBoundingBox(0).width
                        assertTrue(wideLetter > 0f)
                        val editorWidth = input.fetchSemanticsNode().boundsInRoot.width
                        val wrapPrefix = "\n" + "W".repeat((editorWidth / wideLetter).toInt() + 2) + " Left "
                        val rightText = " Right"
                        val followingLines = (2..11).joinToString(separator = "\n", prefix = "\n", postfix = "\nLast ") { "Line $it" }
                        val wrapStart = firstLine.length + PLACEHOLDER.length + 1
                        val middleOffset = wrapStart + wrapPrefix.length - 1
                        val displayTail = "$wrapPrefix$PLACEHOLDER$rightText$followingLines$PLACEHOLDER"
                        val display = "$firstLine$PLACEHOLDER$displayTail"
                        insertEmote(FIRST)
                        assertInputText(input, "$firstLine$PLACEHOLDER")
                        input.performTextInput(wrapPrefix)
                        insertEmote(MIDDLE)
                        input.performTextInput(rightText)
                        assertMiddleEmote(automation, input, wrapStart, middleOffset)
                        input.performTextInput(followingLines)
                        insertEmote(LAST)
                        assertInputText(input, display)
                        assertTrue("The draft must exceed the eight-line viewport", textLayout(input).lineCount > 8)

                        scroll(input, toBottom = true)
                        assertEmoteAtEdge(automation, input, LAST, FIRST, Color.CYAN, atBottom = true)
                        editorEmote(MIDDLE).assertIsNotDisplayed()
                        tapEndOfEmoteLine(input, LAST, display.length)
                        // Scrolling back must expose the first line without moving the caret from the last line.
                        scroll(input, toBottom = false)
                        assertEmoteAtEdge(automation, input, FIRST, LAST, Color.MAGENTA, atBottom = false)
                        assertCaret(input, display.length)
                        assertMiddleEmote(automation, input, wrapStart, middleOffset)
                        tapEndOfEmoteLine(input, FIRST, firstLine.length + 1)

                        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DEL)
                        assertInputText(input, "$firstLine$displayTail")
                        assertCaret(input, firstLine.length)
                        editorEmote(FIRST).assertDoesNotExist()
                        insertEmote(FIRST)
                        assertInputText(input, display)
                        assertEmoteAtEdge(automation, input, FIRST, LAST, Color.MAGENTA, atBottom = false)
                        scroll(input, toBottom = true)
                        assertEmoteAtEdge(automation, input, LAST, FIRST, Color.CYAN, atBottom = true)

                        assertCaret(input, firstLine.length + 1)
                        assertTrue(submissions.isEmpty())
                        compose.onNodeWithText("发送").performClick()
                        compose.waitUntil(5_000) { submissions.isNotEmpty() }
                        compose.waitUntil(5_000) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty() }
                        val form = submissions.single()
                        assertEquals(listOf("$firstLine$FIRST$wrapPrefix$MIDDLE$rightText$followingLines$LAST"), (0 until form.size)
                            .filter { form.name(it) == "message" }.map { form.value(it) })
                    }
                } finally {
                    compose.activityRule.scenario.close()
                }
            }
        } finally {
            images.deleteRecursively()
        }
    }

    private fun scroll(input: SemanticsNodeInteraction, toBottom: Boolean) {
        repeat(3) {
            input.performTouchInput {
                // Injection coordinates and dimensions are relative to the clipped node.
                val top = Offset(centerX, height * .15f)
                val bottom = Offset(centerX, height * .85f)
                swipe(if (toBottom) bottom else top, if (toBottom) top else bottom, durationMillis = 400)
            }
        }
    }

    private fun editorEmote(token: String) = compose.onNodeWithContentDescription(token, useUnmergedTree = true)

    private fun textLayout(input: SemanticsNodeInteraction): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        input.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { getLayout -> getLayout(layouts) }
        return layouts.single()
    }

    private fun assertMiddleEmote(
        automation: UiAutomation, input: SemanticsNodeInteraction, wrapStart: Int, middleOffset: Int,
    ) {
        val layout = textLayout(input)
        val text = layout.layoutInput.text.text
        assertEquals("Left", text.substring(middleOffset - 5, middleOffset - 1))
        assertEquals("Right", text.substring(middleOffset + 2, middleOffset + 7))
        val line = layout.getLineForOffset(middleOffset)
        assertEquals(layout.getLineForOffset(wrapStart) + 1, line)
        assertTrue("The image line should begin at a soft wrap", text[layout.getLineStart(line) - 1] != '\n')
        assertEquals(line, layout.getLineForOffset(middleOffset - 5))
        assertEquals(line, layout.getLineForOffset(middleOffset + 6))

        val node = input.fetchSemanticsNode()
        val origin = node.positionInRoot
        val slot = layout.getBoundingBox(middleOffset).translate(origin)
        val left = layout.getBoundingBox(middleOffset - 2).translate(origin)
        val right = layout.getBoundingBox(middleOffset + 2).translate(origin)
        val image = editorEmote(MIDDLE).assertIsDisplayed()
        val bounds = image.fetchSemanticsNode().boundsInRoot
        val density = layout.layoutInput.density.density
        assertEquals("Inline advance in pixels", 26f * density, slot.width, 1f)
        assertEquals("Image width in pixels", 22f * density, bounds.width, 1f)
        assertEquals("Image height in pixels", 22f * density, bounds.height, 1f)
        assertEquals("Left inset in pixels", 2f * density, bounds.left - slot.left, 1f)
        assertEquals("Right inset in pixels", 2f * density, slot.right - bounds.right, 1f)
        assertEquals("Image center on the wrapped line", slot.center.y, bounds.center.y, 1f)
        assertTrue("Visible text should flank the image", left.center in node.boundsInRoot &&
            right.center in node.boundsInRoot && left.right <= bounds.left && bounds.right <= right.left)
        assertEmoteColor(automation, image, Color.GREEN)
    }

    private fun assertEmoteAtEdge(
        automation: UiAutomation, input: SemanticsNodeInteraction,
        visible: String, clipped: String, color: Int, atBottom: Boolean,
    ) {
        val image = editorEmote(visible).assertIsDisplayed()
        val viewport = input.fetchSemanticsNode().boundsInRoot
        val bounds = image.fetchSemanticsNode().boundsInRoot
        val distanceToEdge = if (atBottom) viewport.bottom - bounds.center.y else bounds.center.y - viewport.top
        assertTrue("$visible should be inside the editor at its expected edge. Image $bounds, editor $viewport",
            bounds.center in viewport && distanceToEdge <= bounds.height * 1.5f)
        editorEmote(clipped).assertIsNotDisplayed()
        assertEmoteColor(automation, image, color)
    }

    private fun assertEmoteColor(automation: UiAutomation, image: SemanticsNodeInteraction, color: Int) {
        compose.waitUntil(5_000) {
            val node = image.fetchSemanticsNode()
            val center = node.positionOnScreen + (node.boundsInRoot.center - node.positionInRoot)
            // UiAutomation can capture the on-screen dialog on API 26.
            val screenshot = checkNotNull(automation.takeScreenshot())
            try {
                val x = center.x.roundToInt()
                val y = center.y.roundToInt()
                x in 0 until screenshot.width && y in 0 until screenshot.height && screenshot.getPixel(x, y) == color
            } finally {
                screenshot.recycle()
            }
        }
    }

    private fun tapEndOfEmoteLine(input: SemanticsNodeInteraction, token: String, expectedOffset: Int) {
        val image = editorEmote(token).fetchSemanticsNode().boundsInRoot
        val viewport = input.fetchSemanticsNode().boundsInRoot
        // Both emotes end their line. A tap to the right at the image's height must put the caret after that emote.
        val point = Offset(viewport.left + viewport.width * .8f, image.center.y)
        assertTrue("Tap $point should be visible and to the right of $image", point in viewport && point.x > image.right)
        input.performTouchInput { click(point - viewport.topLeft) }
        assertCaret(input, expectedOffset)
    }

    private fun assertInputText(input: SemanticsNodeInteraction, expected: String) {
        assertEquals(expected, input.fetchSemanticsNode().config[SemanticsProperties.InputText].text)
    }

    private fun assertCaret(input: SemanticsNodeInteraction, expectedOffset: Int) {
        assertEquals(TextRange(expectedOffset), input.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
    }

    private fun png(directory: File, name: String, color: Int): String {
        val file = File(directory, name)
        val bitmap = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(color)
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            bitmap.recycle()
        }
        return Uri.fromFile(file).toString()
    }

    private companion object {
        const val FIRST = "[首图表情]"
        const val MIDDLE = "[行中表情]"
        const val LAST = "[末图表情]"
        const val PLACEHOLDER = "\uFFFC"
    }
}
