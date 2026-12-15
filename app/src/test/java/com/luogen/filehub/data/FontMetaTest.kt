package com.luogen.filehub.data

import org.junit.Assert.assertEquals
import com.luogen.filehub.model.Cat
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class FontMetaTest {
    private fun fontFile(): File {
        val url = javaClass.classLoader!!.getResource("sample.ttf")!!
        return File(url.toURI())
    }

    @Test
    fun readsRealTrueTypeMetadata() {
        val m = FontMeta.read(fontFile())
        assertNotNull(m)
        m!!
        assertTrue(m.family.isNotBlank())
        assertTrue(m.postScript.isNotBlank())
        assertTrue(m.glyphs > 0)
        assertTrue(m.chars > 0)
        assertTrue(m.unitsPerEm > 0)
        assertTrue("DejaVu Sans".equals(m.family, ignoreCase = true))
        // 与 fontTools 对同一份 sample.ttf 的结果对齐，防止 cmap 覆盖数虚高
        assertEquals(5918, m.chars)
        assertEquals(6253, m.glyphs)
        assertEquals(2048, m.unitsPerEm)
        // DejaVu Sans 是普通轮廓字体，不应被误标成 Android 可渲染的彩色字体
        assertFalse(m.color)
        assertTrue(m.colorTables.isEmpty())
    }

    @Test
    fun extractsSingleFaceToStandaloneSfnt() {
        val out = File.createTempFile("font-face-", ".ttf")
        try {
            assertTrue(FontMeta.extractFace(fontFile(), 0, out))
            assertTrue(out.length() > 0)
            val m = FontMeta.read(out)
            assertNotNull(m)
            assertTrue(m!!.family.isNotBlank())
        } finally {
            out.delete()
        }
    }

    @Test
    fun readsAndExtractsCollectionFaces() {
        val ttc = javaClass.classLoader!!.getResource("sample.ttc")!!
        val f = File(ttc.toURI())
        assertTrue(FontMeta.faceCount(f) >= 2)
        val m = FontMeta.read(f, 1)
        assertNotNull(m)
        assertTrue(m!!.family.isNotBlank())
        assertTrue(m.faceCount >= 2)
        val out = File.createTempFile("font-ttc-face-", ".ttf")
        try {
            assertTrue(FontMeta.extractFace(f, 1, out))
            val em = FontMeta.read(out)
            assertNotNull(em)
            assertTrue(em!!.family.isNotBlank())
        } finally {
            out.delete()
        }
    }

    @Test
    fun recognizesFontPackageAndEntries() {
        assertTrue(FontPack.isFontName("theme.hwt"))
        assertTrue(FontPack.isFontName("theme.mtz"))
        assertTrue(FontPack.isFontName("theme.itz"))
        val zip = File.createTempFile("font-pack-", ".hwt")
        try {
            ZipOutputStream(zip.outputStream()).use { z ->
                z.putNextEntry(ZipEntry("fonts/sample.ttf"))
                fontFile().inputStream().use { it.copyTo(z) }
                z.closeEntry()
                z.putNextEntry(ZipEntry("theme.xml"))
                z.write("<theme/>".toByteArray())
                z.closeEntry()
            }
            assertTrue(FontPack.zipHasFontEntries(zip))
            assertFalse(FontPack.zipHasFontEntries(fontFile()))
        } finally {
            zip.delete()
        }
    }

    @Test
    fun itzZipIsThemeButNonZipIsAudio() {
        val audio = File.createTempFile("track-", ".itz")
        val themed = File.createTempFile("theme-", ".itz")
        try {
            audio.writeBytes("IMPM".toByteArray() + ByteArray(64))
            assertFalse(FontPack.shouldPreview(audio))
            ZipOutputStream(themed.outputStream()).use { z ->
                z.putNextEntry(ZipEntry("fonts/sample.ttf"))
                fontFile().inputStream().use { it.copyTo(z) }
                z.closeEntry()
            }
            assertTrue(FontPack.shouldPreview(themed))
            val emptyTheme = File.createTempFile("empty-theme-", ".itz")
            try {
                ZipOutputStream(emptyTheme.outputStream()).use { z ->
                    z.putNextEntry(ZipEntry("theme.xml")); z.write("<theme/>".toByteArray()); z.closeEntry()
                }
                assertEquals(Cat.DOC, TypeDetect.catOfFile(emptyTheme))
                assertTrue(FontPack.shouldPreview(emptyTheme))
            } finally { emptyTheme.delete() }
            assertTrue(FontPack.isFontName("theme.hwt"))
            assertTrue(FontPack.isFontName("theme.mtz"))
        } finally {
            audio.delete(); themed.delete()
        }
    }
}
