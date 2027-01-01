package com.example.piliplus.feature.browse

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.toTextFieldBuffer
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReplyDraftTest {
    @Test fun dynamicVoteReplacesTheSelectionAndRemovingItKeepsNearbyRichText() {
        val original = ReplyDraft().insert("@作者 ", "作者", mid = 42).insert("替换").insertEmote("[笑]", null)
        val draft = original.edit(original.value.copy(selection = TextRange(4, 6))).insertVote("88", "新投票")
        assertEquals("@作者 我发起了一个投票 新投票 [笑]", draft.value.text)
        val vote = checkNotNull(draft.vote)
        assertEquals(TextRange(vote.end), draft.value.selection)
        assertEquals(listOf(2L, 1L, 1L, 4L, 1L, 9L), draft.dynamicContents().map { it.number("type") })
        assertEquals("88", draft.dynamicContents()[3].str("biz_id"))
        val removed = draft.insert("", range = TextRange(vote.start, vote.end))
        assertNull(removed.vote)
        assertEquals("@作者 我发起了一个投票[笑]", removed.message)
        assertEquals(listOf(2L, 1L, 1L, 9L), removed.dynamicContents().map { it.number("type") })
    }

    @Test fun clipboardExpandsOnlySelectedImagesAndPreservesLiteralSpacesAndDisplayedNames() {
        val draft = ReplyDraft().insertEmote("[外]", "outside").insert("前\u2003").insertEmote("[甲]", "a")
            .insert("标题 ", "https://example.com ").insert("@名字 ", "名字", mid = 42)
            .insertEmote("[乙]", "b").insertEmote("[笑]", null).insert("后")
        val selected = draft.copy(value = draft.value.copy(selection = TextRange(draft.value.text.length - 1, 1)))
        val visual = "前\u2003\u2003标题 @名字 \u2003[笑]"
        assertEquals("前\u2003[甲]标题 @名字 [乙][笑]", selected.clipboardText(visual))
        assertNull(draft.clipboardText(visual))
        assertNull(selected.clipboardText(visual.replace('前', '另')))
        assertNull(selected.clipboardText("前\u2003"))
    }

    @Test fun cropReplacesOnlyTheOriginalSelection() {
        val draft = ReplyDraft(pictures = listOf("a", "b", "b"))
        assertEquals(listOf("a", "cropped", "b"), draft.withCrop(1, "b", "cropped")?.pictures)
        assertEquals(null, draft.withCrop(1, "a", "cropped"))
        assertEquals(null, draft.withCrop(3, "b", "cropped"))
        assertEquals(listOf("a", "b", "b"), draft.pictures)
    }

    private val dispatcher = StandardTestDispatcher()

    @Before fun setMainDispatcher() { Dispatchers.setMain(dispatcher) }
    @After fun resetMainDispatcher() { Dispatchers.resetMain() }

    @Test fun mentionPickerReplacesOnlyTheTypedAtAndKeepsEverySelectedAccount() {
        val users = listOf(ReplyMention("甲", 11L), ReplyMention("乙", 22L))
        val draft = ReplyDraft(value = TextFieldValue("前@后", TextRange(2)))
        val typed = draft.insertMentions(users, typedAt = true)
        assertEquals("前@甲 @乙 后", typed.message)
        assertEquals(mapOf("甲" to 11L, "乙" to 22L), typed.mentions)
        assertEquals("前@@甲 @乙 后", draft.insertMentions(users, typedAt = false).message)
        assertEquals(draft, draft.insertMentions(emptyList(), typedAt = true))
    }

    @Test fun mentionAndTitleKeepTheirSubmittedTextAndMentionMid() {
        val mention = "名字"
        val title = "标题 "
        val draft = ReplyDraft(value = TextFieldValue("中文🙂 ", TextRange(5)))
            .insert("@$mention ", mention, mid = 9_223_372_036_854_775_000L)
            .insert(title, "https://example.com/video ")

        assertEquals("中文🙂 @名字 标题 ", draft.value.text)
        assertEquals("中文🙂 @名字 https://example.com/video ", draft.message)
        assertEquals(mapOf(mention to 9_223_372_036_854_775_000L), draft.mentions)
    }

    @Test fun imageEmoteUsesFlutterPlaceholderAndSubmitsRawText() {
        val draft = ReplyDraft().insertEmote("[微笑]", "https://example.com/emote.png")
        assertEquals("\uFFFC", draft.value.text)
        assertEquals("[微笑]", draft.message)
    }

    @Test fun textEmoteSnapsTheCaretAndDeletesAsOneBlockWhileTypedTextKeepsItsCharacters() {
        val draft = ReplyDraft().insert("[笑]").insertEmote("[笑]", null)
        assertEquals("[笑][笑]", draft.message)
        assertTrue(draft.blocks.single().emote)
        assertEquals(TextRange(3), draft.edit(draft.value.copy(selection = TextRange(4))).value.selection)
        assertEquals(TextRange(6), draft.edit(draft.value.copy(selection = TextRange(5))).value.selection)

        val removed = draft.edit(TextFieldValue("[笑][笑", TextRange(5)), TextRange(5, 6))
        assertEquals(TextFieldValue("[笑]", TextRange(3)), removed.value)
        assertTrue(removed.blocks.isEmpty())
        assertEquals("[笑", removed.edit(TextFieldValue("[笑", TextRange(2)), TextRange(2, 3)).message)
    }

    @Test fun insertionWithInvalidSelectionAppendsAtEnd() {
        val draft = ReplyDraft(value = TextFieldValue("原文", TextRange(99)))
            .insert("追加")
        assertEquals("原文追加", draft.value.text)
        assertEquals(TextRange(4), draft.value.selection)
    }

    @Test fun editBeforeMentionMovesItsRangeAndDeletingItDropsItsMid() {
        val mid = 9_223_372_036_854_775_000L
        val mention = "名字"
        val original = ReplyDraft(value = TextFieldValue("🙂 ", TextRange(3)))
            .insert("@$mention ", mention, mid = mid)
        val edited = original.edit(original.value.copy(selection = TextRange.Zero))
            .edit(TextFieldValue("中文🙂 @$mention ", TextRange(2)), TextRange.Zero)
        assertEquals("中文🙂 @名字 ", edited.message)
        assertEquals(mapOf(mention to mid), edited.mentions)

        val selected = edited.edit(edited.value.copy(selection = TextRange(5, 9)))
        val deleted = selected.edit(TextFieldValue("中文🙂 ", TextRange(5)), selected.value.selection)
        assertEquals("中文🙂 ", deleted.message)
        assertTrue(deleted.mentions.isEmpty())
    }

    @Test fun deletingSelectedMentionDoesNotTransferMidToIdenticalPlainText() {
        val mention = "@名字 "
        val original = ReplyDraft().insert(mention, "名字", mid = 42).insert(mention)
        val selected = original.edit(original.value.copy(selection = TextRange(0, mention.length)))
        val edited = selected.edit(TextFieldValue(mention, TextRange.Zero), selected.value.selection)

        assertEquals(mention, edited.message)
        assertTrue(edited.blocks.isEmpty())
        assertTrue(edited.mentions.isEmpty())
    }

    @Test fun insertingIdenticalPlainTextBeforeMentionShiftsOnlyTheOriginalBlock() {
        val mention = "@名字 "
        val original = ReplyDraft().insert(mention, "名字", mid = 42)
        val atStart = original.edit(original.value.copy(selection = TextRange.Zero))
        val edited = atStart.edit(TextFieldValue(mention + mention, TextRange(mention.length)), TextRange.Zero)

        assertEquals(mention + mention, edited.message)
        assertEquals(original.blocks.single().copy(start = mention.length, end = mention.length * 2),
            edited.blocks.single())
        assertEquals(mapOf("名字" to 42L), edited.mentions)
    }

    @Test fun backspaceAtMentionEndRemovesTheWholeMentionAndItsTrailingSpace() {
        val mention = ReplyDraft(value = TextFieldValue("前后", TextRange(1)))
            .insert("@名字 ", "名字", mid = 42)

        val deleted = mention.edit(TextFieldValue("前@名字后", TextRange(4)), TextRange(4, 5))
        assertEquals(TextFieldValue("前后", TextRange(1)), deleted.value)
        assertEquals("前后", deleted.message)
        assertTrue(deleted.mentions.isEmpty())
    }

    @Test fun imeCommitFromAComposingRegionAwayFromTheCaretEditsTheWholeMention() {
        val draft = ReplyDraft(value = TextFieldValue("前后文", TextRange(1)))
            .insert("@名字 ", "名字", mid = 42)
        val composing = draft.edit(draft.value.copy(selection = TextRange(7), composition = TextRange(4, 5)))
        assertEquals(TextRange(7), composing.value.selection)
        assertEquals(TextRange(4, 5), composing.value.composition)

        val removed = composing.edit(TextFieldValue("前@名字后文", TextRange(4)), checkNotNull(composing.value.composition))
        assertEquals(TextFieldValue("前后文", TextRange(1)), removed.value)
        assertEquals("前后文", removed.message)
        assertTrue(removed.mentions.isEmpty())

        val replaced = composing.edit(TextFieldValue("前@名字新后文", TextRange(5), TextRange(4, 5)), checkNotNull(composing.value.composition))
        assertEquals(TextFieldValue("前新后文", TextRange(2), TextRange(1, 2)), replaced.value)
        assertEquals("前新后文", replaced.message)
        assertTrue(replaced.mentions.isEmpty())
    }

    @Test fun pastingTheSameTextRemovesOnlyTheReplacedMetadataWhileCollapsingKeepsIt() {
        val draft = ReplyDraft().insert("标题 ", "https://example.com/42 ").insert("@名字 ", "名字", mid = 42)
        val field = TextFieldState(draft.value.text, TextRange(0, 3))
        val move = field.toTextFieldBuffer().apply { selection = TextRange(3) }
        assertEquals(draft.blocks, draft.edit(move).blocks)

        val paste = field.toTextFieldBuffer().apply {
            replace(0, 3, "标题 ")
            selection = TextRange(3)
        }
        val plainTitle = draft.edit(paste)
        assertEquals("标题 @名字 ", plainTitle.message)
        assertEquals(mapOf("名字" to 42L), plainTitle.mentions)
        val pasteMention = TextFieldState(plainTitle.value.text, TextRange(7, 3)).toTextFieldBuffer().apply {
            replace(3, 7, "@名字 ")
            selection = TextRange(7)
        }
        val plain = plainTitle.edit(pasteMention)
        assertTrue(plain.blocks.isEmpty())
        assertTrue(plain.mentions.isEmpty())
        assertEquals(draft.value.text, plain.message)
    }

    @Test fun batchedPartialDeletionRemovesTheWholeMentionAndKeepsTheOtherEdit() {
        val draft = ReplyDraft().insert("前").insert("@名字 ", "名字", mid = 42).insert("后文")
        val input = TextFieldState(draft.value.text).toTextFieldBuffer().apply {
            replace(7, 7, "!")
            replace(4, 5, "")
            selection = TextRange(4)
        }
        assertEquals(2, input.changes.changeCount)
        val edited = draft.edit(input)
        assertEquals(TextFieldValue("前后文!", TextRange(1)), edited.value)
        assertEquals("前后文!", edited.message)
        assertTrue(edited.mentions.isEmpty())
    }

    @Test fun twoReplacementsInsideOneTokenKeepBothInsertionsAndTheNextToken() {
        val draft = ReplyDraft().insert("前").insert("@名字 ", "名字", mid = 42)
            .insert("标题 ", "https://example.com/42 ")
        val input = TextFieldState(draft.value.text).toTextFieldBuffer().apply {
            replace(4, 5, "乙")
            replace(1, 2, "甲甲")
            selection = TextRange(3)
        }
        assertEquals(2, input.changes.changeCount)
        val edited = draft.edit(input)
        assertEquals(TextFieldValue("前甲甲乙标题 ", TextRange(3)), edited.value)
        assertEquals("前甲甲乙https://example.com/42 ", edited.message)
        assertTrue(edited.mentions.isEmpty())
        assertEquals(4, edited.blocks.single().start)
    }

    @Test fun independentEditsOnBothSidesKeepTheUnchangedMention() {
        val draft = ReplyDraft().insert("前").insert("@名字 ", "名字", mid = 42).insert("后")
        val input = TextFieldState(draft.value.text).toTextFieldBuffer().apply {
            replace(5, 6, "之后")
            replace(0, 1, "之前")
        }
        val edited = draft.edit(input)
        assertEquals("之前@名字 之后", edited.message)
        assertEquals(mapOf("名字" to 42L), edited.mentions)
        assertEquals(draft.blocks.single().copy(start = 2, end = 6), edited.blocks.single())
    }

    @Test fun forwardDeleteFromMentionStartKeepsIdenticalPlainTextAndShiftsTheNextBlock() {
        val text = "@名字 "
        val original = ReplyDraft().insert(text).insert(text, "名字", mid = 42)
            .insert("标题 ", "https://example.com/video ")
        val atStart = original.edit(original.value.copy(selection = TextRange(text.length)))

        val deleted = atStart.edit(TextFieldValue(text + "名字 标题 ", TextRange(text.length)), TextRange(text.length, text.length + 1))
        assertEquals(TextFieldValue(text + "标题 ", TextRange(text.length)), deleted.value)
        assertEquals(text + "https://example.com/video ", deleted.message)
        assertTrue(deleted.mentions.isEmpty())
        assertEquals(text.length, deleted.blocks.single().start)
    }

    @Test fun reverseDragSnapsToRichTextEdgesAndReplacementRemovesOnlySelectedBlocks() {
        val original = ReplyDraft().insert("前").insert("标题 ", "https://example.com/video ")
            .insert("@名字 ", "名字", mid = 42).insert("后")
        val selected = original.edit(original.value.copy(selection = TextRange(3, 2)))
        assertEquals(TextRange(4, 1), selected.value.selection)

        val replaced = selected.edit(TextFieldValue("前新@名字 后", TextRange(2), TextRange(1, 2)), selected.value.selection)
        assertEquals(TextFieldValue("前新@名字 后", TextRange(2), TextRange(1, 2)), replaced.value)
        assertEquals("前新@名字 后", replaced.message)
        assertEquals(mapOf("名字" to 42L), replaced.mentions)
        assertEquals(2, replaced.blocks.single().start)
    }

    @Test fun deletingTheOnlyMentionLeavesNoSendableMessage() {
        val original = ReplyDraft().insert("@名字 ", "名字", mid = 42)
        val deleted = original.edit(TextFieldValue("@名字", TextRange(3)), TextRange(3, 4))

        assertEquals(TextFieldValue(), deleted.value)
        assertTrue(deleted.message.isBlank())
        assertTrue(deleted.blocks.isEmpty())
    }

    @Test fun ambiguousInteriorChangesDoNotReattachMentionFormulaOrImageMetadata() {
        var draft = ReplyDraft(value = TextFieldValue("a x b y c z d", TextRange(13)))
            .insert("@名字", "名字", mid = 42, range = TextRange(2, 3))
        val formulaStart = draft.value.text.indexOf('y')
        draft = draft.insert("α", "\$\\alpha\$", formula = true,
            range = TextRange(formulaStart, formulaStart + 1))
        val imageStart = draft.value.text.indexOf('z')
        draft = draft.insert("￼", "[微笑]", image = "https://example.com/emote.png",
            range = TextRange(imageStart, imageStart + 1))

        val edited = draft.edit(TextFieldValue("A @名字 B α C ￼ D", TextRange(15)))

        assertEquals(edited.value.text, edited.message)
        assertTrue(edited.blocks.isEmpty())
        assertTrue(edited.mentions.isEmpty())
    }

    @Test fun formulaSubmitsDisplayedTextAndRestoresSourceWhenToggledOff() {
        val source = "中文🙂 $\\alpha_2$"
        val original = ReplyDraft(value = TextFieldValue(source, TextRange(source.length)))
        val converted = original.toggleFormulas {}

        assertEquals(source, original.message)
        assertEquals("中文🙂 α₂", converted.value.text)
        assertEquals(converted.value.text, converted.message)
        assertEquals(source.substring(5), converted.blocks.single().raw)
        assertEquals(original, converted.toggleFormulas {})
    }

    @Test fun viewModelKeepsDraftsSeparateAndRetainsFailuresUntilSuccess() = runTest(dispatcher) {
        val actions = mutableListOf<BrowseAction>()
        var failNextSend = true
        val source = object : BrowseDataSource {
            override val capabilities = setOf("sendReply")
            override suspend fun load(request: BrowseRequest) = BrowsePage(emptyList())
            override suspend fun perform(action: BrowseAction): BrowseActionResult {
                actions += action
                if (failNextSend) {
                    failNextSend = false
                    error("发送失败")
                }
                return BrowseActionResult("发送成功", refresh = false)
            }
        }
        val model = BrowseViewModel(source, "replyDetail", emptyMap(), 42L, loadImmediately = false)
        val child = BrowseItem("child", "子评论", kind = BrowseKind.Reply)

        model.openReplyEditor(null)
        model.changeReply(ReplyDraft().insert("主评论草稿"))
        model.closeReplyEditor()
        model.openReplyEditor(child)
        assertEquals("", requireNotNull(model.editor.value).message)
        model.changeReply(requireNotNull(model.editor.value).insert("子评论草稿"))
        model.closeReplyEditor()
        model.openReplyEditor(null)
        assertEquals("主评论草稿", requireNotNull(model.editor.value).message)
        model.perform("sendReply")
        runCurrent()
        assertEquals("发送失败", model.state.value.notice)
        assertEquals("主评论草稿", requireNotNull(model.editor.value).message)

        model.perform("sendReply")
        advanceUntilIdle()
        assertNull(model.editor.value)
        assertEquals("主评论草稿", actions.last().values["message"])
        model.openReplyEditor(child)
        assertEquals("子评论草稿", requireNotNull(model.editor.value).message)
    }
}
