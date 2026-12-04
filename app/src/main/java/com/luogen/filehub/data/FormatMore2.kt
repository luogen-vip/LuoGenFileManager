package com.luogen.filehub.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.io.RandomAccessFile

/**
 * 第四批预览引擎：真正的二进制解析
 *  - PSD / PSB：画布尺寸、通道、位深、颜色模式、图层数量
 *  - GGUF：大模型文件的元数据（架构、名字、上下文长度、量化）与张量表
 *  - safetensors：张量表（名字、类型、形状）
 *  - SQLite 数据库：表、列、行数、前几行数据
 *  - DBF（dBase/FoxPro）：字段定义、记录数、前几条记录
 */
object FormatMore2 {

    val EXT = setOf("psd", "psb", "gguf", "safetensors", "sqlite", "sqlite3", "db3", "dbf")

    fun supports(ctx: Context, f: File): Boolean {
        val e = f.name.substringAfterLast('.', "").lowercase()
        return when (e) {
            in EXT -> true
            "db" -> hasSqliteMagic(f)
            else -> false
        }
    }

    fun page(ctx: Context, f: File): File? = try {
        when (f.name.substringAfterLast('.', "").lowercase()) {
            "psd", "psb" -> psdPage(ctx, f)
            "gguf" -> ggufPage(ctx, f)
            "safetensors" -> stPage(ctx, f)
            "sqlite", "sqlite3", "db3", "db", "mdb2" -> if (hasSqliteMagic(f)) sqlitePage(ctx, f) else null
            "dbf" -> dbfPage(ctx, f)
            else -> null
        }
    } catch (_: Throwable) {
        null
    }

    private fun hasSqliteMagic(f: File): Boolean = try {
        RandomAccessFile(f, "r").use { raf ->
            val b = ByteArray(16)
            raf.readFully(b)
            String(b, 0, 15) == "SQLite format 3"
        }
    } catch (_: Throwable) {
        false
    }

    private fun esc(s: String): String = DocHtml.esc(s)

    private fun save(ctx: Context, f: File, tag: String, body: String, note: String?): File {
        val html = DocHtml.htmlShell(f.name, body, note)
        val dir = File(ctx.cacheDir, "fmt2").apply { mkdirs() }
        val out = File(dir, tag + "_" + f.name.hashCode() + "_" + f.length() + ".html")
        out.writeText(html)
        return out
    }

    private fun kv(rows: List<Pair<String, String>>): String {
        val sb = StringBuilder("<table>")
        rows.forEach { (k, v) ->
            sb.append("<tr><th>").append(esc(k)).append("</th><td>").append(esc(v)).append("</td></tr>")
        }
        return sb.append("</table>").toString()
    }

    private fun sizeText(n: Long): String {
        val kb = 1024.0
        return when {
            n < 1024 -> "$n B"
            n < 1024 * 1024 -> String.format("%.1f KB", n / kb)
            n < 1024L * 1024 * 1024 -> String.format("%.1f MB", n / (kb * 1024))
            else -> String.format("%.2f GB", n / (kb * 1024 * 1024))
        }
    }

    // ================= PSD / PSB =================

    private fun psdPage(ctx: Context, f: File): File {
        RandomAccessFile(f, "r").use { raf ->
            val h = ByteArray(26)
            raf.readFully(h)
            val sig = String(h, 0, 4, Charsets.ISO_8859_1)
            if (sig != "8BPS") return save(ctx, f, "psd", "<p>不是 Photoshop 文档（签名不是 8BPS）。</p>", null)
            val ver = be16(h, 4)
            val channels = be16(h, 12)
            val height = be32(h, 14).toLong()
            val width = be32(h, 18).toLong()
            val depth = be16(h, 22)
            val mode = be16(h, 24)
            val modeName = when (mode) {
                0 -> "位图"
                1 -> "灰度"
                2 -> "索引色"
                3 -> "RGB"
                4 -> "CMYK"
                7 -> "多通道"
                8 -> "双色调"
                9 -> "Lab"
                else -> "模式 $mode"
            }
            val rows = ArrayList<Pair<String, String>>()
            rows.add("格式" to if (ver == 2) "Photoshop 大文件 PSB" else "Photoshop 文档 PSD")
            rows.add("画布尺寸" to (width.toString() + " × " + height + " 像素"))
            rows.add("通道数" to channels.toString())
            rows.add("位深" to ("$depth 位/通道"))
            rows.add("颜色模式" to modeName)
            rows.add("文件大小" to sizeText(f.length()))
            var layers = -1
            try {
                raf.seek(26)
                val colorLen = be32b(raf); raf.skipBytes(colorLen)
                val resLen = be32b(raf); raf.skipBytes(resLen)
                val layerLen = be32b(raf)
                // 结构是：图层与蒙版信息长度(4) → 图层信息长度(4) → 图层数(2)
                val layerInfoLen = be32b(raf)
                val layerCount = be16b(raf)
                layers = Math.abs(layerCount.toShort().toInt())
            } catch (_: Throwable) { }
            if (layers >= 0) rows.add("图层数量" to layers.toString())
            val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
            body.append("<p class=\"ph\">PSD 内部是分层的像素数据，这里读的是文件头里的画布信息。</p>")
            return save(ctx, f, "psd", body.toString(), null)
        }
    }

    // ================= GGUF =================

    private class LeReader(val raf: RandomAccessFile) {
        fun u8(): Int = raf.read()
        fun i8(): Int = raf.read().toByte().toInt()
        fun u16(): Int { val b = ByteArray(2); raf.readFully(b); return (b[0].toInt() and 0xFF) or ((b[1].toInt() and 0xFF) shl 8) }
        fun i16(): Int = u16().toShort().toInt()
        fun u32(): Long { val b = ByteArray(4); raf.readFully(b); var v = 0L; for (i in 3 downTo 0) v = (v shl 8) or (b[i].toLong() and 0xFF); return v }
        fun i32(): Int = u32().toInt()
        fun u64(): Long { val b = ByteArray(8); raf.readFully(b); var v = 0L; for (i in 7 downTo 0) v = (v shl 8) or (b[i].toLong() and 0xFF); return v }
        fun f32(): Float = java.lang.Float.intBitsToFloat(i32())
        fun f64(): Double = java.lang.Double.longBitsToDouble(u64())
        fun str(): String {
            val n = u64()
            if (n < 0 || n > 8 * 1024 * 1024) throw IllegalStateException("字符串长度异常")
            val b = ByteArray(n.toInt())
            raf.readFully(b)
            return String(b, Charsets.UTF_8)
        }
    }

    private val GG_TYPES = mapOf(
        0 to "uint8", 1 to "int8", 2 to "uint16", 3 to "int16", 4 to "uint32",
        5 to "int32", 6 to "float32", 7 to "bool", 8 to "string", 9 to "array",
        10 to "uint64", 11 to "int64", 12 to "float64"
    )

    private fun ggufPage(ctx: Context, f: File): File {
        RandomAccessFile(f, "r").use { raf ->
            val r = LeReader(raf)
            val magic = r.u32()
            if (magic != 0x46554747L) return save(ctx, f, "gguf", "<p>不是 GGUF 模型文件。</p>", null)
            val version = r.u32()
            val tensors = r.u64()
            val kvCount = r.u64()
            val rows = ArrayList<Pair<String, String>>()
            rows.add("格式" to "GGUF 模型文件（llama.cpp / Ollama 等在用）")
            rows.add("版本" to version.toString())
            rows.add("张量数量" to tensors.toString())
            rows.add("元数据项" to kvCount.toString())
            rows.add("文件大小" to sizeText(f.length()))

            val meta = LinkedHashMap<String, String>()
            val skipOnly = ArrayList<String>()
            fun readVal(type: Int, depth: Int): String {
                return when (type) {
                    0 -> (r.u8()).toString()
                    1 -> r.i8().toString()
                    2 -> r.u16().toString()
                    3 -> r.i16().toString()
                    4 -> r.u32().toString()
                    5 -> r.i32().toString()
                    6 -> String.format("%.4f", r.f32())
                    7 -> if (r.u8() != 0) "true" else "false"
                    8 -> {
                        val s = r.str()
                        if (s.length > 300) s.take(300) + "…" else s
                    }
                    9 -> {
                        val et = r.u32().toInt()
                        val n = r.u64()
                        if (depth > 2 || n > 20000) {
                            // 太长：按元素大小跳过
                            skipArray(raf, et, n)
                            "[$n 项]"
                        } else {
                            val sb = StringBuilder("[")
                            var i = 0L
                            while (i < n) {
                                if (i > 0) sb.append(", ")
                                sb.append(readVal(et, depth + 1))
                                i++
                                if (sb.length > 400) { skipArrayRest(raf, et, n - i); sb.append(", …"); break }
                            }
                            sb.append("]").toString()
                        }
                    }
                    10 -> r.u64().toString()
                    11 -> java.lang.Long.toUnsignedString(r.u64())
                    12 -> String.format("%.6f", r.f64())
                    else -> "（类型 $type）"
                }
            }
            var i = 0L
            while (i < kvCount && i < 300) {
                val key = r.str()
                val type = r.u32().toInt()
                if (type == 9) {
                    val et = r.u32().toInt()
                    val n = r.u64()
                    skipArray(raf, et, n)
                    meta[key] = "[$n 项]"
                } else {
                    meta[key] = readVal(type, 0)
                }
                i++
            }
            if (kvCount > 300) meta["…"] = "还有 ${kvCount - 300} 项元数据未展开"

            val arch = meta["general.architecture"]
            if (arch != null) rows.add("模型架构" to arch)
            meta["general.name"]?.let { rows.add("模型名称" to it) }
            meta["general.organization"]?.let { rows.add("发布者" to it) }
            meta["general.basename"]?.let { rows.add("基础名" to it) }
            meta["general.size_label"]?.let { rows.add("尺寸标签" to it) }
            if (arch != null) {
                meta["$arch.context_length"]?.let { rows.add("上下文长度" to it) }
                meta["$arch.embedding_length"]?.let { rows.add("隐层维度" to it) }
                meta["$arch.block_count"]?.let { rows.add("层数" to it) }
                meta["$arch.attention.head_count"]?.let { rows.add("注意力头数" to it) }
            }
            meta["general.file_type"]?.let { rows.add("量化类型" to it) }
            meta["tokenizer.ggml.model"]?.let { rows.add("分词器" to it) }

            val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))

            // 张量表（名字 + 形状 + 类型）
            val tRows = ArrayList<Pair<String, String>>()
            var ok = true
            try {
                var t = 0L
                while (t < tensors && t < 500) {
                    val name = r.str()
                    val dims = r.u32().toInt()
                    val sb = StringBuilder()
                    var elems = 1L
                    for (d in 0 until minOf(dims, 8)) {
                        val sz = r.u64()
                        elems *= sz
                        if (d > 0) sb.append(" × ")
                        sb.append(sz)
                    }
                    if (dims > 8) for (d in 8 until dims) r.u64()
                    val type = r.u32().toInt()
                    r.u64() // offset
                    val tn = GG_TYPES[type] ?: "type$type"
                    tRows.add(name to (sb.toString() + "  ·  " + tn + "  ·  " + elems + " 个元素"))
                    t++
                }
            } catch (_: Throwable) {
                ok = false
            }
            if (tRows.isNotEmpty()) {
                body.append("<h4>张量（前 ").append(tRows.size).append(" 个）</h4><table><tr><th>名称</th><th>形状 / 类型</th></tr>")
                tRows.forEach { (n, v) ->
                    body.append("<tr><td>").append(esc(n)).append("</td><td>").append(esc(v)).append("</td></tr>")
                }
                body.append("</table>")
            } else if (!ok) {
                body.append("<p class=\"ph\">张量表读取中断，元数据部分是完整的。</p>")
            }
            if (meta.isNotEmpty()) {
                body.append("<h4>全部元数据</h4><pre>")
                meta.forEach { (k, v) -> body.append(esc(k)).append(" = ").append(esc(v)).append("\n") }
                body.append("</pre>")
            }
            return save(ctx, f, "gguf", body.toString(), "GGUF 的元数据是明文的键值对，这里逐项解析")
        }
    }

    private fun elemSize(t: Int): Long = when (t) {
        0, 1, 7 -> 1L
        2, 3 -> 2L
        4, 5, 6 -> 4L
        10, 11, 12 -> 8L
        8 -> -1L
        else -> 0L
    }

    private fun skipArray(raf: RandomAccessFile, et: Int, n: Long) {
        val sz = elemSize(et)
        if (sz > 0) {
            raf.seek(raf.filePointer + sz * n)
        } else if (et == 8) {
            val r = LeReader(raf)
            var i = 0L
            while (i < n) { r.str(); i++ }
        } else if (et == 9) {
            val r = LeReader(raf)
            var i = 0L
            while (i < n) {
                val subT = r.u32().toInt()
                val subN = r.u64()
                skipArray(raf, subT, subN)
                i++
            }
        }
    }

    private fun skipArrayRest(raf: RandomAccessFile, et: Int, n: Long) = skipArray(raf, et, n)

    // ================= safetensors =================

    private fun stPage(ctx: Context, f: File): File {
        RandomAccessFile(f, "r").use { raf ->
            val lb = ByteArray(8)
            raf.readFully(lb)
            var hlen = 0L
            for (i in 7 downTo 0) hlen = (hlen shl 8) or (lb[i].toLong() and 0xFF)
            if (hlen <= 0 || hlen > 100L * 1024 * 1024 || hlen + 8 > f.length()) {
                return save(ctx, f, "st", "<p>不是 safetensors 文件（头部长度异常）。</p>", null)
            }
            val jb = ByteArray(hlen.toInt())
            raf.readFully(jb)
            val json = String(jb, Charsets.UTF_8)
            val re = Regex("\"([^\"]+)\"\\s*:\\s*{\\s*\"dtype\"\\s*:\\s*\"([^\"]+)\"\\s*,\\s*\"shape\"\\s*:\\s*\\[([^\\]]*)\\]")
            val list = re.findAll(json).map { m ->
                Triple(m.groupValues[1], m.groupValues[2], m.groupValues[3].trim())
            }.toList()
            val rows = ArrayList<Pair<String, String>>()
            rows.add("格式" to "safetensors 张量文件（HuggingFace 常用权重格式）")
            rows.add("张量数量" to list.size.toString())
            rows.add("文件大小" to sizeText(f.length()))
            rows.add("头部大小" to sizeText(hlen + 8))
            val dtypes = list.map { it.second }.distinct()
            if (dtypes.isNotEmpty()) rows.add("数据类型" to dtypes.joinToString(" / "))
            val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
            if (list.isNotEmpty()) {
                body.append("<h4>张量（前 200 个）</h4><table><tr><th>名称</th><th>类型</th><th>形状</th></tr>")
                list.take(200).forEach { (n, d, s) ->
                    body.append("<tr><td>").append(esc(n)).append("</td><td>").append(esc(d))
                        .append("</td><td>").append(esc(s.ifBlank { "标量" })).append("</td></tr>")
                }
                if (list.size > 200) body.append("<tr><td colspan=3>… 还有 ").append(list.size - 200).append(" 个</td></tr>")
                body.append("</table>")
            }
            return save(ctx, f, "st", body.toString(), "safetensors 的头部是一段明文 JSON，直接解析出来")
        }
    }

    // ================= SQLite =================

    private fun sqlitePage(ctx: Context, f: File): File {
        val db = try {
            SQLiteDatabase.openDatabase(f.path, null, SQLiteDatabase.OPEN_READONLY)
        } catch (e: Throwable) {
            return save(ctx, f, "sqlite", "<p>这个数据库打不开：" + esc(e.message ?: "未知原因") + "</p>", null)
        }
        try {
            val rows = ArrayList<Pair<String, String>>()
            rows.add("格式" to "SQLite 数据库")
            rows.add("文件大小" to sizeText(f.length()))
            val tables = ArrayList<Pair<String, String>>() // name, type
            db.rawQuery("select name, type from sqlite_master where type in ('table','view') and name not like 'sqlite_%' order by name", null).use { c ->
                while (c.moveToNext()) tables.add(c.getString(0) to c.getString(1))
            }
            rows.add("表 / 视图数量" to tables.size.toString())
            val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
            if (tables.isEmpty()) {
                body.append("<p class=\"ph\">这个数据库里还没有表。</p>")
                return save(ctx, f, "sqlite", body.toString(), null)
            }
            body.append("<h4>表结构</h4><table><tr><th>名称</th><th>类型</th><th>列</th><th>行数</th></tr>")
            val details = ArrayList<Triple<String, List<String>, Long>>()
            tables.take(200).forEach { (name, type) ->
                val cols = ArrayList<String>()
                try {
                    db.rawQuery("PRAGMA table_info(" + quote(name) + ")", null).use { c ->
                        while (c.moveToNext()) cols.add(c.getString(1) + " " + c.getString(2))
                    }
                } catch (_: Throwable) { }
                var count = -1L
                if (type == "table") {
                    try {
                        db.rawQuery("select count(*) from " + quote(name), null).use { c ->
                            if (c.moveToFirst()) count = c.getLong(0)
                        }
                    } catch (_: Throwable) { }
                }
                body.append("<tr><td>").append(esc(name)).append("</td><td>").append(if (type == "view") "视图" else "表")
                    .append("</td><td>").append(esc(cols.joinToString("，").take(300)))
                    .append("</td><td>").append(if (count >= 0) count.toString() else "—").append("</td></tr>")
                if (type == "table") details.add(Triple(name, cols, count))
            }
            body.append("</table>")

            // 前 3 张表各给 10 行数据看看
            details.take(3).forEach { (name, cols, count) ->
                if (count == 0L) return@forEach
                body.append("<h4>").append(esc(name)).append(" 的前几行</h4>")
                try {
                    db.rawQuery("select * from " + quote(name) + " limit 10", null).use { c ->
                        val names = c.columnNames
                        body.append("<div class=\"tbl\"><table><tr>")
                        names.forEach { body.append("<th>").append(esc(it)).append("</th>") }
                        body.append("</tr>")
                        while (c.moveToNext()) {
                            body.append("<tr>")
                            for (i in names.indices) {
                                val v = try { c.getString(i) } catch (_: Throwable) { "?" }
                                body.append("<td>").append(esc((v ?: "NULL").take(80))).append("</td>")
                            }
                            body.append("</tr>")
                        }
                        body.append("</table></div>")
                    }
                } catch (e: Throwable) {
                    body.append("<p class=\"ph\">读取这张表失败：").append(esc(e.message ?: "未知原因")).append("</p>")
                }
            }
            return save(ctx, f, "sqlite", body.toString(), "只读打开，不会改动数据库；行数是实时统计的")
        } finally {
            try { db.close() } catch (_: Throwable) { }
        }
    }

    private fun quote(name: String): String = "\"" + name.replace("\"", "\"\"") + "\""

    // ================= DBF =================

    private fun dbfPage(ctx: Context, f: File): File {
        RandomAccessFile(f, "r").use { raf ->
            val h = ByteArray(32)
            raf.readFully(h)
            val ver = h[0].toInt() and 0xFF
            val records = le32(h, 4).toLong()
            val headerLen = le16(h, 8)
            val recLen = le16(h, 10)
            if (headerLen <= 32 || recLen <= 0) {
                return save(ctx, f, "dbf", "<p>不是有效的 dBase 数据表。</p>", null)
            }
            val rows = ArrayList<Pair<String, String>>()
            rows.add("格式" to ("dBase / FoxPro 数据表（版本 0x" + Integer.toHexString(ver) + "）"))
            rows.add("记录数量" to records.toString())
            rows.add("字段数量" to ((headerLen - 33) / 32).toString())
            rows.add("每条记录" to (recLen.toString() + " 字节"))
            rows.add("最后更新" to String.format("%d-%02d-%02d", 1900 + (h[1].toInt() and 0xFF), h[2].toInt() and 0xFF, h[3].toInt() and 0xFF))

            val fields = ArrayList<Triple<String, Char, Int>>()
            raf.seek(32)
            var p = 32
            while (p < headerLen - 1) {
                val fd = ByteArray(32)
                if (raf.read(fd) < 32) break
                if ((fd[0].toInt() and 0xFF) == 0x0D) break
                var name = ""
                for (i in 0 until 11) {
                    val c = fd[i].toInt() and 0xFF
                    if (c == 0) break
                    name += c.toChar()
                }
                val type = (fd[11].toInt() and 0xFF).toChar()
                val len = fd[16].toInt() and 0xFF
                fields.add(Triple(name, type, len))
                p += 32
            }
            val body = StringBuilder("<h3>").append(esc(f.name)).append("</h3>").append(kv(rows))
            if (fields.isNotEmpty()) {
                body.append("<h4>字段</h4><table><tr><th>字段名</th><th>类型</th><th>长度</th><th>说明</th></tr>")
                fields.forEach { (n, t, l) ->
                    body.append("<tr><td>").append(esc(n)).append("</td><td>").append(esc(t.toString()))
                        .append("</td><td>").append(l).append("</td><td>").append(esc(dbfTypeName(t))).append("</td></tr>")
                }
                body.append("</table>")
            }
            // 前 12 条记录
            if (records > 0 && fields.isNotEmpty()) {
                body.append("<h4>前几条记录</h4><div class=\"tbl\"><table><tr>")
                fields.forEach { body.append("<th>").append(esc(it.first)).append("</th>") }
                body.append("</tr>")
                val buf = ByteArray(recLen)
                raf.seek(headerLen.toLong())
                var r = 0
                while (r < 12 && raf.read(buf) == recLen) {
                    if (buf[0].toInt() == 0x2A) { r++; continue } // 已删除标记
                    body.append("<tr>")
                    var off = 1
                    fields.forEach { (_, _, len) ->
                        val s = String(buf, off, minOf(len, buf.size - off), Charsets.ISO_8859_1).trim()
                        body.append("<td>").append(esc(s.take(60))).append("</td>")
                        off += len
                    }
                    body.append("</tr>")
                    r++
                }
                body.append("</table></div>")
            }
            return save(ctx, f, "dbf", body.toString(), "字段定义和记录都是定长结构，直接按表头解析")
        }
    }

    private fun dbfTypeName(t: Char): String = when (t) {
        'C' -> "字符"
        'N' -> "数值"
        'F' -> "浮点"
        'D' -> "日期"
        'L' -> "逻辑"
        'M' -> "备注"
        'I' -> "整数"
        'B' -> "双精度"
        'T' -> "时间"
        else -> "其它"
    }

    private fun be16(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)

    private fun be32(b: ByteArray, o: Int): Int {
        var v = 0
        for (i in 0 until 4) v = (v shl 8) or (b[o + i].toInt() and 0xFF)
        return v
    }

    private fun be32b(raf: RandomAccessFile): Int {
        val b = ByteArray(4); raf.readFully(b); return be32(b, 0)
    }

    private fun be16b(raf: RandomAccessFile): Int {
        val b = ByteArray(2); raf.readFully(b); return be16(b, 0)
    }

    private fun le16(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)

    private fun le32(b: ByteArray, o: Int): Int {
        var v = 0
        for (i in 3 downTo 0) v = (v shl 8) or (b[o + i].toInt() and 0xFF)
        return v
    }

    val LABELS: Map<String, String> = mapOf(
        "psd" to "Photoshop 文档 · PSD", "psb" to "Photoshop 大文件 · PSB",
        "gguf" to "大模型文件 · GGUF", "safetensors" to "模型权重 · safetensors",
        "sqlite" to "SQLite 数据库", "sqlite3" to "SQLite 数据库", "db3" to "SQLite 数据库",
        "dbf" to "dBase 数据表 · DBF"
    )

    fun labelOf(ext: String): String? = LABELS[ext.lowercase()]
}
