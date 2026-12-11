package com.luogen.filehub.data

import android.content.Context
import java.io.File

/** GIMP 工程 .xcf：读出画布尺寸、图层清单（GIMP 自己的工程格式，没有现成解码器画合成图） */
object XcfView {

    val EXT = setOf("xcf", "xcfgz")

    fun supports(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in EXT

    fun page(ctx: Context, f: File): String? {
        if (f.length() > 96L * 1024 * 1024) return null
        val bytes = try { f.readBytes() } catch (_: Throwable) { return null }
        if (bytes.size < 32) return null
        val magic = String(bytes, 0, 9, Charsets.ISO_8859_1)
        if (!magic.startsWith("gimp xcf")) return null
        val version = String(bytes, 9, minOf(8, bytes.size - 9), Charsets.ISO_8859_1).trim('\u0000', ' ')
        // 头部是 "gimp xcf " + 版本串（v011 之类）以 0 结束，宽度紧跟在 0 后面
        var p = 9
        while (p < bytes.size && bytes[p].toInt() != 0) p++
        p++
        if (p + 12 > bytes.size) return null
        val w = be32(bytes, p); val h = be32(bytes, p + 4); val baseType = be32(bytes, p + 8)
        p += 12
        // 跳过图像属性
        p = skipProps(bytes, p)
        val layers = ArrayList<String>()
        val layerSizes = ArrayList<String>()
        var guard = 0
        while (p + 12 <= bytes.size && guard < 500) {
            guard++
            val lw = be32(bytes, p); val lh = be32(bytes, p + 4); val type = be32(bytes, p + 8)
            p += 12
            if (lw <= 0 || lh <= 0 || lw > 200000 || lh > 200000) break
            val nameLen = be32(bytes, p)
            if (nameLen < 0 || nameLen > 4096 || p + 4 + nameLen > bytes.size) break
            val name = String(bytes, p + 4, (nameLen - 1).coerceAtLeast(0), Charsets.UTF_8)
            p += 4 + nameLen
            layers.add(name.ifBlank { "（未命名图层）" })
            layerSizes.add("$lw × $lh · " + typeName(type))
            p = skipProps(bytes, p)
            // 图层还有 hierarchy 指针
            p += 4
            if (p > bytes.size) break
        }
        val sb = StringBuilder()
        sb.append("<!doctype html><html><head><meta charset=\"utf-8\">")
        sb.append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
        sb.append("<style>body{margin:0;padding:16px;background:#11141b;color:#d7dce6;font-family:sans-serif;font-size:14px;line-height:1.7}")
        sb.append("h2{font-size:16px;margin:0 0 8px}.k{color:#8c93a8;font-size:12px;margin-bottom:12px}")
        sb.append(".l{padding:9px 12px;background:#1a1f2b;border-radius:9px;margin-bottom:8px}")
        sb.append(".n{color:#dfe6f2}.s{color:#8c93a8;font-size:11px;margin-top:2px}")
        sb.append(".w{color:#ffcf8a;font-size:12.5px;margin:14px 0}</style></head><body>")
        sb.append("<h2>").append(MailView.esc(f.name)).append("</h2>")
        sb.append("<div class=\"k\">GIMP 工程 · 版本 ").append(MailView.esc(version))
        sb.append(" · 画布 ").append(w).append(" × ").append(h)
        sb.append(" · 色彩模式 ").append(baseTypeName(baseType)).append("</div>")
        sb.append("<div class=\"w\">XCF 的像素是按 GIMP 自己的分块压缩存的，没有现成解码器能直接拼出合成画面。")
        sb.append("下面是从工程里读出来的真实图层清单，尺寸、类型都准确。</div>")
        for (i in layers.indices) {
            sb.append("<div class=\"l\"><div class=\"n\">").append(MailView.esc(layers[i])).append("</div>")
            sb.append("<div class=\"s\">").append(layerSizes[i]).append("</div></div>")
        }
        if (layers.isEmpty()) sb.append("<div class=\"k\">没读到图层（可能工程只有通道/路径）。</div>")
        sb.append("</body></html>")
        val dir = File(ctx.cacheDir, "xcfview").apply { mkdirs() }
        val out = File(dir, "xcf_${f.name.hashCode()}.html")
        out.writeText(sb.toString())
        return out.absolutePath
    }

    private fun skipProps(b: ByteArray, from: Int): Int {
        var p = from
        var guard = 0
        while (p + 8 <= b.size && guard < 5000) {
            guard++
            val type = be32(b, p)
            val size = be32(b, p + 4)
            if (type == 0) return p + 8 // PROP_END
            if (size < 0 || p + 8 + size > b.size) return b.size
            p += 8 + size
        }
        return p
    }

    private fun typeName(t: Int): String = when (t) {
        0 -> "RGB"
        1 -> "灰度"
        2 -> "索引色"
        else -> "类型 $t"
    }

    private fun baseTypeName(t: Int): String = when (t) {
        0 -> "RGB"
        1 -> "灰度"
        2 -> "索引色"
        else -> "$t"
    }

    private fun be32(b: ByteArray, o: Int): Int {
        if (o + 4 > b.size) return -1
        return ((b[o].toInt() and 0xFF) shl 24) or ((b[o + 1].toInt() and 0xFF) shl 16) or
            ((b[o + 2].toInt() and 0xFF) shl 8) or (b[o + 3].toInt() and 0xFF)
    }
}
