package com.example.piliplus

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.designsystem.ReportDialog
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ReportDialogTest {
    @get:Rule val compose = createComposeRule()

    @Test fun optionalCommentDescriptionAcceptsAnEmptySubmissionAndKeepsTypedDetails() {
        val submissions = mutableListOf<String?>()
        compose.setContent {
            PiliPlusTheme {
                ReportDialog(
                    reasons = mapOf("" to mapOf(1 to "垃圾广告", 22 to "虚假不实信息*")),
                    onDismiss = {},
                    onSubmit = { _, description, _ -> submissions += description },
                    showDescription = { true },
                    descriptionRequired = { it == 22 },
                )
            }
        }

        val submit = compose.onNodeWithText("确定")
        val details = compose.onNode(hasSetTextAction())
        details.assertDoesNotExist()
        compose.onNodeWithText("垃圾广告").performClick()
        details.assertExists()
        submit.performClick()
        compose.onNodeWithText("虚假不实信息*").performClick()
        submit.performClick()
        compose.onNodeWithText("理由不能为空").assertExists()
        compose.onNodeWithText("垃圾广告").performClick()
        compose.onNodeWithText("理由不能为空").assertDoesNotExist()
        details.performTextInput("补充说明")
        submit.performClick()
        compose.runOnIdle { assertEquals(listOf(null, "补充说明"), submissions) }
    }

    @Test fun hiddenDescriptionIsNotSubmittedButIsRestoredWhenShownAgain() {
        val submissions = mutableListOf<Pair<Int, String?>>()
        compose.setContent {
            PiliPlusTheme {
                ReportDialog(
                    reasons = mapOf("" to mapOf(1 to "违法违禁", 11 to "其它*")),
                    onDismiss = {},
                    onSubmit = { reason, description, _ -> submissions += reason to description },
                    showDescription = { it == 11 },
                    descriptionRequired = { it == 11 },
                )
            }
        }

        val details = compose.onNode(hasSetTextAction())
        val submit = compose.onNodeWithText("确定")
        details.assertDoesNotExist()
        compose.onNodeWithText("其它*").performClick()
        submit.performClick()
        compose.onNodeWithText("理由不能为空").assertExists()
        compose.runOnIdle { assertEquals(emptyList<Pair<Int, String?>>(), submissions) }
        details.performTextInput("具体说明")

        compose.onNodeWithText("违法违禁").performScrollTo().performClick()
        details.assertDoesNotExist()
        submit.performClick()
        compose.onNodeWithText("其它*").performClick()
        details.assertTextContains("具体说明")
        submit.performClick()
        compose.runOnIdle { assertEquals(listOf(1 to null, 11 to "具体说明"), submissions) }
    }
}
