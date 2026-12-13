package com.luogen.filehub.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class UsbImageProbeTest {
    private fun probe(bytes: ByteArray, name: String = "test.img"): UsbImageProbe.Result {
        val meta = UsbImageMeta.Meta(name, bytes.size.toLong())
        return UsbImageProbe.probeStream(ByteArrayInputStream(bytes), meta)
    }

    @Test fun validIsoPvdPasses() {
        val b = ByteArray(2 * 1024 * 1024)
        val off = 32768
        b[off] = 1
        "CD001".toByteArray().copyInto(b, off + 1)
        b[off + 80] = 0x00; b[off + 81] = 0x04 // 1024 blocks
        b[off + 128] = 0x00; b[off + 129] = 0x08 // 2048 bytes
        val r = probe(b, "tiny.iso")
        assertTrue(r.message, r.valid)
        assertTrue(r.kind, r.kind.contains("ISO"))
    }

    @Test fun truncatedIsoFails() {
        val b = ByteArray(2 * 1024 * 1024)
        val off = 32768
        b[off] = 1
        "CD001".toByteArray().copyInto(b, off + 1)
        b[off + 80] = 0x00; b[off + 81] = 0x08 // 2048 blocks = 4 MB
        b[off + 128] = 0x00; b[off + 129] = 0x08
        val r = probe(b, "cut.iso")
        assertFalse(r.message, r.valid)
    }

    @Test fun formattedPartitionImagesAreRecognized() {
        val sectors = 131072L
        val tpl = java.io.File("src/test/resources/ntfs_template.bin").readBytes()
        val makers = listOf<Pair<String, (FileDev) -> Unit>>(
            "fat32" to { d -> UsbFormats.formatFat32(d, "LUOGEN", false, 0, { _, _ -> }) },
            "exfat" to { d -> UsbFormats.formatExFat(d, "LUOGEN", false, { _, _ -> }) },
            "ntfs" to { d -> UsbNtfs.format(d, "LUOGEN", false, tpl, { _, _ -> }) },
            "ext4" to { d -> UsbExt4.format(d, "LUOGEN", false, { _, _ -> }) }
        )
        for ((n, fn) in makers) {
            val f = java.io.File("/tmp/luogen-probe-$n.img")
            val d = FileDev(f, sectors)
            fn(d); d.close()
            val part = java.io.FileInputStream(f).use { ins ->
                ins.channel.position(1048576L)
                val len = ((sectors - 2048) * 512).toInt()
                val b = ByteArray(len)
                var off = 0
                while (off < len) { val r = ins.read(b, off, len - off); if (r <= 0) break; off += r }
                b
            }
            val meta = UsbImageMeta.Meta("$n.img", part.size.toLong())
            val r = probe(part, "$n.img")
            assertTrue("$n: ${r.message}", r.valid)
            assertTrue("$n: ${r.kind}", r.kind.contains("卷"))
        }
    }

    @Test fun randomFileFails() {
        val b = ByteArray(2 * 1024 * 1024)
        val r = probe(b)
        assertFalse(r.message, r.valid)
    }

    @Test fun mbrOutOfRangeFails() {
        val b = ByteArray(2 * 1024 * 1024)
        b[510] = 0x55; b[511] = 0xAA.toByte()
        val o = 446
        b[o + 4] = 0x0C
        b[o + 8] = 0x00; b[o + 9] = 0x08 // start 2048
        b[o + 12] = 0x00; b[o + 13] = 0x00; b[o + 14] = 0x10; b[o + 15] = 0x00 // 1,048,576 sectors > file
        val r = probe(b)
        assertFalse(r.message, r.valid)
        assertTrue(r.message, r.message.contains("越界"))
    }
}
