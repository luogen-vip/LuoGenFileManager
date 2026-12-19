package com.luogen.filehub.data

import com.luogen.filehub.model.Cat
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.nio.file.Files

class TypeDetectPdfApkTest {

    /** 下载站把 PDF 存成 .apk 时，不能凭后缀把它塞进「安装包」分类 */
    @Test
    fun pdfRenamedToApkIsDocument() {
        val dir = Files.createTempDirectory("luogen-pdf-apk").toFile()
        val f = File(dir, "fake-installer.apk")
        f.writeBytes("%PDF-1.7\n1 0 obj\n<<>>\nendobj\n".toByteArray())
        assertEquals(Cat.DOC, TypeDetect.catOfFile(f, "application/vnd.android.package-archive"))
    }

    /** 扩展名被抹掉、MIME 又被 ROM 错报成安装包时，仍靠文件头认回 PDF */
    @Test
    fun extensionlessPdfWithApkMimeIsDocument() {
        val dir = Files.createTempDirectory("luogen-pdf-noext").toFile()
        val f = File(dir, "download-file")
        f.writeBytes("%PDF-1.4\n".toByteArray())
        assertEquals(Cat.DOC, TypeDetect.catOfFile(f, "application/vnd.android.package-archive"))
    }
}
