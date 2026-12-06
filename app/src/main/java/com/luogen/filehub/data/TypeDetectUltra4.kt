package com.luogen.filehub.data

/**
 * 第四批：把主流软件的真实私有后缀补齐（音频工作站/视频剪辑/相机 RAW/办公模板/模拟器镜像/
 * 主机 ROM/Minecraft/UE/上古卷轴/GIS/天文与校验卷）。每一条都先和前面所有表做过比对，
 * 已存在的直接丢弃——不会出现同一个后缀给出两种说明。
 */
object TypeDetectUltra4 {
    val U4_IMAGE = setOf(
        "act", "artrage", "bmp2", "gbr2", "ggr", "gih",
        "jxl2", "paint", "pat2", "psb2", "rebelle", "xcf2",
    )
    val U4_VIDEO = setOf(
        "braw2", "cpr2", "dpx2", "exr2", "fcp", "fcproj",
        "hdr3", "m3u8s", "m3u8x", "mxf2", "r3d2", "wtv2",
    )
    val U4_AUDIO = setOf(
        "amb", "band2", "caf2", "dbm", "gp4", "gp5",
        "gpk", "gpx5", "logic", "ly2", "mptm", "nkm",
        "peak", "psm", "pt3", "reapeaks", "rmt", "song",
        "wv2", "xmeml", "xrns",
    )
    val U4_MISC = setOf(
        "chf", "ciso", "dtorrent", "esl", "gdb2", "kf",
        "litematic", "magnet2", "mbtiles2", "mca", "mcaddon", "mcpack",
        "mctemplate", "mcworld", "mdb2", "nbt", "nif", "schem",
        "schematic", "sgb", "shx2", "sid2",
    )
    val U4_DOC = setOf(
        "aqt", "cpf", "doc2", "gul", "pmd2", "ptx2",
        "rt2", "rtf2", "show", "wb2", "wq1",
    )

    val LABELS: Map<String, String> = mapOf(
        "amb" to "Ambisonic 音频",
        "band2" to "Band-in-a-Box 歌曲",
        "caf2" to "Core Audio 格式",
        "dbm" to "DigiBoil 模块",
        "gp4" to "Guitar Pro 4 谱",
        "gp5" to "Guitar Pro 5 谱",
        "gpk" to "Guitar Pro 谱",
        "gpx5" to "Guitar Pro 6 谱",
        "logic" to "Logic Pro 工程",
        "ly2" to "LilyPond 乐谱源码",
        "mptm" to "OpenMPT 工程",
        "nkm" to "Kontakt 多层音色",
        "peak" to "波形峰值缓存",
        "psm" to "ProTracker 模块",
        "pt3" to "ProTracker 3 模块",
        "reapeaks" to "REAPER 波形缓存",
        "rmt" to "RMT 音乐",
        "song" to "Studio One 歌曲",
        "wv2" to "WavPack 音频",
        "xmeml" to "FCP XML 剪辑表",
        "xrns" to "Renoise 工程",
        "braw2" to "Blackmagic 素材",
        "cpr2" to "Cineon 序列",
        "dpx2" to "DPX 序列",
        "exr2" to "EXR 序列",
        "fcp" to "Final Cut 工程",
        "fcproj" to "Final Cut 工程",
        "hdr3" to "HDR 序列",
        "m3u8s" to "HLS 播放列表",
        "m3u8x" to "HLS 播放列表",
        "mxf2" to "MXF 广播封装",
        "r3d2" to "RED 素材",
        "wtv2" to "Windows 录制电视",
        "act" to "Photoshop 颜色表",
        "artrage" to "ArtRage 画稿",
        "bmp2" to "BMP 位图",
        "gbr2" to "GIMP 笔刷",
        "ggr" to "GIMP 渐变",
        "gih" to "GIMP 画笔管",
        "jxl2" to "JPEG XL 图像",
        "paint" to "Paint 画稿",
        "pat2" to "Photoshop 图案",
        "psb2" to "Photoshop 大文档",
        "rebelle" to "Rebelle 画稿",
        "xcf2" to "GIMP 工程",
        "aqt" to "AQT 字幕",
        "cpf" to "字幕位置表",
        "doc2" to "Word 旧文档",
        "gul" to "HWP 模板",
        "pmd2" to "PageMaker 文档",
        "ptx2" to "Pro Tools 工程",
        "rt2" to "RealText 字幕",
        "rtf2" to "RTF 文档",
        "show" to "HWP 演示",
        "wb2" to "Quattro Pro 表",
        "wq1" to "Quattro Pro 表",
        "chf" to "Fairchild ROM",
        "ciso" to "PSP CSO 镜像",
        "dtorrent" to "种子",
        "esl" to "上古卷轴 轻量插件",
        "gdb2" to "Esri 地理数据库",
        "kf" to "NetImmerse 动画",
        "litematic" to "Litematica 蓝图",
        "magnet2" to "磁力链接",
        "mbtiles2" to "地图瓦片库",
        "mca" to "Minecraft 区块",
        "mcaddon" to "Minecraft 附加包",
        "mcpack" to "Minecraft 资源包",
        "mctemplate" to "Minecraft 模板",
        "mcworld" to "Minecraft 世界",
        "mdb2" to "Esri 个人地理数据库",
        "nbt" to "Minecraft NBT 数据",
        "nif" to "NetImmerse 模型",
        "schem" to "Minecraft 蓝图",
        "schematic" to "Minecraft 蓝图",
        "sgb" to "Super GameBoy ROM",
        "shx2" to "Shapefile 索引",
        "sid2" to "MrSID 遥感影像",
    )

    fun label(e: String): String? = LABELS[e]

    fun allKeys(): Set<String> = LABELS.keys
}
