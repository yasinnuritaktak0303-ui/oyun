package com.apkatolyesi.app.ui.editor

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import com.apkatolyesi.app.ui.theme.CodeColors
import kotlin.math.max
import kotlin.math.min

/** Düzenlenen dosyanın dili; renklendirme kuralları buna göre seçilir. */
enum class CodeLanguage {
    HTML, CSS, JS, PLAIN;

    companion object {
        fun forPath(path: String): CodeLanguage = when (path.substringAfterLast('.', "").lowercase()) {
            "html", "htm", "xhtml", "svg", "xml" -> HTML
            "css" -> CSS
            "js", "mjs", "cjs", "json", "ts" -> JS
            else -> PLAIN
        }
    }
}

/**
 * Satır numaralı, satır kaydırmasız, yalnızca ekranda görünen bölgeyi renklendiren kod düzenleyici.
 * Büyük dosyalarda takılmamak için renklendirme kısa bir gecikmeyle ve yalnızca görünen satırlar
 * (artı küçük bir pay) için yapılır. Geri al / yinele geçmişi bu sınıf içinde tutulur.
 */
@SuppressLint("ViewConstructor")
class CodeEditText(context: Context, private val darkTheme: Boolean) : EditText(context) {

    var language: CodeLanguage = CodeLanguage.HTML
        set(value) {
            field = value
            scheduleHighlight()
        }

    /** Metin her değiştiğinde çağrılır (kaydedilmemiş değişiklik bildirimi için). */
    var onContentChanged: (() -> Unit)? = null

    /** Geri al / yinele durumunun değiştiğini bildirir. */
    var onHistoryChanged: (() -> Unit)? = null

    private val gutterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textAlign = Paint.Align.RIGHT
    }
    private val gutterBackground = Paint()
    private val gutterDivider = Paint()
    private var gutterWidth = 0
    private val gutterPadding = dp(8f)

    private val handlerMain = Handler(Looper.getMainLooper())
    private val highlightRunnable = Runnable { highlightVisible() }
    private var lastHighlightStart = -1
    private var lastHighlightEnd = -1

    // ---- Geri al / yinele ----
    private class Edit(val start: Int, val before: CharSequence, val after: CharSequence, val time: Long)

    private val undoStack = ArrayDeque<Edit>()
    private val redoStack = ArrayDeque<Edit>()
    private var applyingHistory = false
    private var pendingBefore: CharSequence? = null
    private var pendingStart = 0

    /** Üst sınıfın kurucusu geçersiz kılınan metotları alanlar hazır olmadan çağırabilir. */
    private var ready = false

    init {
        isSaveEnabled = false
        typeface = Typeface.MONOSPACE
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        gravity = Gravity.TOP or Gravity.START
        setHorizontallyScrolling(true)
        isHorizontalScrollBarEnabled = true
        isVerticalScrollBarEnabled = true
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        background = null
        setLineSpacing(0f, 1.1f)
        val textColor = if (darkTheme) 0xFFE6E6E6.toInt() else 0xFF1C1B1F.toInt()
        setTextColor(textColor)
        gutterPaint.color = if (darkTheme) 0xFF8A8A8A.toInt() else 0xFF8A8A8A.toInt()
        gutterBackground.color = if (darkTheme) 0xFF1E1E1E.toInt() else 0xFFF2F2F2.toInt()
        gutterDivider.color = if (darkTheme) 0xFF3A3A3A.toInt() else 0xFFDDDDDD.toInt()
        setBackgroundColor(if (darkTheme) 0xFF121212.toInt() else 0xFFFFFFFF.toInt())
        gutterPaint.textSize = textSize
        updateGutterWidth(1)

        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {
                if (applyingHistory) return
                pendingStart = start
                pendingBefore = s.subSequence(start, start + count).toString()
            }

            override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {
                if (applyingHistory) return
                val beforeText = pendingBefore ?: return
                pendingBefore = null
                recordEdit(pendingStart, beforeText, s.subSequence(start, start + count).toString())
            }

            override fun afterTextChanged(s: Editable) {
                updateGutterWidth(lineCount)
                lastHighlightStart = -1
                scheduleHighlight()
                onContentChanged?.invoke()
            }
        })
        ready = true
    }

    private fun dp(value: Float): Int = (value * resources.displayMetrics.density).toInt()

    private fun updateGutterWidth(lines: Int) {
        val digits = max(3, lines.toString().length)
        val width = (gutterPaint.measureText("9".repeat(digits)) + gutterPadding * 2).toInt()
        if (width != gutterWidth) {
            gutterWidth = width
            setPadding(gutterWidth + dp(6f), dp(8f), dp(12f), dp(48f))
        }
    }

    /** Dosya yüklenirken metni değiştirir ve geçmişi sıfırlar. */
    fun setDocument(text: String, lang: CodeLanguage) {
        applyingHistory = true
        language = lang
        setText(text)
        applyingHistory = false
        undoStack.clear()
        redoStack.clear()
        onHistoryChanged?.invoke()
        setSelection(0)
        scrollTo(0, 0)
        lastHighlightStart = -1
        scheduleHighlight()
    }

    fun currentText(): String = text?.toString() ?: ""

    // ---- Geçmiş ----

    private fun recordEdit(start: Int, before: CharSequence, after: CharSequence) {
        if (before.isEmpty() && after.isEmpty()) return
        val now = System.currentTimeMillis()
        val last = undoStack.lastOrNull()
        // Art arda yazılan karakterleri tek bir adımda birleştir.
        if (last != null && now - last.time < 1000 && before.isEmpty() && last.before.isEmpty() &&
            start == last.start + last.after.length && after.length == 1 && after[0] != '\n'
        ) {
            undoStack.removeLast()
            undoStack.addLast(Edit(last.start, "", last.after.toString() + after, now))
        } else {
            undoStack.addLast(Edit(start, before, after, now))
            while (undoStack.size > MAX_HISTORY) undoStack.removeFirst()
        }
        redoStack.clear()
        onHistoryChanged?.invoke()
    }

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    fun undo() {
        val edit = undoStack.removeLastOrNull() ?: return
        applyHistory(edit.start, edit.after.length, edit.before)
        redoStack.addLast(edit)
        onHistoryChanged?.invoke()
    }

    fun redo() {
        val edit = redoStack.removeLastOrNull() ?: return
        applyHistory(edit.start, edit.before.length, edit.after)
        undoStack.addLast(edit)
        onHistoryChanged?.invoke()
    }

    private fun applyHistory(start: Int, length: Int, replacement: CharSequence) {
        val editable = text ?: return
        val safeStart = start.coerceIn(0, editable.length)
        val safeEnd = (start + length).coerceIn(safeStart, editable.length)
        applyingHistory = true
        editable.replace(safeStart, safeEnd, replacement)
        applyingHistory = false
        setSelection((safeStart + replacement.length).coerceAtMost(editable.length))
        bringPointIntoView(selectionStart)
    }

    // ---- Bul / değiştir ----

    /** İmleçten sonraki ilk eşleşmeyi seçer; sona gelince başa döner. Bulunamazsa false. */
    fun findNext(query: String, ignoreCase: Boolean): Boolean {
        if (query.isEmpty()) return false
        val content = currentText()
        val from = max(selectionEnd, 0)
        var index = content.indexOf(query, from, ignoreCase)
        if (index < 0) index = content.indexOf(query, 0, ignoreCase)
        if (index < 0) return false
        requestFocus()
        setSelection(index, index + query.length)
        bringPointIntoView(index)
        return true
    }

    fun findPrevious(query: String, ignoreCase: Boolean): Boolean {
        if (query.isEmpty()) return false
        val content = currentText()
        val from = selectionStart - 1
        var index = if (from >= 0) content.lastIndexOf(query, from, ignoreCase) else -1
        if (index < 0) index = content.lastIndexOf(query, content.length, ignoreCase)
        if (index < 0) return false
        requestFocus()
        setSelection(index, index + query.length)
        bringPointIntoView(index)
        return true
    }

    /** Seçili metin aranan metinse değiştirir ve bir sonrakine geçer. */
    fun replaceCurrent(query: String, replacement: String, ignoreCase: Boolean): Boolean {
        val editable = text ?: return false
        val start = selectionStart
        val end = selectionEnd
        if (start >= 0 && end > start && editable.subSequence(start, end).toString().equals(query, ignoreCase)) {
            editable.replace(start, end, replacement)
            setSelection(start + replacement.length)
        }
        return findNext(query, ignoreCase)
    }

    /** Tüm eşleşmeleri değiştirir; tek bir geri alma adımı olarak kaydedilir. Değiştirilen sayıyı döndürür. */
    fun replaceAll(query: String, replacement: String, ignoreCase: Boolean): Int {
        if (query.isEmpty()) return 0
        val content = currentText()
        val result = StringBuilder(content.length)
        var count = 0
        var index = 0
        while (true) {
            val found = content.indexOf(query, index, ignoreCase)
            if (found < 0) break
            result.append(content, index, found).append(replacement)
            index = found + query.length
            count++
        }
        if (count == 0) return 0
        result.append(content, index, content.length)
        val editable = text ?: return 0
        editable.replace(0, editable.length, result.toString())
        return count
    }

    // ---- Çizim ----

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!ready) return
        val layout = layout ?: return
        val left = scrollX.toFloat()
        val top = scrollY
        val bottom = top + height
        canvas.drawRect(left, top.toFloat(), left + gutterWidth, bottom.toFloat(), gutterBackground)
        canvas.drawRect(left + gutterWidth - 1, top.toFloat(), left + gutterWidth, bottom.toFloat(), gutterDivider)
        val firstLine = layout.getLineForVertical(max(0, top - totalPaddingTop))
        val lastLine = layout.getLineForVertical(max(0, bottom - totalPaddingTop))
        val x = left + gutterWidth - gutterPadding
        for (line in firstLine..min(lastLine, layout.lineCount - 1)) {
            val baseline = layout.getLineBaseline(line) + totalPaddingTop
            canvas.drawText((line + 1).toString(), x, baseline.toFloat(), gutterPaint)
        }
    }

    override fun onScrollChanged(horiz: Int, vert: Int, oldHoriz: Int, oldVert: Int) {
        super.onScrollChanged(horiz, vert, oldHoriz, oldVert)
        if (ready && vert != oldVert) scheduleHighlight()
    }

    override fun onDetachedFromWindow() {
        if (ready) handlerMain.removeCallbacks(highlightRunnable)
        super.onDetachedFromWindow()
    }

    // ---- Renklendirme ----

    private class HighlightSpan(color: Int) : ForegroundColorSpan(color)

    private fun scheduleHighlight() {
        if (!ready) return
        handlerMain.removeCallbacks(highlightRunnable)
        handlerMain.postDelayed(highlightRunnable, HIGHLIGHT_DELAY_MS)
    }

    private fun highlightVisible() {
        val editable = text ?: return
        val layout = layout ?: return
        if (language == CodeLanguage.PLAIN || editable.isEmpty()) return
        val firstLine = max(0, layout.getLineForVertical(max(0, scrollY - totalPaddingTop)) - MARGIN_LINES)
        val lastLine = min(layout.lineCount - 1, layout.getLineForVertical(scrollY + height) + MARGIN_LINES)
        val start = layout.getLineStart(firstLine)
        val end = layout.getLineEnd(lastLine)
        if (start == lastHighlightStart && end == lastHighlightEnd) return
        lastHighlightStart = start
        lastHighlightEnd = end

        editable.getSpans(start, end, HighlightSpan::class.java).forEach { editable.removeSpan(it) }
        val region = editable.subSequence(start, end).toString()
        val mode = when (language) {
            CodeLanguage.HTML -> htmlModeAt(editable, start)
            else -> language
        }
        val tokens = SyntaxHighlighter.tokenize(region, mode)
        for (token in tokens) {
            val color = colorFor(token.type)
            editable.setSpan(HighlightSpan(color), start + token.start, start + token.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    /** HTML içinde bölgenin başlangıcının <script> ya da <style> içinde olup olmadığını bulur. */
    private fun htmlModeAt(content: CharSequence, position: Int): CodeLanguage {
        val windowStart = max(0, position - LOOKBEHIND)
        val before = content.subSequence(windowStart, position).toString().lowercase()
        val scriptOpen = before.lastIndexOf("<script")
        val scriptClose = before.lastIndexOf("</script")
        if (scriptOpen > scriptClose) return CodeLanguage.JS
        val styleOpen = before.lastIndexOf("<style")
        val styleClose = before.lastIndexOf("</style")
        if (styleOpen > styleClose) return CodeLanguage.CSS
        return CodeLanguage.HTML
    }

    private fun colorFor(type: SyntaxHighlighter.TokenType): Int = when (type) {
        SyntaxHighlighter.TokenType.TAG -> if (darkTheme) CodeColors.tagDark else CodeColors.tag
        SyntaxHighlighter.TokenType.ATTRIBUTE -> if (darkTheme) CodeColors.attributeDark else CodeColors.attribute
        SyntaxHighlighter.TokenType.STRING -> if (darkTheme) CodeColors.stringDark else CodeColors.string
        SyntaxHighlighter.TokenType.COMMENT -> if (darkTheme) CodeColors.commentDark else CodeColors.comment
        SyntaxHighlighter.TokenType.KEYWORD -> if (darkTheme) CodeColors.keywordDark else CodeColors.keyword
        SyntaxHighlighter.TokenType.NUMBER -> if (darkTheme) CodeColors.numberDark else CodeColors.number
        SyntaxHighlighter.TokenType.PROPERTY -> if (darkTheme) CodeColors.cssPropertyDark else CodeColors.cssProperty
    }

    private companion object {
        const val MAX_HISTORY = 500
        const val HIGHLIGHT_DELAY_MS = 120L
        const val MARGIN_LINES = 40
        const val LOOKBEHIND = 200_000
    }
}
