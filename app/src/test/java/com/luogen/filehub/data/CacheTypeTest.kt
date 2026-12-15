package com.luogen.filehub.data

import com.luogen.filehub.model.Cat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class CacheTypeTest {

    private fun pngCache(): File {
        val dir = Files.createTempDirectory("luogen-cache-test").toFile()
        val thumbDir = File(dir, ".thumbnails/category").apply { mkdirs() }
        val f = File(thumbDir, "3190cf02fdf5deba686747c33a18d6f3128.cache")
        // 只要文件头是 PNG，就足以验证类型判断；Bitmap 解码不是这个测试的范围
        f.writeBytes(byteArrayOf(
            0x89.toByte(), 0x50.toByte(), 0x4E.toByte(), 0x47.toByte(),
            0x0D.toByte(), 0x0A.toByte(), 0x1A.toByte(), 0x0A.toByte(),
            0x00.toByte(), 0x00.toByte(), 0x00.toByte(), 0x0D.toByte(),
            0x49.toByte(), 0x48.toByte(), 0x44.toByte(), 0x52.toByte()
        ))
        return f
    }

    @Test
    fun thumbCachePngIsImageNotEmptyChemical() {
        val f = pngCache()
        assertEquals(Cat.IMAGE, TypeDetect.catOfFile(f))
        val label = TypeDetect.labelOf(f.name, "chemical/x-cache", f)
        assertTrue("实际: $label", label.contains("缩略图缓存"))
        assertTrue("实际: $label", label.contains("PNG"))
        assertTrue("实际: $label", !label.contains("分子结构"))
        val hint = TypeDetect.mismatchHint(f).orEmpty()
        assertTrue("实际: $hint", hint.contains("正常缓存"))
        assertTrue("实际: $hint", !hint.contains("改过后缀"))
    }

    @Test
    fun cacheOutsideThumbnailsIsImageCache() {
        val dir = Files.createTempDirectory("luogen-cache-test2").toFile()
        val f = File(dir, "data.cache")
        f.writeBytes(byteArrayOf(
            0x89.toByte(), 0x50.toByte(), 0x4E.toByte(), 0x47.toByte(),
            0x0D.toByte(), 0x0A.toByte(), 0x1A.toByte(), 0x0A.toByte(),
            0x00.toByte(), 0x00.toByte(), 0x00.toByte(), 0x0D.toByte(),
            0x49.toByte(), 0x48.toByte(), 0x44.toByte(), 0x52.toByte()
        ))
        assertEquals(Cat.IMAGE, TypeDetect.catOfFile(f))
        val label = TypeDetect.labelOf(f.name, "chemical/x-cache", f)
        assertTrue("实际: $label", label.contains("图片缓存"))
        assertTrue("实际: $label", !label.contains("分子结构"))
    }

    @Test
    fun unknownCacheIsPlainCacheFile() {
        val dir = Files.createTempDirectory("luogen-cache-test3").toFile()
        val f = File(dir, "plain.cache")
        f.writeBytes("this is a plain cache payload".toByteArray())
        val label = TypeDetect.labelOf(f.name, "chemical/x-cache", f)
        assertTrue("实际: $label", label.startsWith("缓存文件"))
        assertTrue("实际: $label", !label.contains("分子结构"))
    }
}
