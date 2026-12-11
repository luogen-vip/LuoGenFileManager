package com.luogen.filehub.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import com.caverock.androidsvg.SVG
import java.io.File
import java.util.zip.GZIPInputStream

/**
 * SVG / SVGZ 支持：预览、看源码、编辑保存、导出高清 PNG（相册 / 应用私有），坏文件兜底。
 */
object SvgPreview {

    val EXT = setOf("svg", "svgz")

    fun supports(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in EXT

    fun isCompressed(name: String): Boolean = name.substringAfterLast('.', "").lowercase() == "svgz"

    /** 读源码：.svgz 自动解 gzip；读不出来返回 null */
    fun source(f: File, limit: Long = 16L * 1024 * 1024): String? {
        return try {
            val ins = if (isCompressed(f.name)) GZIPInputStream(java.io.FileInputStream(f)) else java.io.FileInputStream(f)
            ins.use { input ->
                val buf = java.io.ByteArrayOutputStream()
                val tmp = ByteArray(64 * 1024)
                var total = 0L
                while (total < limit) {
                    val n = input.read(tmp)
                    if (n <= 0) break
                    buf.write(tmp, 0, n)
                    total += n
                }
                val bytes = buf.toByteArray()
                var s = String(bytes, Charsets.UTF_8)
                if (s.count { it == '\uFFFD' } > 4) s = String(bytes, Charsets.ISO_8859_1)
                s.removePrefix("\uFEFF")
            }
        } catch (_: Throwable) {
            null
        }
    }

    /** 真的是 SVG 吗（有 <svg 且能闭合） */
    fun looksValid(src: String?): Boolean {
        if (src.isNullOrBlank()) return false
        // 禁止 DOCTYPE/ENTITY，避免 SVG 预览触发 XML 外部实体或实体膨胀
        if (src.contains("<!DOCTYPE", true) || src.contains("<!ENTITY", true)) return false
        val head = src.trimStart().take(4096)
        val lower = head.lowercase()
        return lower.contains("<svg") && (lower.contains("</svg") || lower.contains("/>"))
    }

    /** 给 WebView 用的包装：白底、按宽度自适应、居中 */
    fun html(src: String): String {
        return """
            <!doctype html><html><head><meta charset="utf-8">
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <style>
              html,body{margin:0;padding:0;background:#ffffff;}
              .wrap{padding:12px;display:flex;align-items:center;justify-content:center;min-height:100vh;box-sizing:border-box;}
              svg{max-width:100%;height:auto;display:block;}
            </style></head>
            <body><div class="wrap">${src}</div></body></html>
        """.trimIndent()
    }

    /** 人类可读的大小：别再出现「0 KB」 */
    fun sizeText(len: Long): String = when {
        len < 1024 -> "$len B"
        len < 1024L * 1024 -> String.format("%.1f KB", len / 1024.0)
        else -> String.format("%.2f MB", len / (1024.0 * 1024.0))
    }

    /** SVG 原始宽高比（宽 / 高），拿不到就是 1:1 */
    fun aspect(src: String): Float {
        return try {
            val svg = SVG.getFromString(src)
            var w = svg.documentWidth
            var h = svg.documentHeight
            if (w <= 0f || h <= 0f) {
                val vb = svg.documentViewBox
                if (vb != null) {
                    w = vb.width()
                    h = vb.height()
                }
            }
            if (w > 0f && h > 0f) (w / h) else 1f
        } catch (_: Throwable) {
            1f
        }
    }

    /**
     * 真正把 SVG 画成位图（AndroidSVG 解析、按目标宽度等比缩放）。
     * 之前用离屏 WebView 截图，没挂到窗口上时只画出一张白纸加一条线，所以换掉。
     */
    fun renderPng(src: String, targetWidth: Int, transparent: Boolean = true): Bitmap? {
        val width = targetWidth.coerceIn(32, 8192)
        return try {
            val svg = SVG.getFromString(src)
            var dw = svg.documentWidth
            var dh = svg.documentHeight
            if (dw <= 0f || dh <= 0f) {
                val vb = svg.documentViewBox
                if (vb != null) {
                    dw = vb.width()
                    dh = vb.height()
                }
            }
            if (dw <= 0f || dh <= 0f) {
                dw = width.toFloat()
                dh = width.toFloat()
            }
            var h = (width.toFloat() * dh / dw).toInt()
            if (h <= 0) h = width
            h = h.coerceAtMost(20000)
            svg.setDocumentWidth(width.toFloat())
            svg.setDocumentHeight(h.toFloat())
            val pic = svg.renderToPicture(width, h)
            val bmp = Bitmap.createBitmap(width, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            if (!transparent) canvas.drawColor(Color.WHITE)
            canvas.drawPicture(pic)
            bmp
        } catch (_: Throwable) {
            null
        }
    }

    /** 导出位置 */
    enum class Dest { PUBLIC, PRIVATE }

    /**
     * 导出 PNG。
     * PUBLIC  → 相册可见：Pictures/罗根文件管家（MediaStore，其他图库/文件管理器都能看到）
     * PRIVATE → 应用私有：Android/data/com.luogen.filehub/files/Pictures/SvgExport
     */
    fun savePng(
        ctx: Context,
        src: String,
        width: Int,
        dest: Dest,
        baseName: String,
        transparent: Boolean = true
    ): Pair<String?, String> {
        val bmp = renderPng(src, width, transparent) ?: return null to "这个 SVG 画不出来（可能用了不支持的滤镜或脚本），先看预览吧"
        val name = "${baseName}_${width}px" + (if (transparent) "_透明" else "") + ".png"
        try {
            if (dest == Dest.PRIVATE) {
                val out = File(exportDir(ctx), name)
                java.io.FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bmp.recycle()
                return out.absolutePath to "已存到应用私有目录"
            }
            // 1) 先试公共 Pictures 目录直写（有全盘权限时最省事，路径也直观）
            val pubDir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "罗根文件管家")
            if (!pubDir.exists()) pubDir.mkdirs()
            if (pubDir.isDirectory && (pubDir.canWrite() || tryCreateProbe(pubDir))) {
                val out = File(pubDir, name)
                try {
                    java.io.FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    bmp.recycle()
                    MediaScannerConnection.scanFile(ctx, arrayOf(out.absolutePath), arrayOf("image/png"), null)
                    return out.absolutePath to "已存到相册 · Pictures/罗根文件管家"
                } catch (_: Throwable) {
                    // 落到 MediaStore
                }
            }
            // 2) MediaStore 写入相册（Android 10+ 不需要存储权限）
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val rel = Environment.DIRECTORY_PICTURES + "/罗根文件管家"
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, rel)
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = ctx.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return null to "写相册失败：系统不允许插入图片"
                try {
                    val os = resolver.openOutputStream(uri)
                    if (os == null) {
                        resolver.delete(uri, null, null)
                        return null to "写相册失败：拿不到输出流"
                    }
                    os.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    bmp.recycle()
                    val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                    resolver.update(uri, done, null, null)
                    val abs = File(Environment.getExternalStorageDirectory(), "$rel/$name").absolutePath
                    return abs to "已存到相册 · $rel"
                } catch (e: Throwable) {
                    try { resolver.delete(uri, null, null) } catch (_: Throwable) {}
                    return null to "写相册失败：${e.message ?: e.javaClass.simpleName}"
                }
            }
            return null to "系统版本太低，只能存到应用私有目录"
        } catch (e: Throwable) {
            if (!bmp.isRecycled) bmp.recycle()
            return null to "导出失败：${e.message ?: e.javaClass.simpleName}"
        }
    }

    private fun tryCreateProbe(dir: File): Boolean = try {
        val p = File(dir, ".probe_svg")
        p.writeText("1")
        p.delete()
        true
    } catch (_: Throwable) {
        false
    }

    /** 十六进制预览（兜底用） */
    fun hexDump(f: File, maxBytes: Int = 4096): String {
        val bytes = try {
            java.io.FileInputStream(f).use { ins ->
                val b = ByteArray(maxBytes)
                var n = 0
                while (n < b.size) {
                    val r = ins.read(b, n, b.size - n)
                    if (r <= 0) break
                    n += r
                }
                b.copyOf(n)
            }
        } catch (_: Throwable) {
            ByteArray(0)
        }
        if (bytes.isEmpty()) return "（这个文件读不出来：可能没有读取权限，或存储卡已拔出）"
        val sb = StringBuilder()
        var i = 0
        while (i < bytes.size) {
            val end = minOf(i + 16, bytes.size)
            sb.append(String.format("%08X  ", i))
            for (j in i until end) {
                sb.append(String.format("%02X ", bytes[j]))
                if (j == i + 7) sb.append(' ')
            }
            for (j in end until i + 16) {
                sb.append("   ")
                if (j == i + 7) sb.append(' ')
            }
            sb.append(" |")
            for (j in i until end) {
                val c = bytes[j].toInt() and 0xFF
                sb.append(if (c in 32..126) c.toChar() else '.')
            }
            sb.append("|\n")
            i += 16
        }
        val total = f.length()
        if (total > bytes.size) sb.append("\n……（只显示前 ${bytes.size} 字节，共 $total 字节）")
        return sb.toString()
    }

    /** 异步导出（大图别卡界面） */
    fun exportAsync(
        ctx: Context,
        src: String,
        width: Int,
        dest: Dest,
        baseName: String,
        transparent: Boolean,
        onDone: (path: String?, msg: String) -> Unit
    ) {
        val main = Handler(Looper.getMainLooper())
        Thread {
            val (p, m) = savePng(ctx.applicationContext, src, width, dest, baseName, transparent)
            main.post { onDone(p, m) }
        }.start()
    }

    /** 应用私有导出目录 */
    fun exportDir(ctx: Context): File {
        val d = File(ctx.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "SvgExport")
        if (!d.exists()) d.mkdirs()
        return d
    }
}
