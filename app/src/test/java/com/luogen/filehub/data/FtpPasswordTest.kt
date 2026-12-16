package com.luogen.filehub.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FtpPasswordTest {
    @Test
    fun generatedPasswordIsTwelveCharsAndPrintable() {
        repeat(10) {
            val p = Prefs.newFtpPassword()
            assertEquals(12, p.length)
            assertTrue(p.all { it.isLetterOrDigit() && it.code < 128 })
        }
    }
}
