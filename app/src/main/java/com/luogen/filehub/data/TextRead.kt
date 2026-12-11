package com.luogen.filehub.data

import java.io.File
import java.io.InputStream

/** 文本文件的限量读取：先限量再解码，绝不先 readText() 把整个大文件读进内存。 */
object TextRead {
    fun prefix(file: File, maxBytes: Int = 8 * 1024 * 1024, charset: java.nio.charset.Charset = Charsets.UTF_8): String? {
        if (!file.exists() || !file.isFile) return null
        return try {
            file.inputStream().use { prefix(it, maxBytes, charset) }
        } catch (_: Throwable) { null }
    }

    fun bytes(file: File, maxBytes: Int = 16 * 1024 * 1024): ByteArray? {
        if (!file.exists() || !file.isFile) return null
        return try {
            file.inputStream().use { bytes(it, maxBytes) }
        } catch (_: Throwable) { null }
    }

    fun bytes(input: InputStream, maxBytes: Int = 16 * 1024 * 1024): ByteArray {
        val out = java.io.ByteArrayOutputStream(minOf(maxBytes, 64 * 1024))
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (total < maxBytes) {
            val n = input.read(buf, 0, minOf(buf.size, maxBytes - total))
            if (n <= 0) break
            out.write(buf, 0, n); total += n
        }
        return out.toByteArray()
    }

    fun prefix(input: InputStream, maxBytes: Int = 8 * 1024 * 1024, charset: java.nio.charset.Charset = Charsets.UTF_8): String {
        val out = java.io.ByteArrayOutputStream(minOf(maxBytes, 64 * 1024))
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (total < maxBytes) {
            val n = input.read(buf, 0, minOf(buf.size, maxBytes - total))
            if (n <= 0) break
            out.write(buf, 0, n); total += n
        }
        var text = out.toString(charset.name())
        // 截断恰好切在多字节字符中间时，去掉末尾的替换符，避免界面出现一个“�”
        if (text.endsWith('\uFFFD')) text = text.dropLast(1)
        return text
    }
}
