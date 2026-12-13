package com.luogen.filehub.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.charset.Charset

class TextSniffTest {
    @Test fun utf8PrefixCutInsideChineseCharIsStillUtf8() {
        // 8190 个 ASCII 字节后接一个 3 字节汉字，8192 正好切在汉字的第 2 个字节。
        val text = "a".repeat(8190) + "中" + "继续写中文，不能被误判成 GBK。".repeat(400)
        val f = File("/tmp/luogen-utf8-boundary.txt")
        f.writeText(text, Charsets.UTF_8)
        val sn = TextSniff.sniffFile(f)
        assertEquals("UTF-8", sn.charset.name())
        assertEquals(text, String(f.readBytes(), sn.charset))
    }

    @Test fun realGbkIsStillDetected() {
        val gb = try { Charset.forName("GB18030") } catch (_: Throwable) { null }
        if (gb == null) return
        val text = "这是真正的 GBK 文本，保存后不应该被强行改成 UTF-8。".repeat(100)
        val f = File("/tmp/luogen-gbk.txt")
        f.writeText(text, gb)
        val sn = TextSniff.sniffFile(f)
        assertEquals("GB18030", sn.charset.name())
    }

    @Test fun shortUtf8StaysUtf8() {
        val f = File("/tmp/luogen-short.txt")
        f.writeText("中文短文本", Charsets.UTF_8)
        assertTrue(TextSniff.sniffFile(f).charset.name().startsWith("UTF-8"))
    }
}
