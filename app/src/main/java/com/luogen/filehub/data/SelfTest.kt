package com.luogen.filehub.data

import android.content.Context
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 内置格式自检：程序自己造一份最小样本，再走一遍真实的解析代码。
 * 目的：不用用户去找每种格式的文件，也能知道哪条预览链路是真的通的。
 */
object SelfTest {

    class Item(val name: String, val ok: Boolean?, val detail: String)

    private fun dir(ctx: Context): File = File(ctx.cacheDir, "selftest").apply {
        if (!exists()) mkdirs()
    }

    fun run(
        ctx: Context,
        onStep: ((String) -> Unit)? = null,
        onItem: ((Item) -> Unit)? = null
    ): List<Item> {
        val d = dir(ctx)
        val out = ArrayList<Item>()
        fun check(name: String, block: () -> String?) {
            onStep?.invoke(name)
            val r = try {
                // 每条单独看着走：某条卡死/炸掉不会把后面全部拖下水
                var detail: String? = null
                var err: Throwable? = null
                val th = Thread {
                    try { detail = block() } catch (t: Throwable) { err = t }
                }
                th.isDaemon = true
                th.start()
                th.join(6000)
                when {
                    th.isAlive -> Item(name, false, "超过 6 秒没跑完（可能卡在这个格式上）")
                    err != null -> Item(name, false, (err!!.message ?: err!!.javaClass.simpleName).take(160))
                    detail == null -> Item(name, false, "解析返回空结果")
                    else -> Item(name, true, detail!!)
                }
            } catch (e: Throwable) {
                Item(name, false, (e.message ?: e.javaClass.simpleName).take(160))
            }
            out.add(r)
            onItem?.invoke(r)
        }

        // ---------------- 文本 / 网页 ----------------
        check("SVG 矢量图") {
            val f = File(d, "t.svg"); f.writeText("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"10\" height=\"10\"><rect width=\"10\" height=\"10\" fill=\"#08f\"/></svg>")
            val src = SvgPreview.source(f) ?: throw IllegalStateException("读不出源码")
            if (!SvgPreview.looksValid(src)) throw IllegalStateException("校验失败")
            SvgPreview.html(src).let { "生成 ${it.length} 字节渲染页" }
        }
        check("CSV 表格") {
            val f = File(d, "t.csv"); f.writeText("a,b\n1,2\n")
            "生成 " + CsvHtml.page(ctx, f).length() + " 字节"
        }
        check("GeoJSON 地图") {
            val f = File(d, "t.geojson")
            f.writeText("{\"type\":\"FeatureCollection\",\"features\":[{\"type\":\"Feature\",\"properties\":{\"name\":\"a\"},\"geometry\":{\"type\":\"LineString\",\"coordinates\":[[100,25],[101,26]]}}]}")
            GeoView.page(ctx, f) ?: throw IllegalStateException("没生成页面")
        }
        check("EML 邮件") {
            val f = File(d, "t.eml")
            f.writeText("From: a@b.com\r\nTo: c@d.com\r\nSubject: test\r\nMIME-Version: 1.0\r\nContent-Type: text/plain; charset=utf-8\r\n\r\nhello mail\r\n")
            MailView.page(ctx, f) ?: throw IllegalStateException("没生成页面")
        }
        check("字幕 SRT") {
            val f = File(d, "t.srt"); f.writeText("1\n00:00:01,000 --> 00:00:02,000\n你好\n\n")
            SubtitleView.page(ctx, f) ?: throw IllegalStateException("没生成页面")
        }
        check("歌词 LRC") {
            val f = File(d, "t.lrc"); f.writeText("[00:01.00]第一句\n[00:03.50]第二句\n")
            SubtitleView.page(ctx, f) ?: throw IllegalStateException("没生成页面")
        }
        check("日历 ICS") {
            val f = File(d, "t.ics")
            f.writeText("BEGIN:VCALENDAR\nBEGIN:VEVENT\nSUMMARY:开会\nDTSTART:20261203T100000\nDTEND:20261203T110000\nEND:VEVENT\nEND:VCALENDAR\n")
            TextExtra.cardPage(ctx, f) ?: throw IllegalStateException("没生成页面")
        }
        check("通讯录 VCF") {
            val f = File(d, "t.vcf")
            f.writeText("BEGIN:VCARD\nVERSION:3.0\nFN:罗根\nTEL:13800000000\nEND:VCARD\n")
            TextExtra.cardPage(ctx, f) ?: throw IllegalStateException("没生成页面")
        }
        check("抓包 HAR") {
            val f = File(d, "t.har")
            f.writeText("{\"log\":{\"entries\":[{\"request\":{\"method\":\"GET\",\"url\":\"https://a.com/x\"},\"response\":{\"status\":200,\"content\":{\"mimeType\":\"text/html\"}}}]}}")
            NetCapture.page(ctx, f) ?: throw IllegalStateException("没生成页面")
        }
        check("抓包 PCAP") {
            val f = File(d, "t.pcap"); f.writeBytes(pcap())
            NetCapture.page(ctx, f) ?: throw IllegalStateException("没生成页面")
        }

        // ---------------- 压缩包家族 ----------------
        check("漫画 CBZ（zip）") {
            val f = File(d, "t.cbz"); zip(f, mapOf("01.png" to PNG, "02.png" to PNG))
            val p = ComicView.pages(ctx, f)
            if (p.isEmpty()) throw IllegalStateException("没解出图片")
            "${p.size} 页"
        }
        check("漫画 CBT（tar）") {
            val f = File(d, "t.cbt"); f.writeBytes(tar(mapOf("01.png" to PNG, "02.png" to PNG)))
            val p = ComicView.pages(ctx, f)
            if (p.isEmpty()) throw IllegalStateException("没解出图片")
            "${p.size} 页"
        }
        check("漫画 CB7（7z）") {
            val f = File(d, "t.cb7"); sevenZ(f, mapOf("01.png" to PNG, "02.png" to PNG))
            val p = ComicView.pages(ctx, f)
            if (p.isEmpty()) throw IllegalStateException("没解出图片")
            "${p.size} 页"
        }
        check("电子书 EPUB") {
            val f = File(d, "t.epub"); zip(f, mapOf(
                "mimetype" to "application/epub+zip".toByteArray(),
                "META-INF/container.xml" to "<?xml version=\"1.0\"?><container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\"><rootfiles><rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/></rootfiles></container>".toByteArray(),
                "OEBPS/content.opf" to "<?xml version=\"1.0\"?><package xmlns=\"http://www.idpf.org/2007/opf\" version=\"2.0\"><manifest><item id=\"c1\" href=\"ch1.xhtml\" media-type=\"application/xhtml+xml\"/></manifest><spine><itemref idref=\"c1\"/></spine></package>".toByteArray(),
                "OEBPS/ch1.xhtml" to "<html><body><p>第一章 内容</p></body></html>".toByteArray()
            ))
            EbookView.page(ctx, f) ?: throw IllegalStateException("没解出正文")
        }

        // ---------------- 3D ----------------
        check("3D OBJ") {
            val f = File(d, "t.obj")
            f.writeText("v 0 0 0\nv 1 0 0\nv 0 1 0\nf 1 2 3\n")
            val m = Mesh3D.load(f); "${m.triangleCount} 面"
        }
        check("3D STL 二进制") {
            val f = File(d, "t.stl"); f.writeBytes(stlBinary()); "${Mesh3D.load(f).triangleCount} 面"
        }
        check("3D PLY 文本") {
            val f = File(d, "t.ply")
            f.writeText("ply\nformat ascii 1.0\nelement vertex 3\nproperty float x\nproperty float y\nproperty float z\nelement face 1\nproperty list uchar int vertex_index\nend_header\n0 0 0\n1 0 0\n0 1 0\n3 0 1 2\n")
            "${Mesh3D.load(f).triangleCount} 面"
        }
        check("3D OFF") {
            val f = File(d, "t.off"); f.writeText("OFF\n3 1 0\n0 0 0\n1 0 0\n0 1 0\n3 0 1 2\n")
            "${Mesh3D.load(f).triangleCount} 面"
        }
        check("3D glTF（内嵌数据）") {
            val f = File(d, "t.gltf"); f.writeText(gltfText()); "${Mesh3D.load(f).triangleCount} 面"
        }
        check("3D GLB") {
            val f = File(d, "t.glb"); f.writeBytes(glb()); "${Mesh3D.load(f).triangleCount} 面"
        }
        check("3D 3MF") {
            val f = File(d, "t.3mf")
            zip(f, mapOf("3D/3dmodel.model" to "<model><resources><mesh><vertices><vertex x=\"0\" y=\"0\" z=\"0\"/><vertex x=\"1\" y=\"0\" z=\"0\"/><vertex x=\"0\" y=\"1\" z=\"0\"/></vertices><triangles><triangle v1=\"0\" v2=\"1\" v3=\"2\"/></triangles></mesh></resources></model>".toByteArray()))
            "${Mesh3D.load(f).triangleCount} 面"
        }

        // ---------------- 音频 / 乐谱 ----------------
        check("音频 WAV 波形") {
            val f = File(d, "t.wav"); f.writeBytes(wav()); AudioView.page(ctx, f) ?: throw IllegalStateException("没画出波形")
        }
        check("音频 AIFF 波形") {
            val f = File(d, "t.aiff"); f.writeBytes(aiff()); AudioView.page(ctx, f) ?: throw IllegalStateException("没画出波形")
        }
        check("MIDI 乐谱") {
            val f = File(d, "t.mid"); f.writeBytes(midi()); ScoreView.page(ctx, f) ?: throw IllegalStateException("没解出音符")
        }
        check("MuseScore MSCZ") {
            val f = File(d, "t.mscz")
            zip(f, mapOf("score.mscx" to "<Score><Part><Staff><Measure><voice><Chord><durationType>quarter</durationType><pitch><step>C</step><octave>4</octave></pitch></Chord></voice></Measure></Staff></Part></Score>".toByteArray()))
            ScoreView.page(ctx, f) ?: throw IllegalStateException("没解出小节")
        }

        // ---------------- 图片扩展 ----------------
        check("图片 QOI") {
            val f = File(d, "t.qoi"); f.writeBytes(qoi())
            ImageDecodeExtra.decodeToCache(ctx, f) ?: throw IllegalStateException("解码失败")
        }
        check("图片 TGA") {
            val f = File(d, "t.tga"); f.writeBytes(tga())
            ImageDecodeExtra.decodeToCache(ctx, f) ?: throw IllegalStateException("解码失败")
        }
        check("图片 PPM") {
            val f = File(d, "t.ppm"); f.writeBytes("P6\n2 2\n255\n".toByteArray() + ByteArray(12) { 0x80.toByte() })
            ImageDecodeExtra.decodeToCache(ctx, f) ?: throw IllegalStateException("解码失败")
        }
        check("图片 farbfeld") {
            // 2×2 每像素 RGBA 各 2 字节 = 4×8 = 32 字节，之前只写了 16 字节，等于样本本身就是坏的
            val f = File(d, "t.ff")
            f.writeBytes("farbfeld".toByteArray() + be32(2) + be32(2) + ByteArray(32) { 0xC0.toByte() })
            ImageDecodeExtra.decodeToCache(ctx, f) ?: throw IllegalStateException("解码失败")
        }

        // ---------------- 其他容器 ----------------
        check("DjVu 扫描书") {
            val f = File(d, "t.djvu"); f.writeBytes(djvu()); DjvuView.page(ctx, f) ?: throw IllegalStateException("没生成页面")
        }
        check("GIMP XCF") {
            val f = File(d, "t.xcf"); f.writeBytes(xcf()); XcfView.page(ctx, f) ?: throw IllegalStateException("没生成页面")
        }
        check("相机 RAW 预览") {
            // 真 RAW 里的内嵌预览都远大于 8KB，挖图逻辑会跳过太小的缩略图，
            // 样本必须做成同样"够大"的 JPEG，否则测的是样本不是代码
            val big = java.io.ByteArrayOutputStream()
            big.write(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()))
            big.write(ByteArray(9000))  // 挖图逻辑会忽略小于 8KB 的缩略图，样本必须过这个门槛
            big.write(byteArrayOf(0xFF.toByte(), 0xD9.toByte()))
            val f = File(d, "t.cr3"); f.writeBytes(ByteArray(4096) + big.toByteArray() + ByteArray(512))
            val p = RawView.extract(ctx, f)
            if (p.isEmpty()) throw IllegalStateException("没挖到内嵌预览")
            "${p.size} 张预览"
        }

        return out
    }

    // ---------------- 样本生成 ----------------
    // 用 lazy：以前这两个常量在 SelfTest 对象初始化时就解码，
    // 只要有一串 base64 少个补位符，整个对象初始化直接抛 ExceptionInInitializerError，
    // 于是在任何检查开始之前就把 App 带崩了（正是之前"点自检就回桌面"的真正原因）。
    private val PNG: ByteArray by lazy { decodeOrEmpty(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="
    ) }
    private val JPG: ByteArray by lazy { decodeOrEmpty(
        "/9j/4AAQSkZJRgABAQEAYABgAAD/2wBDAAgGBgcGBQgHBwcJCQgKDBQNDAsLDBkSEw8UHRofHh0aHBwcJC4nICIsIxwcKDcpLDAxNDQ0Hyc5PTgyPDs0NDL/wAALCAABAAEBAREA/8QAFAABAQAAAAAAAAAAAAAAAAAAAAv/xAAUEAEAAAAAAAAAAAAAAAAAAAAA/8QAFBEBAAAAAAAAAAAAAAAAAAAAAP/aAAwDAQACEQMRAD8AmwA/9k=="
    ) }

    /** 解码失败就给空数组，绝不在初始化的路上抛异常 */
    private fun decodeOrEmpty(s: String): ByteArray = try {
        android.util.Base64.decode(s, android.util.Base64.DEFAULT)
    } catch (_: Throwable) {
        val pad = s.trimEnd('=')
        try { android.util.Base64.decode(pad + "===", android.util.Base64.DEFAULT) } catch (_: Throwable) { ByteArray(0) }
    }

    private fun be32(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
    private fun le32(v: Int) = byteArrayOf(v.toByte(), (v ushr 8).toByte(), (v ushr 16).toByte(), (v ushr 24).toByte())
    private fun le16(v: Int) = byteArrayOf(v.toByte(), (v ushr 8).toByte())
    private fun be16(v: Int) = byteArrayOf((v ushr 8).toByte(), v.toByte())

    private fun zip(f: File, files: Map<String, ByteArray>) {
        ZipOutputStream(f.outputStream()).use { z ->
            for ((n, b) in files) {
                z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry()
            }
        }
    }

    private fun tar(files: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        for ((name, data) in files) {
            val h = ByteArray(512)
            val nb = name.toByteArray()
            System.arraycopy(nb, 0, h, 0, minOf(nb.size, 100))
            fun put(off: Int, v: String) {
                val b = v.toByteArray(); System.arraycopy(b, 0, h, off, minOf(b.size, 8))
            }
            put(100, "0000644\u0000")
            put(108, "0000000\u0000")
            put(116, "0000000\u0000")
            put(124, String.format("%011o\u0000", data.size))
            put(136, String.format("%011o\u0000", 0))
            put(148, "        ")
            put(156, "0")
            put(257, "ustar\u0000")
            put(263, "00")
            var sum = 0
            for (b in h) sum += (b.toInt() and 0xFF)
            put(148, String.format("%06o\u0000 ", sum))
            out.write(h); out.write(data)
            val pad = (512 - data.size % 512) % 512
            out.write(ByteArray(pad))
        }
        out.write(ByteArray(1024))
        return out.toByteArray()
    }

    private fun sevenZ(f: File, files: Map<String, ByteArray>) {
        org.apache.commons.compress.archivers.sevenz.SevenZOutputFile(f).use { sz ->
            for ((n, b) in files) {
                val e = org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry()
                e.name = n; e.size = b.size.toLong()
                sz.putArchiveEntry(e); sz.write(b); sz.closeArchiveEntry()
            }
        }
    }

    private fun stlBinary(): ByteArray {
        val b = ByteArrayOutputStream()
        b.write(ByteArray(80)); b.write(le32(1))
        b.write(ByteArray(12)) // 法线
        val vs = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f)
        for (v in vs) b.write(le32(java.lang.Float.floatToIntBits(v)))
        b.write(byteArrayOf(0, 0))
        return b.toByteArray()
    }

    private fun gltfText(): String {
        val bin = ByteArrayOutputStream()
        for (v in floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f)) bin.write(le32(java.lang.Float.floatToIntBits(v)))
        val b64 = android.util.Base64.encodeToString(bin.toByteArray(), android.util.Base64.NO_WRAP)
        return """{"asset":{"version":"2.0"},"scene":0,"scenes":[{"nodes":[0]}],
"nodes":[{"mesh":0}],"meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}],
"buffers":[{"byteLength":36,"uri":"data:application/octet-stream;base64,$b64"}],
"bufferViews":[{"buffer":0,"byteOffset":0,"byteLength":36}],
"accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3","min":[0,0,0],"max":[1,1,0]}]}"""
    }

    private fun glb(): ByteArray {
        val bin = ByteArrayOutputStream()
        for (v in floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f)) bin.write(le32(java.lang.Float.floatToIntBits(v)))
        val binBytes = bin.toByteArray()
        val json = """{"asset":{"version":"2.0"},"scene":0,"scenes":[{"nodes":[0]}],
"nodes":[{"mesh":0}],"meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}],
"buffers":[{"byteLength":${binBytes.size}}],
"bufferViews":[{"buffer":0,"byteOffset":0,"byteLength":${binBytes.size}}],
"accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3","min":[0,0,0],"max":[1,1,0]}]}"""
        var j = json.toByteArray()
        while (j.size % 4 != 0) j += ' '.code.toByte()
        val out = ByteArrayOutputStream()
        val total = 12 + 8 + j.size + 8 + binBytes.size
        out.write("glTF".toByteArray()); out.write(le32(2)); out.write(le32(total))
        out.write(le32(j.size)); out.write("JSON".toByteArray()); out.write(j)
        out.write(le32(binBytes.size)); out.write("BIN\u0000".toByteArray()); out.write(binBytes)
        return out.toByteArray()
    }

    private fun wav(): ByteArray {
        val n = 1600
        val data = ByteArray(n * 2)
        for (i in 0 until n) {
            val v = (Math.sin(i * 2 * Math.PI * 440 / 44100) * 12000).toInt()
            data[i * 2] = v.toByte(); data[i * 2 + 1] = (v shr 8).toByte()
        }
        val out = ByteArrayOutputStream()
        out.write("RIFF".toByteArray()); out.write(le32(36 + data.size)); out.write("WAVE".toByteArray())
        out.write("fmt ".toByteArray()); out.write(le32(16)); out.write(le16(1)); out.write(le16(1))
        out.write(le32(44100)); out.write(le32(44100 * 2)); out.write(le16(2)); out.write(le16(16))
        out.write("data".toByteArray()); out.write(le32(data.size)); out.write(data)
        return out.toByteArray()
    }

    private fun ext80(rate: Int): ByteArray {
        var exp = 16383 + 15
        var mant = rate.toLong() shl 48
        val b = ByteArray(10)
        b[0] = ((exp shr 8) and 0x7F).toByte(); b[1] = exp.toByte()
        for (i in 0 until 8) b[2 + i] = ((mant ushr (56 - i * 8)) and 0xFF).toByte()
        return b
    }

    private fun aiff(): ByteArray {
        val n = 800
        val data = ByteArray(n * 2)
        for (i in 0 until n) {
            val v = (Math.sin(i * 2 * Math.PI * 220 / 44100) * 10000).toInt()
            data[i * 2] = (v shr 8).toByte(); data[i * 2 + 1] = v.toByte()
        }
        val comm = ByteArrayOutputStream()
        comm.write(be16(1)); comm.write(be32(n)); comm.write(be16(16)); comm.write(ext80(44100))
        val commB = comm.toByteArray()
        val ssnd = ByteArrayOutputStream()
        ssnd.write(be32(0)); ssnd.write(be32(0)); ssnd.write(data)
        val ssndB = ssnd.toByteArray()
        val body = ByteArrayOutputStream()
        body.write("AIFF".toByteArray())
        body.write("COMM".toByteArray()); body.write(be32(commB.size)); body.write(commB)
        body.write("SSND".toByteArray()); body.write(be32(ssndB.size)); body.write(ssndB)
        val b = body.toByteArray()
        val out = ByteArrayOutputStream()
        out.write("FORM".toByteArray()); out.write(be32(b.size)); out.write(b)
        return out.toByteArray()
    }

    private fun midi(): ByteArray {
        val trk = ByteArrayOutputStream()
        fun varlen(v: Int) {
            var x = v
            val buf = ArrayList<Int>()
            buf.add(x and 0x7F)
            x = x shr 7
            while (x > 0) { buf.add((x and 0x7F) or 0x80); x = x shr 7 }
            for (i in buf.indices.reversed()) trk.write(buf[i])
        }
        varlen(0); trk.write(byteArrayOf(0xFF.toByte(), 0x51, 0x03, 0x07, 0xA1.toByte(), 0x20))
        varlen(0); trk.write(byteArrayOf(0x90.toByte(), 60, 100))
        varlen(96); trk.write(byteArrayOf(0x80.toByte(), 60, 0))
        varlen(96); trk.write(byteArrayOf(0x90.toByte(), 64, 100))
        varlen(96); trk.write(byteArrayOf(0x80.toByte(), 64, 0))
        varlen(0); trk.write(byteArrayOf(0xFF.toByte(), 0x2F, 0x00))
        val t = trk.toByteArray()
        val out = ByteArrayOutputStream()
        out.write("MThd".toByteArray()); out.write(be32(6)); out.write(be16(0)); out.write(be16(1)); out.write(be16(96))
        out.write("MTrk".toByteArray()); out.write(be32(t.size)); out.write(t)
        return out.toByteArray()
    }

    private fun pcap(): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(le32(0xA1B2C3D4.toInt())); out.write(le16(2)); out.write(le16(4))
        out.write(le32(0)); out.write(le32(0)); out.write(le32(65535)); out.write(le32(1))
        val pkt = ByteArray(14 + 20 + 8 + 4)
        // 以太网
        pkt[12] = 0x08; pkt[13] = 0x00
        // IPv4
        val ip = 14
        pkt[ip] = 0x45
        pkt[ip + 2] = 0; pkt[ip + 3] = (20 + 8 + 4).toByte()
        pkt[ip + 9] = 17
        pkt[ip + 12] = 10; pkt[ip + 13] = 0; pkt[ip + 14] = 0; pkt[ip + 15] = 1
        pkt[ip + 16] = 10; pkt[ip + 17] = 0; pkt[ip + 18] = 0; pkt[ip + 19] = 2
        out.write(le32(1)); out.write(le32(0)); out.write(le32(pkt.size)); out.write(le32(pkt.size))
        out.write(pkt)
        return out.toByteArray()
    }

    private fun qoi(): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("qoif".toByteArray()); out.write(be32(2)); out.write(be32(2))
        out.write(4); out.write(0)
        repeat(4) { out.write(byteArrayOf(0xFE.toByte(), 0x30, 0x80.toByte(), 0xC0.toByte())) }
        out.write(ByteArray(7)); out.write(1)
        return out.toByteArray()
    }

    private fun tga(): ByteArray {
        val w = 2; val h = 2
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0, 0, 2, 0, 0, 0, 0, 0, 0, 0, 0, 0))
        out.write(le16(w)); out.write(le16(h)); out.write(24); out.write(0)
        repeat(w * h) { out.write(byteArrayOf(0x00, 0x80.toByte(), 0xFF.toByte())) }
        return out.toByteArray()
    }

    private fun djvu(): ByteArray {
        val info = ByteArrayOutputStream()
        info.write("INFO".toByteArray()); info.write(be32(10))
        info.write(be16(1000)); info.write(be16(1400)); info.write(24); info.write(0)
        info.write(be16(300)); info.write(be16(0))
        val body = ByteArrayOutputStream()
        body.write("DJVU".toByteArray()); body.write(info.toByteArray())
        val b = body.toByteArray()
        val out = ByteArrayOutputStream()
        out.write("AT&TFORM".toByteArray()); out.write(be32(b.size)); out.write(b)
        return out.toByteArray()
    }

    private fun xcf(): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("gimp xcf v011\u0000".toByteArray())
        out.write(be32(64)); out.write(be32(48)); out.write(be32(0))
        out.write(be32(0)); out.write(be32(0)) // PROP_END
        return out.toByteArray()
    }
}
