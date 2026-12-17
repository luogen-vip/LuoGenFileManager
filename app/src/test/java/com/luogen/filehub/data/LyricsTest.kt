package com.luogen.filehub.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LyricsTest {

    @Test
    fun lrcMultipleTimestampsAndOffset() {
        val d = Lyrics.parse("""
            [ti:测试]
            [offset:500]
            [00:01.00]第一句
            [00:03.50][00:04.50]重复句
            [00:06.2]最后一句
        """.trimIndent())!!
        assertEquals("测试", d.title)
        assertEquals(500, d.offsetMs)
        assertEquals(4, d.lines.size)
        assertEquals(1000L, d.lines[0].timeMs)
        assertEquals(3500L, d.lines[1].timeMs)
        assertEquals(4500L, d.lines[2].timeMs)
        assertEquals(6200L, d.lines[3].timeMs)
        assertTrue(d.timed)
        assertFalse(d.static)
    }

    @Test
    fun enhancedLrcKeepsWordTimestamps() {
        val d = Lyrics.parse("[00:01.00]<00:01.00>你<00:01.40>好<00:01.90>呀")!!
        assertEquals(1, d.lines.size)
        assertEquals("你好呀", d.lines[0].text)
        assertEquals(3, d.lines[0].words.size)
        assertEquals(1400L, d.lines[0].words[1].timeMs)
    }

    @Test
    fun srtAndStaticText() {
        val srt = Lyrics.parse("""
            1
            00:00:02,000 --> 00:00:04,000
            <b>第二句</b>

            2
            00:00:05.500 --> 00:00:08.000
            第三句
        """.trimIndent())!!
        assertEquals(2, srt.lines.size)
        assertEquals(2000L, srt.lines[0].timeMs)
        assertEquals("第二句", srt.lines[0].text)

        val plain = Lyrics.parse("第一行\n[ti:坏标签]\n第二行")!!
        assertTrue(plain.static)
        assertEquals(listOf("第一行", "第二行"), plain.lines.map { it.text })
    }

    @Test
    fun assDialogue() {
        val d = Lyrics.parse("""
            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: 0,0:00:03.00,0:00:05.00,Default,,0,0,0,,{\an8}第一句
        """.trimIndent())!!
        assertEquals(1, d.lines.size)
        assertEquals(3000L, d.lines[0].timeMs)
        assertEquals("第一句", d.lines[0].text)
    }

    @Test
    fun embeddedId3UsltIsRead() {
        val lyric = "[00:01.00]内嵌第一句\n[00:03.00]内嵌第二句"
        val payload = byteArrayOf(3) + "eng".toByteArray(Charsets.US_ASCII) +
            byteArrayOf(0) + lyric.toByteArray(Charsets.UTF_8)
        fun sync(n: Int) = byteArrayOf(
            ((n shr 21) and 0x7f).toByte(), ((n shr 14) and 0x7f).toByte(),
            ((n shr 7) and 0x7f).toByte(), (n and 0x7f).toByte()
        )
        val frame = "USLT".toByteArray(Charsets.US_ASCII) + sync(payload.size) +
            byteArrayOf(0, 0) + payload
        val tag = "ID3".toByteArray(Charsets.US_ASCII) + byteArrayOf(4, 0, 0) + sync(frame.size) + frame
        val f = File.createTempFile("lyrics-id3", ".mp3").apply { writeBytes(tag) }
        val got = Lyrics.embedded(f)
        assertTrue("实际: $got", got?.contains("内嵌第二句") == true)
        f.delete()
    }

    @Test
    fun hmsLrcAndSbv() {
        val hms = Lyrics.parse("[00:01:02.500]第三段第一句\n[00:01:05.000]第三段第二句")!!
        assertEquals(62500L, hms.lines[0].timeMs)
        assertEquals(65000L, hms.lines[1].timeMs)

        val sbv = Lyrics.parse("0:00:01.000,0:00:03.000\nSBV 第一句\n\n0:00:04.000,0:00:06.000\nSBV 第二句")!!
        assertEquals(2, sbv.lines.size)
        assertEquals(1000L, sbv.lines[0].timeMs)
        assertEquals("SBV 第二句", sbv.lines[1].text)
    }

    @Test
    fun emptyIsNull() {
        assertNull(Lyrics.parse("   \n  "))
    }
}
