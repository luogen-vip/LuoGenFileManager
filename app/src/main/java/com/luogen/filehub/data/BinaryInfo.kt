package com.luogen.filehub.data

import java.io.File

/**
 * 不能直接播放/渲染、但信息很有价值的二进制文件，给一页可读的「结构说明」：
 * MIDI、Tracker 模块（mod/xm/it/s3m/umx）、Windows FON 点阵字体。
 */
object BinaryInfo {

    val EXT = setOf("mid", "midi", "rmi", "mod", "xm", "it", "s3m", "umx", "mtm", "med", "far", "okt", "stm", "669", "dsm", "amf", "ptm", "ult", "fon", "fnt")

    fun supports(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in EXT

    fun page(ctx: android.content.Context, f: File): String? {
        val b = try {
            f.inputStream().use { ins ->
                val buf = ByteArray(65536)
                var n = 0
                while (n < buf.size) {
                    val r = ins.read(buf, n, buf.size - n)
                    if (r <= 0) break
                    n += r
                }
                buf.copyOf(n)
            }
        } catch (_: Throwable) {
            null
        } ?: return null
        val ext = f.name.substringAfterLast('.', "").lowercase()
        val rows = ArrayList<Pair<String, String>>()
        var kind = ""
        when {
            b.size > 14 && ascii(b, 0, 4) == "MThd" -> {
                kind = "MIDI 音乐"
                rows.add("格式" to when (be16(b, 8)) { 0 -> "0（单轨）"; 1 -> "1（多轨同步）"; 2 -> "2（独立多轨）"; else -> "未知" })
                rows.add("轨道数" to be16(b, 10).toString())
                val div = be16(b, 12)
                rows.add("时间分辨率" to if (div and 0x8000 != 0) "SMPTE" else "$div ticks/四分音符")
            }
            b.size > 1084 && ascii(b, 1080, 4) in setOf("M.K.", "M!K!", "FLT4", "FLT8", "4CHN", "6CHN", "8CHN") -> {
                kind = "MOD 音乐模块"
                rows.add("标题" to ascii(b, 0, 20).trim().ifBlank { "（未命名）" })
                rows.add("签名" to ascii(b, 1080, 4))
                rows.add("采样数" to (0 until 31).count { i ->
                    val o = 20 + i * 30
                    o + 30 <= b.size && b[o + 28].toInt() != 0
                }.toString() + " / 31")
            }
            b.size > 80 && ascii(b, 0, 17) == "Extended Module: " -> {
                kind = "XM 音乐模块"
                rows.add("标题" to ascii(b, 17, 20).trim().ifBlank { "（未命名）" })
                rows.add("跟踪器" to ascii(b, 38, 20).trim())
                rows.add("版本" to String.format("0x%02X%02X", b[58].toInt() and 0xFF, b[59].toInt() and 0xFF))
                rows.add("通道数" to be16(b, 68).toString())
            }
            b.size > 64 && ascii(b, 0, 4) == "IMPM" -> {
                kind = "IT 音乐模块"
                rows.add("标题" to ascii(b, 4, 26).trim().ifBlank { "（未命名）" })
                rows.add("序号数" to be16(b, 32).toString())
                rows.add("乐器数" to be16(b, 34).toString())
                rows.add("采样数" to be16(b, 36).toString())
            }
            b.size > 48 && ascii(b, 44, 4) == "SCRM" -> {
                kind = "S3M 音乐模块"
                rows.add("标题" to ascii(b, 0, 28).trim().ifBlank { "（未命名）" })
                rows.add("序号数" to (b[32].toInt() and 0xFF).toString())
                rows.add("乐器数" to be16(b, 34).toString())
            }
            ext == "fon" || ext == "fnt" -> {
                kind = "Windows 点阵字体"
                rows.add("说明" to "NE/PE 资源里的点阵字库，Android 字体引擎不认，只能看结构")
                if (b.size > 2 && b[0] == 'M'.code.toByte() && b[1] == 'Z'.code.toByte()) {
                    rows.add("文件头" to "MZ（DOS/NE 可执行头）")
                }
            }
            else -> return null
        }
        rows.add("大小" to SvgPreview.sizeText(f.length()))
        rows.add("MIME 猜测" to (TypeDetect.mimeOf(f.name) ?: "未知"))

        val sb = StringBuilder()
        sb.append("<!doctype html><html><head><meta charset=\"utf-8\">")
        sb.append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
        sb.append("<style>body{margin:0;padding:16px;background:#12141a;color:#dce0e8;font-family:sans-serif}")
        sb.append("h1{font-size:17px;margin:0 0 4px} .k{color:#8c93a8;font-size:12px;margin-top:14px}")
        sb.append("table{width:100%;border-collapse:collapse;margin-top:8px;font-size:13px}")
        sb.append("td{padding:7px 0;border-bottom:1px solid #232936;vertical-align:top}")
        sb.append("td:first-child{color:#8c93a8;width:38%} .note{color:#6d7a8c;font-size:12px;margin-top:16px;line-height:1.6}")
        sb.append("pre{background:#0e1015;padding:10px;border-radius:8px;font-size:11px;color:#9aa3b5;overflow:auto}</style></head><body>")
        sb.append("<h1>").append(esc(f.name)).append("</h1>")
        sb.append("<div class=\"k\">").append(kind).append("</div><table>")
        for ((k, v) in rows) sb.append("<tr><td>").append(esc(k)).append("</td><td>").append(esc(v)).append("</td></tr>")
        sb.append("</table>")
        sb.append("<div class=\"note\">这是").append(kind).append("，不是普通音频波形也不是文本，")
        sb.append("所以这里给你它的真实结构信息；上面还能切到十六进制看原始字节。</div>")
        sb.append("<div class=\"k\">文件头 64 字节</div><pre>")
        sb.append(esc(SvgPreview.hexDump(f, 64)))
        sb.append("</pre></body></html>")
        val out = File(File(ctx.cacheDir, "bininfo").apply { mkdirs() }, f.name.hashCode().toString() + ".html")
        out.writeText(sb.toString())
        return out.absolutePath
    }

    private fun ascii(b: ByteArray, off: Int, len: Int): String {
        if (off + len > b.size) return ""
        val sb = StringBuilder()
        for (i in off until off + len) {
            val c = b[i].toInt() and 0xFF
            sb.append(if (c in 32..126) c.toChar() else ' ')
        }
        return sb.toString()
    }

    private fun be16(b: ByteArray, o: Int): Int = ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)

    private fun esc(s: String): String = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}
