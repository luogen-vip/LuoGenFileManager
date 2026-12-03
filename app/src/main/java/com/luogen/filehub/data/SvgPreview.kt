package com.luogen.filehub.data

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.WebView
import java.io.File
import java.util.zip.GZIPInputStream

/**
 * SVG / SVGZ 支持：预览、看源码、导出高清 PNG，坏文件也能兜底（文本 / 十六进制）。
 */
object SvgPreview {

    val EXT = setOf("svg", "svgz")

    fun supports(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in EXT

    fun isCompressed(name: String): Boolean = name.substringAfterLast('.', "").lowercase() == "svgz"

    /** 读源码：.svgz 自动解 gzip；读不出来返回 null */
    fun source(f: File, limit: Long = 8L * 1024 * 1024): String? {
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
        val head = src.trimStart().take(4096)
        val lower = head.lowercase()
        return lower.contains("<svg") && (lower.contains("</svg") || lower.contains("/>"))
    }

    /** 给 WebView 用的包装：棋盘格背景、按宽度自适应、居中 */
    fun html(src: String, transparentBg: Boolean = true): String {
        val bg = if (transparentBg) "#ffffff" else "#ffffff"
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

    /** 十六进制预览（兜底用），只取前面一部分 */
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

    /**
     * 用 WebView 把 SVG 渲染成位图，导出高清 PNG。
     * 宽度可指定（1024 / 2048 / 4096），高度按比例算，超过 12000 像素就截断。
     */
    @SuppressLint("SetJavaScriptEnabled")
    fun exportPng(
        ctx: Context,
        src: String,
        targetWidth: Int,
        out: File,
        onDone: (ok: Boolean, msg: String) -> Unit
    ) {
        val main = Handler(Looper.getMainLooper())
        main.post {
            var wv: WebView? = null
            var finished = false
            fun fail(msg: String) {
                if (finished) return
                finished = true
                try { wv?.stopLoading(); wv?.destroy() } catch (_: Throwable) {}
                onDone(false, msg)
            }
            try {
                val web = WebView(ctx)
                wv = web
                web.settings.javaScriptEnabled = false
                web.settings.loadWithOverviewMode = false
                web.settings.useWideViewPort = false
                web.setBackgroundColor(Color.WHITE)
                web.webViewClient = object : android.webkit.WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        main.postDelayed({
                            try {
                                val width = targetWidth.coerceIn(128, 6000)
                                view!!.measure(
                                    View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                                )
                                var h = view.measuredHeight
                                if (h <= 0) h = width
                                h = h.coerceAtMost(12000)
                                view.layout(0, 0, width, h)
                                val bmp = Bitmap.createBitmap(width, h, Bitmap.Config.ARGB_8888)
                                val canvas = Canvas(bmp)
                                canvas.drawColor(Color.WHITE)
                                view.draw(canvas)
                                out.parentFile?.mkdirs()
                                java.io.FileOutputStream(out).use { fos ->
                                    bmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
                                }
                                bmp.recycle()
                                if (finished) return@postDelayed
                                finished = true
                                try { view.stopLoading(); view.destroy() } catch (_: Throwable) {}
                                onDone(true, out.absolutePath)
                            } catch (e: Throwable) {
                                fail("渲染失败：${e.message ?: e.javaClass.simpleName}")
                            }
                        }, 250)
                    }

                    override fun onReceivedError(view: WebView?, code: Int, desc: String?, url: String?) {
                        fail("网页内核报错：${desc ?: code}")
                    }
                }
                web.loadDataWithBaseURL(null, html(src), "text/html", "utf-8", null)
                main.postDelayed({
                    if (!finished && web.measuredHeight <= 0) fail("渲染超时（这个 SVG 可能太大了）")
                }, 9000)
            } catch (e: Throwable) {
                fail("导出失败：${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    /** 导出目录：应用自己的图片目录，不需要存储权限 */
    fun exportDir(ctx: Context): File {
        val d = File(ctx.getExternalFilesDir(android.os.Environment.DIRECTORY_PICTURES), "SvgExport")
        if (!d.exists()) d.mkdirs()
        return d
    }
}
