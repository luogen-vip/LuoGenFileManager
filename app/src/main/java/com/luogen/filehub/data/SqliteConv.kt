package com.luogen.filehub.data

import android.database.sqlite.SQLiteDatabase
import java.io.File

/**
 * SQLite 数据库（.db/.sqlite/.sqlite3）预览：列所有表 → 每张表的建表语句 + 前 200 行数据。
 * 只读打开，不会改动原数据库。
 */
internal object SqliteConv {

    val EXT = setOf("db", "sqlite", "sqlite3", "db3", "sqlitedb", "db-wal")

    fun supports(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in EXT

    fun html(f: File): String {
        val db = try {
            SQLiteDatabase.openDatabase(f.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
        } catch (e: Throwable) {
            val magic = runCatching {
                f.inputStream().use { ins -> ByteArray(16).let { b -> ins.read(b); b } }
            }.getOrNull()
            val isSqlite = magic != null && String(magic).startsWith("SQLite format 3")
            val why = when {
                isSqlite -> "这是正牌 SQLite 数据库，但系统打不开：可能被别的应用独占锁定，或开启了 WAL 模式而 -wal 文件不在。"
                else -> "文件头不是「SQLite format 3」，所以它不是 SQLite 数据库（后缀被改过，或者是别的数据库格式）。"
            }
            return DocHtml.htmlShell(f.name, "<h3>无法以数据库方式打开</h3><p style=\"color:#5b6675\">$why</p>", null)
        }
        val sb = StringBuilder()
        try {
            val tables = ArrayList<Pair<String, String?>>()
            db.rawQuery(
                "select name,sql from sqlite_master where type='table' and name not like 'sqlite_%' order by name",
                null
            ).use { c ->
                while (c.moveToNext()) tables.add(c.getString(0) to c.getString(1))
            }
            if (tables.isEmpty()) sb.append("<p style=\"color:#8a94a6\">这个数据库里没有用户表</p>")
            for ((name, sql) in tables) {
                val rows = runCatching {
                    db.rawQuery("select count(*) from \"$name\"", null).use { c ->
                        if (c.moveToFirst()) c.getLong(0) else 0L
                    }
                }.getOrDefault(0L)
                sb.append("<div class=\"sheetName\">").append(DocHtml.esc(name))
                    .append(" <span style=\"font-weight:400;color:#8a94a6;font-size:.8em\">$rows 行</span></div>")
                if (!sql.isNullOrBlank()) {
                    sb.append("<pre>").append(DocHtml.esc(sql)).append("</pre>")
                }
                // 表数据
                runCatching {
                    db.rawQuery("select * from \"$name\" limit 200", null).use { c ->
                        val cols = c.columnNames
                        sb.append("<table class=\"sheet\"><tr>")
                        for (col in cols) sb.append("<th>").append(DocHtml.esc(col)).append("</th>")
                        sb.append("</tr>")
                        while (c.moveToNext()) {
                            sb.append("<tr>")
                            for (i in cols.indices) {
                                val v = runCatching { c.getString(i) }.getOrNull()
                                if (v == null) sb.append("<td><span style=\"color:#b0b8c4\">NULL</span></td>")
                                else sb.append("<td>").append(DocHtml.esc(v.take(500))).append("</td>")
                            }
                            sb.append("</tr>")
                        }
                    }
                }
                sb.append("</table>")
            }
        } finally {
            runCatching { db.close() }
        }
        return DocHtml.htmlShell(f.name, sb.toString(), "只读预览：数据是原库的实时内容，这里不会写入任何改动。")
    }
}
