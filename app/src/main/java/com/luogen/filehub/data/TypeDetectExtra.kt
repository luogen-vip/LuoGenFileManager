package com.luogen.filehub.data

/**
 * 第二批格式识别：在 TypeDetect 原有清单之外再补一大批后缀、中文类型名和文件头特征。
 * 目标：不常见的格式也不要显示成“未知类型”，能认出来的都给出准确叫法。
 */
object TypeDetectExtra {

    val IMAGE_EXT = setOf(
        "bpg", "svgz", "xpm", "xbm", "xwd", "emf", "wmf", "dib", "rle", "jbig", "jbg", "jb2",
        "hdp", "wdp", "jxr", "hif", "heifs", "heics", "avifs", "mng", "jng", "fpx", "pnm",
        "pam", "pfm", "ras", "sun", "six", "sgi", "rgb", "rgba", "bw", "int", "inta", "vda",
        "icb", "vst", "pix", "pct", "pict", "pic", "img", "tim", "spu", "viff", "kra",
        "ora", "mypaint", "clip", "csp", "sai2", "pdn", "ora2", "pdn2", "msp", "dib2"
    )

    val VIDEO_EXT = setOf(
        "m2t", "tp", "trp", "pva", "nsv", "nut", "roq", "h261", "h263", "mjpeg", "mjpg",
        "m4s", "ismv", "wtv", "dvr-ms", "mk3d", "bik", "smk", "bk2", "usm", "vp6", "mve",
        "dxv", "rpl", "str", "pss", "vro", "tod", "hdmov", "gxf", "lxf", "mvi", "sdv",
        "3gpp2", "mlv", "cine", "crm", "mxf", "mts", "m2ts", "avchd", "svi", "dvr"
    )

    val AUDIO_EXT = setOf(
        "alac", "dtshd", "dtsma", "truehd", "vqf", "aa", "aax", "m4p", "s16", "sou",
        "sbx", "smp", "sph", "sw", "ulw", "gsrt", "iklax", "ivs", "mmf", "mseq", "msv",
        "pcm", "rf64", "w64", "wvc", "8svx", "cda", "mogg", "mpga", "oga", "ra", "rm",
        "sd2", "snd", "ssnd", "voc", "vox", "wavpack", "wvpk", "dff", "dsf", "opus2",
        "m4b", "m4r", "mka", "spx", "amr", "awb"
    )

    val DOC_EXT = setOf(
        "dot", "dotx", "wbk", "xlr", "xlc", "xlt", "pps", "pot", "sxi", "fodt", "fods",
        "fodp", "fodg", "fodc", "fodf", "wiki", "mediawiki", "creole", "pod", "pod6",
        "rdoc", "texi", "info", "roff", "troff", "nroff", "ps", "epub3", "fbz", "fb3",
        "htmlz", "snb", "tcr", "pml", "zabw", "ipynb", "rmd", "qmd", "sas", "sps",
        "do", "ado", "mat", "rdata", "rds", "h5", "hdf5", "nc", "nc4", "fits", "fts",
        "bibtex", "endnote", "enw", "ris", "nbib", "rdfa", "doctree", "sgml", "dtd",
        "xsd", "wsdl", "xslt", "xsl", "fo", "fodt2", "odttf", "xhtml", "xht", "mhtml",
        "mht", "webarchive", "har", "sitemap", "atom", "rss", "opml", "tiddler",
        "taskpaper", "todo", "todoist", "choreo", "todo2", "kanban", "kanban2",
        "form", "frm", "frm2", "rep", "rpt", "qrp", "jrxml", "rdlc", "rpx", "srw2"
    )

    val ARCHIVE_EXT = setOf(
        "taz", "lzop", "lzo", "sz", "arc", "ark", "bh", "paq", "zpaq", "lrz", "lzip",
        "msi", "msp", "msm", "appx", "appxbundle", "msix", "msixbundle", "vsix", "nupkg",
        "xpi", "gem", "ipa", "hap", "hsp", "apkl", "xap", "appxupload", "mpkg", "run",
        // 软盘/磁盘镜像是“镜像”，不是压缩包；放这里会被解压器当压缩包打开并报错。
        // adf/d64/d71/d81/atr 等由下面的镜像扩展名表接管。

        "tap", "tzx", "cpr", "rpm2", "pk3", "pk4", "wad", "pak", "vpk", "bsa", "ba2",
        "love2", "nut2", "rpa2", "sb3", "oxt", "odc", "odf", "odg", "odi", "odm",
        "sdc", "sxc", "sfc", "tz2", "txz2", "tlz2", "tzst2"
    )

    val TEXT_EXT = setOf(
        "ipynb", "rmd", "qmd", "wiki", "mediawiki", "creole", "pod", "rdoc", "texi",
        "info", "roff", "troff", "nroff", "sgml", "dtd", "xsd", "wsdl", "xslt", "xsl",
        "xhtml", "xht", "mhtml", "har", "atom", "rss", "opml", "todo", "srv", "service2",
        "desktop2", "logging", "journal", "journald", "yaml2", "yml2", "cson", "ron",
        "kdl", "tap2", "proto3", "thrift", "avdl", "capnp", "fbs", "smithy", "raml",
        "openapi", "swagger", "asyncapi", "plantuml2", "mermaid2", "dot", "gv",
        "reg2", "inf", "inx", "nsi", "nsh", "iss", "wxs", "wxi", "msi2"
    )

    /** 字体 / 数据库 / 证书 / 磁盘镜像 / 字幕等：只做准确命名，不硬塞进图片视频分类 */
    val LABELS: Map<String, String> = mapOf(
        // 字体
        "ttf" to "字体文件 · TTF", "otf" to "字体文件 · OTF", "ttc" to "字体集合 · TTC",
        "woff" to "网页字体 · WOFF", "woff2" to "网页字体 · WOFF2", "eot" to "网页字体 · EOT",
        "pfb" to "字体文件 · Type1", "pfm" to "字体文件 · Type1 度量", "dfont" to "字体文件 · DFONT",
        "bdf" to "点阵字体 · BDF", "pcf" to "点阵字体 · PCF", "fon" to "字体文件 · FON",
        // 数据库 / 数据
        "sqlite" to "SQLite 数据库", "sqlite3" to "SQLite 数据库", "db" to "数据库文件",
        "db3" to "数据库文件", "mdb" to "Access 数据库", "accdb" to "Access 数据库",
        "dbf" to "dBase 数据库", "parquet" to "列式数据 · Parquet", "avro" to "数据文件 · Avro",
        "orc" to "列式数据 · ORC", "realm" to "Realm 数据库", "leveldb" to "LevelDB 数据",
        // 证书 / 密钥
        "pem" to "证书 / 密钥 · PEM", "crt" to "安全证书 · CRT", "cer" to "安全证书 · CER",
        "der" to "安全证书 · DER", "p12" to "证书包 · P12", "pfx" to "证书包 · PFX",
        "jks" to "密钥库 · JKS", "keystore" to "密钥库", "csr" to "证书请求 · CSR",
        "gpg" to "加密文件 · GPG", "pgp" to "加密文件 · PGP", "asc" to "签名 / 密钥 · ASC",
        "kdbx" to "密码库 · KDBX", "keychain" to "钥匙串",
        // 磁盘 / 镜像
        "iso" to "光盘镜像 · ISO", "img" to "磁盘镜像 · IMG", "dmg" to "苹果磁盘镜像 · DMG",
        "vhd" to "虚拟硬盘 · VHD", "vhdx" to "虚拟硬盘 · VHDX", "vmdk" to "虚拟硬盘 · VMDK",
        "qcow" to "虚拟磁盘 · QCOW", "qcow2" to "虚拟磁盘 · QCOW2", "wim" to "系统镜像 · WIM",
        "esd" to "系统镜像 · ESD", "swm" to "系统镜像分卷 · SWM", "vdi" to "虚拟硬盘 · VDI",
        "ova" to "虚拟设备 · OVA", "ovf" to "虚拟设备描述 · OVF", "vbox" to "虚拟机配置 · VBOX",
        "sparseimage" to "稀疏磁盘镜像", "toast" to "光盘镜像 · Toast", "nrg" to "光盘镜像 · NRG",
        "mdf" to "光盘镜像 · MDF", "mds" to "光盘镜像 · MDS", "ccd" to "光盘镜像 · CCD",
        "bin" to "光盘镜像 · BIN", "cue" to "光盘镜像索引 · CUE", "cdi" to "光盘镜像 · CDI",
        // 字幕 / 时间轴
        "srt" to "字幕 · SRT", "ass" to "字幕 · ASS", "ssa" to "字幕 · SSA",
        "vtt" to "字幕 · WebVTT", "sub" to "字幕 · SUB", "idx" to "字幕索引 · IDX",
        "smi" to "字幕 · SAMI", "lrc" to "歌词 · LRC", "ttml" to "字幕 · TTML",
        "dfxp" to "字幕 · DFXP", "sbv" to "字幕 · SBV", "sami" to "字幕 · SAMI",
        // 种子 / 下载
        "torrent" to "BT 种子", "magnet" to "磁力链接", "meta4" to "下载元数据 · Metalink",
        "part" to "未下载完成", "crdownload" to "Chrome 未完成下载", "download" to "未完成下载",
        "!ut" to "未完成下载",
        // 邮件 / 通讯录
        "eml" to "邮件 · EML", "msg" to "邮件 · Outlook MSG", "mbox" to "邮件归档 · MBOX",
        "emlx" to "邮件 · EMLX", "vcf" to "联系人 · vCard", "ics" to "日历 · iCalendar",
        // 安装包 / 应用
        "apk" to "APK 安装包", "xapk" to "XAPK 安装包（含数据）", "apks" to "APKS 分包安装包",
        "apkm" to "APKM 分包安装包", "aab" to "Android App Bundle",
        "ipa" to "iOS 安装包", "exe" to "Windows 程序", "msi" to "Windows 安装包",
        "dmg" to "macOS 磁盘镜像", "pkg" to "macOS 安装包", "deb" to "Debian 安装包",
        "rpm" to "RPM 安装包", "appimage" to "Linux 便携程序", "flatpak" to "Flatpak 包",
        "snap" to "Snap 包", "app" to "macOS 应用包", "jar" to "Java 包 · JAR",
        // 常用媒体细分
        "flac" to "无损音频 · FLAC", "alac" to "无损音频 · ALAC", "ape" to "无损音频 · APE",
        "wav" to "无损音频 · WAV", "aiff" to "无损音频 · AIFF", "dsf" to "DSD 音频",
        "dff" to "DSD 音频", "opus" to "音频 · Opus", "m4a" to "音频 · M4A（AAC）",
        "mp3" to "音频 · MP3", "aac" to "音频 · AAC", "ogg" to "音频 · Ogg",
        "wma" to "音频 · WMA", "amr" to "录音 · AMR",
        "heic" to "照片 · HEIC", "heif" to "照片 · HEIF", "avif" to "照片 · AVIF",
        "webp" to "图片 · WebP", "svg" to "矢量图 · SVG", "psd" to "PSD 工程文件",
        "dng" to "相机原始照片 · DNG", "cr2" to "相机原始照片 · CR2", "cr3" to "相机原始照片 · CR3",
        "nef" to "相机原始照片 · NEF", "arw" to "相机原始照片 · ARW", "raf" to "相机原始照片 · RAF",
        "mkv" to "视频 · MKV", "mp4" to "视频 · MP4", "mov" to "视频 · MOV",
        "webm" to "视频 · WebM", "avi" to "视频 · AVI", "flv" to "视频 · FLV",
        "rmvb" to "视频 · RMVB", "m3u8" to "视频播放列表 · M3U8", "ts" to "视频 · MPEG-TS",
        // 压缩细分
        "zip" to "压缩包 · ZIP", "rar" to "压缩包 · RAR", "7z" to "压缩包 · 7Z",
        "tar" to "打包文件 · TAR", "gz" to "压缩包 · GZIP", "xz" to "压缩包 · XZ",
        "zst" to "压缩包 · Zstandard", "lz4" to "压缩包 · LZ4", "bz2" to "压缩包 · BZIP2"
    )

    fun labelOf(ext: String): String? = LABELS[ext]

    /** 用文件头再认一批：给没有后缀或后缀被改过的文件兜底 */
    fun magicOf(b: ByteArray): String? {
        if (b.size < 6) return null
        fun m(i: Int) = b[i].toInt() and 0xFF

        // 数据库
        if (ascii(b, 0, 15) == "SQLite format 3") return "sqlite"
        // Office 97-2003（doc/xls/ppt/msi 都是 OLE2）：交给后面的深识别再分具体类型
        if (m(0) == 0xD0 && m(1) == 0xCF && m(2) == 0x11 && m(3) == 0xE0) return "ole2"
        // 字体
        if (ascii(b, 0, 4) == "OTTO") return "otf"
        if (ascii(b, 0, 4) == "wOFF") return "woff"
        if (ascii(b, 0, 4) == "wOF2") return "woff2"
        if (ascii(b, 0, 4) == "ttcf") return "ttc"
        if (m(0) == 0x00 && m(1) == 0x01 && m(2) == 0x00 && m(3) == 0x00) return "ttf"
        // 音频细分
        if (ascii(b, 0, 4) == "MThd") return "mid"
        if (ascii(b, 0, 4) == "FORM" && (ascii(b, 8, 12) == "AIFF" || ascii(b, 8, 12) == "AIFC")) return "aiff"
        if (ascii(b, 0, 5) == "#!AMR") return "amr"
        if (ascii(b, 0, 4) == "MAC ") return "ape"
        if (ascii(b, 0, 4) == "wvpk") return "wv"
        if (ascii(b, 0, 4) == "DSD ") return "dsf"
        if (ascii(b, 0, 4) == "FRM8") return "dff"
        // 视频 / 动画
        if (ascii(b, 0, 3) == "FLV") return "flv"
        if (ascii(b, 0, 3) == "FWS" || ascii(b, 0, 3) == "CWS" || ascii(b, 0, 3) == "ZWS") return "swf"
        // 压缩 / 安装包
        if (ascii(b, 0, 4) == "MSCF") return "cab"
        if (ascii(b, 0, 7) == "!<arch>") {
            return if (ascii(b, 8, 21).startsWith("debian-binary")) "deb" else "ar"
        }
        if (m(0) == 0xED && m(1) == 0xAB && m(2) == 0xEE && m(3) == 0xDB) return "rpm"
        if (m(0) == 0x28 && m(1) == 0xB5 && m(2) == 0x2F && m(3) == 0xFD) return "zst"
        if (m(0) == 0x04 && m(1) == 0x22 && m(2) == 0x4D && m(3) == 0x18) return "lz4"
        if (ascii(b, 0, 4) == "xar!") return "xar"
        if (ascii(b, 0, 4) == "Cr24") return "crx"
        if (ascii(b, 0, 5) == "MSWIM") return "wim"
        if (ascii(b, 0, 4) == "KDMV") return "vmdk"
        if (ascii(b, 0, 4) == "QFI" && m(4) == 0xFB) return "qcow2"
        // 文档
        if (ascii(b, 0, 5) == "{\\rtf") return "rtf"
        if (ascii(b, 0, 4) == "%!PS") return "ps"
        if (ascii(b, 0, 4) == "8BPS") return "psd"
        // 程序
        if (ascii(b, 0, 4) == "dex\n") return "dex"
        if (m(0) == 0xCA && m(1) == 0xFE && m(2) == 0xBA && m(3) == 0xBE) {
            val major = if (b.size >= 8) ((b[6].toInt() and 0xFF) shl 8) or (b[7].toInt() and 0xFF) else 0
            return if (major in 45..90) "class" else "macho"
        }
        if (m(0) == 0x00 && ascii(b, 1, 4) == "asm") return "wasm"
        if (m(0) == 0x7F && ascii(b, 1, 4) == "ELF") return "elf"
        return null
    }

    private fun ascii(b: ByteArray, from: Int, to: Int): String {
        val sb = StringBuilder()
        for (i in from until minOf(to, b.size)) {
            sb.append((b[i].toInt() and 0xFF).toChar())
        }
        return sb.toString()
    }
}
