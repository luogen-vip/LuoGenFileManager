package com.luogen.filehub.data

import android.util.Base64
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * 文档 → HTML 转换器。
 *
 * 目的：以前 Office 文档只抽纯文字，排版、表格、图片全丢。这里改成把文档还原成带样式的 HTML，
 * 再交给内置 WebView 渲染，看起来就跟原文档差不多：标题层级、粗斜体下划线、字色字号、
 * 表格边框、合并单元格、插图、幻灯片版式都能显示。
 *
 * 支持：docx/docm/dotx、xlsx/xlsm、pptx/pptm、odt/ods/odp、rtf、旧版 doc/dot（尽力还原）。
 */
object DocHtml {

    val EXT = setOf(
        "docx", "docm", "dotx", "doc", "dot", "xlsx", "xlsm", "pptx", "pptm",
        "odt", "ods", "odp", "rtf", "wps", "et", "dps",
        "db", "sqlite", "sqlite3", "db3", "sqlitedb"
    )

    fun supports(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in EXT

    fun isOldDoc(name: String): Boolean =
        name.substringAfterLast('.', "").lowercase() in setOf("doc", "dot")

    data class Result(val html: String, val note: String?)

    fun build(file: File): Result {
        val ext0 = file.name.substringAfterLast('.', "").lowercase()
        // 后缀被删掉/不认识时按内容判断（zip 家族会往里翻，docx/xlsx/pptx/odt 都认得出）
        val ext = if (ext0 in EXT) ext0
        else try { TypeDetect.detectDeep(file) ?: ext0 } catch (_: Throwable) { ext0 }
        return try {
            when (ext) {
                "docx", "docm", "dotx" -> Result(DocxConv.html(file), null)
                "xlsx", "xlsm", "et" -> Result(XlsxConv.html(file), null)
                "pptx", "pptm", "dps" -> Result(PptxConv.html(file), null)
                "odt", "ods", "odp" -> Result(OdfConv.html(file), null)
                "rtf" -> Result(RtfConv.html(file), null)
                "doc", "dot", "wps" -> Result(DocOldConv.html(file), OLD_DOC_NOTE)
                "db", "sqlite", "sqlite3", "db3", "sqlitedb" -> Result(SqliteConv.html(file), null)
                else -> Result(errorPage("不认识的文档类型", "后缀 .$ext 不在内置渲染范围里，可以试试「其它应用打开」。"), null)
            }
        } catch (e: Throwable) {
            Result(errorPage("渲染失败", explain(e, file)), explain(e, file))
        }
    }

    private const val OLD_DOC_NOTE =
        "旧版 .doc 是二进制格式：文字、段落、表格文字已尽量还原；分栏、图片环绕、艺术字这类复杂版式会简化。要 100% 一致请用「其它应用打开」交给 WPS/Office。"

    // ───────────────────────── 通用工具 ─────────────────────────

    internal fun esc(s: String): String = buildString(s.length + 16) {
        for (c in s) when (c) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&#39;")
            else -> append(c)
        }
    }

    internal fun unesc(s: String): String = s
        .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
        .replace("&apos;", "'").replace("&#39;", "'")
        .replace(Regex("&#(\\d+);")) { m -> m.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: "" }
        .replace(Regex("&#x([0-9a-fA-F]+);")) { m ->
            m.groupValues[1].toIntOrNull(16)?.toChar()?.toString() ?: ""
        }
        .replace("&amp;", "&")

    internal fun attr(tag: String, key: String): String? =
        Regex("(?:^|[\\s])" + Regex.escape(key) + "=\"([^\"]*)\"").find(tag)?.groupValues?.get(1)

    internal fun entryText(z: ZipFile, path: String): String? = try {
        val e: ZipEntry? = z.getEntry(path)
        if (e == null) null else z.getInputStream(e).use { it.readBytes().toString(Charsets.UTF_8) }
    } catch (_: Throwable) { null }

    internal fun entryBytes(z: ZipFile, path: String): ByteArray? = try {
        val e: ZipEntry? = z.getEntry(path)
        if (e == null) null else z.getInputStream(e).use { it.readBytes() }
    } catch (_: Throwable) { null }

    /** 关系文件：rId → 目标相对路径 */
    internal fun relsMap(z: ZipFile, path: String): Map<String, String> {
        val xml = entryText(z, path) ?: return emptyMap()
        val m = HashMap<String, String>()
        Regex("<Relationship[^>]*>").findAll(xml).forEach { r ->
            val t = r.value
            val id = attr(t, "Id") ?: return@forEach
            val target = attr(t, "Target") ?: return@forEach
            m[id] = target.removePrefix("/")
        }
        return m
    }

    internal fun imgTag(bytes: ByteArray, name: String, style: String = ""): String {
        val mime = when (name.substringAfterLast('.', "").lowercase()) {
            "png" -> "image/png"
            "gif" -> "image/gif"
            "bmp" -> "image/bmp"
            "svg" -> "image/svg+xml"
            "webp" -> "image/webp"
            "emf", "wmf" -> "image/png"   // 矢量图浏览器不认，留空占位
            else -> "image/jpeg"
        }
        if (name.substringAfterLast('.', "").lowercase() in setOf("emf", "wmf")) {
            return "<span class=\"ph\">［图片：$name（矢量格式，暂不能显示）］</span>"
        }
        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
        return "<img src=\"data:$mime;base64,$b64\" style=\"max-width:100%;height:auto;$style\">"
    }

    internal fun htmlShell(title: String, body: String, note: String?): String {
        val banner = if (note.isNullOrBlank()) "" else
            "<div class=\"note\">${esc(note)}</div>"
        return """<!DOCTYPE html><html lang="zh-CN"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=5">
<title>${esc(title)}</title>
<style>
:root{color-scheme:light}
*{box-sizing:border-box}
html,body{margin:0;padding:0;background:#eef1f6;color:#14181d;
  font-family:-apple-system,"Noto Sans CJK SC","PingFang SC","Microsoft YaHei",sans-serif;
  font-size:15px;line-height:1.8;-webkit-text-size-adjust:100%;word-wrap:break-word}
.wrap{padding:10px 10px 48px}
.paper{background:#fff;border-radius:12px;padding:18px 16px;box-shadow:0 2px 12px rgba(16,24,40,.07);
  overflow-x:auto;max-width:100%}
.note{background:#fff7e6;border:1px solid #ffd591;color:#8a5300;border-radius:10px;
  padding:10px 12px;margin:0 0 10px;font-size:13px;line-height:1.7}
h1,h2,h3,h4,h5,h6{line-height:1.4;margin:.9em 0 .5em;font-weight:700}
h1{font-size:1.6em}h2{font-size:1.38em}h3{font-size:1.2em}h4{font-size:1.08em}
p{margin:.45em 0}
ul,ol{margin:.4em 0 .4em 1.3em;padding:0}
li{margin:.2em 0}
table{border-collapse:collapse;margin:.7em 0;max-width:100%;font-size:.94em}
td,th{border:1px solid #c9d1dc;padding:5px 8px;vertical-align:top;min-width:2.2em}
th{background:#f2f5f9;font-weight:700}
td p,th p{margin:0}
img{max-width:100%;height:auto;vertical-align:middle}
.ph{color:#8a94a6;font-size:.9em}
a{color:#1a6fe0;text-decoration:none}
pre{background:#f5f7fa;padding:10px;border-radius:8px;overflow-x:auto;font-size:.9em}
code{background:#f5f7fa;padding:1px 4px;border-radius:4px;font-size:.92em}
/* 表格（xlsx） */
table.sheet{width:100%;table-layout:auto;font-size:.92em}
table.sheet td{white-space:pre-wrap}
.sheetName{font-size:1.12em;font-weight:700;margin:.8em 0 .3em;color:#1a2330}
.num{text-align:right}
/* 幻灯片 */
.slide{position:relative;width:100%;background:#fff;border:1px solid #dde3ec;border-radius:10px;
  margin:0 0 14px;overflow:hidden;box-shadow:0 1px 6px rgba(16,24,40,.05)}
.slide .sh{position:absolute;overflow:hidden}
.slide .sh p{margin:0 0 .25em}
.slide .pic{position:absolute;overflow:hidden}
.slideNo{font-size:12px;color:#8a94a6;margin:0 0 4px}
/* 编辑态 */
body.editing .paper{outline:2px dashed #7aa7ff;outline-offset:4px}
</style></head><body class="${if (note == null) "" else ""}"><div class="wrap">$banner<div class="paper">$body</div></div></body></html>"""
    }

    internal fun errorPage(title: String, detail: String) = htmlShell(
        title,
        "<h3>${esc(title)}</h3><p style=\"color:#5b6675\">${esc(detail)}</p>" +
            "<p style=\"color:#8a94a6;font-size:.9em\">这不是你的文件有问题就一定打不开——也可能是后缀被改过。可以点右上角「其它应用打开」交给别的 App 试试。</p>",
        null
    )

    /** 把异常翻译成能看懂的中文原因 */
    internal fun explain(e: Throwable, f: File): String {
        val msg = e.message ?: ""
        val name = f.name
        return when {
            e is java.util.zip.ZipException || msg.contains("zip", true) ||
                msg.contains("central directory", true) || msg.contains("ENOENT", true) -> {
                val real = try { TypeDetect.detectByMagic(f) } catch (_: Throwable) { null }
                "这个文件不是完整的 Office/OpenDocument 包（本质是 zip 容器）。" +
                    (if (real != null) "文件头看起来更像是「$real」，可能是后缀被改过。" else "可能下载没下完，或文件已损坏。")
            }
            e is java.io.FileNotFoundException -> "文件读不到了：可能被移动、删除，或没有存储权限。"
            e is OutOfMemoryError -> "这个文档太大，内存放不下：可以先拆小一点，或改用「其它应用打开」。"
            else -> "内部原因：${e::class.java.simpleName}${if (msg.isBlank()) "" else "：$msg.take(120)"}"
        }
    }
}
