package com.luogen.filehub.data

import java.io.File
import java.util.Calendar
import java.util.Locale

/**
 * 搜索框里的日期/时间识别。
 *
 * 只认“整条搜索词就是一个日期/时间”的输入，避免把普通文件名硬当成日期：
 * - 今天 / 昨天 / 前天 / 明天 / 后天，today / yesterday / tomorrow ...
 * - 2026年8月28日、8月28号、2026-08-28、8-28、2026.8.28、8.28、20260828
 * - 日期后面可带 14:30、14点30分、下午2点30分，精确匹配到分钟
 *
 * 不带年份时按月/日匹配任意年份（比如 8月28日会命中 2025、2026 的 8 月 28 日）；
 * 带年份时只匹配该年。日期只到天时匹配整天的文件修改时间。
 */
object DateSearch {
    data class Query(
        val year: Int?,
        val month: Int,
        val day: Int,
        val hour: Int? = null,
        val minute: Int? = null,
        val second: Int? = null,
        val relative: Boolean = false,
        val raw: String = ""
    ) {
        val hasTime: Boolean get() = hour != null

        fun matches(millis: Long): Boolean {
            if (millis <= 0L) return false
            val c = Calendar.getInstance()
            c.timeInMillis = millis
            if (year != null && c.get(Calendar.YEAR) != year) return false
            if (c.get(Calendar.MONTH) + 1 != month || c.get(Calendar.DAY_OF_MONTH) != day) return false
            if (hour != null && c.get(Calendar.HOUR_OF_DAY) != hour) return false
            if (minute != null && c.get(Calendar.MINUTE) != minute) return false
            if (second != null && c.get(Calendar.SECOND) != second) return false
            return true
        }

        /** 有明确年份时可算出一个毫秒范围，给 MediaStore 查询加速；没有年份则只能逐条筛。 */
        fun exactYearRange(): LongRange? {
            val y = year ?: return null
            val start = Calendar.getInstance().apply {
                clear()
                set(y, month - 1, day, hour ?: 0, minute ?: 0, second ?: 0)
            }
            val end = Calendar.getInstance().apply {
                clear()
                if (hasTime) {
                    set(y, month - 1, day, hour ?: 0, minute ?: 0, second ?: 0)
                    when {
                        second != null -> add(Calendar.SECOND, 1)
                        minute != null -> add(Calendar.MINUTE, 1)
                        else -> add(Calendar.HOUR_OF_DAY, 1)
                    }
                } else {
                    set(y, month - 1, day, 0, 0, 0)
                    add(Calendar.DAY_OF_MONTH, 1)
                }
            }
            return start.timeInMillis until end.timeInMillis
        }
    }

    private val FULLWIDTH = mapOf(
        '０' to '0', '１' to '1', '２' to '2', '３' to '3', '４' to '4',
        '５' to '5', '６' to '6', '７' to '7', '８' to '8', '９' to '9',
        '．' to '.', '。' to '.', '－' to '-', '—' to '-', '／' to '/',
        '：' to ':', '　' to ' ', '，' to ',', '、' to ','
    )

    private fun normalize(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            sb.append(
                when (ch) {
                    in FULLWIDTH -> FULLWIDTH[ch]!!
                    '號' -> '号'
                    '時' -> '时'
                    '點' -> '点'
                    '今' -> '今'
                    else -> ch
                }
            )
        }
        return sb.toString().trim().lowercase(Locale.US).replace(Regex("""\s+"""), " ")
    }

    private val RELATIVE = mapOf(
        "今天" to 0, "今日" to 0, "today" to 0,
        "昨天" to -1, "昨日" to -1, "yesterday" to -1,
        "前天" to -2, "前日" to -2, "day before yesterday" to -2, "the day before yesterday" to -2,
        "明天" to 1, "明日" to 1, "tomorrow" to 1,
        "后天" to 2, "后日" to 2, "day after tomorrow" to 2, "the day after tomorrow" to 2,
        "大前天" to -3, "大后天" to 3
    )

    private val DATE = Regex("""^(\d{4})?\s*(?:年|[./-])?\s*(\d{1,2})\s*(?:月|[./-])\s*(\d{1,2})(?:\s*(?:日|号))?""")
    private val COMPACT = Regex("""^(\d{4})(\d{2})(\d{2})$""")
    private val TIME = Regex(
        """^(?:t|,)?\s*(凌晨|早上|上午|中午|下午|晚上)?\s*(\d{1,2})\s*[：:时点.]\s*(?:(\d{1,2})\s*分?)?\s*(?:(\d{1,2})\s*秒)?$"""
    )

    fun parse(raw: String, now: Calendar = Calendar.getInstance()): Query? {
        val s = normalize(raw)
        if (s.isEmpty()) return null

        // 相对日期后面可以带具体时间：今天 14:30 / 今天下午2点30 / today 09:15
        // 但如果后面跟的是 .txt 这类文件名尾巴，就不能硬当成日期搜索。
        val relKey = RELATIVE.keys.sortedByDescending { it.length }.firstOrNull { s.startsWith(it) }
        if (relKey != null) {
            val tail = s.substring(relKey.length).trim()
            val t = if (tail.isEmpty()) null else parseTime(tail)
            if (tail.isNotEmpty() && t == null) return null
            val offset = RELATIVE[relKey]!!
            val c = (now.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, offset) }
            return Query(
                year = c.get(Calendar.YEAR),
                month = c.get(Calendar.MONTH) + 1,
                day = c.get(Calendar.DAY_OF_MONTH),
                hour = t?.first,
                minute = t?.second,
                second = t?.third,
                relative = true,
                raw = s
            )
        }

        COMPACT.find(s)?.takeIf { it.range.first == 0 }?.let { m ->
            val y = m.groupValues[1].toIntOrNull() ?: return null
            val mo = m.groupValues[2].toIntOrNull() ?: return null
            val d = m.groupValues[3].toIntOrNull() ?: return null
            val rest = s.substring(m.range.last + 1).trim()
            if (rest.isNotEmpty()) {
                val t = parseTime(rest) ?: return null
                return build(y, mo, d, t.first, t.second, t.third, s)
            }
            return build(y, mo, d, null, null, null, s)
        }

        val m = DATE.find(s) ?: return null
        val y = m.groupValues[1].toIntOrNull()
        val mo = m.groupValues[2].toIntOrNull() ?: return null
        val d = m.groupValues[3].toIntOrNull() ?: return null
        val rest = s.substring(m.range.last + 1).trim()
        if (rest.isNotEmpty()) {
            val t = parseTime(rest) ?: return null
            return build(y, mo, d, t.first, t.second, t.third, s)
        }
        return build(y, mo, d, null, null, null, s)
    }

    /** 解析 14:30 / 14点30分 / 下午2点30 / T14:30，返回 时、分、秒。 */
    private fun parseTime(raw: String): Triple<Int, Int?, Int?>? {
        val t = TIME.matchEntire(raw.trim()) ?: return null
        val period = t.groupValues[1]
        var h = t.groupValues[2].toIntOrNull() ?: return null
        val mi = t.groupValues[3].toIntOrNull()
        val sec = t.groupValues[4].toIntOrNull()
        h = when (period) {
            "下午", "晚上" -> if (h < 12) h + 12 else h
            "中午" -> if (h < 11) h + 12 else h
            "凌晨" -> if (h == 12) 0 else h
            else -> h
        }
        if (h !in 0..23) return null
        if (mi != null && mi !in 0..59) return null
        if (sec != null && sec !in 0..59) return null
        return Triple(h, mi, sec)
    }

    private fun build(
        year: Int?, month: Int, day: Int, hour: Int?, minute: Int?, second: Int?, raw: String
    ): Query? {
        if (month !in 1..12 || day !in 1..31) return null
        if (hour != null && hour !in 0..23) return null
        if (minute != null && minute !in 0..59) return null
        if (second != null && second !in 0..59) return null
        if (year != null && year !in 1000..9999) return null
        // 用闰年校验 2 月 29 日；没有年份时，2/29 允许命中任意闰年
        val probeYear = year ?: 2024
        return try {
            val c = Calendar.getInstance().apply {
                isLenient = false
                clear()
                set(probeYear, month - 1, day, 0, 0, 0)
            }
            if (c.get(Calendar.MONTH) + 1 != month || c.get(Calendar.DAY_OF_MONTH) != day) return null
            Query(year, month, day, hour, minute, second, false, raw)
        } catch (_: Throwable) {
            null
        }
    }

    /** 名称命中之外，再按修改时间命中；两边任一成立就显示。 */
    fun matches(
        item: com.luogen.filehub.model.FileItem,
        raw: String,
        date: Query?,
        modifiedOverride: Long? = null
    ): Boolean {
        val nameHit = item.name.contains(raw.trim(), true) ||
            item.label.contains(raw.trim(), true) ||
            item.packageName.contains(raw.trim(), true)
        val modified = modifiedOverride ?: item.modified
        return nameHit || date?.matches(modified) == true
    }

    /**
     * 候选时间是否可能命中。媒体库 DATE_MODIFIED 偶尔差一天（时区/索引重建），
     * 先按 ±1 天筛候选，再对候选做真实磁盘时间复核，避免全量 15k 逐条 stat。
     */
    fun nearMatch(millis: Long, date: Query, toleranceMs: Long = 86_400_000L): Boolean {
        if (date.matches(millis)) return true
        if (millis <= 0L) return false
        return date.matches(millis - toleranceMs) || date.matches(millis + toleranceMs)
    }

    private data class DiskStamp(val at: Long, val modified: Long)
    private val diskCache = object : LinkedHashMap<String, DiskStamp>(512, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, DiskStamp>?): Boolean =
            size > 5000
    }
    private val diskLock = Any()

    /** 缓存磁盘修改时间，避免每次键入都对同一批文件重复 stat；20 秒内足够完成一轮搜索。 */
    fun diskModified(path: String): Long {
        if (path.isBlank()) return 0L
        val now = System.currentTimeMillis()
        synchronized(diskLock) {
            val hit = diskCache[path]
            if (hit != null && now - hit.at < 20_000L) return hit.modified
        }
        val t = try { File(path).lastModified() } catch (_: Throwable) { 0L }
        synchronized(diskLock) { diskCache[path] = DiskStamp(now, t) }
        return t
    }

    fun clearDiskCache() = synchronized(diskLock) { diskCache.clear() }
}
