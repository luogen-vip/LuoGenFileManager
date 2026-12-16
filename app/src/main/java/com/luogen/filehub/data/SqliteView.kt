package com.luogen.filehub.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.io.RandomAccessFile

/**
 * SQLite 家族真实预览：.db / .sqlite / .db3，以及它的三个附属文件
 * .db-wal（预写日志）、.db-shm（共享内存索引）、.db-journal（回滚日志）。
 *
 * - 主库：只读打开，列出表、行数、字段，能看结构也能看几行数据
 * - WAL：解析头部（魔数 / 页大小 / 检查点序号 / 盐值），并把它归属的主库一起展示
 * - SHM：说明是索引文件，展示大小与归属主库
 */
object SqliteView {

    private val MAIN_EXT = setOf("db", "sqlite", "sqlite3", "db3", "s3db", "sl3", "sqlitedb", "sqlite2")
    private val WAL_EXT = setOf("db-wal", "sqlite-wal", "wal")
    private val SHM_EXT = setOf("db-shm", "sqlite-shm", "shm")
    private val JRN_EXT = setOf("db-journal", "sqlite-journal", "journal")

    fun extOf(name: String): String = name.substringAfterLast('.', "").lowercase()

    fun supports(f: File, name: String): Boolean {
        val e = extOf(name)
        if (e in MAIN_EXT || e in WAL_EXT || e in SHM_EXT || e in JRN_EXT) return true
        return try { TypeDetect.detectByMagic(f) == "sqlite" } catch (_: Throwable) { false }
    }

    /** 附属文件对应的主库（xx.db-wal → xx.db） */
    private fun mainOf(f: File): File? {
        val n = f.name
        val base = when {
            n.endsWith(".db-wal", true) || n.endsWith(".db-shm", true) || n.endsWith(".db-journal", true) ->
                n.removeSuffix("-wal").removeSuffix("-shm").removeSuffix("-journal")
            n.endsWith("-wal", true) || n.endsWith("-shm", true) || n.endsWith("-journal", true) ->
                n.substringBeforeLast('-')
            else -> return null
        }
        val cand = File(f.parentFile, base)
        return if (cand.exists()) cand else null
    }

    fun page(ctx: Context, f: File): File? {
        val e = extOf(f.name)
        val head = ByteArray(32)
        var n = 0
        try {
            RandomAccessFile(f, "r").use { raf ->
                raf.seek(0)
                n = raf.read(head)
            }
        } catch (_: Throwable) {
        }
        val h = head.copyOf(n.coerceAtLeast(0))
        fun hex(vararg idx: Int): String = idx.joinToString("") { i -> "%02X".format(h.getOrElse(i) { 0 }.toInt() and 0xFF) }.trim()

        val sb = StringBuilder()
        sb.append("<h3>").append(DocHtml.esc(f.name)).append("</h3>")
        sb.append("<p><b>大小：</b>").append(sizeText(f.length())).append("</p>")

        val isWalMagic = h.size >= 8 && (h[0] == 0x37.toByte() && h[1] == 0x7F.toByte()) &&
            (h[2] == 0x06.toByte() || h[2] == 0x07.toByte()) && (h[3] == 0x82.toByte() || h[3] == 0x83.toByte())
        val isSqliteMagic = h.size >= 16 && h[0] == 'S'.code.toByte() && h[1] == 'Q'.code.toByte() &&
            h[2] == 'L'.code.toByte() && h[3] == 'i'.code.toByte() && h[4] == 't'.code.toByte() && h[5] == 'e'.code.toByte()

        when {
            e in WAL_EXT || isWalMagic -> {
                sb.append("<h4>SQLite 预写日志（WAL）</h4>")
                sb.append("<p>这是数据库的「先写日志、后落盘」文件：App 正在写数据时，新内容先追加到这里，")
                    .append("再定期合并进主库。它不能单独打开，要和同名 .db 一起看。</p>")
                if (isWalMagic && h.size >= 16) {
                    val be = h[2] == 0x06.toByte()
                    fun u32(i: Int): Long {
                        val v = if (be) ((h[i].toLong() and 0xFF) shl 24) or ((h[i + 1].toLong() and 0xFF) shl 16) or
                            ((h[i + 2].toLong() and 0xFF) shl 8) or (h[i + 3].toLong() and 0xFF)
                        else ((h[i + 3].toLong() and 0xFF) shl 24) or ((h[i + 2].toLong() and 0xFF) shl 16) or
                            ((h[i + 1].toLong() and 0xFF) shl 8) or (h[i].toLong() and 0xFF)
                        return v
                    }
                    val ver = u32(4)
                    val pageSize = u32(8).let { if (it > 0x80000000L) it else it } // 1 表示 65536
                    val ckpt = u32(12)
                    val salt1 = hex(16, 17, 18, 19)
                    val salt2 = hex(20, 21, 22, 23)
                    val realPage = if (pageSize == 1L) 65536L else pageSize
                    val pages = if (realPage > 0) (f.length() - 32) / realPage else 0
                    sb.append("<table border=1 cellpadding=4 style=\"border-collapse:collapse\">")
                    sb.append("<tr><td>版本</td><td>").append(ver).append("</td></tr>")
                    sb.append("<tr><td>页大小</td><td>").append(realPage).append(" 字节</td></tr>")
                    sb.append("<tr><td>检查点序号</td><td>").append(ckpt).append("</td></tr>")
                    sb.append("<tr><td>盐值</td><td>").append(salt1).append(" / ").append(salt2).append("</td></tr>")
                    sb.append("<tr><td>含日志页</td><td>").append(pages).append(" 页（约 ")
                        .append(sizeText(pages * realPage)).append("）</td></tr>")
                    sb.append("</table>")
                } else {
                    sb.append("<p style=\"color:#c0392b\">文件头不符合 SQLite WAL 魔数，可能不是 WAL，或被截断。</p>")
                }
            }
            e in SHM_EXT -> {
                sb.append("<h4>SQLite 共享内存索引（SHM）</h4>")
                sb.append("<p>这不是数据本身，是 WAL 模式下的「索引缓存」：记录日志里哪些页对应主库的哪一页，")
                    .append("方便多进程同时读取。删掉它没事，下次打开数据库会自动重建。</p>")
                sb.append("<p>文件大小 ").append(sizeText(f.length())).append("（通常按 32KB 一块增长，块数 = ")
                    .append((f.length() / 32768L)).append("）。</p>")
            }
            e in JRN_EXT -> {
                sb.append("<h4>SQLite 回滚日志（journal）</h4>")
                sb.append("<p>这是旧式事务日志：写库前先把原内容备份到这里，事务失败就靠它回滚。")
                    .append("正常情况下事务结束它会自动删除，能看到的通常是异常中断留下的。</p>")
            }
            isSqliteMagic -> {
                sb.append("<h4>SQLite 数据库</h4>")
                sb.append("<p>文件头 ").append(hex(0, 1, 2, 3)).append(" 是标准 SQLite 3 魔数。</p>")
                val tables = dumpTables(f)
                if (tables != null) {
                    sb.append(tables)
                } else {
                    sb.append("<p style=\"color:#c0392b\">只读打开失败（可能被加密、正在被别的进程独占、或已损坏）。</p>")
                }
            }
            else -> {
                sb.append("<h4>SQLite 相关文件</h4><p>按后缀判断属于 SQLite 家族，但文件头不是标准魔数。</p>")
            }
        }

        // 附属文件：把主库的表结构一起摊出来，这样 WAL/SHM 也能“看到真实内容”
        if (e !in MAIN_EXT && !isSqliteMagic) {
            val main = mainOf(f)
            if (main != null) {
                sb.append("<h4>归属的主库：").append(DocHtml.esc(main.name)).append("</h4>")
                val t = dumpTables(main)
                if (t != null) sb.append(t) else sb.append("<p>主库打不开（可能被占用）。</p>")
            } else {
                sb.append("<p style=\"color:#8a94a6\">没在同目录找到对应的主库 .db，无法列出表结构。</p>")
            }
        }

        sb.append("<h4>文件头（前 32 字节）</h4><pre>")
        h.forEachIndexed { i, b ->
            sb.append("%02X ".format(b.toInt() and 0xFF))
            if ((i + 1) % 16 == 0) sb.append("<br>")
        }
        sb.append("</pre>")

        val html = DocHtml.htmlShell(f.name, sb.toString(), null)
        val dir = File(ctx.cacheDir, "dbview").apply { mkdirs() }
        val out = File(dir, "db_" + f.name.hashCode() + "_" + f.length() + ".html")
        out.writeText(html)
        return out
    }

    private fun dumpTables(db: File): String? {
        // 超大数据库整页预览会连 BLOB 一起读进 CursorWindow，直接 OOM；只给文件信息
        if (db.length() > 64L * 1024 * 1024) return "<p>数据库超过 64 MB，为避免内存溢出，只显示文件信息，不读取表数据。</p>"
        val d = try {
            SQLiteDatabase.openDatabase(db.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
        } catch (_: Throwable) { return null }
        return try {
            val sb = StringBuilder()
            val names = ArrayList<String>()
            d.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' ORDER BY name", null).use { c ->
                while (c.moveToNext() && names.size < 40) names.add(c.getString(0) ?: "")
            }
            sb.append("<p>共 ").append(names.size).append(" 张表（最多列 40 张）</p>")
            if (names.isEmpty()) {
                sb.append("<p>没有业务表（可能是刚建的库，或只有索引/视图）。</p>")
            }
            sb.append("<table border=1 cellpadding=4 style=\"border-collapse:collapse;font-size:.9em\">")
            sb.append("<tr><th>表名</th><th>行数</th><th>字段</th></tr>")
            names.forEach { t ->
                var rows = -1L
                try {
                    d.rawQuery("SELECT COUNT(*) FROM \"" + t.replace("\"", "\"\"") + "\"", null).use { c ->
                        if (c.moveToFirst()) rows = c.getLong(0)
                    }
                } catch (_: Throwable) {}
                val cols = StringBuilder()
                try {
                    d.rawQuery("PRAGMA table_info(\"" + t.replace("\"", "\"\"") + "\")", null).use { c ->
                        var k = 0
                        while (c.moveToNext() && k < 30) {
                            if (k > 0) cols.append("，")
                            cols.append(c.getString(1) ?: "").append(" ").append(c.getString(2) ?: "")
                            k++
                        }
                    }
                } catch (_: Throwable) {}
                sb.append("<tr><td>").append(DocHtml.esc(t)).append("</td><td>")
                    .append(if (rows >= 0) rows.toString() else "?").append("</td><td>")
                    .append(DocHtml.esc(cols.toString())).append("</td></tr>")
            }
            sb.append("</table>")
            // 第一张表给几行真实数据，让“预览”不是只看结构
            names.firstOrNull()?.let { t ->
                try {
                    d.rawQuery("SELECT * FROM \"" + t.replace("\"", "\"\"") + "\" LIMIT 8", null).use { c ->
                        if (c.moveToFirst()) {
                            sb.append("<h4>表「").append(DocHtml.esc(t)).append("」前 8 行</h4>")
                            sb.append("<table border=1 cellpadding=4 style=\"border-collapse:collapse;font-size:.85em\"><tr>")
                            c.columnNames.forEach { sb.append("<th>").append(DocHtml.esc(it)).append("</th>") }
                            sb.append("</tr>")
                            do {
                                sb.append("<tr>")
                                for (i in c.columnNames.indices) {
                                    val v = try { c.getString(i) ?: "" } catch (_: Throwable) { "" }
                                    sb.append("<td>").append(DocHtml.esc(v.take(120))).append("</td>")
                                }
                                sb.append("</tr>")
                            } while (c.moveToNext())
                            sb.append("</table>")
                        }
                    }
                } catch (_: Throwable) {}
            }
            sb.toString()
        } catch (_: Throwable) {
            null
        } finally {
            try { d.close() } catch (_: Throwable) {}
        }
    }

    private fun sizeText(n: Long): String = when {
        n >= 1024L * 1024 -> String.format("%.2f MB", n / 1024.0 / 1024.0)
        n >= 1024 -> String.format("%.1f KB", n / 1024.0)
        else -> "$n 字节"
    }
}
