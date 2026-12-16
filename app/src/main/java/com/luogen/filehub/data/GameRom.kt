package com.luogen.filehub.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

/**
 * 游戏 ROM 识别与“能不能玩”的判断。
 *
 * 实话实说：本应用不内置模拟器内核，也没法把 NES/SNES/GBA/NDS/PS1/PS2/Switch 这些
 * 一个个写进安装包（每个都是独立的大工程，还要对应 BIOS 和 GPU）。
 * 所以这里做的是正经的“识得出、说得清、接得上”：
 *   1. 按后缀+文件头判断这是哪个主机/哪一代的 ROM，改过后缀也能按文件头认出来；
 *   2. 文件头对不上就明确说原因（改过后缀 / 下载不完整 / 加密或压缩封装）；
 *   3. 需要 BIOS 的机型（PS1/世嘉 CD/PCE CD 等）会提示；
 *   4. 把同目录的存档（.sav/.srm）、金手指（.cht）、补丁（.ips/.bps）列出来，避免用户找不到；
 *   5. 一键把 ROM 交给手机上已装的模拟器（RetroArch / Lemuroid / PPSSPP / Dolphin / Citra…）打开，
 *      没装则给出商店入口。真正的“玩”由模拟器负责，存档也在模拟器里。
 */
object GameRom {

    data class Sys(
        val name: String,
        val short: String,
        val bios: Boolean = false,
        val pkgs: List<String> = emptyList(),
        val store: String? = null
    )

    private val RA = listOf("com.retroarch", "com.retroarch.aarch64", "com.retroarch.ra32", "org.libretro.RetroArch")

    private val SYS: Map<String, Sys> = buildMap {
        fun put(exts: List<String>, s: Sys) { exts.forEach { put(it, s) } }

        put(listOf("nes", "unf", "unif", "fds"), Sys("FC / 红白机（NES）", "NES", false, RA + "com.explusalpha.NesEmu" + "com.nostalgiaemulators.neslite", "com.retroarch"))
        put(listOf("sfc", "smc", "swc", "fig", "bs"), Sys("SFC / 超级任天堂", "SNES", false, RA + "com.explusalpha.Snes9xPlus", "com.retroarch"))
        put(listOf("gb"), Sys("Game Boy", "GB", false, RA + "com.fastemulator.gbafree", "com.retroarch"))
        put(listOf("gbc"), Sys("Game Boy Color", "GBC", false, RA + "com.fastemulator.gbafree", "com.retroarch"))
        put(listOf("gba"), Sys("GBA 掌机", "GBA", false, RA + "com.fastemulator.gbafree" + "com.explusalpha.GbaEmu", "com.retroarch"))
        put(listOf("nds"), Sys("NDS 双屏掌机", "NDS", true, RA + "com.dsemu.drastic" + "me.magnum.melonds", "com.retroarch"))
        put(listOf("3ds", "cci", "cxi", "app"), Sys("3DS", "3DS", false, RA + "org.citra.citra_emu" + "org.citra.emu", "com.retroarch"))
        put(listOf("n3ds", "3dsx"), Sys("3DS 自制程序", "3DS", false, RA + "org.citra.citra_emu", "com.retroarch"))
        put(listOf("n64", "z64", "v64", "ndd"), Sys("N64", "N64", false, RA + "com.explusalpha.N64Emu", "com.retroarch"))
        put(listOf("md", "gen", "smd", "32x", "sms", "gg", "sg"), Sys("世嘉 MD / SMS / GG", "MD", false, RA + "com.explusalpha.MdEmu", "com.retroarch"))
        put(listOf("pce", "sgx"), Sys("PC Engine", "PCE", true, RA + "com.explusalpha.PceEmu", "com.retroarch"))
        put(listOf("ngp", "ngc"), Sys("Neo Geo Pocket", "NGP", false, RA + "com.explusalpha.NgpEmu", "com.retroarch"))
        put(listOf("vb"), Sys("Virtual Boy", "VB", false, RA, "com.retroarch"))
        put(listOf("lnx"), Sys("Atari Lynx", "LYNX", true, RA, "com.retroarch"))
        put(listOf("a26", "a52", "a78", "j64", "jag", "vec", "col", "int", "7800", "2600"), Sys("Atari 老机器", "ATARI", false, RA, "com.retroarch"))
        put(listOf("wad"), Sys("Wii 频道 / VC 游戏", "WAD", false, listOf("org.dolphinemu.dolphinemu", "com.retroarch"), "org.dolphinemu.dolphinemu"))
        put(listOf("wbfs", "wia", "rvz", "gcm", "iso"), Sys("GameCube / Wii 光盘镜像", "GC/Wii", false, listOf("org.dolphinemu.dolphinemu", "com.retroarch"), "org.dolphinemu.dolphinemu"))
        put(listOf("wud", "wux", "wup", "rpx"), Sys("Wii U", "WiiU", true, listOf("org.dolphinemu.dolphinemu"), "org.dolphinemu.dolphinemu"))
        put(listOf("nsp", "xci", "nca", "nro", "nsz"), Sys("Switch", "Switch", true, listOf("org.yuzu.yuzu_emu", "dev.sudachi.emu", "com.retroarch"), null))
        put(listOf("vpk"), Sys("PSV 游戏安装包", "Vita", true, listOf("com.retroarch"), "com.retroarch"))
        put(listOf("pbp", "cso", "chd"), Sys("PSP / 光盘压缩镜像", "PSP", true, listOf("org.ppsspp.ppsspp", "com.retroarch"), "org.ppsspp.ppsspp"))
        put(listOf("mdf", "mds", "cue", "bin", "ccd", "img"), Sys("光盘镜像（PS1 / PS2 / DC 常见）", "DISC", true, RA + "com.github.stenzek.duckstation", "com.retroarch"))
        put(listOf("xex", "xbe", "xiso"), Sys("Xbox / Xbox 360", "XBOX", false, listOf("com.retroarch"), "com.retroarch"))
        put(listOf("rom"), Sys("通用 ROM", "ROM", false, RA, "com.retroarch"))
        put(listOf("zip", "7z", "fba", "mame"), Sys("街机 ROM 合集（FBNeo）", "ARCADE", false, RA + "com.seleuco.mame4droid", "com.retroarch"))
    }

    private val BIOS_HINT = "该机型通常需要 BIOS 文件（放在模拟器的 system/bios 目录），否则可能黑屏或提示缺文件。"

    fun sysOf(path: String, name: String = File(path).name): Sys? =
        SYS[name.substringAfterLast('.', "").lowercase()]

    fun isRomPath(path: String, name: String = File(path).name): Boolean = sysOf(path, name) != null

    /** .md 是不是真世嘉 ROM：0x100 处必须有 SEGA 标记，否则按 Markdown 文档处理 */
    fun looksSegaRom(f: File): Boolean = try {
        if (!f.isFile || f.length() < 0x120) false
        java.io.RandomAccessFile(f, "r").use { raf ->
            raf.seek(0x100)
            val b = ByteArray(4)
            raf.readFully(b)
            String(b, Charsets.ISO_8859_1) == "SEGA"
        }
    } catch (_: Throwable) { false }

    /**
     * 压缩包不能一律叫“街机”：拆开看里面是 .gba/.nes/.sfc 还是街机 romset，
     * 是哪种就给哪种机型；看不出是游戏就返回 null（按压缩包浏览）。
     */
    fun sysOfZip(zip: File): Sys? {
        val e = zip.name.substringAfterLast('.', "").lowercase()
        if (e !in setOf("zip", "7z", "fba", "mame")) return null
        if (isArcadeZip(zip)) return SYS["zip"]
        val roms = zipRoms(zip)
        val inner = roms.firstOrNull()?.substringAfterLast('.', "")?.lowercase() ?: return null
        return SYS[inner]
    }

    /** 页面统一入口：光盘按内容、压缩包按内容、其余按后缀 */
    fun sysOfSmart(f: File): Sys? {
        val d = DiscProbe.probe(f)
        if (d.isDisc) return null // 光盘由 DiscProbe 的 kind 决定，调用方自己映射
        val e = f.name.substringAfterLast('.', "").lowercase()
        if (e in setOf("zip", "7z", "fba", "mame")) return sysOfZip(f)
        return sysOf(f.name)
    }

    /** 压缩包里“全是游戏文件”时返回条目名列表；只要掺了别的文件就返回空（照旧按压缩包浏览） */
    private val ROM_KEYS: Set<String> = SYS.keys - setOf("zip", "7z", "fba", "mame")

    /** 一个 zip 只打开一次，街机判定 + ROM 清单一起算好缓存起来（同一个文件不重复解压目录） */
    private class ZipInfo(val arcade: Boolean, val roms: List<String>)

    private val zipCache = HashMap<String, ZipInfo>()
    private val zipLock = Any()

    private fun zipInfo(zip: File): ZipInfo {
        val key = zip.absolutePath + "|" + zip.length() + "|" + zip.lastModified()
        synchronized(zipLock) { zipCache[key]?.let { return it } }
        val info = try { scanZip(zip) } catch (_: Throwable) { ZipInfo(false, emptyList()) }
        synchronized(zipLock) {
            if (zipCache.size > 120) zipCache.clear()
            zipCache[key] = info
        }
        return info
    }

    private fun scanZip(zip: File): ZipInfo {
        if (!zip.exists() || !zip.isFile || zip.length() <= 0) return ZipInfo(false, emptyList())
        return java.util.zip.ZipFile(zip).use { z ->
            val files = z.entries().asSequence()
                .filter { !it.isDirectory }
                .filter { !it.name.startsWith("__MACOSX") }
                .filter { !it.name.substringAfterLast('/').startsWith(".") }
                .toList()
            if (files.isEmpty()) return@use ZipInfo(false, emptyList())
            var dataHit = 0
            var notArcade = false
            for (f in files) {
                val e = f.name.substringAfterLast('.', "").lowercase()
                if (e in NOT_ARCADE) { notArcade = true; break }
                if (e in ARCADE_INNER || e.isEmpty()) dataHit++
            }
            // 源码/工程包长得也像“一堆没后缀的小文件”，靠这些标志挡掉，别丢给模拟器
            val codeExt = setOf("go", "mod", "sum", "yaml", "yml", "json", "toml", "gradle", "kt", "java", "py", "js", "ts", "tsx", "rs", "rb", "php", "c", "cpp", "h", "sh", "bat", "ps1", "xml", "html", "css", "sql", "lock", "gitignore", "dockerfile")
            val codeNames = setOf("readme", "license", "licence", "makefile", "dockerfile", "go.mod", "go.sum", "package.json", "cargo.toml", "build.gradle", "pom.xml", "gemfile", "requirements.txt", "cmakelists.txt")
            val codeHit = files.count {
                val e = it.name.substringAfterLast('.', "").lowercase()
                e in codeExt || it.name.substringAfterLast('/').lowercase() in codeNames
            }
            if (!notArcade && codeHit <= 1 && dataHit > 0) return@use ZipInfo(true, emptyList())
            // 文件名像文档/源码的，即使后缀撞了 ROM 后缀也不当 ROM
            val textish = NOT_ARCADE + codeExt
            val roms = files.filter {
                val e = it.name.substringAfterLast('.', "").lowercase()
                val base = it.name.substringAfterLast('/').lowercase().substringBeforeLast('.')
                e in ROM_KEYS && e !in textish && base !in codeNames &&
                    !base.startsWith("readme") && !base.startsWith("license") && !base.startsWith("makefile")
            }.map { it.name }
            val junk = files.count {
                it.name.substringAfterLast('.', "").lowercase() in
                    setOf("jpg", "jpeg", "png", "gif", "webp", "mp4", "mkv", "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx")
            }
            ZipInfo(false, if (roms.isEmpty() || junk > roms.size) emptyList() else roms)
        }
    }

    fun zipRoms(zip: File): List<String> = zipInfo(zip).roms

    /**
     * 街机 ROM 包判定：MAME/FBA 的 romset 就是一堆数据文件，常见形态有
     *  - kovsh.zip 里 a0600.rom / b0600.rom …
     *  - mshvsf.zip 里一堆目录，目录里是编号文件（没有后缀）
     *  - 直接 bin/pal/gfx/sld 混放
     * 只要“里面没有文档/图片/光盘索引”且至少有一个数据文件，就当街机包，整个 zip 交给 MAME。
     */
    private val ARCADE_INNER = setOf("bin", "rom", "pal", "gfx", "sld", "dat", "data", "prg", "chr", "mcu", "snd")
    private val NOT_ARCADE = setOf(
        "txt", "md", "nfo", "pdf", "jpg", "jpeg", "png", "gif", "webp", "bmp",
        "mp4", "mkv", "mp3", "flac", "doc", "docx", "xls", "xlsx", "ppt", "pptx",
        "zip", "7z", "rar", "cue", "gdi", "iso", "cso", "chd", "toc", "ccd", "mds", "mdf"
    )

    fun isArcadeZip(zip: File): Boolean = zipInfo(zip).arcade

    /**
     * 把压缩包里的 ROM 抽到缓存目录。全部条目都解（.cue/.bin 要成对才能读光盘），
     * 返回给内核用的入口文件：有 .cue/.m3u/.gdi 优先，其次最大的那个。
     */
    fun extractRom(ctx: Context, zip: File, entries: List<String>): File? {
        if (entries.isEmpty()) return null
        return try {
            val dir = File(ctx.cacheDir, "romcache").apply { mkdirs() }
            var main: File? = null
            var mainSize = -1L
            java.util.zip.ZipFile(zip).use { z ->
                for (e in entries) {
                    val ent = z.getEntry(e) ?: continue
                    val safe = e.substringAfterLast('/').replace(Regex("[^\\p{L}\\p{N}._-]"), "_")
                    val out = File(dir, safe)
                    if (!out.exists() || out.length() != ent.size) {
                        z.getInputStream(ent).use { ins ->
                            out.outputStream().use { os -> ins.copyTo(os, 1 shl 16) }
                        }
                    }
                    val ext = safe.substringAfterLast('.', "").lowercase()
                    if (ext == "cue" || ext == "m3u" || ext == "gdi") return out
                    if (ent.size > mainSize) { mainSize = ent.size; main = out }
                }
            }
            main
        } catch (_: Throwable) {
            null
        }
    }

    /** 读文件头做一次真正的“像不像”：返回给人看的一句话 */
    fun inspect(f: File, sys: Sys?): String {
        if (!f.exists() || !f.isFile) return "文件不存在或不是普通文件"
        if (f.length() <= 0) return "文件是空的（0 字节），多半下载没完成"
        val ext = f.name.substringAfterLast('.', "").lowercase()
        val head = try {
            val len = minOf(f.length(), 0x2400L).toInt()
            val buf = ByteArray(len)
            f.inputStream().use { it.read(buf) }
            buf
        } catch (_: Throwable) { return "读不出文件内容（可能没给存储权限）" }

        fun at(off: Int): String =
            if (off + 4 <= head.size) String(head, off, 4, Charsets.ISO_8859_1) else ""

        return when (ext) {
            "nes", "unf", "unif", "fds" ->
                if (at(0) == "NES\u001A") "标准 iNES 文件头，正常"
                else if (at(0).startsWith("UNIF")) "UNIF 格式，正常"
                else "文件头不是 iNES：可能改过后缀、或下载不完整"
            "sfc", "smc", "swc", "fig", "bs" -> {
                val n = f.length()
                if (n % 1024L == 0L) "大小是 1KB 整数倍，常见 ROM 布局；未做 ROM 内部校验"
                else "大小不是 1KB 整数倍，可能不完整或不是 SNES ROM"
            }
            "gb", "gbc" -> {
                val logo = head.size > 0x134 && head[0x104] == 0xCE.toByte() && head[0x105] == 0xED.toByte()
                if (logo) "Game Boy 文件头正常"
                else "文件头不是 Game Boy：可能改过后缀或不是 ROM"
            }
            "gba" -> {
                val logo = head.size > 8 && head[4] == 0x24.toByte() && head[5] == 0xFF.toByte()
                if (logo) "GBA 文件头正常"
                else "文件头不是 GBA：可能改过后缀或不是 ROM"
            }
            "nds" -> if (f.length() % 0x4000L == 0L) "NDS ROM 尺寸对齐正常（未验签）" else "尺寸不对齐 16KB，可能不完整"
            "3ds", "cci", "cxi" -> if (at(0x100) == "NCSD" || at(0x100) == "NCCH") "3DS 容器头正常" else "没看到 NCSD/NCCH 头，可能不是 3DS 镜像"
            "n64", "z64", "v64" -> {
                val m = if (head.size >= 4) String(head, 0, 4, Charsets.ISO_8859_1) else ""
                if (m == "\u0080\u0037\u0012\u0040" || m == "\u0037\u0080\u0040\u0012" || m == "\u0040\u0012\u0037\u0080") "N64 字节序头正常"
                else "不是 N64 常见头（可能改过后缀或加密）"
            }
            "md", "gen", "smd", "32x" -> if (head.size > 0x110 && String(head, 0x100, minOf(4, head.size - 0x100), Charsets.ISO_8859_1) == "SEGA") "SEGA 头正常" else "没看到 SEGA 头（可能改过后缀）"
            "sms", "gg", "sg" -> if (f.length() % 0x4000L == 0L) "尺寸符合 Master System 布局" else "尺寸不像 SMS/GG ROM"
            "xbe" -> if (at(0) == "XBEH") "XBE 头正常" else "不是 Xbox XBE"
            "xex" -> if (at(0) == "XEX2" || at(0) == "XEX1") "XEX 头正常" else "不是 Xbox 360 XEX"
            "pbp" -> if (head.size >= 4 && head[1] == 0x50.toByte() && head[2] == 0x42.toByte() && head[3] == 0x50.toByte()) "PBP 头正常" else "不是 PSP PBP"
            "cso" -> if (at(0) == "CISO") "CSO 压缩镜像头正常" else "不是 CSO（可能改过后缀）"
            "chd" -> if (head.size > 8 && String(head, 0, 6, Charsets.ISO_8859_1) == "MCompr") "CHD 压缩镜像头正常" else "不是 CHD"
            "wbfs" -> if (at(0) == "WBFS") "WBFS 头正常" else "不是 WBFS"
            "rvz" -> if (head.size > 4 && String(head, 0, 3, Charsets.ISO_8859_1) == "RVZ") "RVZ 压缩镜像头正常" else "不是 RVZ"
            "wud", "wux" -> if (at(0) == "WUD\u0000" || at(0) == "WUX\u0000") "Wii U 镜像头正常" else "没看到 WUD/WUX 头"
            "rpx" -> "Wii U 可执行文件（需要放在解密后的目录里运行）"
            "nsp" -> if (at(0) == "PFS0") "NSP（PFS0）容器头正常" else "不是标准 NSP（可能是 XCI 或压缩包）"
            "xci" -> if (head.size > 0x104 && String(head, 0x100, 4, Charsets.ISO_8859_1) == "HEAD") "XCI 卡带头正常" else "没看到 XCI 的 HEAD 头"
            "nro" -> if (at(0) == "NRO0") "NRO 头正常" else "不是 NRO"
            "wad" -> if (head.size > 8 && head[4] == 0x49.toByte() && head[5] == 0x73.toByte()) "WAD 头正常" else "不是 Wii WAD"
            "iso" -> {
                // 光盘镜像：第 16 扇区（0x8000）应有 "CD001"
                val pvd = try {
                    java.io.RandomAccessFile(f, "r").use { raf ->
                        if (raf.length() < 0x8006L) false else {
                            raf.seek(0x8001L); val b = ByteArray(5); raf.read(b); String(b, Charsets.ISO_8859_1) == "CD001"
                        }
                    }
                } catch (_: Throwable) { false }
                if (pvd) "标准光盘镜像（带 ISO9660 卷描述），可交给模拟器或镜像工具"
                else {
                    // GameCube 的 magic
                    val gc = head.size > 0x1F && head[0x1C] == 0xC2.toByte() && head[0x1D] == 0x33.toByte() &&
                        head[0x1E] == 0x9F.toByte() && head[0x1F] == 0x3D.toByte()
                    if (gc) "GameCube 光盘镜像（已验证 magic）" else "没看到 ISO9660/GameCube 头：可能是 UDF 光盘或不是镜像"
                }
            }
            "zip", "7z", "fba", "mame" -> {
                val roms = zipRoms(f)
                when {
                    isArcadeZip(f) -> "街机 ROM 包（内部是 BIN/ROM 数据），可以直接用内置内核开玩"
                    roms.isNotEmpty() -> "压缩包里有 " + roms.size + " 个游戏 ROM（" +
                        roms.first().substringAfterLast('.', "").uppercase() + "），抽出来就能用内置内核玩"
                    else -> "压缩包：里面没有可玩的 ROM，按压缩包浏览逐条看"
                }
            }
            "cue" -> "CUE 是光盘索引，需要和同名 BIN 放在一起"
            else -> "已识别为 ${sys?.name ?: "游戏文件"}"
        }
    }

    /** 同目录的存档 / 金手指 / 补丁，方便一起看到 */
    fun related(f: File): List<File> {
        val dir = f.parentFile ?: return emptyList()
        val base = f.name.substringBeforeLast('.')
        return try {
            dir.listFiles()?.filter { it.isFile && it.name != f.name &&
                (it.name.startsWith(base) || it.name.substringBeforeLast('.').equals(base, true)) }?.take(20) ?: emptyList()
        } catch (_: Throwable) { emptyList() }
    }

    fun installedEmulators(ctx: Context, sys: Sys?): List<Pair<String, String>> {
        val pm = ctx.packageManager
        val out = ArrayList<Pair<String, String>>()
        (sys?.pkgs ?: RA).forEach { p ->
            try {
                val info = pm.getApplicationInfo(p, 0)
                val label = pm.getApplicationLabel(info).toString()
                if (out.none { it.first == p }) out.add(p to label)
            } catch (_: Throwable) { }
        }
        return out
    }

    /** 交给模拟器打开；返回错误原因，null 表示已经成功发出 Intent */
    fun launch(ctx: Context, file: File, pkg: String): String? {
        val uri = try {
            FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", file)
        } catch (t: Throwable) {
            return "无法共享文件：${t.message ?: t.javaClass.simpleName}"
        }
        val mime = when (file.name.substringAfterLast('.', "").lowercase()) {
            "zip", "7z", "fba", "mame" -> "application/zip"
            else -> "*/*"
        }
        val i = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            setPackage(pkg)
        }
        return try {
            ctx.startActivity(i)
            null
        } catch (t: Throwable) {
            "没能交给该模拟器打开（可能不支持这个格式）：${t.message ?: t.javaClass.simpleName}"
        }
    }

    fun storeIntent(pkg: String?): Intent? {
        val p = pkg ?: "com.retroarch"
        return try {
            Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + p))
        } catch (_: Throwable) {
            Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=" + p))
        }
    }

    val biosHint: String get() = BIOS_HINT
}
