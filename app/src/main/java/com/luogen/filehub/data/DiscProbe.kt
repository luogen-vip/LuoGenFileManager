package com.luogen.filehub.data

import java.io.File
import java.io.RandomAccessFile

/**
 * 光盘镜像到底属于哪个平台：读真正的卷描述符与根目录，不再靠后缀瞎猜。
 *
 * .iso 可能是 PSP / PS1 / PS2 / GameCube / Wii 游戏盘，也可能是 Windows/Linux 安装盘、
 * U 盘启动盘、软件合集盘。只有根目录里出现对应平台的启动文件（PSP_GAME、SYSTEM.CNF 等）
 * 才算“游戏盘”，其余都算“数据盘”，只做浏览，不能拿去启动模拟器。
 *
 * .img 同理：可能是 CloneCD 的裸轨道镜像（2352 字节/扇区），也可能就是一张图片。
 */
object DiscProbe {

    enum class Kind(val label: String) {
        PSP("PSP 游戏光盘镜像"),
        PS1("PS1 游戏光盘镜像"),
        PS2("PS2 游戏光盘镜像"),
        GC("GameCube 光盘镜像"),
        WII("Wii 光盘镜像"),
        DC("Dreamcast 光盘镜像"),
        RAW("裸光盘镜像（2352 字节/扇区）"),
        DATA("数据 / 系统光盘镜像"),
        NONE("")
    }

    data class Result(
        val kind: Kind = Kind.NONE,
        val coreId: String? = null,
        val detail: String = "",
        val rootNames: List<String> = emptyList()
    ) {
        val isDisc: Boolean get() = kind != Kind.NONE
        val isGame: Boolean get() = isDisc && coreId != null
    }

    private val cache = HashMap<String, Result>()

    /** 只有这些后缀才可能是光盘镜像；其他（zip/图片/视频）直接返回，绝不能去扫文件头，否则列表会卡 */
    private val DISC_EXT = setOf("iso", "img", "bin", "cue", "ccd", "sub", "mdf", "mds", "nrg", "toc", "gdi", "chd", "cso", "pbp")

    fun probe(f: File?): Result {
        if (f == null || !f.exists() || !f.isFile || f.length() <= 0) return Result()
        if (extOf(f) !in DISC_EXT) return Result()
        val key = f.absolutePath + "|" + f.length() + "|" + f.lastModified()
        synchronized(cache) { cache[key]?.let { return it } }
        val r = try { doProbe(f) } catch (_: Throwable) { Result() }
        synchronized(cache) {
            if (cache.size > 300) cache.clear()
            cache[key] = r
        }
        return r
    }

    fun labelOrNull(f: File?): String? = probe(f).takeIf { it.isDisc }?.kind?.let { k ->
        when (k) {
            Kind.PSP, Kind.PS1, Kind.PS2, Kind.GC, Kind.WII, Kind.DC -> k.label
            Kind.RAW -> "裸光盘镜像"
            Kind.DATA -> "数据 / 系统光盘镜像"
            else -> null
        }
    }

    // ---------------- 实际探测 ----------------

    private fun extOf(f: File) = f.name.substringAfterLast('.', "").lowercase()

    /** cue/ccd/mds/sub 这些“描述文件”本身没有数据，真正的内容在同名的 img/bin/mdf 里 */
    fun dataFileOf(f: File): File {
        val e = extOf(f)
        val base = f.name.substringBeforeLast('.', f.name)
        val dir = f.parentFile ?: return f
        if (e == "cue") {
            val txt = try { f.readText(Charsets.ISO_8859_1).take(2048) } catch (_: Throwable) { "" }
            val m = Regex("FILE\\s+\"([^\"]+)\"").find(txt) ?: Regex("FILE\\s+(\\S+)").find(txt)
            val nm = m?.groupValues?.get(1)?.trim()
            if (!nm.isNullOrEmpty()) {
                val sib = File(dir, nm)
                if (sib.exists()) return sib
            }
        }
        if (e == "cue" || e == "ccd" || e == "mds" || e == "sub") {
            for (x in listOf("img", "bin", "mdf", "iso")) {
                val sib = File(dir, "$base.$x")
                if (sib.exists() && sib.isFile) return sib
            }
        }
        return f
    }

    private fun doProbe(f0: File): Result {
        val f = dataFileOf(f0)
        val e = extOf(f)

        // 压缩/封装类，头就能说明平台
        if (e == "cso" || e == "pbp") return Result(Kind.PSP, "ppsspp", "PSP 镜像（${e.uppercase()}），交给 PPSSPP 直接开玩")
        if (e == "gdi") return Result(Kind.DC, "flycast", "Dreamcast GDI 镜像，需要 flycast 内核（GPU）")

        val len = f.length()
        // 头部 64KB：查 GameCube / Wii / Dreamcast 魔数，也查裸扇区特征
        val head = readAt(f, 0, minOf(len, 0x10000L).toInt())
        if (head.isEmpty()) return Result()

        // GameCube：0x1C 处 C2 33 9F 3D
        if (head.size > 0x20 &&
            head[0x1C] == 0xC2.toByte() && head[0x1D] == 0x33.toByte() &&
            head[0x1E] == 0x9F.toByte() && head[0x1F] == 0x3D.toByte()
        ) return Result(Kind.GC, "dolphin", "GameCube 光盘（0x1C 处是 GC 魔数），交给 Dolphin 内核（GPU）")

        // Wii：0x18 处 5D 1C 9E A3
        if (head.size > 0x1C &&
            head[0x18] == 0x5D.toByte() && head[0x19] == 0x1C.toByte() &&
            head[0x1A] == 0x9E.toByte() && head[0x1B] == 0xA3.toByte()
        ) return Result(Kind.WII, "dolphin", "Wii 光盘（0x18 处是 Wii 魔数），交给 Dolphin 内核（GPU）")

        if (asciiIndexOf(head, "SEGA SEGAKATANA") >= 0)
            return Result(Kind.DC, "flycast", "Dreamcast 光盘（有 SEGA SEGAKATANA 引导区），交给 flycast 内核（GPU）")

        // 裸扇区镜像：每个 2352 扇区开头是 00 FF FF … 00
        val raw2352 = len % 2352L == 0L && len > 2352L * 16
        val looksRaw = head.size >= 12 && head[0] == 0.toByte() &&
            (1..10).all { head[it] == 0xFF.toByte() }

        if (looksRaw || (raw2352 && isoBase(f) == null)) {
            // 裸镜像里再找一次 PS1 的特征串
            val big = readAt(f, 0, minOf(len, 0x60000L).toInt())
            val psMark = asciiIndexOf(big, "PLAYSTATION") >= 0 ||
                asciiIndexOf(big, "Sony Computer Entertainment") >= 0 ||
                Regex("SLUS_|SLES_|SLPS_|SCUS_|SCES_|SLPM_").containsMatchIn(
                    String(big, Charsets.ISO_8859_1)
                )
            return if (psMark)
                Result(Kind.PS1, "pcsx", "裸扇区光盘镜像，里面有 PlayStation 引导标记 → 按 PS1 处理（本应用会自动配 cue）")
            else
                Result(Kind.RAW, "pcsx", "裸扇区光盘镜像（2352 字节/扇区），没找到游戏引导标记；先按 PS1 试，失败再看 cue")
        }

        // 真正的 ISO9660 / Joliet 光盘
        val base = isoBase(f) ?: return Result()
        val pvd = readAt(f, base + 16L * 2048, 2048)
        if (pvd.size < 190 || String(pvd, 1, 5, Charsets.US_ASCII) != "CD001") return Result()

        val rootLba = u32le(pvd, 156 + 2)
        val rootLen = u32le(pvd, 156 + 10)
        val rootNames = readDirNames(f, base, rootLba, rootLen)
        val names = rootNames.map { it.uppercase() }

        // PSP
        if (names.any { it.startsWith("PSP_GAME") } || names.any { it == "UMD_DATA.BIN" }) {
            return Result(Kind.PSP, "ppsspp", "PSP 游戏光盘（根目录有 PSP_GAME），交给 PPSSPP 直接开玩", rootNames)
        }
        // PS1 / PS2 都靠 SYSTEM.CNF 区分
        val sysCnf = rootNames.firstOrNull { it.equals("SYSTEM.CNF", true) }
        if (sysCnf != null) {
            val cnf = readIsoFile(f, base, rootLba, rootLen, sysCnf)?.toString(Charsets.ISO_8859_1)?.uppercase() ?: ""
            if (cnf.contains("BOOT2"))
                return Result(Kind.PS2, "pcsx2", "PS2 游戏光盘（SYSTEM.CNF 里是 BOOT2），交给 PCSX2 内核（GPU，能不能跑看机型）", rootNames)
            if (cnf.contains("BOOT"))
                return Result(Kind.PS1, "pcsx", "PS1 游戏光盘（SYSTEM.CNF 里是 BOOT=cdrom），交给 PCSX 直接开玩", rootNames)
        }
        if (names.any { Regex("^(SLUS|SLES|SLPS|SCUS|SCES|SLPM)_").containsMatchIn(it) }) {
            return Result(Kind.PS1, "pcsx", "PS1 游戏光盘（根目录有 PlayStation 启动文件），交给 PCSX 直接开玩", rootNames)
        }

        return Result(
            Kind.DATA, null,
            "标准 ISO9660 光盘，但根目录没有游戏启动文件（更像系统盘/软件盘/启动盘），只做浏览，不启动模拟器",
            rootNames
        )
    }

    // ---------------- ISO9660 小工具 ----------------

    /** 找 "CD001" 的卷描述符位置：标准在 16 扇区，带引导头的盘也可能往后偏 */
    fun isoBase(f: File): Long? {
        val len = f.length()
        if (len < 17L * 2048) return null
        // 只开一次文件：先看标准位置，再逐个 2048 边界跳着看，不再每跳一次开一个 RandomAccessFile
        return try {
            RandomAccessFile(f, "r").use { raf ->
                val b = ByteArray(5)
                raf.seek(0x8001L)
                if (raf.read(b) == 5 && String(b, Charsets.US_ASCII) == "CD001") return 0L
                var off = 2048L
                val limit = minOf(len - 17L * 2048, 32L * 1024 * 1024)
                while (off <= limit) {
                    raf.seek(off + 0x8001L)
                    if (raf.read(b) == 5 && String(b, Charsets.US_ASCII) == "CD001") return off
                    off += 2048L
                }
                null
            }
        } catch (_: Throwable) { null }
    }

    private fun u32le(b: ByteArray, off: Int): Long {
        if (off + 4 > b.size) return 0L
        return (b[off].toLong() and 0xFF) or ((b[off + 1].toLong() and 0xFF) shl 8) or
            ((b[off + 2].toLong() and 0xFF) shl 16) or ((b[off + 3].toLong() and 0xFF) shl 24)
    }

    private class Rec(val name: String, val lba: Long, val size: Long)

    private fun readDir(f: File, base: Long, lba: Long, len: Long): List<Rec> {
        val out = ArrayList<Rec>()
        if (len <= 0) return out
        val maxLen = minOf(len, 2048L * 32)
        val buf = readAt(f, base + lba * 2048, maxLen.toInt())
        var p = 0
        while (p + 33 <= buf.size) {
            val l = buf[p].toInt() and 0xFF
            if (l == 0) {
                // 跳到下一个扇区边界
                val next = ((p / 2048) + 1) * 2048
                if (next <= p) break
                p = next
                continue
            }
            if (l < 34 || p + l > buf.size) break
            val nameLen = buf[p + 32].toInt() and 0xFF
            if (33 + nameLen <= l) {
                val nm = String(buf, p + 33, nameLen, Charsets.ISO_8859_1)
                if (nm != "\u0000" && nm != "\u0001") {
                    out.add(Rec(nm, u32le(buf, p + 2), u32le(buf, p + 10)))
                }
            }
            p += l
        }
        return out
    }

    private fun readDirNames(f: File, base: Long, lba: Long, len: Long): List<String> =
        readDir(f, base, lba, len).map { it.name.substringBefore(';') }

    private fun readIsoFile(f: File, base: Long, rootLba: Long, rootLen: Long, name: String): ByteArray? {
        val rec = readDir(f, base, rootLba, rootLen).firstOrNull {
            it.name.substringBefore(';').equals(name, true)
        } ?: return null
        val n = minOf(rec.size, 1024L).toInt()
        if (n <= 0) return null
        return readAt(f, base + rec.lba * 2048, n)
    }

    private fun readAt(f: File, off: Long, len: Int): ByteArray {
        if (len <= 0) return ByteArray(0)
        return try {
            RandomAccessFile(f, "r").use { raf ->
                if (off >= raf.length()) return ByteArray(0)
                raf.seek(off)
                val buf = ByteArray(minOf(len.toLong(), raf.length() - off).toInt())
                val n = raf.read(buf)
                if (n <= 0) ByteArray(0) else if (n == buf.size) buf else buf.copyOf(n)
            }
        } catch (_: Throwable) { ByteArray(0) }
    }

    private fun asciiIndexOf(b: ByteArray, s: String): Int {
        val t = s.toByteArray(Charsets.US_ASCII)
        if (t.isEmpty() || b.size < t.size) return -1
        outer@ for (i in 0..(b.size - t.size)) {
            for (j in t.indices) if (b[i + j] != t[j]) continue@outer
            return i
        }
        return -1
    }
}
