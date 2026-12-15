package com.luogen.filehub.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.VpnKey
import org.junit.Assert.assertEquals
import org.junit.Test

class DocIconTest {
    @Test
    fun allFontExtensionsUseTheSameFontIcon() {
        listOf("ttf", "otf", "ttc", "otc", "woff", "woff2", "eot", "fon", "pfb", "pfm", "bdf", "pcf")
            .forEach { ext ->
                assertEquals("字体后缀 $ext 不应该显示绿色文章图标", Icons.Filled.TextFields, docIcon(ext))
                assertEquals("大写后缀 $ext 也要一致", Icons.Filled.TextFields, docIcon(ext.uppercase()))
            }
    }

    @Test
    fun certificateAndKeystoreIconsDoNotRegress() {
        assertEquals(Icons.Filled.VpnKey, docIcon("p12"))
        assertEquals(Icons.Filled.VpnKey, docIcon("pfx"))
        assertEquals(Icons.Filled.VpnKey, docIcon("jks"))
        assertEquals(Icons.Filled.VpnKey, docIcon("jceks"))
        assertEquals(Icons.Filled.VpnKey, docIcon("keystore"))
        assertEquals(Icons.Filled.VerifiedUser, docIcon("cer"))
        assertEquals(Icons.Filled.VerifiedUser, docIcon("pem"))
    }
}
