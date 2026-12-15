package com.luogen.filehub.ui

import com.luogen.filehub.model.FileItem
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ArchiveSelectionTest {
    private fun zipNamed(ext: String, entry: String = "font.ttf"): File {
        val f = File.createTempFile("archive-probe-", ".$ext")
        ZipOutputStream(f.outputStream()).use { z ->
            z.putNextEntry(ZipEntry(entry))
            z.write(ByteArray(32))
            z.closeEntry()
        }
        return f
    }

    private fun item(f: File): FileItem = FileItem(
        path = f.absolutePath,
        name = f.name,
        size = f.length(),
        modified = f.lastModified()
    )

    @Test
    fun zipContentBehindFontSuffixOffersArchiveActions() {
        val fakeFont = zipNamed("ttf")
        try {
            assertTrue("扩展名是 .ttf、内容其实是 ZIP，应允许查看/解压", isArchiveFile(item(fakeFont)))
        } finally { fakeFont.delete() }
    }

    @Test
    fun realFontDoesNotTurnIntoSingleArchiveAction() {
        val url = javaClass.classLoader!!.getResource("sample.ttf")!!
        val realFont = File(url.toURI())
        assertFalse("真正的 TTF/OTF 字体不应该出现解压入口", isArchiveFile(item(realFont)))
    }

    @Test
    fun fontThemePackIsArchivableOnlyWhenItIsZip() {
        val pack = zipNamed("hwt")
        try { assertTrue(isArchiveFile(item(pack))) } finally { pack.delete() }
        val notZip = File.createTempFile("fake-theme-", ".hwt")
        try {
            notZip.writeBytes("not a zip".toByteArray())
            assertFalse(isArchiveFile(item(notZip)))
        } finally { notZip.delete() }
    }

    @Test
    fun semanticZipDocumentsAndApkKeepTheirOwnFlow() {
        val docx = zipNamed("docx", "word/document.xml")
        val apk = zipNamed("apk", "AndroidManifest.xml")
        try {
            assertFalse("DOCX 是文档，不是压缩包入口", isArchiveFile(item(docx)))
            assertFalse("APK 已有查看包内，不重复", isArchiveFile(item(apk)))
        } finally { docx.delete(); apk.delete() }
    }

    @Test
    fun unknownSuffixButRealZipGetsArchiveActions() {
        val odd = zipNamed("luogenpack", "readme.txt")
        try { assertTrue(isArchiveFile(item(odd))) } finally { odd.delete() }
    }
}
