package com.luogen.filehub.data

import java.io.File

/** 原子写：先写 .tmp 再整体替换，避免写到一半断电/被杀进程把索引写坏 */
object AtomicWrite {

    fun text(file: File, text: String): Boolean = try {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(text)
        // 先试整体 rename（同一分区上是原子的）；不行再退到“删旧文件再改名”
        if (!tmp.renameTo(file)) {
            if (file.exists() && file.delete() && tmp.renameTo(file)) {
                true
            } else {
                file.writeText(text)
                tmp.delete()
                true
            }
        } else true
    } catch (_: Throwable) {
        false
    }
}
