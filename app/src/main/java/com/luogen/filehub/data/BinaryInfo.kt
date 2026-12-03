package com.luogen.filehub.data

import java.io.File

/**
 * 不能直接播放/渲染、但信息很有价值的二进制文件，给一页可读的「结构说明」：
 * MIDI、Tracker 模块（mod/xm/it/s3m/umx）、Windows FON 点阵字体。
 */
object BinaryInfo {

    val EXT = setOf(
        "mid", "midi", "rmi", "mod", "xm", "it", "s3m", "umx", "mtm", "med", "far", "okt", "stm", "669", "dsm", "amf", "ptm", "ult", "fon", "fnt",
        // 只能看结构的：邮件库、电子书、地图瓦片、像素画/骨骼/矢量贴纸、建模工程
        "msg", "mobi", "azw", "azw3", "prc", "pdb", "fb3", "fb2", "djvu", "djv", "mbtiles", "pmtiles",
        "tgs", "lottie", "ase", "aseprite", "spine", "skel", "atlas", "usd", "usda", "usdc", "usdz",
        "fbx", "3ds", "dae", "3mf", "blend", "max", "c4d", "ma", "mb", "lwo", "stp", "step", "iges", "igs",
        "bvh", "gig", "nki", "sfz", "sf2", "dls", "omf", "aaf", "musx", "mscz", "mscz", "mus", "sib",
        "pek", "rex", "rx2", "rxdoc", "wad", "pak", "vpk", "bsp", "vox", "qb", "qbt", "kv6", "vox2",
        "pcapng2", "scr", "cpl", "msi", "appx", "msix", "appxbundle", "msixbundle"
    )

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
            ext == "tgs" || ext == "lottie" -> {
                kind = "Lottie / TGS 矢量动画"
                rows.add("说明" to "JSON（TGS 还套了 gzip）描述的矢量动画，需要 Lottie 播放器渲染")
                val plain = try {
                    if (b.size > 2 && (b[0].toInt() and 0xFF) == 0x1F && (b[1].toInt() and 0xFF) == 0x8B)
                        String(java.util.zip.GZIPInputStream(java.io.ByteArrayInputStream(b)).use { it.readBytes() }, Charsets.UTF_8)
                    else String(b, Charsets.UTF_8)
                } catch (_: Throwable) { "" }
                if (plain.isNotBlank()) {
                    runCatching {
                        val j = org.json.JSONObject(plain)
                        rows.add("尺寸" to (j.optInt("w", 0).toString() + " × " + j.optInt("h", 0)))
                        rows.add("帧率" to j.optString("fr", "?"))
                        rows.add("时长" to (j.optInt("ip", 0).toString() + " → " + j.optInt("op", 0) + " 帧"))
                        rows.add("图层数" to (j.optJSONArray("layers")?.length() ?: 0).toString())
                    }
                }
            }
            ext == "ase" || ext == "aseprite" -> {
                kind = "Aseprite 像素画工程"
                if (b.size > 128) {
                    runCatching {
                        val frames = le16(b, 6)
                        val w = le16(b, 8)
                        val h = le16(b, 10)
                        val depth = le16(b, 12)
                        rows.add("画布" to "$w × $h")
                        rows.add("帧数" to frames.toString())
                        rows.add("色深" to depth.toString() + " 位")
                    }
                }
            }
            ext == "djvu" || ext == "djv" -> {
                kind = "DjVu 扫描文档"
                rows.add("说明" to "DjVu 用分块小波压缩存扫描页，需要专用解码器；这里能看到文件结构")
            }
            ext == "mobi" || ext == "azw" || ext == "azw3" || ext == "prc" -> {
                kind = "Mobipocket 电子书"
                if (b.size > 80) {
                    runCatching {
                        val type = String(b, 60, 4, Charsets.ISO_8859_1)
                        val codepage = le32(b, 12)
                        rows.add("PDB 类型" to type)
                        rows.add("代码页" to codepage.toString())
                    }
                }
            }
            ext == "mbtiles" -> {
                kind = "MBTiles 瓦片地图"
                if (b.size > 16) {
                    rows.add("文件头" to ascii(b, 0, 15).trim())
                    rows.add("说明" to "SQLite 数据库，tiles 表里存 z/x/y 切片；地图预览需要切片渲染器")
                }
            }
            ext == "scr" || ext == "cpl" -> {
                kind = "Windows 屏幕保护 / 控制面板程序"
                rows.add("说明" to "本质是可执行程序（PE），不是媒体文件；这里只看结构，不执行")
            }
            ext == "3mf" -> {
                kind = "3MF 3D 打印工程"
                rows.add("说明" to "ZIP 包，里面 3D/3dmodel.model 存网格；当前版本先给结构说明，3D 预览在补")
            }
            ext == "vox" -> {
                kind = "MagicaVoxel 体素模型"
                rows.add("说明" to "体素（方块）模型，可解析出尺寸与体素数量")
                if (b.size > 20 && ascii(b, 0, 4) == "VOX ") {
                    rows.add("版本" to le32(b, 4).toString())
                }
            }
            ext == "bvh" -> {
                kind = "BVH 动作捕捉"
                rows.add("说明" to "文本格式的骨骼动画：HIERARCHY 定义骨骼，MOTION 存每帧关节角度")
            }
            ext == "sfz" -> {
                kind = "SFZ 采样音色描述"
                rows.add("说明" to "文本，定义采样映射与触发规则，可直接当文本查看")
            }
            ext == "wad" || ext == "pak" || ext == "vpk" -> {
                kind = "游戏资源包"
                if (b.size > 12) rows.add("签名" to ascii(b, 0, 4).ifBlank { "未知" })
                rows.add("说明" to "游戏打包格式，内部多为贴图/音效/关卡，需要对应引擎的资源表才能列出")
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

    /** 十六进制预览，给二进制模型之类没有文字可看的东西兜底 */
    fun hexPreview(f: File, limit: Int): String {
        val bytes = try {
            java.io.FileInputStream(f).use { ins ->
                val buf = ByteArray(limit)
                var n = 0
                while (n < limit) {
                    val r = ins.read(buf, n, limit - n)
                    if (r <= 0) break
                    n += r
                }
                buf.copyOf(n)
            }
        } catch (e: Throwable) {
            return "读不出来：${e.message}"
        }
        val sb = StringBuilder()
        sb.append("二进制文件，前 ${bytes.size} 字节：\n\n")
        var off = 0
        while (off < bytes.size) {
            sb.append(String.format("%08X  ", off))
            val lineEnd = minOf(off + 16, bytes.size)
            for (i in off until off + 16) {
                if (i < lineEnd) sb.append(String.format("%02X ", bytes[i].toInt() and 0xFF)) else sb.append("   ")
                if (i == off + 7) sb.append(' ')
            }
            sb.append("  ")
            for (i in off until lineEnd) {
                val v = bytes[i].toInt() and 0xFF
                sb.append(if (v in 32..126) v.toChar() else '.')
            }
            sb.append('\n')
            off += 16
        }
        return sb.toString()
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

    private fun le16(b: ByteArray, o: Int): Int = ((b[o + 1].toInt() and 0xFF) shl 8) or (b[o].toInt() and 0xFF)

    private fun le32(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) or
            ((b[o + 2].toInt() and 0xFF) shl 16) or ((b[o + 3].toInt() and 0xFF) shl 24)

    private fun esc(s: String): String = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}
