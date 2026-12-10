package com.luogen.filehub.data

import java.io.File

/** 压缩包条目落地前的路径校验：挡住 ../../ 这种想写到解压目录外面的路径 */
object SafePath {

    /** 合法就返回目标文件，越界返回 null */
    fun resolve(baseDir: File, entryName: String): File? {
        val clean = entryName.replace('\\', '/').trimStart('/')
        if (clean.isEmpty()) return null
        val out = File(baseDir, clean)
        return try {
            val base = baseDir.canonicalPath + File.separator
            if (out.canonicalPath.startsWith(base) && out.canonicalPath.length > base.length) out else null
        } catch (_: Throwable) {
            null
        }
    }

    /** 越界时退回到“只用文件名”的安全位置，绝不写到目录外 */
    fun safeOrFlat(baseDir: File, entryName: String): File {
        resolve(baseDir, entryName)?.let { return it }
        val flat = entryName.replace('\\', '/').substringAfterLast('/').trim()
        val name = flat.ifBlank { "unnamed" }
        return FileOps.uniqueTarget(baseDir, name)
    }
}
