package com.luogen.filehub.data

import android.content.Context
import java.io.File

/**
 * 打不开/不认识的格式，也给一页「内情」：真实类型、文件头、开头字节、可读片段。
 * 不再直接甩系统选择框，至少先让人知道这到底是个什么文件、为什么打不开。
 */
object FileIntro {

    fun page(ctx: Context, f: File): File {
        val head = try { f.inputStream().use { ins -> ByteArray(512).let { b -> val n = ins.read(b); if (n > 0) b.copyOf(n) else ByteArray(0) } } } catch (_: Throwable) { ByteArray(0) }
        val magic = try { TypeDetect.detectByMagic(f) } catch (_: Throwable) { null }
        val text = try {
            String(head, Charsets.UTF_8).filter { it == '\n' || it == '\t' || it.code in 32..126 || it.code > 160 }
        } catch (_: Throwable) { "" }
        val hex = buildString {
            head.take(160).forEachIndexed { i, b ->
                append(String.format("%02X ", b.toInt() and 0xFF))
                if ((i + 1) % 16 == 0) append("<br>")
            }
        }
        val sb = StringBuilder()
        sb.append("<h3>").append(DocHtml.esc(f.name)).append("</h3>")
        sb.append("<p><b>文件大小：</b>").append(f.length()).append(" 字节</p>")
        sb.append("<p><b>识别到的真实类型：</b>")
            .append(DocHtml.esc(magic ?: "认不出来（文件头不属于常见格式）")).append("</p>")
        sb.append("<p><b>为什么打不开：</b>")
            .append(
                if (magic == null) "这个后缀不在内置预览范围里，内容也不是文本；可能是小众格式，或者后缀被改过。"
                else "内容看起来是「$magic」，但和 .${f.name.substringAfterLast('.', "")} 后缀对不上，多半是改过后缀。"
            ).append("</p>")
        if (text.isNotBlank()) {
            sb.append("<h4>开头能读出来的文字</h4><pre>")
                .append(DocHtml.esc(text.take(600))).append("</pre>")
        }
        sb.append("<h4>文件头（前 160 字节）</h4><pre>").append(hex).append("</pre>")
        sb.append("<p style=\"color:#8a94a6;font-size:.9em\">要正常打开它，可以点顶部「其它应用」交给系统里有这个格式的应用。</p>")
        val html = DocHtml.htmlShell(f.name, sb.toString(), null)
        val dir = File(ctx.cacheDir, "intro").apply { mkdirs() }
        val out = File(dir, "intro_" + f.name.hashCode() + "_" + f.length() + ".html")
        out.writeText(html)
        return out
    }
}
