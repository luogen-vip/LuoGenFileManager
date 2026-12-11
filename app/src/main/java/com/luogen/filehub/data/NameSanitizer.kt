package com.luogen.filehub.data

/** 文件名净化：服务器/外部应用/网页给的名字一律先过这里，绝不让 ../ 或控制字符变成路径 */
object NameSanitizer {
    // Android 文件系统单个名字上限通常是 255 字节，不是 255 个字符：
    // 180 个汉字就是 540 字节，会直接 ENAMETOOLONG。这里按 UTF-8 字节截断。
    fun file(raw: String, fallback: String = "文件", maxBytes: Int = 200): String {
        var n = raw.replace('\\', '/').substringAfterLast('/')
        n = n.map { c -> if (c.code < 32 || c.code == 127 || c in "\u0000:*?\"<>|") '_' else c }.joinToString("")
        n = n.trim().trimEnd('.')
        if (n.isEmpty() || n == "." || n == "..") n = fallback
        val limit = maxBytes.coerceIn(16, 255)
        var out = n
        if (out.toByteArray(Charsets.UTF_8).size > limit) {
            // 尽量保留扩展名：xxx....txt 截断后不能变成 xxx（否则下载/打开时类型全丢）
            val dot = out.lastIndexOf('.')
            val ext = if (dot > 0 && out.length - dot in 2..16) out.substring(dot) else ""
            val extBytes = ext.toByteArray(Charsets.UTF_8).size
            val base = if (ext.isEmpty()) out else out.substring(0, dot)
            var cut = base
            while (cut.length > 1 && cut.toByteArray(Charsets.UTF_8).size + extBytes > limit) {
                cut = cut.dropLast(1)
            }
            if (cut.isNotEmpty() && cut.last().isHighSurrogate()) cut = cut.dropLast(1)
            out = (if (cut.isEmpty()) fallback else cut) + ext
        }
        // 截到只剩半个代理对时，去掉高位 surrogate，避免生成非法 UTF-16
        if (out.isNotEmpty() && out.last().isHighSurrogate()) out = out.dropLast(1)
        if (out.isEmpty()) out = fallback
        return out
    }
}
