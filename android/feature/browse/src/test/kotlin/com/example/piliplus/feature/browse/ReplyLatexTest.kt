package com.example.piliplus.feature.browse

import org.junit.Assert.assertEquals
import org.junit.Test

class ReplyLatexTest {
    @Test fun convertsInlineDisplayAndEscapedDelimiters() {
        val text = "A $" + "x_i^2$ / $$\\frac{a+b}{c}$$ / \\\$literal"
        val (formulas, warnings) = replyFormulas(text)
        assertEquals(listOf("xᵢ²", "(a+b)/c"), formulas.map { it.converted })
        assertEquals(listOf("\$x_i^2\$", "\$\$\\frac{a+b}{c}\$\$"), formulas.map { text.substring(it.start, it.end) })
        assertEquals(emptyList<String>(), warnings)
        assertEquals(true, text.endsWith("\\\$literal"))
    }

    @Test fun malformedFormulaStaysUnspannedAndUnknownMacroWarns() {
        val (badSpans, badWarnings) = replyFormulas("bad \${x$")
        assertEquals(emptyList<ReplyFormula>(), badSpans)
        assertEquals(listOf("缺少闭合定界符 }"), badWarnings)

        val (unknown, warnings) = replyFormulas("$" + "\\mystery{q}$")
        assertEquals("\\mystery{q}", unknown.single().converted)
        assertEquals(listOf("未知宏：\\mystery"), warnings)
    }

    @Test fun mapsSymbolsStylesAccentsAndNestedScripts() {
        val (formulas, warnings) = replyFormulas("$" + "\\alpha + \\mathbf{Ab2} + \\hat{x} + x_{i_1}^{n+1}$")
        assertEquals("α + 𝐀𝐛𝟐 + x̂ + x_(i₁)ⁿ⁺¹", formulas.single().converted)
        assertEquals(emptyList<String>(), warnings)
    }

    @Test fun keepsSpaceAfterScriptWhenFollowingTextHasNoScript() {
        val (formulas, warnings) = replyFormulas("$" + "x_i foo$")
        assertEquals("xᵢ foo", formulas.single().converted)
        assertEquals(emptyList<String>(), warnings)
    }

    @Test fun keepsFlutterLatexCorpusEdgeEntriesAndCommandFamilies() {
        assertEquals("A", ReplyLatexData.sym["Alpha"])
        assertEquals("≤", ReplyLatexData.sym["leeq"])
        assertEquals("ᵀ", ReplyLatexData.supMap["T"])
        assertEquals("ₕ", ReplyLatexData.subMap["h"])
        assertEquals(0x1D5A0 to 0x1D5BA, ReplyLatexData.styleOffsets["sans"])
        assertEquals(0x1D7F6, ReplyLatexData.digitOffsets["monospace"])
        assertEquals(0x210e, ReplyLatexData.styleExceptions["italic"]?.get("h"))
        assertEquals(0x210a, ReplyLatexData.styleExceptions["script"]?.get("g"))
        assertEquals("bold-italic", ReplyLatexData.styleCmds["mathbfit"])
        assertEquals("\u20d7", ReplyLatexData.accents["overrightarrow"])
        assertEquals(setOf("text", "mathrm", "rm", "operatorname", "emph", "mathnormal"), ReplyLatexData.plainCmds)
        assertEquals(setOf("sqrt"), ReplyLatexData.optCmds)
        assertEquals(setOf("pmatrix", "matrix", "bmatrix", "vmatrix", "Vmatrix", "smallmatrix"), ReplyLatexData.matrixEnvs)
        assertEquals("", ReplyLatexData.voidCmds["Bigg"])
        assertEquals(" ", ReplyLatexData.voidCmds[","])
    }

    @Test fun convertsFlutterCommandFamiliesAndEveryMatrixEnvironment() {
        val input = "$" + "\\text{plain}+\\mathbb{R}+\\overrightarrow{x}+\\sqrt[3]{y}+\\quad\\!\\begin{matrix}a\\end{matrix}$"
        val (formulas, warnings) = replyFormulas(input)
        assertEquals("plain+ℝ+x⃗+³√y+ [ a ]", formulas.single().converted)
        assertEquals(emptyList<String>(), warnings)

        for (environment in ReplyLatexData.matrixEnvs) {
            val matrix = replyFormulas("$" + "\\begin{$environment}a\\end{$environment}$").first.single()
            assertEquals("[ a ]", matrix.converted)
        }
    }

    @Test fun convertsRootsFractionsAndMatrices() {
        val (formulas, warnings) = replyFormulas("$" + "\\frac{a+b}{c} + \\sqrt[3]{xy} + \\begin{matrix}a&b\\\\c&d\\end{matrix}$")
        val pad = ReplyLatexData.padChar
        val rowA = "│" + pad.repeat(2) + "a" + pad.repeat(2) + pad + pad.repeat(2) + "b" + pad.repeat(2) + "│"
        val rowC = rowA.replace("a", "c").replace("b", "d")
        val matrix = "┌" + pad.repeat(11) + "┐\n" + rowA + "\n" + rowC + "\n└" + pad.repeat(11) + "┘"
        assertEquals("(a+b)/c + ³√(xy) + " + matrix, formulas.single().converted)
        assertEquals(emptyList<String>(), warnings)
    }

    @Test fun preservesEscapedFormulaDelimitersAndSpanOffsets() {
        val prefix = "\\\$literal "
        val text = prefix + "\$\\{x\\}_i\$ end"
        val (formulas, warnings) = replyFormulas(text)
        assertEquals("{x}ᵢ", formulas.single().converted)
        assertEquals(prefix.length, formulas.single().start)
        assertEquals(text.indexOf("$ end") + 1, formulas.single().end)
        assertEquals(emptyList<String>(), warnings)
    }
}
