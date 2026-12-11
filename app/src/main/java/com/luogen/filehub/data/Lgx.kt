package com.luogen.filehub.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.luogen.filehub.model.Cat
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * 罗根格式（LGX1）：本 App 自己的开放容器格式，文件头 4 字节是 “LGX1”。
 *
 * 结构（全部小端）：
 *   0..3     魔数 4C 47 58 31（"LGX1"）
 *   4..7     uint32 头部 JSON 长度
 *   8..     头部 JSON（UTF-8，未压缩）
 *   之后     负载：原文件字节（store），或 raw-deflate 压缩流（deflate）
 *
 * 头部字段：v / kind / name / ext / mime / codec / size / sha256 / created
 * kind 取值 image|video|audio|document|archive|other
 *
 * 设计要点：
 * - 无损：负载就是原始字节，不对画质/音质做任何二次编码；sha256 可校验
 * - 自描述：不靠后缀也知道里面是什么，别人实现时照这份头部就能读
 * - 与进程无关：解包后直接交给 App 现有的对应查看器，不新增播放器
 */
object Lgx {

    const val MAGIC = "LGX1"

    val EXT_KIND = mapOf(
        "lgxi" to "image", "lgxv" to "video", "lgxa" to "audio",
        "lgxd" to "document", "lgxz" to "archive", "lgx" to "other"
    )
    val EXTS: Set<String> = EXT_KIND.keys

    fun extFor(kind: String): String = when (kind) {
        "image" -> "lgxi"; "video" -> "lgxv"; "audio" -> "lgxa"
        "document" -> "lgxd"; "archive" -> "lgxz"; else -> "lgx"
    }

    fun kindOfExt(ext: String): String? = EXT_KIND[ext.lowercase()]

    fun catOfExt(ext: String): Cat = when (kindOfExt(ext)) {
        "image" -> Cat.IMAGE
        "video" -> Cat.VIDEO
        "audio" -> Cat.AUDIO
        "archive" -> Cat.ARCHIVE
        "document" -> Cat.DOC
        else -> Cat.FILE
    }

    fun label(ext: String): String? = when (kindOfExt(ext)) {
        "image" -> "罗根图片 · LGX1 无损容器"
        "video" -> "罗根视频 · LGX1 无损容器"
        "audio" -> "罗根音频 · LGX1 无损容器"
        "document" -> "罗根文档 · LGX1 无损容器"
        "archive" -> "罗根压缩包 · LGX1 无损容器"
        "other" -> "罗根通用容器 · LGX1"
        else -> null
    }

    fun isLgx(f: File): Boolean = try {
        if (f.length() < 12) false else RandomAccessFile(f, "r").use { raf ->
            val b = ByteArray(4)
            raf.read(b)
            String(b, Charsets.ISO_8859_1) == MAGIC
        }
    } catch (_: Throwable) {
        false
    }

    fun header(f: File): JSONObject? = try {
        RandomAccessFile(f, "r").use { raf ->
            val b = ByteArray(8)
            if (raf.read(b) < 8) return null
            if (String(b, 0, 4, Charsets.ISO_8859_1) != MAGIC) return null
            val len = ((b[4].toLong() and 0xFF) or ((b[5].toLong() and 0xFF) shl 8) or
                ((b[6].toLong() and 0xFF) shl 16) or ((b[7].toLong() and 0xFF) shl 24)).toInt()
            if (len <= 0 || len > 65536) return null
            val hb = ByteArray(len)
            if (raf.read(hb) < len) return null
            JSONObject(String(hb, Charsets.UTF_8))
        }
    } catch (_: Throwable) {
        null
    }

    fun catOfFile(f: File): Cat {
        val h = header(f) ?: return catOfExt(f.name.substringAfterLast('.', ""))
        return when (h.optString("kind")) {
            "image" -> Cat.IMAGE
            "video" -> Cat.VIDEO
            "audio" -> Cat.AUDIO
            "archive" -> Cat.ARCHIVE
            "document" -> Cat.DOC
            else -> Cat.FILE
        }
    }

    fun describe(f: File): String? {
        val h = header(f) ?: return null
        val sb = StringBuilder()
        sb.append("<h3>罗根容器 · LGX1</h3>")
        sb.append("<table>")
        fun row(k: String, v: String) {
            if (v.isNotBlank()) sb.append("<tr><td><b>").append(DocHtml.esc(k)).append("</b></td><td>")
                .append(DocHtml.esc(v)).append("</td></tr>")
        }
        row("格式版本", h.optString("v"))
        row("内容类型", h.optString("kind"))
        row("原始文件名", h.optString("name"))
        row("原始类型", h.optString("mime"))
        row("压缩方式", if (h.optString("codec") == "deflate") "raw-deflate 压缩" else "原样存放")
        row("原始大小", sizeText(h.optLong("size")))
        row("SHA-256", h.optString("sha256"))
        row("创建时间", h.optString("created"))
        sb.append("</table>")
        sb.append("<p class=\"ph\">这是罗根文件管家自己的开放容器：把原文件原样装进带校验的壳里，")
            .append("不改变画质/音质，双击即可在 App 内直接预览。</p>")
        return sb.toString()
    }

    /** 解包到 dir（null 时用 cacheDir/lgx），返回还原出来的真实文件 */
    // 同一容器可能被“列表缩略图 / 播放页封面 / 播放队列”同时解包：串行化，避免多份解压互相踩
    private val extractLocks = java.util.concurrent.ConcurrentHashMap<String, Any>()

    fun extract(ctx: Context, f: File, dir: File? = null): File? {
        val lock = extractLocks.computeIfAbsent(f.absolutePath) { Any() }
        synchronized(lock) { return extractLocked(ctx, f, dir) }
    }

    private fun extractLocked(ctx: Context, f: File, dir: File?): File? {
        val h = header(f) ?: return null
        val name = h.optString("name").ifBlank { "restored.bin" }
        // 缓存目录必须按「容器自己的绝对路径」来分：
        // 以前用「内部文件名 + 容器大小」当键，两个不同目录、同名同大小的容器会撞进同一个缓存目录，
        // 结果点 A 播出来的是 B、给 A 设封面 B 也跟着变、返回列表还不高亮——全部由这个撞车引起
        val outDir = dir ?: File(
            ctx.cacheDir,
            "lgx/" + (f.absolutePath + "#" + f.length()).hashCode().toUInt().toString(16) + "_" + f.length()
        ).apply { mkdirs() }
        val out = File(outDir, NameSanitizer.file(name, "restored.bin"))
        val expect = h.optLong("size")
        if (out.exists() && out.isFile && out.length() > 0 && (expect <= 0 || out.length() == expect)) {
            writeSidecar(ctx, f, out, h, name)
            return out
        }
        val codec = h.optString("codec")
        return try {
            RandomAccessFile(f, "r").use { raf ->
                // 头部长度以文件里写的为准（8 字节固定头之后就是 JSON）
                val len = headerLen(f)
                raf.seek(8L + len)
                if (codec == "deflate") {
                    val inflater = Inflater(true)
                    out.outputStream().use { os ->
                        val buf = ByteArray(64 * 1024)
                        val out2 = ByteArray(64 * 1024)
                        var done = false
                        while (!done) {
                            val n = raf.read(buf)
                            if (n <= 0) break
                            inflater.setInput(buf, 0, n)
                            while (!inflater.needsInput() && !inflater.finished()) {
                                val m = try { inflater.inflate(out2) } catch (_: Throwable) { done = true; break }
                                if (m > 0) os.write(out2, 0, m) else break
                            }
                            if (inflater.finished()) done = true
                        }
                        inflater.end()
                    }
                } else {
                    out.outputStream().use { os ->
                        val buf = ByteArray(256 * 1024)
                        var left = f.length() - 8L - len
                        while (left > 0) {
                            val n = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                            if (n <= 0) break
                            os.write(buf, 0, n)
                            left -= n
                        }
                    }
                }
            }
            writeSidecar(ctx, f, out, h, name)
            out
        } catch (_: Throwable) {
            null
        }
    }

    private fun writeSidecar(ctx: Context?, src: File, out: File, h: JSONObject, name: String) {
        try {
            val side = JSONObject()
            // 从别的应用“用罗根打开”的文件，真正的源头是那个 content:// 地址，不能显示成我们的缓存副本
            val ext = ctx?.let { c -> runCatching { com.luogen.filehub.data.ExternalOpen.sourceOf(c, src.absolutePath) }.getOrNull() }
            side.put("srcPath", (ext?.takeIf { it.isNotBlank() } ?: src.absolutePath))
            side.put("srcName", src.name)
            side.put("kind", h.optString("kind"))
            side.put("origName", name)
            side.put("sha256", h.optString("sha256"))
            side.put("origSize", h.optLong("size"))
            File(out.parentFile, out.name + ".lgxsrc").writeText(side.toString(), Charsets.UTF_8)
            invalidateIdentity()
        } catch (_: Throwable) {}
    }

    /** 分类列表用：磁盘上的罗根容器（MediaStore 不会把自定义扩展名收进图片/视频集合） */
    private var scanAt = 0L
    private var scanCache: List<com.luogen.filehub.model.FileItem> = emptyList()

    fun scanContainers(): List<com.luogen.filehub.model.FileItem> {
        val now = System.currentTimeMillis()
        synchronized(this) { if (now - scanAt < 20_000L) return scanCache }
        val root = android.os.Environment.getExternalStorageDirectory()
        val out = ArrayList<com.luogen.filehub.model.FileItem>(256)
        val skip = setOf("Android", "LOST.DIR", "System Volume Information", ".trash", ".thumbnails", ".cache", "obb")
        var dirs = 0
        fun walk(d: File, depth: Int) {
            if (dirs > 1200 || out.size > 2500) return
            val list = try { d.listFiles() } catch (_: Throwable) { null } ?: return
            dirs++
            for (f in list) {
                if (dirs > 1200 || out.size > 2500) return
                val n = f.name
                if (f.isDirectory) {
                    if (depth < 4 && n !in skip) walk(f, depth + 1)
                    continue
                }
                val e = n.substringAfterLast('.', "").lowercase()
                if (e !in EXTS) continue
                val len = try { f.length() } catch (_: Throwable) { 0L }
                if (len <= 0L) continue
                out.add(com.luogen.filehub.model.FileItem(
                    path = f.absolutePath, name = n, size = len, modified = f.lastModified(),
                    mime = "application/vnd.luogen.lgx"
                ))
            }
        }
        try { walk(root, 0) } catch (_: Throwable) {}
        val list = out.sortedByDescending { it.modified }
        synchronized(this) { scanCache = list; scanAt = now }
        return list
    }

    private fun headerLen(f: File): Long = try {
        RandomAccessFile(f, "r").use { raf ->
            val b = ByteArray(8)
            raf.read(b)
            ((b[4].toLong() and 0xFF) or ((b[5].toLong() and 0xFF) shl 8) or
                ((b[6].toLong() and 0xFF) shl 16) or ((b[7].toLong() and 0xFF) shl 24))
        }
    } catch (_: Throwable) {
        0L
    }

    /** 打包：把 src 原样装进 LGX1。kind 决定后缀；返回是否成功 */
    fun pack(src: File, kind: String, dest: File): Boolean {
        return try {
            val size = src.length()
            val textish = size <= 4L * 1024 * 1024 && TypeDetect.looksText(src)
            val codec = if (textish) "deflate" else "store"
            val sha = if (size <= 64L * 1024 * 1024) sha256(src) else ""
            val h = JSONObject()
            h.put("v", 1)
            h.put("kind", kind)
            h.put("name", src.name)
            h.put("ext", src.name.substringAfterLast('.', "").lowercase())
            h.put("mime", TypeDetect.mimeOf(src.name))
            h.put("codec", codec)
            h.put("size", size)
            h.put("sha256", sha)
            h.put("created", java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", java.util.Locale.CHINA)
                .format(java.util.Date()))
            val hb = h.toString().toByteArray(Charsets.UTF_8)
            dest.parentFile?.mkdirs()
            java.io.RandomAccessFile(dest, "rw").use { raf ->
                raf.setLength(0)
                raf.write(MAGIC.toByteArray(Charsets.ISO_8859_1))
                raf.write(byteArrayOf(
                    (hb.size and 0xFF).toByte(), ((hb.size ushr 8) and 0xFF).toByte(),
                    ((hb.size ushr 16) and 0xFF).toByte(), ((hb.size ushr 24) and 0xFF).toByte()
                ))
                raf.write(hb)
                if (codec == "deflate") {
                    val deflater = Deflater(Deflater.BEST_SPEED, true)
                    src.inputStream().use { ins ->
                        val buf = ByteArray(64 * 1024)
                        val out = ByteArray(64 * 1024)
                        while (true) {
                            val n = ins.read(buf)
                            if (n <= 0) break
                            deflater.setInput(buf, 0, n)
                            while (!deflater.needsInput()) {
                                val m = deflater.deflate(out)
                                if (m > 0) raf.write(out, 0, m) else break
                            }
                        }
                        deflater.finish()
                        while (!deflater.finished()) {
                            val m = deflater.deflate(out)
                            if (m > 0) raf.write(out, 0, m) else break
                        }
                        deflater.end()
                    }
                } else {
                    src.inputStream().use { ins ->
                        val buf = ByteArray(256 * 1024)
                        while (true) {
                            val n = ins.read(buf)
                            if (n <= 0) break
                            raf.write(buf, 0, n)
                        }
                    }
                }
            }
            true
        } catch (_: Throwable) {
            try { dest.delete() } catch (_: Throwable) {}
            false
        }
    }

    fun sha256(f: File): String = try {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { ins ->
            val buf = ByteArray(256 * 1024)
            while (true) {
                val n = ins.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    } catch (_: Throwable) {
        ""
    }

    /** 真转码：解码成位图再按目标格式重新编码（不是改后缀） */
    fun imageConvert(src: File, dest: File, format: String): Boolean {
        return try {
            // 转换图片也要采样：8000×8000 原图直接解是 256MB，转一张就闪退
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(src.absolutePath, bounds)
            var sample = 1
            while ((bounds.outWidth / sample) > 4096 || (bounds.outHeight / sample) > 4096 ||
                (bounds.outWidth.toLong() / sample) * (bounds.outHeight.toLong() / sample) > 12_000_000L
            ) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp: Bitmap = BitmapFactory.decodeFile(src.absolutePath, opts) ?: return false
            dest.parentFile?.mkdirs()
            val ok = dest.outputStream().use { os ->
                when (format) {
                    "jpg" -> bmp.compress(Bitmap.CompressFormat.JPEG, 95, os)
                    "png" -> bmp.compress(Bitmap.CompressFormat.PNG, 100, os)
                    "webp" -> if (android.os.Build.VERSION.SDK_INT >= 30)
                        bmp.compress(Bitmap.CompressFormat.WEBP_LOSSLESS, 100, os)
                    else bmp.compress(Bitmap.CompressFormat.WEBP, 95, os)
                    "bmp" -> writeBmp(bmp, os)
                    "tif", "tiff" -> writeTiff(bmp, os)
                    else -> false
                }
            }
            if (!ok) bmp.recycle()
            ok
        } catch (_: Throwable) {
            false
        }
    }

    /** 24 位 BMP（真写位图头 + 自下而上的 BGR 像素） */
    private fun writeBmp(b: android.graphics.Bitmap, os: java.io.OutputStream): Boolean {
        val w = b.width
        val h = b.height
        val rowSize = ((w * 3 + 3) / 4) * 4
        val dataSize = rowSize * h
        val out = java.io.BufferedOutputStream(os)
        fun le16(v: Int) { out.write(v and 0xFF); out.write((v shr 8) and 0xFF) }
        fun le32(v: Int) { out.write(v and 0xFF); out.write((v shr 8) and 0xFF); out.write((v shr 16) and 0xFF); out.write((v shr 24) and 0xFF) }
        out.write(byteArrayOf(0x42, 0x4D))
        le32(14 + 40 + dataSize); le16(0); le16(0); le32(54)
        le32(40); le32(w); le32(h); le16(1); le16(24); le32(0); le32(dataSize)
        le32(2835); le32(2835); le32(0); le32(0)
        val px = IntArray(w)
        val row = ByteArray(rowSize)
        for (y in h - 1 downTo 0) {
            b.getPixels(px, 0, w, 0, y, w, 1)
            var i = 0
            for (x in 0 until w) {
                val c = px[x]
                row[i++] = (c and 0xFF).toByte()
                row[i++] = ((c shr 8) and 0xFF).toByte()
                row[i++] = ((c shr 16) and 0xFF).toByte()
            }
            while (i < rowSize) row[i++] = 0
            out.write(row)
        }
        out.flush()
        return true
    }

    /** 未压缩 TIFF（小端、RGB 8bit、单条带），任何看图软件都能打开 */
    private fun writeTiff(b: android.graphics.Bitmap, os: java.io.OutputStream): Boolean {
        val w = b.width
        val h = b.height
        val pixels = IntArray(w * h)
        b.getPixels(pixels, 0, w, 0, 0, w, h)
        val out = java.io.BufferedOutputStream(os)
        fun le16(v: Int) { out.write(v and 0xFF); out.write((v shr 8) and 0xFF) }
        fun le32(v: Int) { out.write(v and 0xFF); out.write((v shr 8) and 0xFF); out.write((v shr 16) and 0xFF); out.write((v shr 24) and 0xFF) }
        out.write(byteArrayOf(0x49, 0x49)); le16(42)
        val ifdOffset = 8 + w * h * 3
        le32(ifdOffset)
        // 像素数据：RGB
        val row = ByteArray(w * 3)
        for (y in 0 until h) {
            var i = 0
            for (x in 0 until w) {
                val c = pixels[y * w + x]
                row[i++] = ((c shr 16) and 0xFF).toByte()
                row[i++] = ((c shr 8) and 0xFF).toByte()
                row[i++] = (c and 0xFF).toByte()
            }
            out.write(row)
        }
        // IFD：12 个条目
        val entries = 10
        le16(entries)
        fun entry(tag: Int, type: Int, count: Int, value: Int) { le16(tag); le16(type); le32(count); le32(value) }
        entry(256, 4, 1, w)          // ImageWidth
        entry(257, 4, 1, h)          // ImageLength
        entry(258, 3, 3, 8 + w * h * 3 + 2 + entries * 12 + 4) // BitsPerSample -> 偏移（3 个 SHORT）
        entry(259, 3, 1, 1)          // Compression = none
        entry(262, 3, 1, 2)          // Photometric = RGB
        entry(273, 4, 1, 8)          // StripOffsets
        entry(277, 3, 1, 3)          // SamplesPerPixel
        entry(278, 4, 1, h)          // RowsPerStrip
        entry(279, 4, 1, w * h * 3)  // StripByteCounts
        entry(296, 3, 1, 2)          // ResolutionUnit = inch
        le32(0)                      // 下一个 IFD = 0
        le16(8); le16(8); le16(8)    // BitsPerSample 三个值
        out.flush()
        return true
    }

    /** 真转码：文本类重新按 UTF-8 写出（可换成 txt/md/html 外壳） */
    fun textConvert(src: File, dest: File, format: String): Boolean {
        return try {
            // 不能先 readBytes 再 take：几 GB 的日志会在 take 之前就把内存吃光
            val cap = 16 * 1024 * 1024
            val buf = java.io.ByteArrayOutputStream()
            src.inputStream().use { ins ->
                val tmp = ByteArray(8192)
                var total = 0
                while (total < cap) {
                    val n = ins.read(tmp, 0, minOf(tmp.size, cap - total))
                    if (n <= 0) break
                    buf.write(tmp, 0, n); total += n
                }
            }
            val txt = TextSniff.decode(buf.toByteArray())
            val body = when (format) {
                "html" -> DocHtml.htmlShell(src.name, "<pre>" + DocHtml.esc(txt) + "</pre>", null)
                "md" -> "# " + src.name.substringBeforeLast('.') + "\n\n" + txt
                else -> txt
            }
            AtomicWrite.text(dest, body)
        } catch (_: Throwable) {
            false
        }
    }

    /** 读来源凭证（缓存里解出来的文件旁边有 <名字>.lgxsrc） */
    // 来源凭证缓存：列表每一行都会问一次，真去读文件+解析 JSON 会把主线程拖住
    private val provCache = java.util.concurrent.ConcurrentHashMap<String, JSONObject>()

    fun provenance(f: File): JSONObject? {
        val side = File(f.parentFile, f.name + ".lgxsrc")
        val key = side.absolutePath + "|" + (try { side.lastModified() } catch (_: Throwable) { 0L })
        provCache[key]?.let { return it }
        return try {
            val obj = if (side.exists()) JSONObject(side.readText(Charsets.UTF_8)) else null
            if (provCache.size > 4096) provCache.clear()
            if (obj != null) provCache[key] = obj
            obj
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * 在查看器里重命名：改的是容器本体，不是缓存副本。
     * 缓存里的副本和来源凭证一起更新，标题立刻跟着变。
     */
    fun renamePreview(preview: File, newName: String): String? {
        val prov = provenance(preview) ?: return "这个预览副本没有来源记录"
        val srcPath = prov.optString("srcPath")
        val src = File(srcPath)
        val cleaned = newName.trim()
        if (cleaned.isEmpty()) return "文件名不能为空"
        if (cleaned == src.name) return null
        if (cleaned.contains('/')) return "文件名不能包含 /"
        val dest = File(src.parentFile, cleaned)
        if (dest.exists()) return "目标位置已经有同名文件"
        return try {
            if (!src.renameTo(dest)) return "重命名失败（可能没有存储权限）"
            prov.put("srcPath", dest.absolutePath)
            prov.put("srcName", dest.name)
            File(preview.parentFile, preview.name + ".lgxsrc").writeText(prov.toString(), Charsets.UTF_8)
            null
        } catch (_: Throwable) {
            "重命名失败"
        }
    }

    /** 这个路径“对外”的身份：解包副本要归到它所属的容器路径，列表高亮/封面都按它对齐 */
    // 身份查询在列表里每一行都会调用：缓存住，避免每帧都去读 sidecar 文件（读盘最容易把界面拖卡）
    private val identityCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun invalidateIdentity() { try { identityCache.clear() } catch (_: Throwable) {} }

    fun containerOf(path: String): String {
        if (path.isBlank()) return path
        identityCache[path]?.let { return it }
        val v = try {
            provenance(File(path))?.optString("srcPath")?.takeIf { it.isNotBlank() } ?: path
        } catch (_: Throwable) { path }
        if (identityCache.size > 4096) identityCache.clear()
        identityCache[path] = v
        return v
    }

    /** 预览副本在界面上该显示的名字：有来源凭证就用容器的名字，别把缓存里的 .jpg 当文件名 */
    fun displayName(f: File): String =
        provenance(f)?.optString("srcName")?.takeIf { it.isNotBlank() } ?: f.name

    /** 容器内文件的详情：把“来源容器 / 原始文件 / 原始大小 / SHA-256”放在最前面 */
    fun provenanceRows(f: File): List<Pair<String, String>> {
        val p = provenance(f) ?: return emptyList()
        val kindZh = when (p.optString("kind")) {
            "image" -> "罗根图片（LGX1）"; "video" -> "罗根视频（LGX1）"
            "audio" -> "罗根音频（LGX1）"; "document" -> "罗根文档（LGX1）"
            "archive" -> "罗根压缩包（LGX1）"; else -> "罗根容器（LGX1）"
        }
        val rows = ArrayList<Pair<String, String>>()
        rows.add("来源容器" to kindZh)
        rows.add("原始文件" to p.optString("origName").ifBlank { f.name })
        if (p.optLong("origSize") > 0) rows.add("原始大小" to sizeText(p.optLong("origSize")))
        p.optString("sha256").takeIf { it.isNotBlank() }?.let { rows.add("SHA-256" to it) }
        p.optString("srcPath").takeIf { it.isNotBlank() }?.let { rows.add("容器路径" to it) }
        rows.add("说明" to "当前是容器解包后的预览副本，原文件未改动")
        return rows
    }

    private fun sizeText(n: Long): String = when {
        n >= 1024L * 1024 * 1024 -> String.format("%.2f GB", n / 1024.0 / 1024.0 / 1024.0)
        n >= 1024L * 1024 -> String.format("%.2f MB", n / 1024.0 / 1024.0)
        n >= 1024 -> String.format("%.1f KB", n / 1024.0)
        else -> "$n 字节"
    }
}
