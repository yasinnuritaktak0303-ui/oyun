package com.apkatolyesi.app.ui.editor

/**
 * Basit, tek geçişli renklendirici. Amaç tam bir ayrıştırıcı değil, görünen bölgeyi hızlıca
 * okunur hâle getirmektir. HTML içinde <script> ve <style> blokları ilgili dile göre renklendirilir.
 */
object SyntaxHighlighter {

    enum class TokenType { TAG, ATTRIBUTE, STRING, COMMENT, KEYWORD, NUMBER, PROPERTY }

    data class Token(val start: Int, val end: Int, val type: TokenType)

    private val JS_KEYWORDS = setOf(
        "var", "let", "const", "function", "return", "if", "else", "for", "while", "do", "switch", "case", "break",
        "continue", "new", "this", "class", "extends", "super", "import", "export", "from", "default", "try", "catch",
        "finally", "throw", "typeof", "instanceof", "in", "of", "null", "undefined", "true", "false", "async", "await",
        "yield", "delete", "void", "static", "get", "set",
    )

    fun tokenize(text: String, language: CodeLanguage): List<Token> {
        val out = ArrayList<Token>()
        when (language) {
            CodeLanguage.HTML -> html(text, out)
            CodeLanguage.CSS -> css(text, 0, text.length, out)
            CodeLanguage.JS -> js(text, 0, text.length, out)
            CodeLanguage.PLAIN -> Unit
        }
        return out
    }

    private fun html(text: String, out: MutableList<Token>) {
        var i = 0
        val n = text.length
        while (i < n) {
            when {
                text.startsWith("<!--", i) -> {
                    val end = text.indexOf("-->", i + 4).let { if (it < 0) n else it + 3 }
                    out += Token(i, end, TokenType.COMMENT)
                    i = end
                }
                text[i] == '<' && i + 1 < n && (text[i + 1].isLetter() || text[i + 1] == '/' || text[i + 1] == '!') -> {
                    val tagEnd = findTagEnd(text, i)
                    tag(text, i, tagEnd, out)
                    val nameStart = if (text[i + 1] == '/') i + 2 else i + 1
                    var nameEnd = nameStart
                    while (nameEnd < tagEnd && (text[nameEnd].isLetterOrDigit() || text[nameEnd] == '-')) nameEnd++
                    val name = text.substring(nameStart, nameEnd).lowercase()
                    i = tagEnd
                    if (text[nameStart - 1] != '/' && (name == "script" || name == "style")) {
                        val close = text.indexOf("</$name", i, ignoreCase = true).let { if (it < 0) n else it }
                        if (name == "script") js(text, i, close, out) else css(text, i, close, out)
                        i = close
                    }
                }
                else -> i++
            }
        }
    }

    private fun findTagEnd(text: String, start: Int): Int {
        var i = start + 1
        var quote = 0.toChar()
        while (i < text.length) {
            val c = text[i]
            if (quote != 0.toChar()) {
                if (c == quote) quote = 0.toChar()
            } else if (c == '"' || c == '\'') {
                quote = c
            } else if (c == '>') {
                return i + 1
            }
            i++
        }
        return text.length
    }

    private fun tag(text: String, start: Int, end: Int, out: MutableList<Token>) {
        var i = start + 1
        if (i < end && (text[i] == '/' || text[i] == '!')) i++
        while (i < end && (text[i].isLetterOrDigit() || text[i] == '-' || text[i] == ':')) i++
        out += Token(start, i, TokenType.TAG)
        while (i < end) {
            val c = text[i]
            when {
                c == '"' || c == '\'' -> {
                    val close = text.indexOf(c, i + 1).let { if (it < 0 || it >= end) end else it + 1 }
                    out += Token(i, close, TokenType.STRING)
                    i = close
                }
                c.isLetter() || c == '-' || c == '_' || c == '@' || c == ':' -> {
                    val s = i
                    while (i < end && (text[i].isLetterOrDigit() || text[i] == '-' || text[i] == '_' || text[i] == ':' || text[i] == '@' || text[i] == '.')) i++
                    out += Token(s, i, TokenType.ATTRIBUTE)
                }
                c == '>' || c == '/' -> {
                    out += Token(i, i + 1, TokenType.TAG)
                    i++
                }
                else -> i++
            }
        }
    }

    private fun css(text: String, from: Int, to: Int, out: MutableList<Token>) {
        var i = from
        var inBlock = false
        while (i < to) {
            val c = text[i]
            when {
                text.startsWith("/*", i) -> {
                    val end = text.indexOf("*/", i + 2).let { if (it < 0 || it >= to) to else it + 2 }
                    out += Token(i, end, TokenType.COMMENT)
                    i = end
                }
                c == '"' || c == '\'' -> i = string(text, i, to, out)
                c == '{' -> { inBlock = true; i++ }
                c == '}' -> { inBlock = false; i++ }
                c == '@' -> {
                    val s = i
                    i++
                    while (i < to && (text[i].isLetter() || text[i] == '-')) i++
                    out += Token(s, i, TokenType.KEYWORD)
                }
                inBlock && (c.isLetter() || c == '-') -> {
                    val s = i
                    while (i < to && (text[i].isLetterOrDigit() || text[i] == '-')) i++
                    var j = i
                    while (j < to && text[j] == ' ') j++
                    if (j < to && text[j] == ':') out += Token(s, i, TokenType.PROPERTY)
                }
                c.isDigit() || (c == '#' && inBlock) -> {
                    val s = i
                    i++
                    while (i < to && (text[i].isLetterOrDigit() || text[i] == '.' || text[i] == '%')) i++
                    out += Token(s, i, TokenType.NUMBER)
                }
                !inBlock && (c.isLetter() || c == '.' || c == '#') -> {
                    val s = i
                    while (i < to && text[i] != '{' && text[i] != ',' && text[i] != '\n' && !text.startsWith("/*", i)) i++
                    out += Token(s, i, TokenType.TAG)
                }
                else -> i++
            }
        }
    }

    private fun js(text: String, from: Int, to: Int, out: MutableList<Token>) {
        var i = from
        while (i < to) {
            val c = text[i]
            when {
                text.startsWith("//", i) -> {
                    val end = text.indexOf('\n', i).let { if (it < 0 || it > to) to else it }
                    out += Token(i, end, TokenType.COMMENT)
                    i = end
                }
                text.startsWith("/*", i) -> {
                    val end = text.indexOf("*/", i + 2).let { if (it < 0 || it >= to) to else it + 2 }
                    out += Token(i, end, TokenType.COMMENT)
                    i = end
                }
                c == '"' || c == '\'' || c == '`' -> i = string(text, i, to, out)
                c.isDigit() -> {
                    val s = i
                    while (i < to && (text[i].isLetterOrDigit() || text[i] == '.' || text[i] == '_')) i++
                    out += Token(s, i, TokenType.NUMBER)
                }
                c.isLetter() || c == '_' || c == '$' -> {
                    val s = i
                    while (i < to && (text[i].isLetterOrDigit() || text[i] == '_' || text[i] == '$')) i++
                    if (text.substring(s, i) in JS_KEYWORDS) out += Token(s, i, TokenType.KEYWORD)
                }
                else -> i++
            }
        }
    }

    private fun string(text: String, start: Int, to: Int, out: MutableList<Token>): Int {
        val quote = text[start]
        var i = start + 1
        while (i < to) {
            val c = text[i]
            if (c == '\\') {
                i += 2
                continue
            }
            if (c == quote) {
                i++
                break
            }
            if (c == '\n' && quote != '`') break
            i++
        }
        val end = i.coerceAtMost(to)
        out += Token(start, end, TokenType.STRING)
        return end
    }
}
