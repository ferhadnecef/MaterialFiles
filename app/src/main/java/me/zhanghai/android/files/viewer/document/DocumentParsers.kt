package me.zhanghai.android.files.viewer.document

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.StringReader
import java.util.zip.ZipFile

data class ParsedDocument(
    val title: String,
    val htmlBody: String,
    val toc: List<Pair<String, String>> = emptyList(),
    val baseUrl: String? = null
)

object DocumentParsers {

    fun parse(file: File, ext: String, extractDir: File): ParsedDocument {
        return when (ext.lowercase()) {
            "epub" -> parseEpub(file, extractDir)
            "docx" -> parseDocx(file, extractDir)
            "odt" -> parseOdt(file, extractDir)
            "fb2" -> parseFb2(file.readText(Charsets.UTF_8))
            "rtf" -> parseRtf(file.readText(Charsets.ISO_8859_1), file.nameWithoutExtension)
            else -> throw IllegalArgumentException("Unsupported format: $ext")
        }
    }

    private fun parseEpub(file: File, extractDir: File): ParsedDocument {
        ZipFile(file).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                val out = File(extractDir, entry.name)
                if (!out.canonicalPath.startsWith(extractDir.canonicalPath)) continue
                if (entry.isDirectory) {
                    out.mkdirs()
                } else {
                    out.parentFile?.mkdirs()
                    zip.getInputStream(entry).use { input ->
                        out.outputStream().use { output -> input.copyTo(output) }
                    }
                }
            }
        }
        val containerFile = File(extractDir, "META-INF/container.xml")
        var opfRelPath: String? = null
        if (containerFile.exists()) {
            val parser = Xml.newPullParser()
            parser.setInput(containerFile.reader())
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG && parser.name == "rootfile") {
                    opfRelPath = parser.getAttributeValue(null, "full-path")
                    break
                }
                event = parser.next()
            }
        }
        val opfFile = opfRelPath?.let { File(extractDir, it) }
            ?: extractDir.walkTopDown().firstOrNull { it.extension.equals("opf", true) }
            ?: throw IllegalStateException("Invalid EPUB: OPF not found")
        val opfDir = opfFile.parentFile ?: extractDir

        var bookTitle = file.nameWithoutExtension
        val manifest = LinkedHashMap<String, String>()
        val spine = mutableListOf<String>()
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        parser.setInput(opfFile.reader())
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                when (parser.name) {
                    "title" -> {
                        val t = parser.nextText().trim()
                        if (t.isNotEmpty()) bookTitle = t
                    }
                    "item" -> {
                        val id = parser.getAttributeValue(null, "id")
                        val href = parser.getAttributeValue(null, "href")
                        if (id != null && href != null) manifest[id] = href
                    }
                    "itemref" -> {
                        val idref = parser.getAttributeValue(null, "idref")
                        if (idref != null) spine.add(idref)
                    }
                }
            }
            event = parser.next()
        }

        val toc = mutableListOf<Pair<String, String>>()
        val sb = StringBuilder()
        var chapIndex = 0
        for (idref in spine) {
            val href = manifest[idref] ?: continue
            val cleanHref = href.substringBefore('#')
            val chapFile = File(opfDir, cleanHref)
            if (!chapFile.exists() || !chapFile.isFile) continue
            val raw = chapFile.readText(Charsets.UTF_8)
            val bodyMatch = Regex("<body[^>]*>([\\s\\S]*?)</body>", RegexOption.IGNORE_CASE).find(raw)
            val inner = bodyMatch?.groupValues?.get(1) ?: raw
            val anchor = "chap_$chapIndex"
            val headingMatch = Regex("<h[1-3][^>]*>(.*?)</h[1-3]>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).find(inner)
            val chapTitle = headingMatch?.groupValues?.get(1)
                ?.replace(Regex("<[^>]+>"), "")
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: "Chapter ${chapIndex + 1}"
            toc += chapTitle to anchor
            sb.append("<section id=\"$anchor\">").append(inner).append("</section><hr/>")
            chapIndex++
        }
        return ParsedDocument(
            title = bookTitle,
            htmlBody = sb.toString(),
            toc = toc,
            baseUrl = opfDir.toURI().toString()
        )
    }

    private fun parseDocx(file: File, extractDir: File): ParsedDocument {
        val sb = StringBuilder()
        val toc = mutableListOf<Pair<String, String>>()
        val rels = HashMap<String, String>()
        ZipFile(file).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.name.startsWith("word/media/") && !entry.isDirectory) {
                    val out = File(extractDir, entry.name)
                    out.parentFile?.mkdirs()
                    zip.getInputStream(entry).use { i -> out.outputStream().use { o -> i.copyTo(o) } }
                }
            }
            zip.getEntry("word/_rels/document.xml.rels")?.let { relEntry ->
                val p = Xml.newPullParser()
                p.setInput(zip.getInputStream(relEntry), "UTF-8")
                var ev = p.eventType
                while (ev != XmlPullParser.END_DOCUMENT) {
                    if (ev == XmlPullParser.START_TAG && p.name == "Relationship") {
                        val id = p.getAttributeValue(null, "Id")
                        val target = p.getAttributeValue(null, "Target")
                        if (id != null && target != null) rels[id] = target
                    }
                    ev = p.next()
                }
            }
            val docEntry = zip.getEntry("word/document.xml")
                ?: throw IllegalStateException("Invalid DOCX: document.xml missing")
            val p = Xml.newPullParser()
            p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            p.setInput(zip.getInputStream(docEntry), "UTF-8")
            var inPara = false
            var inRun = false
            var bold = false
            var italic = false
            var headingLevel = 0
            var paraBuf = StringBuilder()
            var hIdx = 0
            var ev = p.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                when (ev) {
                    XmlPullParser.START_TAG -> when (p.name) {
                        "tbl" -> sb.append("<table>")
                        "tr" -> sb.append("<tr>")
                        "tc" -> sb.append("<td>")
                        "p" -> {
                            inPara = true
                            headingLevel = 0
                            paraBuf = StringBuilder()
                        }
                        "pStyle" -> {
                            val v = p.getAttributeValue(null, "val") ?: ""
                            val m = Regex("Heading(\\d)", RegexOption.IGNORE_CASE).find(v)
                            if (m != null) headingLevel = m.groupValues[1].toIntOrNull()?.coerceIn(1, 6) ?: 0
                        }
                        "r" -> {
                            inRun = true
                            bold = false
                            italic = false
                        }
                        "b" -> if (inRun) bold = p.getAttributeValue(null, "val") != "0"
                        "i" -> if (inRun) italic = p.getAttributeValue(null, "val") != "0"
                        "t" -> if (inPara) {
                            val txt = escHtml(p.nextText())
                            if (bold) paraBuf.append("<b>")
                            if (italic) paraBuf.append("<i>")
                            paraBuf.append(txt)
                            if (italic) paraBuf.append("</i>")
                            if (bold) paraBuf.append("</b>")
                        }
                        "br" -> if (inPara) paraBuf.append("<br/>")
                        "tab" -> if (inPara) paraBuf.append("&emsp;")
                        "blip" -> {
                            val rId = (0 until p.attributeCount)
                                .firstOrNull { p.getAttributeName(it) == "embed" }
                                ?.let { p.getAttributeValue(it) }
                            val target = rId?.let { rels[it] }
                            if (target != null) {
                                val src = if (target.startsWith("/")) target.drop(1) else "word/$target"
                                paraBuf.append("<img src=\"${escHtml(src)}\"/>")
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> when (p.name) {
                        "r" -> inRun = false
                        "p" -> {
                            inPara = false
                            val content = paraBuf.toString()
                            if (content.isNotBlank()) {
                                if (headingLevel in 1..6) {
                                    val anchor = "h_${hIdx++}"
                                    val plain = content.replace(Regex("<[^>]+>"), "").trim()
                                    if (plain.isNotEmpty()) toc += plain to anchor
                                    sb.append("<h$headingLevel id=\"$anchor\">$content</h$headingLevel>")
                                } else {
                                    sb.append("<p>$content</p>")
                                }
                            }
                        }
                        "tc" -> sb.append("</td>")
                        "tr" -> sb.append("</tr>")
                        "tbl" -> sb.append("</table>")
                    }
                }
                ev = p.next()
            }
        }
        return ParsedDocument(
            title = file.nameWithoutExtension,
            htmlBody = sb.toString(),
            toc = toc,
            baseUrl = extractDir.toURI().toString()
        )
    }

    private fun parseOdt(file: File, extractDir: File): ParsedDocument {
        val sb = StringBuilder()
        val toc = mutableListOf<Pair<String, String>>()
        ZipFile(file).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.name.startsWith("Pictures/") && !entry.isDirectory) {
                    val out = File(extractDir, entry.name)
                    out.parentFile?.mkdirs()
                    zip.getInputStream(entry).use { i -> out.outputStream().use { o -> i.copyTo(o) } }
                }
            }
            val contentEntry = zip.getEntry("content.xml")
                ?: throw IllegalStateException("Invalid ODT: content.xml missing")
            val p = Xml.newPullParser()
            p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            p.setInput(zip.getInputStream(contentEntry), "UTF-8")
            var hIdx = 0
            var curHeading: Int? = null
            var curBuf: StringBuilder? = null
            var ev = p.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                when (ev) {
                    XmlPullParser.START_TAG -> when (p.name) {
                        "h" -> {
                            curHeading = p.getAttributeValue(null, "outline-level")?.toIntOrNull()?.coerceIn(1, 6) ?: 2
                            curBuf = StringBuilder()
                        }
                        "p" -> curBuf = StringBuilder()
                        "list" -> sb.append("<ul>")
                        "list-item" -> sb.append("<li>")
                        "table" -> sb.append("<table>")
                        "table-row" -> sb.append("<tr>")
                        "table-cell" -> sb.append("<td>")
                        "image" -> {
                            val href = (0 until p.attributeCount)
                                .firstOrNull { p.getAttributeName(it) == "href" }
                                ?.let { p.getAttributeValue(it) }
                            if (href != null) sb.append("<img src=\"${escHtml(href)}\"/>")
                        }
                    }
                    XmlPullParser.TEXT -> curBuf?.append(escHtml(p.text))
                    XmlPullParser.END_TAG -> when (p.name) {
                        "h" -> {
                            val lv = curHeading ?: 2
                            val txt = curBuf?.toString().orEmpty()
                            if (txt.isNotBlank()) {
                                val anchor = "h_${hIdx++}"
                                toc += txt to anchor
                                sb.append("<h$lv id=\"$anchor\">$txt</h$lv>")
                            }
                            curHeading = null
                            curBuf = null
                        }
                        "p" -> {
                            val txt = curBuf?.toString().orEmpty()
                            if (txt.isNotBlank()) sb.append("<p>$txt</p>")
                            curBuf = null
                        }
                        "list-item" -> sb.append("</li>")
                        "list" -> sb.append("</ul>")
                        "table-cell" -> sb.append("</td>")
                        "table-row" -> sb.append("</tr>")
                        "table" -> sb.append("</table>")
                    }
                }
                ev = p.next()
            }
        }
        return ParsedDocument(
            title = file.nameWithoutExtension,
            htmlBody = sb.toString(),
            toc = toc,
            baseUrl = extractDir.toURI().toString()
        )
    }

    private fun parseFb2(xml: String): ParsedDocument {
        val sb = StringBuilder()
        val toc = mutableListOf<Pair<String, String>>()
        val binaries = HashMap<String, Pair<String, String>>()
        val p = Xml.newPullParser()
        p.setInput(StringReader(xml))
        var title = "FB2"
        var inBody = false
        var inBookTitle = false
        var inTitle = false
        var inP = false
        var secIdx = 0
        var titleBuf = StringBuilder()
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when (ev) {
                XmlPullParser.START_TAG -> when (p.name) {
                    "book-title" -> inBookTitle = true
                    "body" -> inBody = true
                    "title" -> if (inBody) {
                        inTitle = true
                        titleBuf = StringBuilder()
                    }
                    "p", "v" -> if (inBody && !inTitle) {
                        inP = true
                        sb.append("<p>")
                    }
                    "emphasis" -> if (inP) sb.append("<i>")
                    "strong" -> if (inP) sb.append("<b>")
                    "empty-line" -> if (inBody) sb.append("<br/>")
                    "image" -> if (inBody) {
                        val href = (0 until p.attributeCount)
                            .firstOrNull { p.getAttributeName(it).endsWith("href") }
                            ?.let { p.getAttributeValue(it).removePrefix("#") }
                        if (href != null) sb.append("{{IMG:$href}}")
                    }
                    "binary" -> {
                        val id = p.getAttributeValue(null, "id")
                        val ct = p.getAttributeValue(null, "content-type") ?: "image/jpeg"
                        val b64 = p.nextText().replace("\\s".toRegex(), "")
                        if (id != null && b64.isNotEmpty()) binaries[id] = ct to b64
                    }
                }
                XmlPullParser.TEXT -> {
                    val txt = escHtml(p.text)
                    if (inBookTitle) title = p.text.trim()
                    if (inTitle) titleBuf.append(txt)
                    else if (inP) sb.append(txt)
                }
                XmlPullParser.END_TAG -> when (p.name) {
                    "book-title" -> inBookTitle = false
                    "body" -> inBody = false
                    "title" -> if (inTitle) {
                        inTitle = false
                        val t = titleBuf.toString().trim()
                        if (t.isNotEmpty()) {
                            val anchor = "sec_${secIdx++}"
                            toc += t to anchor
                            sb.append("<h2 id=\"$anchor\">$t</h2>")
                        }
                    }
                    "p", "v" -> if (inP) {
                        inP = false
                        sb.append("</p>")
                    }
                    "emphasis" -> if (inP) sb.append("</i>")
                    "strong" -> if (inP) sb.append("</b>")
                }
            }
            ev = p.next()
        }
        var html = sb.toString()
        for ((id, pair) in binaries) {
            html = html.replace("{{IMG:$id}}", "<img src=\"data:${pair.first};base64,${pair.second}\"/>")
        }
        return ParsedDocument(title = title, htmlBody = html, toc = toc)
    }

    private fun parseRtf(raw: String, fallbackTitle: String): ParsedDocument {
        val sb = StringBuilder("<p>")
        var i = 0
        var groupDepth = 0
        var skipDepth = -1
        while (i < raw.length) {
            val c = raw[i]
            when (c) {
                '{' -> {
                    groupDepth++
                    if (skipDepth < 0 && raw.startsWith("{\\*", i) ||
                        raw.startsWith("{\\fonttbl", i) ||
                        raw.startsWith("{\\colortbl", i) ||
                        raw.startsWith("{\\stylesheet", i) ||
                        raw.startsWith("{\\info", i)
                    ) {
                        skipDepth = groupDepth
                    }
                    i++
                }
                '}' -> {
                    if (groupDepth == skipDepth) skipDepth = -1
                    groupDepth--
                    i++
                }
                '\\' -> {
                    if (i + 1 >= raw.length) break
                    val next = raw[i + 1]
                    if (skipDepth >= 0) {
                        i += 2
                        continue
                    }
                    when (next) {
                        '\\', '{', '}' -> {
                            sb.append(escHtml(next.toString()))
                            i += 2
                        }
                        '\'' -> {
                            val hex = raw.substring(i + 2, (i + 4).coerceAtMost(raw.length))
                            val code = hex.toIntOrNull(16)
                            if (code != null) sb.append(escHtml(code.toChar().toString()))
                            i += 4
                        }
                        else -> {
                            var j = i + 1
                            while (j < raw.length && raw[j].isLetter()) j++
                            val word = raw.substring(i + 1, j)
                            var paramStart = j
                            if (j < raw.length && raw[j] == '-') j++
                            while (j < raw.length && raw[j].isDigit()) j++
                            val param = raw.substring(paramStart, j).toIntOrNull()
                            if (j < raw.length && raw[j] == ' ') j++
                            when (word) {
                                "par", "line" -> sb.append("</p><p>")
                                "tab" -> sb.append("&emsp;")
                                "u" -> if (param != null) {
                                    val ch = if (param < 0) (param + 65536).toChar() else param.toChar()
                                    sb.append(escHtml(ch.toString()))
                                    if (j < raw.length && raw[j] == '?') j++
                                }
                            }
                            i = j
                        }
                    }
                }
                '\r', '\n' -> i++
                else -> {
                    if (skipDepth < 0) sb.append(escHtml(c.toString()))
                    i++
                }
            }
        }
        sb.append("</p>")
        return ParsedDocument(title = fallbackTitle, htmlBody = sb.toString())
    }

    private fun escHtml(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
}
