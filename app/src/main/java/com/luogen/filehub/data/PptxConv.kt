package com.luogen.filehub.data

import com.luogen.filehub.data.DocHtml.attr
import com.luogen.filehub.data.DocHtml.entryBytes
import com.luogen.filehub.data.DocHtml.entryText
import com.luogen.filehub.data.DocHtml.esc
import com.luogen.filehub.data.DocHtml.imgTag
import com.luogen.filehub.data.DocHtml.relsMap
import java.io.File
import java.util.Locale
import java.util.zip.ZipFile

/**
 * pptx → HTML：每页幻灯片按原始比例铺一块画布，文本框、标题、图片按原始坐标绝对定位，
 * 字号按页宽等比换算，所以手机窄屏也能看到和投影仪上一样的版式。
 */
internal object PptxConv {

    fun html(f: File): String {
        ZipFile(f).use { z ->
            val pres = entryText(z, "ppt/presentation.xml")
                ?: throw IllegalStateException("这个文件里没有 ppt/presentation.xml，不是真正的 PowerPoint 文档")
            val rels = relsMap(z, "ppt/_rels/presentation.xml.rels")
            val sz = Regex("<p:sldSz[^>]*>").find(pres)?.value
            val cx = attr(sz ?: "", "cx")?.toLongOrNull() ?: 9144000L
            val cy = attr(sz ?: "", "cy")?.toLongOrNull() ?: 6858000L
            val wPt = cx / 12700.0
            val sb = StringBuilder()
            var idx = 0
            val ids = Regex("<p:sldId\\b[^>]*>").findAll(pres).mapNotNull { attr(it.value, "r:id") }.toList()
            for (rid in ids) {
                val target = rels[rid] ?: continue
                val path = if (target.startsWith("ppt/")) target else "ppt/" + target
                val xml = entryText(z, path) ?: continue
                idx++
                sb.append("<div class=\"slideNo\">第 ").append(idx).append(" 页</div>")
                sb.append(slide(z, xml, cx, cy, wPt, path))
            }
            if (idx == 0) sb.append("<p style=\"color:#8a94a6\">这个演示文稿里没有可显示的幻灯片</p>")
            return DocHtml.htmlShell(f.name, sb.toString(), null)
        }
    }

    private fun pct(v: Long, total: Long): String = String.format(Locale.US, "%.3f", v.toDouble() / total * 100)

    private fun slide(z: ZipFile, xml: String, cx: Long, cy: Long, wPt: Double, slidePath: String): String {
        val rels = relsMap(z, slidePath.substringBeforeLast('/') + "/_rels/" + slidePath.substringAfterLast('/') + ".rels")
        val bgColor = Regex("<p:bg>.*?</p:bg>", RegexOption.DOT_MATCHES_ALL).find(xml)?.value
            ?.let { Regex("<a:srgbClr val=\"([0-9A-Fa-f]{6})\"").find(it)?.groupValues?.get(1) }
        val sb = StringBuilder("<div class=\"slide\" style=\"aspect-ratio:").append(cx).append('/').append(cy).append(';')
        if (bgColor != null) sb.append("background:#").append(bgColor).append(';')
        sb.append("\">")

        val objects = Regex(
            "<p:sp>.*?</p:sp>|<p:pic>.*?</p:pic>|<p:graphicFrame\\b.*?</p:graphicFrame>",
            RegexOption.DOT_MATCHES_ALL
        ).findAll(xml)

        for (o in objects) {
            val block = o.value
            val off = Regex("<a:off[^>]*>").find(block)?.value
            val ext = Regex("<a:ext[^>]*>").find(block)?.value
            val x = attr(off ?: "", "x")?.toLongOrNull() ?: 0L
            val y = attr(off ?: "", "y")?.toLongOrNull() ?: 0L
            val w = attr(ext ?: "", "cx")?.toLongOrNull() ?: 0L
            val h = attr(ext ?: "", "cy")?.toLongOrNull() ?: 0L
            val pos = "left:${pct(x, cx)}%;top:${pct(y, cy)}%;width:${pct(w, cx)}%;height:${pct(h, cy)}%;"

            if (block.startsWith("<p:pic")) {
                val rid = Regex("<a:blip[^>]*r:embed=\"([^\"]+)\"").find(block)?.groupValues?.get(1) ?: continue
                val target = rels[rid] ?: continue
                val path = if (target.startsWith("ppt/")) target else "ppt/" + target
                val bytes = entryBytes(z, path) ?: continue
                if (bytes.size > 8 * 1024 * 1024) continue
                val name = path.substringAfterLast('/')
                sb.append("<div class=\"pic\" style=\"$pos\">")
                    .append(imgTag(bytes, name, "width:100%;height:100%;object-fit:contain;"))
                    .append("</div>")
                continue
            }

            val fill = Regex("<p:spPr>.*?</p:spPr>", RegexOption.DOT_MATCHES_ALL).find(block)?.value
            val solid = fill?.let { Regex("<a:srgbClr val=\"([0-9A-Fa-f]{6})\"").find(it)?.groupValues?.get(1) }
            val noFill = fill?.contains("<a:noFill") == true

            val textSb = StringBuilder()
            Regex("<a:p\\b.*?</a:p>|<a:p/>", RegexOption.DOT_MATCHES_ALL).findAll(block).forEach { pm ->
                val p = pm.value
                val algn = Regex("<a:pPr[^>]*algn=\"([a-z]+)\"").find(p)?.groupValues?.get(1)
                val alignCss = when (algn) {
                    "ctr" -> "text-align:center"
                    "r" -> "text-align:right"
                    "just", "dist" -> "text-align:justify"
                    else -> ""
                }
                val line = StringBuilder()
                Regex("<a:r>.*?</a:r>|<a:br\\b.*?/>", RegexOption.DOT_MATCHES_ALL).findAll(p).forEach { rm ->
                    val r = rm.value
                    if (r.startsWith("<a:br")) { line.append("<br>"); return@forEach }
                    val t = Regex("<a:t>(.*?)</a:t>", RegexOption.DOT_MATCHES_ALL).find(r)?.groupValues?.get(1)
                        ?: return@forEach
                    val rPr = Regex("<a:rPr[^>]*>").find(r)?.value ?: ""
                    val szRaw = attr(rPr, "sz")?.toIntOrNull() ?: 1800
                    val boldRun = attr(rPr, "b") == "1"
                    val italicRun = attr(rPr, "i") == "1"
                    val col = Regex("<a:srgbClr val=\"([0-9A-Fa-f]{6})\"").find(r)?.groupValues?.get(1)
                    val fs = szRaw / 100.0 / wPt * 100.0
                    val css = StringBuilder()
                    css.append("font-size:").append(String.format(Locale.US, "%.3f", fs)).append("vw;")
                    if (boldRun) css.append("font-weight:700;")
                    if (italicRun) css.append("font-style:italic;")
                    col?.let { css.append("color:#$it;") }
                    line.append("<span style=\"$css\">").append(esc(DocHtml.unesc(t))).append("</span>")
                }
                if (line.isNotEmpty()) {
                    textSb.append("<p style=\"").append(alignCss).append("\">").append(line).append("</p>")
                }
            }
            if (textSb.isEmpty() && solid == null) continue
            sb.append("<div class=\"sh\" style=\"$pos")
            if (!noFill && solid != null) sb.append("background:#").append(solid).append(';')
            sb.append("\">").append(textSb).append("</div>")
        }
        sb.append("</div>")
        return sb.toString()
    }
}
