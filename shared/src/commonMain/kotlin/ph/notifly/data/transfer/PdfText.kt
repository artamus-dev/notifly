package ph.notifly.data.transfer

/** One piece of text with its start point in points, measured from the page's top-left corner. */
data class PdfRun(val x: Float, val y: Float, val text: String)

/** Thrown for any file this reader will not interpret; the message is safe to show and never echoes file contents. */
class PdfUnsupported(message: String) : IllegalArgumentException(message)

/**
 * Reads positioned text from simple, unencrypted PDFs. It understands classic cross-reference files, Flate or plain
 * content streams, WinAnsi-style single-byte fonts, and Type 3 or two-byte fonts that carry a ToUnicode map (what
 * Android's PDF writer emits). Glyphs shown in one text object on one baseline join into one run. Anything else is
 * rejected rather than guessed. [inflate] decompresses a Flate stream and must refuse output over its own cap.
 */
object PdfText {
    const val MAX_BYTES = 10_000_000

    fun pages(bytes: ByteArray, inflate: (ByteArray) -> ByteArray): List<List<PdfRun>> {
        if (bytes.size > MAX_BYTES) throw PdfUnsupported("This PDF is too large. Use a file under 10 MB.")
        val file = PdfFile(bytes, inflate)
        return file.pageObjects().map { page -> file.runs(page) }
    }
}

private const val MAX_NESTING = 32
private const val MAX_INFLATED_TOTAL = 64_000_000L

private val LIGATURES = listOf("\uFB00" to "ff", "\uFB01" to "fi", "\uFB02" to "fl", "\uFB03" to "ffi", "\uFB04" to "ffl", "\uFB05" to "st", "\uFB06" to "st")

private sealed interface Obj
private data class Name(val value: String) : Obj
private data class Num(val value: Double) : Obj
private data class Str(val bytes: ByteArray) : Obj
private data class Ref(val id: Int) : Obj
private data class Arr(val items: List<Obj>) : Obj
private data class Dict(val map: Map<String, Obj>) : Obj
private data class Keyword(val value: String) : Obj

private class Lexer(private val s: String, var pos: Int = 0) {
    private var depth = 0
    private fun space(c: Char) = c == ' ' || c == '\n' || c == '\r' || c == '\t' || c == '\u000c' || c == '\u0000'
    private fun delimiter(c: Char) = c in "()<>[]{}/%"

    private fun skip() {
        while (pos < s.length) {
            val c = s[pos]
            if (space(c)) pos++ else if (c == '%') { while (pos < s.length && s[pos] != '\n' && s[pos] != '\r') pos++ } else break
        }
    }

    fun atEnd(): Boolean { skip(); return pos >= s.length }

    fun next(): Obj? {
        skip()
        if (pos >= s.length) return null
        val c = s[pos]
        return when {
            c == '/' -> { pos++; Name(token().let(::unescapeName)) }
            c == '(' -> literal()
            c == '<' && s.getOrNull(pos + 1) == '<' -> { pos += 2; nested { dict() } }
            c == '<' -> hex()
            c == '[' -> { pos++; nested { array() } }
            c == ']' || c == '>' || c == ')' || c == '{' || c == '}' -> { pos++; Keyword(c.toString()) }
            else -> {
                val t = token()
                if (t.isEmpty()) { pos++; return Keyword("") }
                t.toDoubleOrNull()?.takeIf { t[0].isDigit() || t[0] in "+-." }?.let { Num(it) } ?: Keyword(t)
            }
        }
    }

    /** Bounds recursion so a crafted file can't overflow the stack, which no caller could catch. */
    private fun nested(parse: () -> Obj): Obj {
        if (++depth > MAX_NESTING) throw PdfUnsupported("This PDF could not be read.")
        try { return parse() } finally { depth-- }
    }

    private fun token(): String {
        val start = pos
        while (pos < s.length && !space(s[pos]) && !delimiter(s[pos])) pos++
        return s.substring(start, pos)
    }

    private fun unescapeName(t: String) = Regex("#([0-9A-Fa-f]{2})").replace(t) { it.groupValues[1].toInt(16).toChar().toString() }

    private fun literal(): Obj {
        pos++
        val out = ArrayList<Byte>()
        var depth = 1
        while (pos < s.length) {
            val c = s[pos++]
            when {
                c == '\\' -> {
                    val n = s.getOrNull(pos++) ?: break
                    when (n) {
                        'n' -> out += '\n'.code.toByte(); 'r' -> out += '\r'.code.toByte(); 't' -> out += '\t'.code.toByte()
                        'b' -> out += 8.toByte(); 'f' -> out += 12.toByte()
                        '\r' -> if (s.getOrNull(pos) == '\n') pos++
                        '\n' -> {}
                        in '0'..'7' -> {
                            var v = n - '0'
                            var digits = 1
                            while (digits < 3 && s.getOrNull(pos)?.let { it in '0'..'7' } == true) { v = v * 8 + (s[pos++] - '0'); digits++ }
                            out += v.toByte()
                        }
                        else -> out += n.code.toByte()
                    }
                }
                c == '(' -> { depth++; out += c.code.toByte() }
                c == ')' -> { if (--depth == 0) return Str(out.toByteArray()); out += c.code.toByte() }
                else -> out += c.code.toByte()
            }
        }
        throw PdfUnsupported("This PDF could not be read.")
    }

    private fun hex(): Obj {
        pos++
        val digits = StringBuilder()
        while (pos < s.length && s[pos] != '>') { if (!space(s[pos])) digits.append(s[pos]); pos++ }
        pos++
        if (digits.length % 2 == 1) digits.append('0')
        return Str(ByteArray(digits.length / 2) { digits.substring(it * 2, it * 2 + 2).toIntOrNull(16)?.toByte() ?: throw PdfUnsupported("This PDF could not be read.") })
    }

    private fun array(): Obj {
        val items = mutableListOf<Obj>()
        while (true) {
            val o = next() ?: throw PdfUnsupported("This PDF could not be read.")
            if (o is Keyword && o.value == "]") return Arr(resolveRefs(items))
            items += o
        }
    }

    private fun dict(): Obj {
        val items = mutableListOf<Obj>()
        while (true) {
            val o = next() ?: throw PdfUnsupported("This PDF could not be read.")
            if (o is Keyword && o.value == ">") { pos++; break }
            items += o
        }
        val values = resolveRefs(items)
        val map = LinkedHashMap<String, Obj>()
        var i = 0
        while (i + 1 < values.size) { (values[i] as? Name)?.let { map[it.value] = values[i + 1] }; i += 2 }
        return Dict(map)
    }

    /** Folds `12 0 R` triples into references. */
    private fun resolveRefs(items: List<Obj>): List<Obj> {
        val out = mutableListOf<Obj>()
        for (o in items) {
            if (o is Keyword && o.value == "R" && out.size >= 2 && out[out.size - 1] is Num && out[out.size - 2] is Num) {
                val gen = out.removeAt(out.lastIndex) as Num
                val id = out.removeAt(out.lastIndex) as Num
                if (gen.value == gen.value.toInt().toDouble()) out += Ref(id.value.toInt()) else throw PdfUnsupported("This PDF could not be read.")
            } else out += o
        }
        return out
    }
}

private class PdfFile(private val bytes: ByteArray, private val inflate: (ByteArray) -> ByteArray) {
    private val text = String(CharArray(bytes.size) { (bytes[it].toInt() and 0xFF).toChar() })
    private class Body(val dict: Dict?, val value: Obj?, val stream: ByteArray?)
    private val objects = HashMap<Int, Body>()
    private var inflated = 0L
    private val offsets: Map<Int, Int>

    init {
        if (!text.startsWith("%PDF-")) throw PdfUnsupported("This file is not a PDF.")
        if (text.contains("/Encrypt")) throw PdfUnsupported("This PDF is protected. Notifly can't read it.")
        if (text.contains("/ObjStm")) throw PdfUnsupported("This PDF uses a layout Notifly can't read.")
        offsets = Regex("(?<![0-9])(\\d{1,9})\\s+(\\d{1,5})\\s+obj\\b").findAll(text).associate { it.groupValues[1].toInt() to it.range.last + 1 }
    }

    private val loading = HashSet<Int>()

    private fun body(id: Int): Body? = objects[id] ?: offsets[id]?.let { start ->
        // A stream whose filter names itself would otherwise recurse until the stack overflows.
        if (!loading.add(id)) throw PdfUnsupported("This PDF could not be read.")
        try { parse(start) } finally { loading.remove(id) }
    }?.also { objects[id] = it }

    private fun parse(start: Int): Body {
        val lexer = Lexer(text, start)
        val first = lexer.next()
        val dict = first as? Dict
        var stream: ByteArray? = null
        if (dict != null) {
            val mark = lexer.pos
            val kw = lexer.next()
            if (kw is Keyword && kw.value == "stream") {
                var from = lexer.pos
                if (text.startsWith("\r\n", from)) from += 2 else if (text.startsWith("\n", from) || text.startsWith("\r", from)) from += 1
                val length = (dict.map["Length"] as? Num)?.value?.toInt()?.takeIf { it >= 0 && from + it <= bytes.size && text.startsWith("endstream", skipWs(from + it)) }
                val end = length?.let { from + it } ?: text.indexOf("endstream", from).takeIf { it >= 0 } ?: throw PdfUnsupported("This PDF could not be read.")
                val raw = bytes.copyOfRange(from, end).let { if (length == null) trimEol(it) else it }
                stream = decode(dict, raw)
            } else lexer.pos = mark
        }
        return Body(dict, first, stream)
    }

    private fun skipWs(i: Int): Int { var p = i; while (p < text.length && text[p] in " \r\n\t") p++; return p }
    private fun trimEol(b: ByteArray): ByteArray = when {
        b.size >= 2 && b[b.size - 2] == '\r'.code.toByte() && b.last() == '\n'.code.toByte() -> b.copyOf(b.size - 2)
        b.isNotEmpty() && (b.last() == '\n'.code.toByte() || b.last() == '\r'.code.toByte()) -> b.copyOf(b.size - 1)
        else -> b
    }

    private fun decode(dict: Dict, raw: ByteArray): ByteArray {
        val filter = resolve(dict.map["Filter"])
        val names = when (filter) { null -> emptyList(); is Name -> listOf(filter.value); is Arr -> filter.items.map { (resolve(it) as? Name)?.value }; else -> listOf(null) }
        var data = raw
        for (name in names) {
            data = when (name) {
                "FlateDecode", "Fl" -> inflate(data).also {
                    inflated += it.size
                    if (inflated > MAX_INFLATED_TOTAL) throw PdfUnsupported("This PDF has too much text.")
                }
                else -> throw PdfUnsupported("This PDF uses a layout Notifly can't read.")
            }
        }
        if (dict.map["DecodeParms"] != null || dict.map["DP"] != null) {
            // Predictors are for image-like data; text streams written by Skia carry none.
            val parms = resolve(dict.map["DecodeParms"])
            if ((parms as? Dict)?.map?.get("Predictor")?.let { (it as? Num)?.value != 1.0 } == true) throw PdfUnsupported("This PDF uses a layout Notifly can't read.")
        }
        return data
    }

    private fun resolve(o: Obj?): Obj? = if (o is Ref) body(o.id)?.value else o
    private fun dict(o: Obj?): Dict? = resolve(o) as? Dict

    fun pageObjects(): List<Dict> {
        val root = Regex("/Root\\s+(\\d+)\\s+\\d+\\s+R").findAll(text).lastOrNull()?.groupValues?.get(1)?.toInt()
            ?: throw PdfUnsupported("This PDF could not be read.")
        val pages = dict(dict(Ref(root))?.map?.get("Pages")) ?: throw PdfUnsupported("This PDF could not be read.")
        val out = mutableListOf<Dict>()
        var visits = 0
        fun walk(node: Dict, inherited: Map<String, Obj>, depth: Int) {
            // A node that lists itself as a kid would otherwise fan out exponentially within the depth limit.
            if (depth > 16 || out.size > 200 || ++visits > 1_000) throw PdfUnsupported("This PDF has too many pages.")
            val merged = inherited + node.map.filterKeys { it == "Resources" || it == "MediaBox" }
            val kids = (resolve(node.map["Kids"]) as? Arr)?.items
            if (kids != null) kids.forEach { dict(it)?.let { k -> walk(k, merged, depth + 1) } }
            else out += Dict(merged + node.map)
        }
        walk(pages, emptyMap(), 0)
        if (out.isEmpty()) throw PdfUnsupported("This PDF has no pages.")
        if (out.size > 200) throw PdfUnsupported("This PDF has too many pages.")
        return out
    }

    fun runs(page: Dict): List<PdfRun> {
        val box = (resolve(page.map["MediaBox"]) as? Arr)?.items?.map { (resolve(it) as? Num)?.value } ?: throw PdfUnsupported("This PDF could not be read.")
        if (box.size != 4 || box.any { it == null }) throw PdfUnsupported("This PDF could not be read.")
        val top = maxOf(box[1]!!, box[3]!!)
        val contents = when (val c = resolve(page.map["Contents"])) {
            is Arr -> c.items.map { body((it as? Ref)?.id ?: -1)?.stream }
            else -> listOf((page.map["Contents"] as? Ref)?.let { body(it.id)?.stream })
        }
        if (contents.any { it == null }) throw PdfUnsupported("This PDF could not be read.")
        // Listing one stream many times would copy its text into the combined source each time.
        val refs = (resolve(page.map["Contents"]) as? Arr)?.items
        if (refs != null && refs.distinct().size != refs.size || contents.sumOf { it!!.size.toLong() } > MAX_INFLATED_TOTAL / 2) throw PdfUnsupported("This PDF has too much text.")
        val resources = dict(page.map["Resources"])
        val fontDict = dict(resources?.map?.get("Font"))
        val fonts = HashMap<String, Font?>()
        fun font(name: String): Font? = fonts.getOrPut(name) { dict(fontDict?.map?.get(name))?.let(::loadFont) }
        val source = buildString { contents.forEach { append(String(CharArray(it!!.size) { i -> (it[i].toInt() and 0xFF).toChar() })); append('\n') } }
        return interpret(source, top, ::font)
    }

    /** [strict] fonts have no default encoding: a code missing from [map] means unreadable text, not a Latin-1 guess. */
    private class Font(val twoByte: Boolean, val map: Map<Int, String>?, val strict: Boolean = twoByte)

    private fun loadFont(font: Dict): Font {
        val type = (resolve(font.map["Subtype"]) as? Name)?.value
        if (type == "Type0") {
            val unicode = (font.map["ToUnicode"] as? Ref)?.let { body(it.id)?.stream } ?: throw PdfUnsupported("This PDF's text can't be read.")
            return Font(true, cmap(String(CharArray(unicode.size) { (unicode[it].toInt() and 0xFF).toChar() })))
        }
        val unicode = (font.map["ToUnicode"] as? Ref)?.let { body(it.id)?.stream }
        if (type == "Type3" && unicode == null) throw PdfUnsupported("This PDF's text can't be read.")
        return Font(false, unicode?.let { cmap(String(CharArray(it.size) { i -> (it[i].toInt() and 0xFF).toChar() })) }, strict = type == "Type3")
    }

    private fun cmap(source: String): Map<Int, String> {
        val map = HashMap<Int, String>()
        fun unicode(hex: String) = hex.chunked(4).joinToString("") { it.toInt(16).toChar().toString() }
        Regex("beginbfchar(.*?)endbfchar", RegexOption.DOT_MATCHES_ALL).findAll(source).forEach { block ->
            Regex("<([0-9A-Fa-f]+)>\\s*<([0-9A-Fa-f]+)>").findAll(block.groupValues[1]).forEach { map[it.groupValues[1].toInt(16)] = unicode(it.groupValues[2]) }
        }
        Regex("beginbfrange(.*?)endbfrange", RegexOption.DOT_MATCHES_ALL).findAll(source).forEach { block ->
            Regex("<([0-9A-Fa-f]+)>\\s*<([0-9A-Fa-f]+)>\\s*(<([0-9A-Fa-f]+)>|\\[(.*?)])", RegexOption.DOT_MATCHES_ALL).findAll(block.groupValues[1]).forEach { m ->
                val lo = m.groupValues[1].toInt(16); val hi = m.groupValues[2].toInt(16)
                if (hi < lo || hi - lo > 0xFFFF) throw PdfUnsupported("This PDF's text can't be read.")
                if (m.groupValues[4].isNotEmpty()) {
                    val start = m.groupValues[4]
                    val last = start.takeLast(4).toInt(16)
                    for (code in lo..hi) map[code] = unicode(start.dropLast(4) + (last + code - lo).toString(16).padStart(4, '0'))
                } else {
                    val items = Regex("<([0-9A-Fa-f]+)>").findAll(m.groupValues[5]).map { unicode(it.groupValues[1]) }.toList()
                    for (code in lo..hi) items.getOrNull(code - lo)?.let { map[code] = it }
                }
            }
        }
        return map
    }

    private fun interpret(source: String, top: Double, fontFor: (String) -> Font?): List<PdfRun> {
        val lexer = Lexer(source)
        val operands = ArrayList<Obj>()
        val out = ArrayList<PdfRun>()
        var ctm = Matrix.IDENTITY
        val stack = ArrayList<Matrix>()
        var tm = Matrix.IDENTITY
        var line = Matrix.IDENTITY
        var font: Font? = null
        var leading = 0.0
        var run: StringBuilder? = null
        var runX = 0.0
        var runY = 0.0
        fun flush() {
            run?.let { out += PdfRun(runX.toFloat(), runY.toFloat(), it.toString()) }
            run = null
            if (out.size > 50_000) throw PdfUnsupported("This PDF has too much text.")
        }
        fun show(items: List<Obj>) {
            val f = font ?: throw PdfUnsupported("This PDF's text can't be read.")
            val sb = StringBuilder()
            for (o in items) if (o is Str) {
                if (f.twoByte) {
                    if (o.bytes.size % 2 != 0) throw PdfUnsupported("This PDF's text can't be read.")
                    for (i in o.bytes.indices step 2) {
                        val code = ((o.bytes[i].toInt() and 0xFF) shl 8) or (o.bytes[i + 1].toInt() and 0xFF)
                        sb.append(f.map?.get(code) ?: throw PdfUnsupported("This PDF's text can't be read."))
                    }
                } else o.bytes.forEach { b ->
                    val code = b.toInt() and 0xFF
                    sb.append(f.map?.get(code) ?: if (f.strict) throw PdfUnsupported("This PDF's text can't be read.") else winAnsi(code))
                }
            }
            if (sb.isEmpty()) return
            // Text shaping can pick a ligature glyph, which the font's map reports as one presentation-form character.
            LIGATURES.forEach { (ligature, letters) -> if (sb.contains(ligature)) { val fixed = sb.toString().replace(ligature, letters); sb.clear(); sb.append(fixed) } }
            val p = tm.then(ctm)
            val y = top - p.f
            if (run != null && kotlin.math.abs(y - runY) < 0.01) run!!.append(sb)
            else { flush(); run = StringBuilder(sb); runX = p.e; runY = y }
        }
        fun nums(n: Int): List<Double>? = operands.takeLast(n).map { (it as? Num)?.value ?: return null }.takeIf { it.size == n }
        while (true) {
            val o = lexer.next() ?: break
            if (o !is Keyword) { operands += o; if (operands.size > 4096) operands.removeAt(0); continue }
            when (o.value) {
                "q" -> stack += ctm
                "Q" -> if (stack.isNotEmpty()) ctm = stack.removeAt(stack.lastIndex)
                "cm" -> nums(6)?.let { ctm = Matrix(it[0], it[1], it[2], it[3], it[4], it[5]).then(ctm) }
                "BT" -> { flush(); tm = Matrix.IDENTITY; line = Matrix.IDENTITY }
                "ET" -> flush()
                "Tf" -> font = fontFor((operands.getOrNull(operands.size - 2) as? Name)?.value ?: "")
                "Tm" -> nums(6)?.let { tm = Matrix(it[0], it[1], it[2], it[3], it[4], it[5]); line = tm }
                "Td" -> nums(2)?.let { line = Matrix(1.0, 0.0, 0.0, 1.0, it[0], it[1]).then(line); tm = line }
                "TD" -> nums(2)?.let { leading = -it[1]; line = Matrix(1.0, 0.0, 0.0, 1.0, it[0], it[1]).then(line); tm = line }
                "TL" -> nums(1)?.let { leading = it[0] }
                "T*" -> { line = Matrix(1.0, 0.0, 0.0, 1.0, 0.0, -leading).then(line); tm = line }
                "Tj" -> show(operands.takeLast(1))
                "TJ" -> (operands.lastOrNull() as? Arr)?.let { show(it.items) }
                "'" -> { line = Matrix(1.0, 0.0, 0.0, 1.0, 0.0, -leading).then(line); tm = line; show(operands.takeLast(1)) }
                "\"" -> { line = Matrix(1.0, 0.0, 0.0, 1.0, 0.0, -leading).then(line); tm = line; show(operands.takeLast(1)) }
                "BI" -> throw PdfUnsupported("This PDF uses a layout Notifly can't read.")
            }
            operands.clear()
        }
        flush()
        return out
    }

    private fun winAnsi(code: Int): String = when (code) {
        0x80 -> "€"; 0x95 -> "•"; 0x96 -> "–"; 0x97 -> "—"; 0x85 -> "…"
        in 0x20..0x7E, in 0xA0..0xFF -> code.toChar().toString()
        else -> ""
    }
}

/** An affine matrix in PDF's row-vector convention: [a b 0; c d 0; e f 1]. */
private data class Matrix(val a: Double, val b: Double, val c: Double, val d: Double, val e: Double, val f: Double) {
    /** The transform that applies `this` first, then [m]. */
    fun then(m: Matrix) = Matrix(a * m.a + b * m.c, a * m.b + b * m.d, c * m.a + d * m.c, c * m.b + d * m.d, e * m.a + f * m.c + m.e, e * m.b + f * m.d + m.f)
    companion object { val IDENTITY = Matrix(1.0, 0.0, 0.0, 1.0, 0.0, 0.0) }
}
