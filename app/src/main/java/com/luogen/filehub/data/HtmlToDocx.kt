package com.luogen.filehub.data

import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 把富文本编辑后的 HTML 存成真正的 .docx（段落、加粗/斜体/下划线、标题、列表、表格）。
 * 不覆盖原文件，另存为新文件，避免把用户原稿写坏。
 */
internal object HtmlToDocx {

    /**
     * @param template 原 docx：给了就以它为底片，只换正文，样式/主题/图片关系都保留；
     *                 没给就生成一个最小可用的 docx。
     */
    fun save(html: String, outFile: File, template: File? = null): Boolean = try {
        val images = ArrayList<Pair<String, ByteArray>>()
        val body = bodyXml(html, images)
        val doc = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
 xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
 xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing"
 xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
 xmlns:pic="http://schemas.openxmlformats.org/drawingml/2006/picture"><w:body>$body
<w:sectPr><w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="1134" w:right="1134" w:bottom="1134" w:left="1134"/></w:sectPr></w:body></w:document>"""
        // 插了图片就必须在 [Content_Types].xml 里声明对应扩展名，否则 Word 会判“文件损坏”
        val imgExts = images.map { it.first.substringAfterLast('.', "png").lowercase() }.distinct()
        val imgDefaults = imgExts.joinToString("") { e ->
            val mime = when (e) {
                "jpg", "jpeg" -> "image/jpeg"
                "gif" -> "image/gif"
                "webp" -> "image/webp"
                "bmp" -> "image/bmp"
                "svg" -> "image/svg+xml"
                "tif", "tiff" -> "image/tiff"
                else -> "image/png"
            }
            "<Default Extension=\"$e\" ContentType=\"$mime\"/>\n"
        }
        val ct = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
<Default Extension="xml" ContentType="application/xml"/>
$imgDefaults
<Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
</Types>"""
        val rels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
</Relationships>"""
        outFile.parentFile?.mkdirs()
        val tmp = File(outFile.parentFile, outFile.name + ".tmp")
        val existingRels = StringBuilder()
        ZipOutputStream(FileOutputStream(tmp)).use { z ->
            fun put(name: String, bytes: ByteArray) {
                z.putNextEntry(ZipEntry(name))
                z.write(bytes)
                z.closeEntry()
            }
            fun putStream(name: String, ins: java.io.InputStream) {
                z.putNextEntry(ZipEntry(name))
                val buf = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = ins.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > 1024L * 1024 * 1024) throw java.io.IOException("DOCX 内容超过 1 GB")
                    z.write(buf, 0, n)
                }
                z.closeEntry()
            }
            if (template != null && template.exists() && template.length() > 0) {
                // 以原文件为模板：整包复制，只替换正文和关系表，样式/编号/图片关系保留
                java.util.zip.ZipFile(template).use { zin ->
                    for (e in zin.entries()) {
                        val n = e.name
                        if (e.isDirectory) continue
                        if (n == "word/document.xml") continue
                        if (n == "word/_rels/document.xml.rels") {
                            val txt = zin.getInputStream(e).use { TextRead.prefix(it, 16 * 1024 * 1024) }
                            existingRels.append(txt)
                            continue
                        }
                        if (n.startsWith("word/media/") && images.isNotEmpty()) continue
                        if (n == "[Content_Types].xml" && images.isNotEmpty()) {
                            // 老模板里可能没声明 webp/gif 这些扩展名，补上再写回去
                            var t = zin.getInputStream(e).use { TextRead.prefix(it, 16 * 1024 * 1024) }
                            val low = t.lowercase()
                            imgExts.forEach { ext ->
                                if (!low.contains("extension=\"$ext\"")) {
                                    val mime = when (ext) {
                                        "jpg", "jpeg" -> "image/jpeg"
                                        "gif" -> "image/gif"
                                        "webp" -> "image/webp"
                                        "bmp" -> "image/bmp"
                                        "svg" -> "image/svg+xml"
                                        "tif", "tiff" -> "image/tiff"
                                        else -> "image/png"
                                    }
                                    t = t.replace("</Types>", "<Default Extension=\"$ext\" ContentType=\"$mime\"/></Types>")
                                }
                            }
                            put(n, t.toByteArray(Charsets.UTF_8))
                            continue
                        }
                        zin.getInputStream(e).use { putStream(n, it) }
                    }
                }
                val relsAdd = StringBuilder()
                images.forEachIndexed { i, (name, bytes) ->
                    val ext = name.substringAfterLast('.', "png").lowercase()
                    val mediaName = "image_edit_${System.currentTimeMillis()}_${i + 1}.$ext"
                    put("word/media/$mediaName", bytes)
                    relsAdd.append("<Relationship Id=\"rIdEditImg${i + 1}\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/image\" Target=\"media/$mediaName\"/>")
                }
                put("word/document.xml", doc.toByteArray(Charsets.UTF_8))
                val baseRels = existingRels.toString()
                    .replace("</Relationships>", "") + relsAdd + "</Relationships>"
                put("word/_rels/document.xml.rels", baseRels.toByteArray(Charsets.UTF_8))
            } else {
                val relsAdd = StringBuilder()
                images.forEachIndexed { i, (name, bytes) ->
                    val ext = name.substringAfterLast('.', "png").lowercase()
                    val mediaName = "image_edit_${i + 1}.$ext"
                    put("word/media/$mediaName", bytes)
                    relsAdd.append("<Relationship Id=\"rIdEditImg${i + 1}\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/image\" Target=\"media/$mediaName\"/>")
                }
                put("[Content_Types].xml", ct.toByteArray(Charsets.UTF_8))
                put("_rels/.rels", rels.toByteArray(Charsets.UTF_8))
                put("word/document.xml", doc.toByteArray(Charsets.UTF_8))
                put(
                    "word/_rels/document.xml.rels",
                    ("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""" + relsAdd + "</Relationships>").toByteArray(Charsets.UTF_8)
                )
            }
        }
        try {
            java.nio.file.Files.move(
                tmp.toPath(), outFile.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE
            )
        } catch (_: Throwable) {
            // 不支持原子移动时才复制；成功后再删临时文件，绝不先删用户原文件
            tmp.copyTo(outFile, overwrite = true)
            tmp.delete()
        }
        true
    } catch (_: Throwable) { false }

    private fun x(s: String): String = s
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private class Tbl {
        val rows = ArrayList<ArrayList<String>>()
        val row = ArrayList<String>()
        var cell = StringBuilder()
        var inCell = false
    }

    private fun bodyXml(html: String, images: MutableList<Pair<String, ByteArray>>): String {
        val out = StringBuilder()
        val para = StringBuilder()
        val tbls = ArrayDeque<Tbl>()
        var heading = 0
        var list = false
        var bold = false
        var italic = false
        var under = false
        // 编辑器里我们自己套的 span 样式（字号/字色/高亮/上下标/艺术字的粗体）
        var spColor = ""
        var spSz = 0
        var spHl = ""
        var spVert = ""
        var spBold = false
        val spStack = ArrayList<Array<String>>()

        fun target(): StringBuilder = if (tbls.isNotEmpty() && tbls.last().inCell) tbls.last().cell else para

        fun appendText(t: String) {
            if (t.isBlank()) return
            val rPr = StringBuilder()
            if (bold || spBold || heading > 0) rPr.append("<w:b/>")
            if (italic) rPr.append("<w:i/>")
            if (under) rPr.append("<w:u w:val=\"single\"/>")
            if (spColor.isNotEmpty()) rPr.append("<w:color w:val=\"").append(spColor).append("\"/>")
            if (spSz > 0) rPr.append("<w:sz w:val=\"").append(spSz).append("\"/><w:szCs w:val=\"").append(spSz).append("\"/>")
            if (spHl.isNotEmpty()) rPr.append("<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"").append(spHl).append("\"/>")
            if (spVert.isNotEmpty()) rPr.append("<w:vertAlign w:val=\"").append(spVert).append("\"/>")
            if (heading > 0) {
                val sz = when (heading) { 1 -> 44; 2 -> 36; 3 -> 32; 4 -> 28; else -> 26 }
                rPr.append("<w:sz w:val=\"").append(sz).append("\"/>")
            }
            target().append("<w:r>")
            if (rPr.isNotEmpty()) target().append("<w:rPr>").append(rPr).append("</w:rPr>")
            target().append("<w:t xml:space=\"preserve\">").append(x(t)).append("</w:t></w:r>")
        }

        fun flushPara() {
            val runs = para.toString()
            para.setLength(0)
            if (runs.isEmpty() && heading == 0) { heading = 0; list = false; return }
            val dest = if (tbls.isNotEmpty() && tbls.last().inCell) tbls.last().cell else out
            val pPr = StringBuilder()
            if (heading > 0) pPr.append("<w:pStyle w:val=\"Heading").append(heading).append("\"/>")
            if (list) pPr.append("<w:ind w:left=\"425\" w:hanging=\"425\"/>")
            dest.append("<w:p>")
            if (pPr.isNotEmpty()) dest.append("<w:pPr>").append(pPr).append("</w:pPr>")
            if (list && !runs.contains("<w:t")) dest.append("<w:r><w:t>• </w:t></w:r>")
            dest.append(runs).append("</w:p>")
            heading = 0
            list = false
        }

        fun closeTable() {
            val t = tbls.removeLastOrNull() ?: return
            if (t.inCell) { t.row.add("<w:tc><w:tcPr><w:tcW w:w=\"0\" w:type=\"auto\"/></w:tcPr>" + cellXml(t.cell.toString()) + "</w:tc>"); t.cell = StringBuilder() }
            if (t.row.isNotEmpty()) { t.rows.add(ArrayList(t.row)); t.row.clear() }
            val sb = StringBuilder()
            sb.append("<w:tbl><w:tblPr><w:tblW w:w=\"0\" w:type=\"auto\"/><w:tblBorders>")
            for (e in listOf("top", "left", "bottom", "right", "insideH", "insideV"))
                sb.append("<w:").append(e).append(" w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"BFC7D2\"/>")
            sb.append("</w:tblBorders></w:tblPr>")
            for (r in t.rows) {
                sb.append("<w:tr>")
                for (c in r) sb.append(c)
                sb.append("</w:tr>")
            }
            sb.append("</w:tbl><w:p/>")
            if (tbls.isNotEmpty() && tbls.last().inCell) tbls.last().cell.append(sb) else out.append(sb)
        }

        var i = 0
        while (i < html.length) {
            val lt = html.indexOf('<', i)
            if (lt < 0) { appendText(DocHtml.unesc(html.substring(i))); break }
            if (lt > i) appendText(DocHtml.unesc(html.substring(i, lt)))
            val gt = html.indexOf('>', lt)
            if (gt < 0) break
            var tag = html.substring(lt + 1, gt)
            i = gt + 1
            val closing = tag.startsWith("/")
            if (closing) tag = tag.substring(1)
            if (tag.endsWith("/")) tag = tag.dropLast(1)
            val name = tag.substringBefore(' ').trim().lowercase()
            when (name) {
                "p", "div", "h1", "h2", "h3", "h4", "h5", "h6" -> if (closing) flushPara() else {
                    flushPara()
                    heading = if (name.startsWith("h")) name.substring(1).toIntOrNull() ?: 0 else 0
                }
                "li" -> if (closing) { flushPara() } else { flushPara(); list = true }
                "br" -> {
                    val dest = if (tbls.isNotEmpty() && tbls.last().inCell) tbls.last().cell else para
                    dest.append("<w:r><w:br/></w:r>")
                }
                "img" -> if (!closing) {
                    val src = Regex("src=\"([^\"]+)\"").find(tag)?.groupValues?.get(1)
                    if (src != null && src.startsWith("data:image/")) {
                        val comma = src.indexOf(',')
                        if (comma > 0) {
                            val head = src.substring(5, comma)
                            val ext = when {
                                head.contains("png") -> "png"
                                head.contains("gif") -> "gif"
                                head.contains("bmp") -> "bmp"
                                head.contains("svg") -> "svg"
                                else -> "jpeg"
                            }
                            val b64 = src.substring(comma + 1)
                            val bytes = try {
                                android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
                            } catch (_: Throwable) { null }
                            if (bytes != null && bytes.size in 1..8 * 1024 * 1024) {
                                val name = "img${images.size + 1}.$ext"
                                images.add(name to bytes)
                                val (wEmu, hEmu) = imageSize(bytes)
                                val dest = if (tbls.isNotEmpty() && tbls.last().inCell) tbls.last().cell else para
                                dest.append(imageRun(images.size, name, wEmu, hEmu))
                            }
                        }
                    }
                }
                "span", "font" -> {
                    if (!closing) {
                        spStack.add(arrayOf(spColor, spSz.toString(), spHl, spVert, if (spBold) "1" else "", if (italic) "1" else ""))
                        val st = Regex("style=\"([^\"]*)\"").find(tag)?.groupValues?.get(1) ?: ""
                        for (d in st.split(';')) {
                            val kv = d.split(':', limit = 2)
                            if (kv.size < 2) continue
                            val k = kv[0].trim().lowercase()
                            val v = kv[1].trim()
                            when (k) {
                                "color" -> {
                                    val hex = normHex(v)
                                    if (hex.isNotEmpty()) spColor = hex
                                }
                                "background-color", "background" -> {
                                    val hex = normHex(v)
                                    if (hex.isNotEmpty()) spHl = hex
                                }
                                "font-size" -> {
                                    val px = Regex("([0-9]+(?:\\.[0-9]+)?)px").find(v)?.groupValues?.get(1)?.toFloatOrNull()
                                    if (px != null && px > 3f) spSz = (px * 2).toInt().coerceIn(8, 200)
                                }
                                "vertical-align" -> spVert = when {
                                    v.contains("super") -> "superscript"
                                    v.contains("sub") -> "subscript"
                                    else -> ""
                                }
                                "font-weight" -> spBold = (v.toIntOrNull() ?: 400) >= 600 || v == "bold"
                                "font-style" -> if (v == "italic") italic = true
                            }
                        }
                    } else {
                        val back = spStack.removeLastOrNull()
                        if (back != null) {
                            spColor = back[0]; spSz = back[1].toIntOrNull() ?: 0; spHl = back[2]; spVert = back[3]
                            spBold = back[4] == "1"; italic = back[5] == "1" || italic
                        }
                    }
                }
                "b", "strong" -> bold = !closing
                "i", "em" -> italic = !closing
                "u" -> under = !closing
                "table" -> if (closing) closeTable() else { flushPara(); tbls.addLast(Tbl()) }
                "tr" -> if (!closing) {
                    val t = tbls.lastOrNull()
                    if (t != null && t.row.isNotEmpty()) { t.rows.add(ArrayList(t.row)); t.row.clear() }
                }
                "td", "th" -> {
                    val t = tbls.lastOrNull() ?: continue
                    if (!closing) {
                        t.inCell = true
                        t.cell = StringBuilder()
                    } else {
                        t.row.add("<w:tc><w:tcPr><w:tcW w:w=\"0\" w:type=\"auto\"/></w:tcPr>" + cellXml(t.cell.toString()) + "</w:tc>")
                        t.cell = StringBuilder()
                        t.inCell = false
                    }
                }
                "style", "script" -> {
                    val end = html.indexOf("</$name", i)
                    if (end > 0) i = end
                }
                else -> {}
            }
        }
        flushPara()
        while (tbls.isNotEmpty()) closeTable()
        return out.toString()
    }

    /** 把 #RRGGBB / rgb(r,g,b) / 常见颜色名 统一成 6 位十六进制；transparent 返回空 */
    private fun normHex(v0: String): String {
        val v = v0.trim().lowercase()
        if (v.isEmpty() || v == "transparent" || v == "none" || v == "inherit") return ""
        if (v.startsWith("#")) {
            val h = v.substring(1)
            return when (h.length) {
                3 -> "" + h[0] + h[0] + h[1] + h[1] + h[2] + h[2]
                6 -> h.uppercase()
                8 -> h.substring(0, 6).uppercase()
                else -> ""
            }
        }
        val rgb = Regex("rgba?\\(([0-9]+)\\s*,\\s*([0-9]+)\\s*,\\s*([0-9]+)").find(v)
        if (rgb != null) {
            val r = rgb.groupValues[1].toIntOrNull()?.coerceIn(0, 255) ?: 0
            val g = rgb.groupValues[2].toIntOrNull()?.coerceIn(0, 255) ?: 0
            val b = rgb.groupValues[3].toIntOrNull()?.coerceIn(0, 255) ?: 0
            return String.format("%02X%02X%02X", r, g, b)
        }
        val named = mapOf(
            "black" to "000000", "white" to "FFFFFF", "red" to "FF0000", "green" to "008000",
            "blue" to "0000FF", "yellow" to "FFFF00", "gray" to "808080", "orange" to "FFA500",
            "purple" to "800080", "pink" to "FFC0CB", "brown" to "A52A2A", "cyan" to "00FFFF"
        )
        return named[v] ?: ""
    }

    private fun imageSize(b: ByteArray): Pair<Long, Long> {
        return try {
            val opt = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size, opt)
            var w = opt.outWidth.toLong().coerceAtLeast(120L)
            var h = opt.outHeight.toLong().coerceAtLeast(80L)
            val maxW = 600L
            if (w > maxW) { h = h * maxW / w; w = maxW }
            (w * 9525L) to (h * 9525L)
        } catch (_: Throwable) { (480L * 9525L) to (320L * 9525L) }
    }

    private fun imageRun(idx: Int, name: String, wEmu: Long, hEmu: Long): String = """<w:r><w:drawing><wp:inline distT="0" distB="0" distL="0" distR="0"><wp:extent cx="$wEmu" cy="$hEmu"/><wp:docPr id="$idx" name="图片 $idx"/><a:graphic><a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/picture"><pic:pic><pic:nvPicPr><pic:cNvPr id="$idx" name="$name"/><pic:cNvPicPr/></pic:nvPicPr><pic:blipFill><a:blip r:embed="rIdEditImg$idx"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill><pic:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="$wEmu" cy="$hEmu"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom></pic:spPr></pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r>"""

    private fun cellXml(runs: String): String =
        if (runs.contains("<w:p>")) runs else "<w:p>$runs</w:p>"
}
