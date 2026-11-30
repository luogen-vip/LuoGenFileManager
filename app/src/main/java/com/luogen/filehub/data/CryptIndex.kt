package com.luogen.filehub.data

import com.luogen.filehub.model.FileItem
import java.io.File

/** 自己生成过的 .lgc 记一份索引：媒体库还没扫到时，搜索也能立刻找到、且大小是真的 */
object CryptIndex {
    private const val KEY = "crypt_index"

    fun all(): List<String> = Prefs.uiString(KEY).split("\n").filter { it.isNotBlank() }

    fun addAll(paths: List<String>) {
        val cur = all().toMutableList()
        paths.forEach { p -> if (cur.none { it == p }) cur.add(p) }
        // 顺手清掉已经被删掉的
        val alive = cur.filter { File(it).isFile }
        Prefs.setUiStringSoft(KEY, alive.takeLast(600).joinToString("\n"))
    }

    fun find(q: String): List<FileItem> {
        if (q.isBlank()) return emptyList()
        return all().filter { it.contains(q, true) }.mapNotNull { p ->
            val f = File(p)
            if (f.isFile) FileItem(
                path = p, name = f.name, size = f.length(),
                modified = f.lastModified(), mime = "application/octet-stream"
            ) else null
        }
    }
}
