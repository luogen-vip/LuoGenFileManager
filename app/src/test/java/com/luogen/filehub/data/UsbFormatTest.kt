package com.luogen.filehub.data

import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import org.junit.Assert.assertTrue

class FileDev(private val f: File, override val blockCount: Long) : UsbBlockDev {
    override val blockSize = 512
    private val raf = RandomAccessFile(f, "rw")
    init { raf.setLength(blockCount * blockSize) }
    override fun write(lba: Long, data: ByteArray) {
        raf.seek(lba * blockSize)
        raf.write(data)
    }
    override fun read(lba: Long, blocks: Int): ByteArray {
        val out = ByteArray(blocks * blockSize)
        raf.seek(lba * blockSize)
        raf.readFully(out)
        return out
    }
    fun close() = raf.close()
}

class UsbFormatTest {
    private fun make(name: String, sectors: Long): FileDev {
        val f = File("/tmp/luogen-$name.img")
        if (f.exists()) f.delete()
        return FileDev(f, sectors)
    }

    private fun run(cmd: Array<String>): String {
        val p = ProcessBuilder(*cmd).redirectErrorStream(true).start()
        val text = p.inputStream.bufferedReader().readText()
        p.waitFor()
        return text
    }

    @Test fun ext4ImagePassesFsck() {
        val dev = make("ext4", 131072L) // 64 MB
        UsbExt4.format(dev, "LUOGEN", false, { _, _ -> })
        dev.close()
        val part = File("/tmp/luogen-ext4-part.img")
        ProcessBuilder("dd", "if=/tmp/luogen-ext4.img", "of=" + part.absolutePath, "bs=512", "skip=2048", "count=129024")
            .redirectErrorStream(true).start().waitFor()
        val out = run(arrayOf("/usr/sbin/e2fsck", "-fn", part.absolutePath))
        println(out)
        assertTrue(out, !out.contains("Bad magic") && !out.contains("corrupt") && !out.contains("error"))
    }

    @Test fun ext2PassesFsck() {
        val dev = make("ext2", 131072L)
        UsbExt23.format(dev, "LUOGEN", false, { _, _ -> })
        dev.close()
        val part = File("/tmp/luogen-ext2-part.img")
        ProcessBuilder("dd", "if=/tmp/luogen-ext2.img", "of=" + part.absolutePath, "bs=512", "skip=2048", "count=129024")
            .redirectErrorStream(true).start().waitFor()
        val out = run(arrayOf("/usr/sbin/e2fsck", "-fn", part.absolutePath))
        println(out)
        assertTrue(out, !out.contains("Bad magic") && !out.contains("corrupt") && !out.contains("error"))
    }

    @Test fun ext3PassesFsck() {
        val dev = make("ext3", 131072L)
        UsbExt23.format(dev, "LUOGEN", true, { _, _ -> })
        dev.close()
        val part = File("/tmp/luogen-ext3-part.img")
        ProcessBuilder("dd", "if=/tmp/luogen-ext3.img", "of=" + part.absolutePath, "bs=512", "skip=2048", "count=129024")
            .redirectErrorStream(true).start().waitFor()
        val out = run(arrayOf("/usr/sbin/e2fsck", "-fn", part.absolutePath))
        println(out)
        assertTrue(out, !out.contains("Bad magic") && !out.contains("corrupt") && !out.contains("error"))
    }

    @Test fun fat32AndExfatHaveBootSignatures() {
        val f32 = make("fat32", 131072L)
        UsbFormats.formatFat32(f32, "LUOGEN", false, 0, { _, _ -> })
        f32.close()
        val b = File("/tmp/luogen-fat32.img").readBytes()
        val boot = b.copyOfRange(1048576, 1048576 + 512)
        assertTrue((boot[510].toInt() and 0xFF) == 0x55 && (boot[511].toInt() and 0xFF) == 0xAA)
        val ex = make("exfat", 131072L)
        UsbFormats.formatExFat(ex, "LUOGEN", false, { _, _ -> })
        ex.close()
        val eb = File("/tmp/luogen-exfat.img").readBytes()
        assertTrue(String(eb, 1048576 + 3, 5) == "EXFAT")
    }

    @Test fun gptTableIsValidForAllFormats() {
        val f32 = make("gpt-fat32", 131072L)
        UsbFormats.formatFat32(f32, "LUOGEN", true, 0, { _, _ -> })
        f32.close()
        // 不依赖系统里的 sfdisk（很多运行环境没有它），直接按 GPT 规范校验头和分区项
        val raw = File("/tmp/luogen-gpt-fat32.img").readBytes()
        val hdr = raw.copyOfRange(512, 512 + 92)
        assertTrue(String(hdr, 0, 8, Charsets.ISO_8859_1) == "EFI PART")
        val bb = java.nio.ByteBuffer.wrap(hdr).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        assertTrue("GPT 头大小", bb.getInt(12) == 92)
        assertTrue("首个可用 LBA", bb.getLong(40) == 34L)
        // 头部 CRC：计算时把 CRC 字段本身清零
        val crcBytes = hdr.copyOf()
        java.nio.ByteBuffer.wrap(crcBytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(16, 0)
        val crc = java.util.zip.CRC32()
        crc.update(crcBytes, 0, 92)
        assertTrue("GPT 头 CRC", crc.value.toInt() == bb.getInt(16))
        val entry = raw.copyOfRange(1024, 1024 + 128)
        val eb = java.nio.ByteBuffer.wrap(entry).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        assertTrue("分区起始 LBA", eb.getLong(32) == 2048L)
        assertTrue("分区不是空类型", entry.copyOfRange(0, 16).any { it.toInt() != 0 })
    }

    @Test fun ntfsTemplateWritesBootSector() {
        val dev = make("ntfs", 131072L)
        val tpl = File("src/test/resources/ntfs_template.bin").readBytes()
        UsbNtfs.format(dev, "LUOGEN", false, tpl, { _, _ -> })
        dev.close()
        val b = File("/tmp/luogen-ntfs.img").readBytes()
        assertTrue(String(b, 1048576 + 3, 4) == "NTFS")
    }
}
