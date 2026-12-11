package com.luogen.filehub.data

/** 文件名净化：服务器/外部应用/网页给的名字一律先过这里，绝不让 ../ 或控制字符变成路径 */
object NameSanitizer {
    fun file(raw: String, fallback: String = "文件", max: Int = 180): String {
        var n = raw.replace('\\', '/').substringAfterLast('/')
        n = n.map { c -> if (c.code < 32 || c.code == 127 || c in "\u0000:*?\"<>|") '_' else c }.joinToString("")
        n = n.trim().trimEnd('.')
        if (n.isEmpty() || n == "." || n == "..") n = fallback
        return n.take(max.coerceAtLeast(1))
    }
}
