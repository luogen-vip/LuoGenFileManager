package com.luogen.filehub.data

/**
 * 内置内核清单。lib 名字就是打进 APK 的原生库名（libcore_xxx.so）。
 * exts 用来按后缀直接命中；short 用来按机型兜底。
 */
data class RetroCore(
    val id: String,
    val lib: String,
    val label: String,
    val engine: String,
    val exts: Set<String> = emptySet(),
    /** 需要 GPU 上下文（GLES）的内核：内置前端暂只做软件渲染，这类先交给外部模拟器 */
    val gpu: Boolean = false,
    val note: String = ""
)

object RetroCores {

    val cores: List<RetroCore> = listOf(
        RetroCore("nestopia", "libcore_nestopia.so", "FC / 红白机", "Nestopia", setOf("nes", "unf", "unif", "fds")),
        RetroCore("fceumm", "libcore_fceumm.so", "FC / 红白机", "FCEUltra", setOf()),
        RetroCore("snes9x", "libcore_snes9x.so", "SFC / 超级任天堂", "Snes9x", setOf("sfc", "smc", "swc", "fig", "bs")),
        RetroCore("gambatte", "libcore_gambatte.so", "Game Boy / GBC", "Gambatte", setOf("gb", "gbc")),
        RetroCore("mgba", "libcore_mgba.so", "GBA 掌机", "mGBA", setOf("gba")),
        RetroCore("melonds", "libcore_melonds.so", "NDS 双屏", "melonDS", setOf("nds")),
        RetroCore("genesis", "libcore_genesis_plus_gx.so", "世嘉 MD / SMS / GG", "Genesis Plus GX", setOf("gen", "smd", "sms", "gg", "sg")),
        RetroCore("picodrive", "libcore_picodrive.so", "世嘉 32X / MD", "PicoDrive", setOf("32x", "md")),
        RetroCore("pce", "libcore_mednafen_pce_fast.so", "PC Engine / PCE CD", "Beetle PCE Fast", setOf("pce")),
        RetroCore("sgx", "libcore_mednafen_supergrafx.so", "PC Engine SuperGrafx", "Beetle SuperGrafx", setOf("sgx")),
        RetroCore("ngp", "libcore_mednafen_ngp.so", "Neo Geo Pocket", "Beetle NGP", setOf("ngp", "ngc")),
        RetroCore("handy", "libcore_handy.so", "Atari Lynx", "Handy", setOf("lnx")),
        RetroCore("stella", "libcore_stella2014.so", "Atari 2600", "Stella 2014", setOf("a26", "2600")),
        RetroCore("prosystem", "libcore_prosystem.so", "Atari 7800", "ProSystem", setOf("a78", "7800")),
        RetroCore("a5200", "libcore_a5200.so", "Atari 5200", "Atari800", setOf("a52")),
        RetroCore("vb", "libcore_mednafen_vb.so", "Virtual Boy", "Beetle VB", setOf("vb")),
        RetroCore("wswan", "libcore_mednafen_wswan.so", "WonderSwan", "Beetle WonderSwan", setOf("ws", "wsc")),
        RetroCore("vecx", "libcore_vecx.so", "Vectrex", "VecX", setOf("vec")),
        RetroCore("intv", "libcore_freeintv.so", "Intellivision", "FreeIntv", setOf("int")),
        RetroCore("pcsx", "libcore_pcsx_rearmed.so", "PS1 /  PlayStation", "PCSX-ReARMed", setOf("cue", "pbp", "img", "ccd", "mds", "chd", "toc")),
        RetroCore("mupen", "libcore_mupen64plus_next_gles2.so", "N64", "Mupen64Plus-Next", setOf("n64", "z64", "v64", "ndd"), gpu = true),
        RetroCore("flycast", "libcore_flycast.so", "Dreamcast / Naomi", "Flycast", setOf("gdi", "cdi", "chd"), gpu = true),
        RetroCore("ppsspp", "libcore_ppsspp.so", "PSP", "PPSSPP", setOf("cso", "iso"), gpu = true),
        RetroCore("fbneo", "libcore_fbneo.so", "街机（FBNeo）", "FBNeo", setOf("zip", "fba", "mame")),
        RetroCore("mame", "libcore_mame2003_plus.so", "街机（MAME 2003+）", "MAME 2003-Plus", setOf()),
        RetroCore("citra", "libcore_citra.so", "3DS", "Citra", setOf("3ds", "cci", "cxi", "3dsx"), gpu = true),
        RetroCore("dolphin", "libcore_dolphin.so", "GameCube / Wii", "Dolphin", setOf("wbfs", "wia", "rvz", "gcm", "wad"), gpu = true),
        RetroCore("pcsx2", "libcore_pcsx2.so", "PS2", "PCSX2", emptySet(), gpu = true),
        RetroCore("yabause", "libcore_yabasanshiro.so", "Saturn", "YabaSanshiro", emptySet(), gpu = true)
    )

    private val exts: Map<String, RetroCore> = buildMap {
        cores.forEach { c -> c.exts.forEach { put(it, c) } }
    }

    private val byId = cores.associateBy { it.id }

    /** 按后缀命中（md 有 Markdown 歧义，不自动命中，交给机型判断） */
    fun coreFor(path: String): RetroCore? {
        val lower = path.lowercase()
        val e = lower.substringAfterLast('.', "")
        // .iso 不再靠“目录里有没有 psp”这种猜测，交给 DiscProbe 读卷描述符判断平台
        if (e == "cso") return byId["ppsspp"]
        if (e == "md") return null
        // .iso / .chd 同一个后缀能装 PS1、PS2、PSP、DC 任何平台，只按后缀配内核必然配错：
        // 一律交给 DiscProbe 读盘判定（coreForDisc），不再在这里瞎猜
        if (e == "iso" || e == "chd") return null
        return exts[e]
    }

    /**
     * 光盘镜像到底该用哪个内核：先读卷描述符/根目录（DiscProbe），
     * 是 PSP 才给 PPSSPP，是 PS1 给 PCSX，是数据盘就返回 null（只浏览，不启动模拟器）。
     */
    fun coreForDisc(f: java.io.File): RetroCore? {
        val e = f.name.substringAfterLast('.', "").lowercase()
        if (e in setOf("iso", "img", "cso", "pbp", "ccd", "cue", "mdf", "mds", "chd", "gdi", "bin", "toc")) {
            val p = DiscProbe.probe(f)
            if (p.isDisc) return p.coreId?.let { byId[it] }
            // .img 可能是真图片、.bin 可能是普通二进制：认不出光盘就不进模拟器
            if (e == "img" || e == "bin") return null
        }
        return coreFor(f.absolutePath)
    }

    /** 压缩包：里面是 .gba 就给 mGBA，是街机 romset 才给 FBNeo，看不出就 null */
    fun coreForZip(zip: java.io.File): RetroCore? {
        if (GameRom.isArcadeZip(zip)) return byId["fbneo"] ?: byId["mame"]
        val inner = GameRom.zipRoms(zip).firstOrNull()?.substringAfterLast('.', "")?.lowercase() ?: return null
        return when (inner) {
            "nes", "unf", "unif", "fds" -> byId["nestopia"] ?: byId["fceumm"]
            else -> coreFor("x." + inner)
        }
    }

    /** 按机型兜底 */
    fun coreForSystem(short: String, ext: String): RetroCore? {
        val e = ext.lowercase()
        when (short) {
            "NES" -> return byId["nestopia"] ?: byId["fceumm"]
            "SNES" -> return byId["snes9x"]
            "GB", "GBC" -> return byId["gambatte"]
            "GBA" -> return byId["mgba"]
            "NDS" -> return byId["melonds"]
            "3DS" -> return byId["citra"]
            "N64" -> return byId["mupen"]
            "MD" -> return if (e == "32x") byId["picodrive"] else byId["genesis"]
            "PCE" -> return if (e == "sgx") byId["sgx"] else byId["pce"]
            "NGP" -> return byId["ngp"]
            "VB" -> return byId["vb"]
            "LYNX" -> return byId["handy"]
            "ATARI" -> return when (e) {
                "a52" -> byId["a5200"]
                "a78", "7800" -> byId["prosystem"]
                else -> byId["stella"]
            }
            "GC/Wii" -> return byId["dolphin"]
            "PSP" -> return byId["ppsspp"]
            "DISC" -> return byId["pcsx"]
            "ARCADE" -> return byId["fbneo"] ?: byId["mame"]
        }
        return null
    }

    /** 展示用：内置内核总数 */
    val count: Int get() = cores.size
}
