package com.luogen.filehub.data

import com.luogen.filehub.model.FileItem
import java.util.Calendar
import org.junit.Assert.*
import org.junit.Test

class DateSearchTest {
    private fun at(y: Int, m: Int, d: Int, h: Int = 12, mi: Int = 0, sec: Int = 0): Long =
        Calendar.getInstance().apply {
            clear()
            set(y, m - 1, d, h, mi, sec)
        }.timeInMillis

    private fun now(y: Int = 2026, m: Int = 12, d: Int = 18, h: Int = 10, mi: Int = 0): Calendar =
        Calendar.getInstance().apply {
            clear()
            set(y, m - 1, d, h, mi, 0)
        }

    @Test
    fun relativeChineseAndEnglish() {
        val n = now()
        assertEquals(2026, DateSearch.parse("今天", n)?.year)
        assertEquals(12, DateSearch.parse("今天", n)?.month)
        assertEquals(18, DateSearch.parse("今天", n)?.day)
        assertEquals(17, DateSearch.parse("昨天", n)?.day)
        assertEquals(19, DateSearch.parse("明天", n)?.day)
        assertEquals(16, DateSearch.parse("前天", n)?.day)
        assertEquals(20, DateSearch.parse("后天", n)?.day)
        assertEquals(18, DateSearch.parse("today", n)?.day)
        assertEquals(17, DateSearch.parse("yesterday", n)?.day)
        assertEquals(19, DateSearch.parse("tomorrow", n)?.day)
        assertEquals(16, DateSearch.parse("day before yesterday", n)?.day)
        assertEquals(20, DateSearch.parse("the day after tomorrow", n)?.day)
    }

    @Test
    fun explicitDateVariants() {
        val q1 = DateSearch.parse("2026年8月28日")
        assertEquals(2026, q1?.year); assertEquals(8, q1?.month); assertEquals(28, q1?.day)
        val q2 = DateSearch.parse("8月28号")
        assertNull(q2?.year); assertEquals(8, q2?.month); assertEquals(28, q2?.day)
        val q3 = DateSearch.parse("2026-08-28")
        assertEquals(2026, q3?.year); assertEquals(8, q3?.month); assertEquals(28, q3?.day)
        val q4 = DateSearch.parse("8.28")
        assertNull(q4?.year); assertEquals(8, q4?.month); assertEquals(28, q4?.day)
        val q5 = DateSearch.parse("2026年8.28")
        assertEquals(2026, q5?.year); assertEquals(8, q5?.month); assertEquals(28, q5?.day)
        val q6 = DateSearch.parse("20260828")
        assertEquals(2026, q6?.year); assertEquals(8, q6?.month); assertEquals(28, q6?.day)
    }

    @Test
    fun timeVariants() {
        val q1 = DateSearch.parse("2026-08-28 14:30")
        assertEquals(14, q1?.hour); assertEquals(30, q1?.minute)
        val q2 = DateSearch.parse("8月28日 下午2点30分")
        assertEquals(14, q2?.hour); assertEquals(30, q2?.minute)
        val q3 = DateSearch.parse("8.28 14点")
        assertEquals(14, q3?.hour); assertNull(q3?.minute)
    }

    @Test
    fun noYearMatchesAnyYearButYearIsStrict() {
        val any = DateSearch.parse("8月28日")!!
        assertTrue(any.matches(at(2025, 8, 28)))
        assertTrue(any.matches(at(2026, 8, 28)))
        assertFalse(any.matches(at(2026, 8, 27)))

        val exact = DateSearch.parse("2026-08-28")!!
        assertTrue(exact.matches(at(2026, 8, 28)))
        assertFalse(exact.matches(at(2025, 8, 28)))
    }

    @Test
    fun minutePrecision() {
        val q = DateSearch.parse("2026-08-28 14:30")!!
        assertTrue(q.matches(at(2026, 8, 28, 14, 30)))
        assertFalse(q.matches(at(2026, 8, 28, 14, 31)))
        assertFalse(q.matches(at(2026, 8, 28, 15, 30)))
    }

    @Test
    fun invalidOrFileNameIsNotDate() {
        assertNull(DateSearch.parse("2026-13-40"))
        assertNull(DateSearch.parse("2025-02-29"))
        assertNull(DateSearch.parse("today.txt"))
        assertNull(DateSearch.parse("8.28abc"))
        assertNotNull(DateSearch.parse("2024-02-29"))
    }

    @Test
    fun diskTimeOverrideWins() {
        val q = DateSearch.parse("今天", now())!!
        val moved = FileItem(path = "/x/a.mp3", name = "a.mp3", modified = at(2020, 1, 1))
        assertFalse(DateSearch.matches(moved, "今天", q))
        assertTrue(DateSearch.matches(moved, "今天", q, at(2026, 12, 18)))
    }

    @Test
    fun moreDateFormats() {
        for (text in listOf("2026/8/28", "2026.8.28", "2026-8-28", "8/28", "8-28", "8月28")) {
            val q = DateSearch.parse(text) ?: throw AssertionError("未识别: $text")
            assertEquals("month: $text", 8, q.month)
            assertEquals("day: $text", 28, q.day)
        }
        assertEquals(2026, DateSearch.parse("2026/8/28")?.year)
        assertNull(DateSearch.parse("8-28")?.year)
    }

    @Test
    fun relativeWithTimeAndYearRange() {
        val q = DateSearch.parse("今天 14:30", now())!!
        assertEquals(14, q.hour); assertEquals(30, q.minute)
        assertTrue(q.matches(at(2026, 12, 18, 14, 30)))
        assertFalse(q.matches(at(2026, 12, 18, 14, 31)))
        val q2 = DateSearch.parse("今天下午2点30分", now())!!
        assertEquals(14, q2.hour); assertEquals(30, q2.minute)
        assertNull(DateSearch.parse("今天.txt", now()))

        val r = DateSearch.parse("2026-08-28 14:30")!!.exactYearRange()!!
        assertTrue(at(2026, 8, 28, 14, 30) >= r.first && at(2026, 8, 28, 14, 30) <= r.last)
        assertTrue(at(2026, 8, 28, 14, 30, 59) <= r.last)
        assertTrue(at(2026, 8, 28, 14, 31) > r.last)
    }

    @Test
    fun nearMatchToleratesOneDayMediaStoreSkew() {
        val q = DateSearch.parse("今天", now())!!
        // 媒体库时间偏早一天，磁盘真实时间仍是今天：候选应保留，复核后仍命中。
        assertTrue(DateSearch.nearMatch(at(2026, 12, 17, 12, 0), q))
        assertTrue(DateSearch.nearMatch(at(2026, 12, 19, 12, 0), q))
        assertFalse(DateSearch.nearMatch(at(2026, 12, 10, 12, 0), q))
    }

    @Test
    fun nameOrDateMatches() {
        val q = DateSearch.parse("今天", now())!!
        val named = FileItem(path = "/x/今天.txt", name = "今天.txt", modified = at(2020, 1, 1))
        val dated = FileItem(path = "/x/a.txt", name = "a.txt", modified = at(2026, 12, 18))
        val neither = FileItem(path = "/x/b.txt", name = "b.txt", modified = at(2020, 1, 1))
        assertTrue(DateSearch.matches(named, "今天", q))
        assertTrue(DateSearch.matches(dated, "今天", q))
        assertFalse(DateSearch.matches(neither, "今天", q))
    }
}
