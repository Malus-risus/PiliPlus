package com.example.piliplus.feature.browse

internal data class ReplyFormula(val start: Int, val end: Int, val converted: String)

internal fun replyFormulas(text: String): Pair<List<ReplyFormula>, List<String>> {
    val formulas = mutableListOf<ReplyFormula>()
    val warnings = mutableListOf<String>()
    var i = 0
    while (i < text.length) {
        if (text[i] == '\\' && i + 1 < text.length && text[i + 1] == '$') { i += 2; continue }
        if (text[i] != '$') { i++; continue }
        val display = i + 1 < text.length && text[i + 1] == '$'
        val marker = if (display) 2 else 1
        var close = i + marker
        while (close < text.length) {
            if (text[close] == '\\' && close + 1 < text.length && text[close + 1] == '$') { close += 2; continue }
            if (text[close] == '$' && (!display || close + 1 < text.length && text[close + 1] == '$')) break
            close++
        }
        if (close == text.length) { i++; continue }
        try {
            val renderer = ReplyRenderer()
            val converted = normalizeSpaces(renderer.render(ReplyParser(ReplyLexer(text.substring(i + marker, close)).run()).parse()))
            formulas += ReplyFormula(i, close + marker, converted)
            warnings += renderer.warnings
        } catch (error: ReplyParseError) { warnings += error.message.orEmpty() }
        i = close + marker
    }
    return formulas to warnings
}

private class ReplyParseError(message: String) : RuntimeException(message)
private enum class Kind { TEXT, CMD, BRACE, BRACK, SCRIPT, AMP }
private data class Token(val kind: Kind, val value: String)
private sealed interface Node
private data class Text(val value: String) : Node
private object Amp : Node
private data class Group(val items: List<Node>) : Node
private data class Command(val name: String, val optional: Group?, val args: List<Group>) : Node
private data class Script(val base: Node, val sup: Node? = null, val sub: Node? = null) : Node
private data class Environment(val name: String, val items: List<Node>) : Node

private class ReplyLexer(private val source: String) {
    private var pos = 0
    fun run(): MutableList<Token> {
        val tokens = mutableListOf<Token>()
        while (pos < source.length) when (source[pos]) {
            '\\' -> tokens += command()
            '&' -> { tokens += Token(Kind.AMP, "&"); pos++ }
            '{', '}' -> { tokens += Token(Kind.BRACE, source[pos++].toString()) }
            '[', ']' -> { tokens += Token(Kind.BRACK, source[pos++].toString()) }
            '^', '_' -> { tokens += Token(Kind.SCRIPT, source[pos++].toString()) }
            else -> {
                val start = pos
                while (pos < source.length && source[pos] !in "\\{}[]^_&") pos++
                tokens += Token(Kind.TEXT, source.substring(start, pos))
            }
        }
        return tokens
    }
    private fun command(): Token {
        pos++
        if (pos == source.length) return Token(Kind.CMD, "\\")
        val c = source[pos]
        if (c == '\\') { pos++; return Token(Kind.TEXT, "\\") }
        if (c in ReplyLatexData.literalChars) { pos++; return Token(Kind.TEXT, c.toString()) }
        if (c == '\n' || c == '\r') { pos++; return Token(Kind.TEXT, " ") }
        if (c.isLetter()) {
            val start = pos++
            while (pos < source.length && source[pos].isLetter()) pos++
            val name = source.substring(start, pos)
            if (pos < source.length && source[pos] == ' ' && name !in ReplyLatexData.symbols) pos++
            return Token(Kind.CMD, name)
        }
        pos++
        return Token(Kind.CMD, c.toString())
    }
}

private class ReplyParser(private val tokens: MutableList<Token>) {
    private var pos = 0
    fun parse(): List<Node> = sequence()
    private fun sequence(end: String? = null): List<Node> {
        val items = mutableListOf<Node>()
        while (true) {
            val token = peek() ?: if (end != null) throw ReplyParseError("缺少闭合定界符 " + if (end == "{") "}" else "]") else return items
            if (end != null && token.value == end && token.kind in listOf(Kind.BRACE, Kind.BRACK)) { pos++; return items }
            items += attachScripts(parseItem(), items.lastOrNull() is Script)
        }
    }
    private fun attachScripts(initial: Node, previousWasScript: Boolean = false): Node {
        var item = initial
        while (peek()?.kind == Kind.SCRIPT) {
            if (previousWasScript && item is Text && item.value.length > 1 && item.value.startsWith(" ") && item.value[1] !in "+-=<>...,;)") item = Text(item.value.substring(1))
            val marker = tokens[pos++].value
            val body = scriptArg() ?: Text(marker)
            item = if (marker == "^") Script(item, sup = body) else Script(item, sub = body)
        }
        return item
    }
    private fun scriptArg(): Node? {
        val token = peek() ?: return null
        if (token.kind == Kind.BRACE && token.value == "{") {
            pos++
            val items = sequence("}")
            return if (items.size == 1) items.first() else Group(items)
        }
        if (token.kind !in listOf(Kind.TEXT, Kind.CMD, Kind.BRACE, Kind.AMP)) return null
        var item = parseItem()
        if (token.kind == Kind.TEXT && item is Text && codePoints(item.value).size > 1) {
            val first = codePoints(item.value).first()
            tokens.add(pos, Token(Kind.TEXT, item.value.substring(first.length)))
            item = Text(first)
        }
        return item
    }
    private fun parseItem(): Node {
        val token = peek() ?: throw ReplyParseError("意外的输入结束")
        pos++
        return when (token.kind) {
            Kind.TEXT -> Text(token.value)
            Kind.CMD -> parseCommand(token)
            Kind.BRACE -> if (token.value == "{") Group(sequence("}")) else throw ReplyParseError("多余的闭合定界符 }")
            Kind.BRACK -> Text(token.value)
            Kind.SCRIPT -> Text(token.value)
            Kind.AMP -> Amp
        }
    }
    private fun parseCommand(token: Token): Node {
        if (token.value == "begin") return parseEnvironment()
        val optional = if (token.value in ReplyLatexData.optCmds) parseOptional() else null
        val args = if (token.value in ReplyLatexData.symbols || token.value in ReplyLatexData.voidCmds) emptyList() else requiredArgs()
        if (args.isEmpty() && token.value in ReplyLatexData.optCmds) {
            val bare = bareArg()
            if (bare != null) return Command(token.value, optional, listOf(Group(listOf(bare))))
        }
        return Command(token.value, optional, args)
    }
    private fun bareArg(): Node? {
        val token = peek() ?: return null
        if (token.kind == Kind.TEXT) {
            val stripped = token.value.trimStart(' ')
            if (stripped.isEmpty()) { pos++; return null }
            if (stripped != token.value) tokens[pos] = Token(Kind.TEXT, stripped)
        }
        var item = parseItem()
        if (item is Text && codePoints(item.value).size > 1) {
            val first = codePoints(item.value).first()
            tokens.add(pos, Token(Kind.TEXT, item.value.substring(first.length)))
            item = Text(first)
        }
        return item
    }
    private fun parseOptional(): Group? = if (peek()?.let { it.kind == Kind.BRACK && it.value == "[" } == true) { pos++; Group(sequence("]")) } else null
    private fun requiredArgs(): List<Group> {
        val args = mutableListOf<Group>()
        while (peek()?.let { it.kind == Kind.BRACE && it.value == "{" } == true) { pos++; args += Group(sequence("}")) }
        return args
    }
    private fun parseEnvironment(): Node {
        val name = requiredArgs().firstOrNull()?.let(::groupText).orEmpty()
        val items = mutableListOf<Node>()
        while (true) {
            val token = peek() ?: throw ReplyParseError("环境 " + name + " 缺少 \\end{" + name + "}")
            if (token.kind == Kind.CMD && token.value == "end") {
                pos++
                val end = requiredArgs().firstOrNull()?.let(::groupText).orEmpty()
                if (end != name) throw ReplyParseError("环境闭合不匹配: \\begin{" + name + "} 对 \\end{" + end + "}")
                return Environment(name, items)
            }
            items += attachScripts(parseItem(), items.lastOrNull() is Script)
        }
    }
    private fun groupText(node: Node): String = ((node as? Group)?.items?.singleOrNull() as? Text)?.value.orEmpty()
    private fun peek(): Token? = tokens.getOrNull(pos)
}

private class ReplyRenderer {
    val warnings = mutableListOf<String>()
    fun render(nodes: List<Node>): String = nodes.joinToString("") { emit(it) }
    private fun emit(node: Node): String = when (node) {
        is Text -> node.value
        Amp -> "&"
        is Group -> render(node.items)
        is Script -> emit(node.base) + (node.sub?.let { subscript(flat(it)) } ?: "") + (node.sup?.let { superscript(flat(it)) } ?: "")
        is Command -> emitCommand(node)
        is Environment -> emitEnvironment(node)
    }
    private fun emitCommand(command: Command): String {
        val name = command.name
        ReplyLatexData.symbols[name]?.let { return it }
        ReplyLatexData.voidCmds[name]?.let { return it }
        val args = command.args.map { render(it.items) }
        ReplyLatexData.styleCmds[name]?.let { return args.firstOrNull()?.let { value -> style(value, it) }.orEmpty() }
        if (name in ReplyLatexData.plainCmds) return args.firstOrNull().orEmpty()
        ReplyLatexData.accents[name]?.let { return (args.firstOrNull() ?: "") + it }
        val first = args.firstOrNull().orEmpty()
        return when (name) {
            "sqrt" -> { val digits = first.isNotEmpty() && first.all { it in '0'..'9' }; (command.optional?.let { superscript(render(it.items)) } ?: "") + "√" + if (first.length == 1 || digits) first else "(" + first + ")" }
            "color" -> args.drop(1).joinToString("")
            "frac", "dfrac" -> wrap(first) + "/" + wrap(args.getOrElse(1) { "" })
            "binom", "dbinom", "tbinom" -> "C(" + first + ", " + args.getOrElse(1) { "" } + ")"
            "pmod" -> "(mod " + first + ")"
            "bmod" -> "mod "
            "det" -> "det" + if (first.isEmpty()) "" else "(" + first + ")"
            "overset", "stackrel", "underset" -> args.getOrElse(1) { "" } + "(" + first + ")"
            else -> { warnings += "未知宏：\\" + name; if (args.isEmpty()) "\\" + name + " " else "\\" + name + args.joinToString("") { "{" + it + "}" } }
        }
    }
    private fun flat(node: Node): String = if (node is Group) render(node.items) else emit(node)
    private fun emitEnvironment(env: Environment): String {
        if (env.name !in ReplyLatexData.matrixEnvs) return render(env.items)
        val rows = mutableListOf<MutableList<String>>()
        var cells = mutableListOf<String>()
        val cell = StringBuilder()
        fun flush() { if (cell.isNotEmpty()) cells += cell.toString(); rows += cells; cells = mutableListOf(); cell.clear() }
        for (item in env.items) {
            if (item == Amp) { cells += cell.toString(); cell.clear() }
            else if (item is Text && item.value == "\\") flush()
            else cell.append(emit(item))
        }
        flush()
        val kept = rows.filter { row -> row.any { it.trim().isNotEmpty() } }
        if (kept.isEmpty()) return ""
        if (kept.size == 1) return "[ " + kept.first().joinToString(" ") + " ]"
        val cols = kept.maxOf { it.size }
        val widths = (0 until cols).map { col -> kept.maxOf { it.getOrElse(col) { "" }.trim().length } }
        val lineWidth = widths.sumOf { it + 4 } + cols - 1
        val pad = ReplyLatexData.padChar
        return buildString {
            append("┌").append(pad.repeat(lineWidth)).append("┐")
            for (row in kept) {
                append("\n│")
                for (col in 0 until cols) {
                    if (col > 0) append(pad)
                    val value = row.getOrElse(col) { "" }.trim()
                    val total = widths[col] + 4
                    val left = (total - value.length) / 2
                    append(pad.repeat(left)).append(value).append(pad.repeat(total - value.length - left))
                }
                append('│')
            }
            append("\n└").append(pad.repeat(lineWidth)).append('┘')
        }
    }
}

private fun superscript(value: String): String {
    val chars = codePoints(value)
    if (chars.size == 1) {
        val char = chars.single()
        val glyph = ReplyLatexData.superscripts[char] ?: ReplyLatexData.superscripts[styleCharToAscii(char)]
        return glyph ?: if (Character.isLetterOrDigit(char.codePointAt(0))) "^(" + value + ")" else value
    }
    return chars.map { ReplyLatexData.superscripts[it] ?: return "^(" + value + ")" }.joinToString("")
}
private fun subscript(value: String): String {
    val chars = codePoints(value)
    if (chars.size == 1) {
        val char = chars.single()
        val glyph = ReplyLatexData.subscripts[char]
        return glyph ?: if (Character.isLetterOrDigit(char.codePointAt(0))) "_(" + value + ")" else value
    }
    return chars.map { ReplyLatexData.subscripts[it] ?: return "_(" + value + ")" }.joinToString("")
}
private fun codePoints(value: String): List<String> = value.codePoints().toArray().map { String(Character.toChars(it)) }
private fun styleCharToAscii(char: String): String {
    val code = char.codePointAt(0)
    for ((upper, lower) in ReplyLatexData.styleOffsets.values) {
        if (code in upper until upper + 26) return ('A'.code + code - upper).toChar().toString()
        if (code in lower until lower + 26) return ('a'.code + code - lower).toChar().toString()
    }
    for (exceptions in ReplyLatexData.styleExceptions.values) for ((key, value) in exceptions) if (value == code) return key
    return char
}
private fun style(value: String, style: String): String = codePoints(value).map { char ->
    val exception = ReplyLatexData.styleExceptions[style]?.get(char)
    val offset = ReplyLatexData.styleOffsets[style]!!
    val code = char.codePointAt(0)
    when { exception != null -> exception; code in 65..90 -> offset.first + code - 65; code in 97..122 -> offset.second + code - 97; code in 48..57 -> ReplyLatexData.digitOffsets[style]?.plus(code - 48) ?: code; else -> code }
}.joinToString("") { String(Character.toChars(it)) }
private fun wrap(value: String): String = if (value.length > 1 && Regex("[+\\-= /]").containsMatchIn(value) && !isParenWrapped(value)) "(" + value + ")" else value
private fun isParenWrapped(value: String): Boolean {
    if (!value.startsWith("(") || !value.endsWith(")")) return false
    var depth = 0
    for ((index, char) in value.withIndex()) when (char) { '(' -> depth++; ')' -> { depth--; if ((depth == 0 && index != value.lastIndex) || depth < 0) return false } }
    return depth == 0
}
private fun normalizeSpaces(value: String): String = value.replace(Regex(" +"), " ")
