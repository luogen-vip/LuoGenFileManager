package com.luogen.filehub

import com.luogen.filehub.data.AppLocale
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AppLocaleTest {
    @Test
    fun appOwnLocalesExcludeBundledLibraries() {
        val apk = File("build/outputs/apk/debug/app-debug.apk")
        if (!apk.isFile) return
        val langs = AppLocale.read(apk)
        // 本 App 源码只有 values，没有 values-xx；依赖库语言必须全部被过滤掉
        assertTrue("期望只显示默认语言，实际=$langs", langs.isEmpty())
    }

    @Test
    fun thirdPartyAppStillReportsOwnLanguages() {
        val apk = File("/home/user/Doubao/chats/38427027378262530/NewPipe_v0.29.3.apk")
        if (!apk.isFile) return
        val langs = AppLocale.read(apk)
        assertTrue("NewPipe 应识别到自身翻译语言，实际=$langs", langs.isNotEmpty())
    }
}
