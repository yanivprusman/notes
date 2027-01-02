package com.automatelinux.notes

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Editable
import android.text.InputType
import android.text.Layout
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.TextWatcher
import android.text.method.ArrowKeyMovementMethod
import android.text.method.LinkMovementMethod
import android.text.style.AlignmentSpan
import android.text.style.LeadingMarginSpan
import android.text.style.MetricAffectingSpan
import android.text.style.ReplacementSpan
import android.text.style.URLSpan
import android.text.util.Linkify
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import kotlin.concurrent.thread
import kotlin.math.abs

/** One mark of the stored format: b i u s, c(colour) h(highlight) z(size, 15 = normal). */
class MarkSpan(val type: String, val value: String) : MetricAffectingSpan() {
    override fun updateMeasureState(p: TextPaint) {
        when (type) {
            "b" -> p.isFakeBoldText = true
            "i" -> p.textSkewX = -0.2f
            "z" -> value.toFloatOrNull()?.let { p.textSize *= it / 15f }
        }
    }
    override fun updateDrawState(p: TextPaint) {
        updateMeasureState(p)
        when (type) {
            "u" -> p.isUnderlineText = true
            "s" -> p.isStrikeThruText = true
            "c" -> p.color = Color.parseColor(value)
            "h" -> {
                p.bgColor = Color.parseColor(value)
                if (Color.luminance(p.color) > .5f) p.color = Color.BLACK // light ink on a light highlight, in dark mode
            }
        }
    }
}

/** What a whole line is: a heading, a checklist row, a bullet, a number. Drawn in the line's own margin. */
class LineSpan(val k: String, val number: Int, private val d: Float, private val dim: Int) : MetricAffectingSpan(), LeadingMarginSpan {
    val list get() = k in LISTS
    override fun updateMeasureState(p: TextPaint) {
        val scale = when (k) { "h1" -> 1.6f; "h2" -> 1.32f; "h3" -> 1.1f; else -> return }
        p.textSize *= scale
        p.isFakeBoldText = true
    }
    override fun updateDrawState(p: TextPaint) {
        updateMeasureState(p)
        if (k == "done") { p.color = dim; p.isStrikeThruText = true }
    }
    override fun getLeadingMargin(first: Boolean) = if (list) (34 * d).toInt() else 0

    override fun drawLeadingMargin(c: Canvas, p: Paint, x: Int, dir: Int, top: Int, baseline: Int, bottom: Int, text: CharSequence, start: Int, end: Int, first: Boolean, layout: Layout) {
        if (!first || !list) return
        val pen = Paint(p).apply { isAntiAlias = true; isStrikeThruText = false; isUnderlineText = false }
        if (k == "ol" || k == "ul" || k == "buy") {
            val label = if (k == "buy") "🛒" else if (k == "ul") "•" else if (dir > 0) "$number." else ".$number"
            val w = pen.measureText(label)
            c.drawText(label, if (dir > 0) x + 26 * d - w else x - 26 * d, baseline.toFloat(), pen)
            return
        }
        val size = 19 * d
        val middle = baseline + (p.fontMetrics.ascent + p.fontMetrics.descent) / 2
        val left = if (dir > 0) x + 2 * d else x - 2 * d - size
        val box = RectF(left, middle - size / 2, left + size, middle + size / 2)
        pen.color = dim
        pen.strokeWidth = 1.8f * d
        pen.style = if (k == "done") Paint.Style.FILL_AND_STROKE else Paint.Style.STROKE
        c.drawRoundRect(box, 5 * d, 5 * d, pen)
        if (k == "done") {
            pen.color = Color.WHITE
            pen.style = Paint.Style.STROKE
            pen.strokeWidth = 2.2f * d
            c.drawLines(floatArrayOf(
                box.left + 4.5f * d, middle, box.left + 8 * d, middle + 3.8f * d,
                box.left + 8 * d, middle + 3.8f * d, box.left + 14.5f * d, middle - 4 * d), pen)
        }
    }
    companion object { val LISTS = setOf("todo", "done", "buy", "ul", "ol") }
}

class AlignSpan(val a: String, private val how: Layout.Alignment) : AlignmentSpan { override fun getAlignment() = how }

/** A picture on a line of its own, standing in for one character. */
class ImageMark(val src: String, val bitmap: Bitmap?, private val width: Int, private val dim: Int) : ReplacementSpan() {
    private val height = if (bitmap == null) width / 2 else (bitmap.height.toLong() * width / bitmap.width).toInt()
    override fun getSize(p: Paint, t: CharSequence, s: Int, e: Int, fm: Paint.FontMetricsInt?): Int {
        fm?.apply { ascent = -height; top = ascent; descent = 0; bottom = 0 }
        return width
    }
    override fun draw(c: Canvas, t: CharSequence, s: Int, e: Int, x: Float, top: Int, y: Int, bottom: Int, p: Paint) {
        val box = RectF(x, (y - height).toFloat(), x + width, y.toFloat())
        if (bitmap != null) c.drawBitmap(bitmap, null, box, Paint(Paint.FILTER_BITMAP_FLAG))
        else c.drawRoundRect(box, 24f, 24f, Paint().apply { color = dim; alpha = 50 })
    }
}

data class Look(
    val bold: Boolean = false, val italic: Boolean = false, val underline: Boolean = false, val strike: Boolean = false,
    val size: String = "15", val kind: String = "", val align: String = "", val canUndo: Boolean = false, val canRedo: Boolean = false,
)

/**
 * The note's text. The platform's own text field, because it lays every line out in its
 * own direction (Hebrew right, English left) and works with every keyboard; the note's
 * structure rides on it as spans.
 *
 * The text always ends with one extra newline that is not part of the note. Every real
 * line therefore ends in a newline, so a line's span is never empty and an empty last
 * checklist row still gets its box. The cursor is kept in front of it.
 */
@SuppressLint("ViewConstructor", "AppCompatCustomView")
class NoteField(context: Context, private val ink: Int, private val dim: Int) : EditText(context) {
    var onEdit: () -> Unit = {}
    var onLook: (Look) -> Unit = {}
    private val d = resources.displayMetrics.density
    private var quiet = 0
    private var typing: MutableMap<String, String?>? = null
    private var typingAt = 0
    private var typingEnd = 0
    private var insertedAt = 0
    private var inserted = 0
    private var settled = 0
    private var replaced = ""
    private var replacedAt = -1
    private var replacedWhen = 0L
    private var replacedMarks = emptyList<Triple<MarkSpan, Int, Int>>()
    private var past = ArrayDeque<Pair<List<Line>, Int>>()
    private var future = ArrayDeque<Pair<List<Line>, Int>>()
    private var current: List<Line> = listOf(Line(""))
    private var lastEdit = 0L
    private val main = Handler(Looper.getMainLooper())
    var reading = false
        private set

    init {
        background = null
        setTextColor(ink)
        setHintTextColor(dim)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        setLineSpacing(0f, 1.35f)
        gravity = Gravity.TOP or Gravity.START
        textDirection = View.TEXT_DIRECTION_FIRST_STRONG
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        isVerticalScrollBarEnabled = true
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {
                if (quiet > 0) return
                // Some keyboards replace in one step, others delete the word and at once type it back.
                if (count == 0 && start == replacedAt && SystemClock.uptimeMillis() - replacedWhen < 60) return
                replacedAt = start
                replacedWhen = SystemClock.uptimeMillis()
                replaced = s.substring(start, start + count)
                val spans = text
                replacedMarks = if (count == 0) emptyList() else spans.getSpans(start, start + count, MarkSpan::class.java).mapNotNull {
                    val a = maxOf(spans.getSpanStart(it) - start, 0)
                    val b = minOf(spans.getSpanEnd(it) - start, count)
                    if (a < b) Triple(it, a, b) else null
                }
            }
            override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) { insertedAt = start; inserted = count }
            override fun afterTextChanged(s: Editable) {
                if (quiet == 0) quietly { settle(s) }.also { edited() }
                settled = s.length
            }
        })
    }

    private inline fun <T> quietly(block: () -> T): T { quiet++; try { return block() } finally { quiet-- } }

    // ---- lines and spans

    private fun starts(s: CharSequence): List<Int> = buildList { add(0); for (i in 0 until s.length - 1) if (s[i] == '\n') add(i + 1) }
    private fun endOf(s: CharSequence, start: Int) = s.indexOf('\n', start).let { if (it < 0) s.length else it }
    private fun startOf(s: CharSequence, at: Int): Int = if (at <= 0) 0 else s.lastIndexOf('\n', at - 1) + 1

    /** Re-hang every line's span on exactly its line, after any edit. */
    private fun settle(s: Editable) {
        if (s.isEmpty() || s.last() != '\n') s.append("\n")
        val kinds = HashMap<Int, String>()
        val aligns = HashMap<Int, String>()
        for (x in s.getSpans(0, s.length, LineSpan::class.java)) if (s.getSpanEnd(x) > s.getSpanStart(x)) kinds.putIfAbsent(s.getSpanStart(x), x.k)
        for (x in s.getSpans(0, s.length, AlignSpan::class.java)) if (s.getSpanEnd(x) > s.getSpanStart(x)) aligns.putIfAbsent(s.getSpanStart(x), x.a)

        // A new line continues the list it came from; Enter on an empty row ends the list.
        var i = insertedAt
        while (i < insertedAt + inserted && i < s.length - 1) {
            if (s[i] == '\n') {
                val from = startOf(s, i)
                val k = kinds[from].orEmpty()
                if (inserted == 1 && k in LineSpan.LISTS && from == i && endOf(s, i + 1) == i + 1) {
                    kinds.remove(from)
                    s.delete(i, i + 1)
                    break
                }
                if (k in LineSpan.LISTS) kinds[i + 1] = if (k == "done") "todo" else k
                aligns[from]?.let { aligns[i + 1] = it }
            }
            i++
        }
        keepMarks(s)
        typing?.let { want ->
            if (inserted > 0 && insertedAt in typingAt..typingEnd) {
                typingEnd = maxOf(typingEnd, insertedAt + inserted).coerceAtMost(s.length - 1)
                for ((t, v) in want) mark(s, typingAt, typingEnd, t, v)
            }
        }
        hang(s, kinds, aligns)
        inserted = 0
    }

    /**
     * A keyboard rewrites the whole word on every letter and on autocorrect, which would drop the
     * formatting inside it. Put it back on the letters that are still there.
     */
    private fun keepMarks(s: Editable) {
        if (inserted == 0) return // deleted; the letters may be about to come back
        val old = replaced
        val marks = replacedMarks
        replaced = ""
        replacedMarks = emptyList()
        val to = insertedAt + inserted
        if (marks.isEmpty() || to > s.length) return
        val new = s.substring(insertedAt, to)
        val head = old.commonPrefixWith(new, true).length
        val tail = old.substring(head).commonSuffixWith(new.substring(head), true).length
        for (t in marks.map { it.first.type }.toSet()) mark(s, insertedAt, to, t, null)
        for ((m, a, b) in marks) {
            val from = if (a <= head) a else if (a >= old.length - tail) a + new.length - old.length else head
            val end = if (b >= old.length - tail) b + new.length - old.length else if (b <= head) b else new.length - tail
            if (from < end) s.setSpan(MarkSpan(m.type, m.value), insertedAt + from, insertedAt + end, Spannable.SPAN_EXCLUSIVE_INCLUSIVE)
        }
    }

    private fun hang(s: Editable, kinds: Map<Int, String>, aligns: Map<Int, String>) {
        val lineSpans = s.getSpans(0, s.length, LineSpan::class.java).groupBy { s.getSpanStart(it) }
        val alignSpans = s.getSpans(0, s.length, AlignSpan::class.java).groupBy { s.getSpanStart(it) }
        val keep = HashSet<Any>()
        var n = 0
        for (from in starts(s)) {
            val to = endOf(s, from) + 1
            val k = kinds[from].orEmpty()
            // An empty line, or a picture, between numbered lines does not restart the count.
            if (k == "ol") n++ else if (to - from > 1 && s[from] != '\uFFFC') n = 0
            val number = if (k == "ol") n else 0
            if (k.isNotEmpty()) {
                val old = lineSpans[from]?.firstOrNull { it.k == k && it.number == number && s.getSpanEnd(it) == to }
                keep += old ?: LineSpan(k, number, d, dim).also { s.setSpan(it, from, to, Spannable.SPAN_INCLUSIVE_EXCLUSIVE) }
            }
            aligns[from]?.takeIf { it.isNotEmpty() }?.let { a ->
                val rtl = TextDirectionHeuristics.FIRSTSTRONG_LTR.isRtl(s, from, to - from)
                val how = when { a == "center" -> Layout.Alignment.ALIGN_CENTER; (a == "right") == rtl -> Layout.Alignment.ALIGN_NORMAL; else -> Layout.Alignment.ALIGN_OPPOSITE }
                val old = alignSpans[from]?.firstOrNull { it.a == a && it.alignment == how && s.getSpanEnd(it) == to }
                keep += old ?: AlignSpan(a, how).also { s.setSpan(it, from, to, Spannable.SPAN_INCLUSIVE_EXCLUSIVE) }
            }
        }
        (lineSpans.values + alignSpans.values).flatten().forEach { if (it !in keep) s.removeSpan(it) }
    }

    /** Set (value, "" for on) or clear (null) one mark over a range. */
    private fun mark(s: Editable, from: Int, to: Int, type: String, value: String?) {
        for (x in s.getSpans(from, to, MarkSpan::class.java)) {
            if (x.type != type) continue
            val a = s.getSpanStart(x)
            val b = s.getSpanEnd(x)
            if (a >= to || b <= from) { if (a != b) continue }
            s.removeSpan(x)
            if (a < from) s.setSpan(MarkSpan(type, x.value), a, from, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (b > to) s.setSpan(MarkSpan(type, x.value), to, b, Spannable.SPAN_EXCLUSIVE_INCLUSIVE)
        }
        if (value != null && from < to) s.setSpan(MarkSpan(type, value), from, to, Spannable.SPAN_EXCLUSIVE_INCLUSIVE)
    }

    // ---- the stored format

    fun load(doc: List<Line>, cursor: Int = 0) = quietly {
        val s = SpannableStringBuilder()
        val kinds = HashMap<Int, String>()
        val aligns = HashMap<Int, String>()
        val pictures = ArrayList<Pair<Int, String>>()
        for (l in doc.ifEmpty { listOf(Line("")) }) {
            val from = s.length
            if (l.k == "img") { pictures += from to l.src; s.append("\uFFFC\n"); continue }
            s.append(l.t.replace('\n', ' ')).append('\n')
            if (l.k.isNotEmpty()) kinds[from] = l.k
            if (l.a.isNotEmpty()) aligns[from] = l.a
            for (m in l.m) {
                val a = m[0].jsonPrimitive.int.coerceIn(0, l.t.length)
                val b = m[1].jsonPrimitive.int.coerceIn(a, l.t.length)
                val type = m[2].jsonPrimitive.content
                val value = m.getOrNull(3)?.jsonPrimitive?.content.orEmpty()
                if (a < b && (type !in "ch" || HEX.matches(value))) s.setSpan(MarkSpan(type, value), from + a, from + b, Spannable.SPAN_EXCLUSIVE_INCLUSIVE)
            }
        }
        hang(s, kinds, aligns)
        setText(s, BufferType.EDITABLE)
        settled = s.length
        for ((at, src) in pictures) picture(at, src)
        typing = null
        current = read()
        setSelection(cursor.coerceIn(0, text.length - 1))
        look()
    }

    fun read(): List<Line> {
        val s = text
        val out = ArrayList<Line>()
        for (from in starts(s)) {
            var at = from
            val end = endOf(s, from)
            val pics = s.getSpans(from, end, ImageMark::class.java).sortedBy { s.getSpanStart(it) }
            for (p in pics) {
                val i = s.getSpanStart(p)
                if (i > at) out += line(s, from, at, i)
                out += Line("", k = "img", src = p.src)
                at = i + 1
            }
            if (pics.isEmpty() || at < end) out += line(s, from, at, end)
        }
        return out
    }

    private fun line(s: Editable, start: Int, from: Int, to: Int): Line {
        val marks = s.getSpans(from, to, MarkSpan::class.java).mapNotNull { x ->
            val a = maxOf(s.getSpanStart(x), from) - from
            val b = minOf(s.getSpanEnd(x), to) - from
            if (a >= b) null else JsonArray(listOfNotNull(JsonPrimitive(a), JsonPrimitive(b), JsonPrimitive(x.type), x.value.ifEmpty { null }?.let(::JsonPrimitive)))
        }.sortedWith(compareBy({ it[0].jsonPrimitive.int }, { it[1].jsonPrimitive.int }, { it[2].jsonPrimitive.content }))
        return Line(s.substring(from, to), kindAt(s, start), s.getSpans(start, start + 1, AlignSpan::class.java).firstOrNull { s.getSpanStart(it) == start }?.a.orEmpty(), marks)
    }
    private fun kindAt(s: Editable, start: Int) = s.getSpans(start, start + 1, LineSpan::class.java).firstOrNull { s.getSpanStart(it) == start }?.k.orEmpty()

    // ---- pictures

    private fun picture(at: Int, src: String) {
        val width = (resources.displayMetrics.widthPixels - 48 * d).toInt()
        text.setSpan(ImageMark(src, null, width, dim), at, at + 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        thread {
            val bitmap = runCatching {
                val path = Images.file(src).path
                val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeFile(path, it) }
                BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = maxOf(1, size.outWidth / width) })
            }.getOrNull() ?: return@thread // stays a grey box; opening the note again tries again
            main.post {
                val s = text
                for (old in s.getSpans(0, s.length, ImageMark::class.java)) if (old.src == src && old.bitmap == null) {
                    val i = s.getSpanStart(old)
                    s.removeSpan(old)
                    s.setSpan(ImageMark(src, bitmap, width, dim), i, i + 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
        }
    }

    fun insertImage(src: String) {
        quietly {
            val end = endOf(text, selectionEnd)
            val gap = if (end > startOf(text, end)) "\n" else ""
            text.insert(end, "$gap\uFFFC\n")
            picture(end + gap.length, src)
            inserted = 0
            settle(text)
            settled = text.length
            setSelection((end + gap.length + 2).coerceAtMost(text.length - 1))
        }
        edited()
    }

    // ---- what the toolbar does

    fun toggle(type: String) = apply(type, if (has(type)) null else "")
    fun apply(type: String, value: String?) {
        val a = selectionStart
        val b = selectionEnd
        if (a == b) {
            // Counted from here: letters already typed keep the look they were typed with.
            if (typingAt != a) typing = null
            typingAt = a; typingEnd = a
            typing = (typing ?: HashMap()).also { it[type] = value }
        } else quietly { mark(text, a, b, type, value) }.also { edited() }
        look()
    }

    private fun lines(): List<Int> = starts(text).filter { it <= selectionEnd && endOf(text, it) >= selectionStart }

    fun setKind(k: String) {
        val on = lines()
        val s = text
        val all = on.all { kindAt(s, it).let { x -> x == k || (k == "todo" && x == "done") } }
        restyle { kinds, _ -> for (l in on) if (all && k in LineSpan.LISTS || k.isEmpty()) kinds.remove(l) else kinds[l] = k }
    }
    fun setAlign(a: String) {
        val on = lines()
        restyle { _, aligns -> val all = on.all { aligns[it] == a }; for (l in on) if (all) aligns.remove(l) else aligns[l] = a }
    }
    private fun restyle(change: (MutableMap<Int, String>, MutableMap<Int, String>) -> Unit) {
        quietly {
            val s = text
            val kinds = starts(s).associateWithTo(HashMap()) { kindAt(s, it) }
            val aligns = s.getSpans(0, s.length, AlignSpan::class.java).associateTo(HashMap()) { s.getSpanStart(it) to it.a }
            change(kinds, aligns)
            hang(s, kinds, aligns)
        }
        edited()
    }

    private fun has(type: String): Boolean = value(type) != null
    private fun value(type: String): String? {
        typing?.let { if (type in it) return it[type] }
        val s = text
        val a = selectionStart
        val b = selectionEnd
        return s.getSpans(a, b, MarkSpan::class.java).firstOrNull {
            it.type == type && s.getSpanStart(it) != s.getSpanEnd(it) && if (a == b) s.getSpanStart(it) < a && s.getSpanEnd(it) >= a else s.getSpanStart(it) < b && s.getSpanEnd(it) > a
        }?.value
    }
    private fun look() {
        val start = startOf(text, selectionStart)
        onLook(Look(has("b"), has("i"), has("u"), has("s"), value("z") ?: "15", kindAt(text, start),
            text.getSpans(start, start + 1, AlignSpan::class.java).firstOrNull()?.a.orEmpty(), past.isNotEmpty(), future.isNotEmpty()))
    }

    private fun edited() {
        val now = System.currentTimeMillis()
        val doc = read()
        if (doc != current) {
            // A burst of typing is one step back, not one per letter.
            if (now - lastEdit > 900 || past.isEmpty()) { past.addLast(current to selectionStart); if (past.size > 100) past.removeFirst() }
            lastEdit = now
            future.clear()
            current = doc
            onEdit()
        }
        look()
    }
    /** A change made outside the text, by the packing list: one step back of its own. */
    fun rewrite(change: (List<Line>) -> List<Line>) {
        val doc = change(current)
        if (doc == current) return
        past.addLast(current to selectionStart)
        if (past.size > 100) past.removeFirst()
        future.clear()
        load(doc, selectionStart)
        lastEdit = 0
        onEdit()
    }
    fun undo() = step(past, future)
    fun redo() = step(future, past)
    private fun step(from: ArrayDeque<Pair<List<Line>, Int>>, to: ArrayDeque<Pair<List<Line>, Int>>) {
        val (doc, at) = from.removeLastOrNull() ?: return
        to.addLast(current to selectionStart)
        load(doc, at)
        lastEdit = 0
        onEdit()
    }

    // ---- reading mode, keyboard, touch

    fun setReading(on: Boolean) = quietly {
        reading = on
        val s = text
        if (on) {
            hideKeyboard()
            Linkify.addLinks(s, Linkify.WEB_URLS or Linkify.PHONE_NUMBERS or Linkify.EMAIL_ADDRESSES)
            movementMethod = LinkMovementMethod.getInstance()
        } else {
            s.getSpans(0, s.length, URLSpan::class.java).forEach(s::removeSpan)
            movementMethod = ArrowKeyMovementMethod.getInstance()
        }
        showSoftInputOnFocus = !on
        isCursorVisible = !on
        isFocusable = !on
        isFocusableInTouchMode = !on
    }
    private fun <T> getSystemService(c: Context, k: Class<T>): T = c.getSystemService(k)

    fun hideKeyboard() { getSystemService(context, InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0) }

    fun type() {
        requestFocus()
        post { getSystemService(context, InputMethodManager::class.java).showSoftInput(this, InputMethodManager.SHOW_IMPLICIT) }
    }

    override fun onSelectionChanged(a: Int, b: Int) {
        super.onSelectionChanged(a, b)
        @Suppress("SENSELESS_COMPARISON") // called from the superclass constructor, before the fields exist
        if (main == null || quiet > 0) return
        val last = text.length - 1
        if (last >= 0 && (a > last || b > last)) return setSelection(a.coerceAtMost(last), b.coerceAtMost(last))
        // The cursor moves before the text watcher hears of a typed letter; only a move without typing ends "bold from here".
        if (typing != null && text.length == settled && (a != b || a !in typingAt..typingEnd)) typing = null
        look()
    }

    /** Backspace at the start of a list row or heading makes it an ordinary line first. */
    private fun plainFirst(): Boolean {
        val at = selectionStart
        if (reading || at != selectionEnd || at != startOf(text, at) || kindAt(text, at).isEmpty()) return false
        restyle { kinds, _ -> kinds.remove(at) }
        return true
    }
    override fun onKeyDown(code: Int, e: KeyEvent): Boolean = code == KeyEvent.KEYCODE_DEL && plainFirst() || super.onKeyDown(code, e)
    override fun onCreateInputConnection(info: EditorInfo): InputConnection? {
        val base = super.onCreateInputConnection(info) ?: return null
        info.imeOptions = info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION.inv() or EditorInfo.IME_FLAG_NO_ENTER_ACTION
        return object : InputConnectionWrapper(base, true) {
            override fun deleteSurroundingText(before: Int, after: Int) = before == 1 && after == 0 && plainFirst() || super.deleteSurroundingText(before, after)
        }
    }
    override fun onTextContextMenuItem(id: Int): Boolean =
        super.onTextContextMenuItem(if (id == android.R.id.paste) android.R.id.pasteAsPlainText else id)

    private var boxDown = -1
    private var downY = 0f
    private fun boxAt(e: MotionEvent): Int {
        val l = layout ?: return -1
        val y = e.y - totalPaddingTop + scrollY
        if (y < 0 || y > l.height) return -1
        val row = l.getLineForVertical(y.toInt())
        val start = l.getLineStart(row)
        if (start != startOf(text, start) || kindAt(text, start) !in setOf("todo", "done")) return -1
        val x = e.x - totalPaddingLeft
        val near = 36 * d
        return if (if (l.getParagraphDirection(row) > 0) x < near else x > l.width - near) start else -1
    }
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { boxDown = boxAt(e); downY = e.y; if (boxDown >= 0) return true }
            MotionEvent.ACTION_UP -> if (boxDown >= 0) {
                val at = boxDown
                boxDown = -1
                if (abs(e.y - downY) < 12 * d) restyle { kinds, _ -> kinds[at] = if (kinds[at] == "done") "todo" else "done" }
                return true
            }
            else -> if (boxDown >= 0) return true
        }
        return super.onTouchEvent(e)
    }

    private companion object { val HEX = Regex("#[0-9a-fA-F]{6}") }
}
