package com.luogen.filehub.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class ManifestPeekTest {
    @Test
    fun readsBinaryManifestFromBuiltApk() {
        val candidates = listOf(
            File(System.getProperty("user.dir"), "build/outputs/apk/debug/app-debug.apk"),
            File(System.getProperty("user.dir"), "../app/build/outputs/apk/debug/app-debug.apk"),
            File(System.getProperty("user.dir"), "../build/outputs/apk/debug/app-debug.apk")
        )
        val apk = candidates.firstOrNull { it.isFile && it.length() > 100_000 }
        assumeTrue("没有现成 APK 时跳过（只在本地验证解析器）", apk != null)
        val info = ManifestPeek.read(apk!!)
        assertNotNull("二进制 AndroidManifest.xml 必须能解析出包名", info)
        assertEquals("com.luogen.filehub", info!!.packageName)
        assert(info.versionName.isNotBlank())
        assert(info.versionCode > 0L)
        assertEquals(24, info.minSdk)
    }
}
