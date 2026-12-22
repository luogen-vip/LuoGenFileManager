package com.luogen.filehub.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.nio.file.Files

class TypeLabelCacheTest {

    /** 文件内容变了（大小/时间变了），标签缓存必须跟着失效，不能一直显示旧结论 */
    @Test
    fun labelCacheInvalidatesWhenFileChanges() {
        val dir = Files.createTempDirectory("luogen-label-cache").toFile()
        val f = File(dir, "note.txt")
        f.writeText("hello")
        val first = TypeDetect.labelOf(f.name, "text/plain", f)

        // 改成真字体文件头（sfnt：00 01 00 00），同一路径也必须换成字体标签
        val sfnt = ByteArray(64)
        sfnt[1] = 1
        f.writeBytes(sfnt)
        f.setLastModified(f.lastModified() + 2000)
        val second = TypeDetect.labelOf(f.name, "text/plain", f)

        assertEquals(false, first == second)
        assertEquals(true, second.contains("字体"))
    }

    /** 同一个文件重复问，结果必须稳定（缓存不能串味） */
    @Test
    fun labelCacheIsStable() {
        val dir = Files.createTempDirectory("luogen-label-cache2").toFile()
        val f = File(dir, "a.zip")
        f.writeBytes(byteArrayOf(0x50, 0x4b, 0x03, 0x04, 0, 0))
        val a = TypeDetect.labelOf(f.name, "application/zip", f)
        val b = TypeDetect.labelOf(f.name, "application/zip", f)
        assertEquals(a, b)
    }
}
