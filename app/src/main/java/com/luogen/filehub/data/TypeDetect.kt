package com.luogen.filehub.data

import com.luogen.filehub.model.Cat
import com.luogen.filehub.model.extOf
import java.io.File
import java.io.RandomAccessFile

object TypeDetect {

    val IMAGE_EXT = setOf(
        "jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif",
        "tif", "tiff", "ico", "jfif", "dng", "raw", "cr2", "nef", "arw", "orf", "raf", "svg",
        "psd", "psb", "xcf", "tga", "webp2", "hdr", "exr", "jxl", "jp2", "j2k", "pbm", "pgm", "ppm", "xbm", "wbmp",
        "apng", "jpe", "cur", "ani", "icns", "heics", "avifs", "dds",
        "cr3", "crw", "dc2", "dcr", "k25", "kdc", "mos", "mrw", "pef", "srw", "x3f", "rw2", "erf", "mef", "iiq", "3fr",
        "pnm", "pcx", "sgi", "rgba", "dpx", "cin", "qoi", "hdr", "exr",
        "ff", "farbfeld", "targa", "pam"
    )

    val VIDEO_EXT = setOf(
        "mp4", "mkv", "avi", "mov", "wmv", "flv", "webm", "m4v", "3gp", "ts",
        "rmvb", "rm", "mpg", "mpeg", "vob", "asf", "ogv", "m2ts", "f4v", "divx", "mts",
        "mxf", "m2v", "m1v", "3g2", "3gpp", "qt", "yuv", "h264", "h265", "hevc", "vp9", "av1", "ts",
        "m3u8", "mpd", "dv", "f4p", "ogm", "rmhd", "swf", "viv", "amv", "cavs",
        "mpv", "y4m", "ivf", "264", "265", "vp8", "vvc", "m2p", "mpe", "r3d", "braw", "ari"
    )

    val AUDIO_EXT = setOf(
        "mp3", "wav", "flac", "aac", "m4a", "ogg", "oga", "opus", "wma", "amr",
        "ape", "aiff", "aif", "mid", "midi", "mka", "ac3", "dts", "m4b", "caf", "ra",
        "m4r", "amr-wb", "awb", "tta", "wv", "mpc", "spx", "gsm", "voc", "au", "snd", "3ga", "aob",
        "aifc", "mp4a", "dsf", "dff", "m3u", "pls", "xspf", "wpl", "cue", "kar", "smf", "mod", "xm", "it", "s3m",
        "eac3", "thd", "mlp", "m4b", "m4r", "mp2", "mpa", "tak", "ofr", "ofs", "dss", "ds2", "msv", "vox", "sam", "dct"
    )

    val DOC_EXT = setOf(
        "pdf", "txt", "md", "markdown", "doc", "docx", "xls", "xlsx", "ppt", "pptx",
        "csv", "tsv", "rtf", "odt", "ods", "odp", "epub", "mobi", "azw3", "json",
        "xml", "html", "htm", "log", "ini", "yaml", "yml", "toml", "conf", "cfg",
        "java", "kt", "py", "js", "ts", "css", "sh", "bat", "c", "cpp", "h", "go",
        "rs", "php", "sql", "properties", "gradle", "gitignore", "license",
        "tex", "latex", "xps", "oxps", "djvu", "chm", "pages", "numbers", "key", "wps", "et", "dps",
        "uof", "srt", "vtt", "lrc", "ass", "ssa", "sub", "nfo", "rst", "textile", "org", "adoc",
        "env", "dockerfile", "makefile", "cmake", "mk", "babelrc", "editorconfig", "lock",
        "kts", "dart", "swift", "m", "mm", "scala", "groovy", "lua", "pl", "pm", "r", "jl", "vb", "cs", "fs",
        "asm", "s", "v", "sv", "vh", "vlog", "proto", "graphql", "gql", "vue", "svelte", "astro", "jsx", "tsx",
        "json5", "jsonc", "hjson", "ndjson", "geojson", "csv", "tsv", "ps1", "psm1", "vbs", "vbe", "wsf", "reg",
        "url", "webloc", "ics", "vcf", "eml", "msg", "mbox", "oft", "emlx", "nws",
        "vsd", "vsdx", "pub", "one", "onetoc2", "mpp", "xmind", "drawio", "mmd", "plantuml", "puml",
        "fb2", "lit", "pdb", "cbz", "cbr", "cb7", "kepub", "ibooks",
        "psb", "kra", "clip", "sai", "ai", "indd", "sketch", "fig", "xd", "cdr", "eps", "afdesign", "afphoto", "afpub",
        // 数据库/列式数据不是文本，别塞进文档筛选器
        "npmrc", "yarnrc", "gemfile", "podfile", "vagrantfile", "jenkinsfile", "htaccess", "htpasswd",
        "repo", "service", "timer", "socket", "desktop", "plist", "strings", "storyboard", "xib", "resx", "rc",
        "diff", "patch", "rej", "orig", "bak", "tmp", "part", "crdownload", "download",
        "docm", "dotm", "docxf", "xlsm", "xltm", "xlam", "pptm", "potm", "ppam", "ppsx", "ppsm",
        "sldx", "sldm", "pages", "numbers", "key", "hwp", "hwpx", "wps", "et", "dps", "ofd",
        "xps", "oxps", "one", "onetoc2", "epub", "mobi", "azw", "azw3", "fb2", "cbz", "cbr",
        "cb7", "djvu", "lit", "tex", "ltx", "bib", "typ", "cls", "sty", "ris", "enw", "nbib",
        "sla", "scd", "kepub", "ibooks", "pdb", "xmind", "mmd", "puml", "drawio", "mpp", "gantt", "mermaid",
        "d.ts", "min.js", "min.css", "user.js", "user.css", "schema.json",
        "xlsb", "dotx", "potx", "xltx", "xltm", "thmx", "odc", "odb", "odf", "odg", "odi", "odm",
        "ott", "ots", "otp", "otg", "otm", "kfx", "prc", "ceb", "xeb", "lrf", "rb", "acsm",
        "enex", "xoj", "joplin", "note", "gnote", "zim", "tldr", "man", "me", "diz",
        "abw", "gnumeric", "sxw", "sxc", "sxi", "sxd", "stw", "stc", "sti", "sdd", "sdp", "vor",
        "hpp", "hh", "hxx", "cxx", "cc", "c++", "ipp", "inl", "tpp", "txx", "nasm",
        "wat", "ll", "cu", "cuh", "hip", "sol", "move", "cairo", "vy", "rego",
        "tf", "tfvars", "hcl", "nix", "dhall", "jsonnet", "libsonnet", "graphqls",
        "ps1xml", "clixml", "http", "rest", "gyp", "gypi", "gn", "gni", "bzl", "bazel", "star",
        "mak", "ninja", "sbt", "pom", "ivy", "sln", "csproj", "fsproj", "vbproj", "vcxproj",
        "vcproj", "pbxproj", "xcconfig", "entitlements", "podspec", "gemspec", "nuspec",
        "cabal", "opam", "rockspec", "spec", "sum", "rdf", "ttl", "nt", "nq", "trig", "trix",
        "jsonld", "topojson", "kml", "gpx", "tcx", "gml", "osm", "prj", "cpg",
        "qgs", "mif", "vhdr", "vmrk", "lay", "obs", "rinex", "sp3", "clk",
        "indt", "indb", "qxp", "vsdm", "vssx", "vstx", "vssm", "vstm", "mpt", "mpx", "onepkg",
        "dbx", "msf", "emlx", "olk14", "olk15", "ldif", "vcard", "nws",
        "tpz", "topaz", "imp", "hlv", "lrs", "lrx", "ebk", "mbp",
        "sami", "jss", "mpl2", "qtxt", "bookmark", "jsonl", "psv", "hl7", "qml", "sld",
        "gtf", "gff", "gff3", "bed", "fasta", "fa", "fna", "faa", "fastq", "fq", "mzml", "mzxml",
        "gitattributes", "gitmodules", "gitconfig", "dockerignore", "editorconfig",
        "clang-format", "clang-tidy", "eslintrc", "prettierrc", "stylelintrc", "babelrc",
        "pylintrc", "flake8", "coveragerc"

    )

    val ARCHIVE_EXT = setOf(
        "zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "tbz", "xz", "txz", "zst",
        "iso", "cab", "jar", "war", "apks", "lz", "lzma", "arj", "cpio", "whl", "crx",
        "xz", "txz", "z", "lzh", "lha", "xar", "pkg", "deb", "rpm", "apkg", "xapk", "obb",
        "tar.gz", "tar.bz2", "tar.xz", "tgz", "tbz2", "zipx", "alz", "egg",
        "tar.zst", "tzst", "tar.lz4", "tlz4", "tar.br", "tbr", "tar.lz", "tar.lzma", "zstd", "lz4", "br", "rar5", "part1", "r00", "r01",
        "001", "7z.001", "zip.001", "bzip2", "gzip", "compress", "zoo", "ace", "pea", "sit", "sitx", "hqx",
        "aab", "apkm", "jar", "war", "ear", "aar", "bundle", "framework", "toast", "b5t", "b6t",
        "ccd", "mds", "mdf", "nrg", "cdi", "daa", "uif", "isz", "vhd", "vhdx", "vmdk", "qcow",
        "qcow2", "ova", "ovf", "hdd", "vbox", "pvm", "cpio", "ar", "deb", "lzma", "tlz", "z", "sfx",
        "tar.gz", "tar.bz2", "tar.xz", "tar.zst", "tar.lz4", "tar.lzma", "tar.lz", "tar.z", "tar.br",
        "7z.001", "zip.001", "rar.001", "tar.001", "tar.gz.001",
        "tar.zst.001", "tar.lz4.001", "tar.br.001",
        "tar.gz.001", "tar.bz2.001", "tar.xz.001", "tar.lzma.001", "tar.lz.001", "tar.z.001",
        "iso.001", "esd.001", "wim.001", "img.001", "bin.001", "dmg.001",
        "qcow2.001", "vmdk.001", "vhd.001", "vhdx.001", "exe.001"

    )

    val TEXT_EXT = setOf(
        "txt", "md", "markdown", "json", "xml", "html", "htm", "log", "ini", "yaml",
        "yml", "toml", "conf", "cfg", "java", "kt", "kts", "py", "js", "ts", "css",
        "sh", "bat", "c", "cpp", "h", "go", "rs", "php", "sql", "properties",
        "gradle", "csv", "tsv", "prop", "props", "buildprop", "pb", "env", "gitignore", "license", "readme", "srt", "vtt", "lrc",
        "kts", "dart", "swift", "scala", "groovy", "lua", "pl", "r", "jl", "vb", "cs", "fs", "asm", "s",
        "proto", "graphql", "gql", "vue", "svelte", "astro", "jsx", "tsx", "json5", "jsonc", "hjson", "ndjson",
        "geojson", "ps1", "psm1", "vbs", "vbe", "wsf", "reg", "url", "webloc", "ics", "vcf", "eml", "mbox",
        "diff", "patch", "desktop", "plist", "strings", "npmrc", "yarnrc", "gemfile", "podfile",
        "vagrantfile", "jenkinsfile", "htaccess", "htpasswd", "repo", "service", "timer", "socket",
        "sol", "move", "cairo", "nim", "zig", "ex", "exs", "erl", "hrl", "clj", "cljs", "hs", "lhs",
        "ml", "mli", "fsx", "pas", "pp", "dpr", "bas", "cob", "ada", "adb", "ads", "forth", "f", "for",
        "tcl", "awk", "sed", "smali", "smi",
        "d.ts", "min.js", "min.css", "user.js", "user.css", "schema.json",
        "hpp", "hh", "hxx", "cxx", "cc", "c++", "ipp", "inl", "tpp", "txx", "nasm",
        "wat", "ll", "cu", "cuh", "hip", "sol", "move", "cairo", "vy", "rego",
        "tf", "tfvars", "hcl", "nix", "dhall", "jsonnet", "libsonnet", "graphqls",
        "ps1xml", "clixml", "http", "rest", "gyp", "gypi", "gn", "gni", "bzl", "bazel", "star",
        "mak", "ninja", "sbt", "pom", "ivy", "sln", "csproj", "fsproj", "vbproj", "vcxproj",
        "vcproj", "pbxproj", "xcconfig", "entitlements", "podspec", "gemspec", "nuspec",
        "cabal", "opam", "rockspec", "spec", "sum", "rdf", "ttl", "nt", "nq", "trig", "trix",
        "jsonld", "topojson", "kml", "gpx", "tcx", "gml", "osm", "prj", "cpg",
        "qgs", "mif", "vhdr", "vmrk", "lay", "obs", "rinex", "sp3", "clk",
        "ldif", "vcard", "nws", "jsonl", "psv", "hl7", "sami", "jss", "mpl2", "qtxt", "bookmark",
        "gtf", "gff", "gff3", "bed", "fasta", "fa", "fna", "faa", "fastq", "fq", "mzml", "mzxml",
        "qml", "sld", "gitattributes", "gitmodules", "gitconfig", "dockerignore", "editorconfig",
        "clang-format", "clang-tidy", "eslintrc", "prettierrc", "stylelintrc", "babelrc",
        "pylintrc", "flake8", "coveragerc"
    )


    /** 各系统/设备专用的包、镜像、脚本类型（比通用表更细，先命中这里） */
    private val SYSTEM_EXT: Map<String, String> = mapOf(
        // 鸿蒙 HarmonyOS
        "hap" to "鸿蒙安装包 · HAP", "hsp" to "鸿蒙共享包 · HSP", "har" to "鸿蒙共享包 · HAR",
        "hpf" to "鸿蒙分包配置", "hml" to "鸿蒙页面标记 HML", "ets" to "ArkTS 源码",
        // 安卓
        "obb" to "安卓游戏数据包 · OBB", "vdex" to "安卓 VDEX 优化文件",
        "odex" to "安卓 ODEX 优化文件", "oat" to "安卓 OAT 预编译文件",
        "art" to "安卓 ART 镜像", "prof" to "安卓 ART 配置", "dm" to "安卓设备管理配置",
        "apkm" to "APKM 拆分安装包", "apks" to "APKS 拆分安装包", "xapk" to "XAPK 拆分安装包",
        // 苹果
        "msix" to "Windows MSIX 安装包", "msixbundle" to "Windows MSIX 合集包",
        "appx" to "Windows APPX 安装包", "appxbundle" to "Windows APPX 合集包",
        "appinstaller" to "Windows 安装器描述", "ipsw" to "iOS/iPadOS 固件",
        "xcarchive" to "Xcode 归档", "xcodeproj" to "Xcode 工程", "xcworkspace" to "Xcode 工作区",
        "playground" to "Swift Playground", "framework" to "苹果 Framework",
        "dylib" to "苹果动态库", "momd" to "Core Data 模型", "plist" to "苹果属性列表",
        "entitlements" to "苹果权限描述", "storyboard" to "iOS 界面文件", "xib" to "iOS 界面文件",
        "nib" to "iOS 编译界面", "scn" to "SceneKit 场景", "usdz" to "USDZ AR 模型",
        // Windows
        "vhdx" to "Hyper-V 虚拟硬盘", "vhd" to "虚拟硬盘 · VHD", "wim" to "Windows 映像 · WIM",
        "esd" to "Windows 映像 · ESD", "swm" to "Windows 拆分映像", "cab" to "Windows 压缩包 · CAB",
        "reg" to "注册表脚本", "ps1" to "PowerShell 脚本", "psm1" to "PowerShell 模块",
        "bat" to "批处理脚本", "cmd" to "命令脚本", "vbs" to "VBScript 脚本", "wsf" to "Windows 脚本",
        "hta" to "HTML 应用", "inf" to "驱动安装信息", "sys" to "Windows 驱动", "drv" to "设备驱动",
        "cpl" to "控制面板项", "scr" to "屏幕保护程序", "theme" to "Windows 主题",
        // Linux
        "deb" to "Debian/Ubuntu 安装包", "rpm" to "RedHat 系安装包", "snap" to "Snap 包",
        "flatpak" to "Flatpak 包", "appimage" to "AppImage 程序", "service" to "systemd 服务",
        "desktop" to "Linux 桌面快捷方式", "rules" to "udev 规则",
        // 虚拟机 / 磁盘镜像
        "qcow2" to "QEMU 虚拟磁盘", "vmdk" to "VMware 虚拟磁盘", "vdi" to "VirtualBox 虚拟磁盘",
        "ova" to "虚拟机导出包 · OVA", "ovf" to "虚拟机描述 · OVF", "raw" to "相机原片 / 磁盘原始镜像",
        "img" to "磁盘镜像 · IMG", "iso" to "光盘镜像 · ISO", "toast" to "macOS 光盘映像",
        // 固件 / 刷机
        "mbn" to "高通固件 · MBN", "elf" to "ELF 可执行/固件", "hex" to "Intel HEX 固件",
        "fw" to "固件文件", "payload" to "OTA 载荷", "bin" to "二进制/固件",
        // 邮件 / 日程 / 联系人
        "eml" to "邮件文件 · EML", "msg" to "Outlook 邮件", "oft" to "Outlook 模板",
        "pst" to "Outlook 数据文件", "ost" to "Outlook 离线数据", "mbox" to "邮件归档 · MBOX",
        "ics" to "日历文件 · ICS", "vcf" to "联系人名片 · VCF",
        // 字幕 / 播放列表
        "m3u" to "播放列表 · M3U", "m3u8" to "HLS 播放列表", "pls" to "播放列表 · PLS",
        "cue" to "音轨索引 · CUE", "ass" to "ASS 字幕", "ssa" to "SSA 字幕",
        // 压缩/打包相关补充
        "lz" to "Lzip 压缩包", "lzh" to "LHA 压缩包", "arj" to "ARJ 压缩包",
        "zoo" to "Zoo 压缩包", "ace" to "ACE 压缩包", "rk" to "WinRK 压缩包",
        "pak" to "游戏资源包 · PAK", "vpk" to "Source 引擎资源包", "wad" to "WAD 资源包",
        "dat" to "数据文件 · DAT", "db" to "数据库文件", "sqlite" to "SQLite 数据库"
    )

    /**
     * 这些后缀没有稳定、唯一的“格式”含义，必须看文件头/目录上下文，不能只信 MIME 表。
     * .cache 最典型：Apache 的旧 MIME 表把它当成 chemical/x-cache，于是详情会误写成
     * “分子结构”，但安卓 .thumbnails 下它通常就是 PNG/JPEG 缩略图缓存。
     */
    val CONTENT_PROBE_EXT = setOf(
        "cache", "cac", "dat", "bin", "tmp", "temp", "part", "crdownload", "download",
        "bak", "old", "orig", "thumb", "thumbnail", "thumbnails"
    )

    fun catOf(fileName: String, mime: String = "", isDir: Boolean = false): Cat {
        if (isDir) return Cat.FILE
        val e = extOf(fileName)
        // .cache 不是化学格式；没有文件可探时只当普通缓存文件，绝不显示“分子结构”。
        if (e == "cache" || e == "cac") return Cat.FILE
        // 精准文件名：go.mod 的扩展名是 mod、Cargo.lock 是 lock，只按后缀会误进音频/未知
        if (fileName.trim().lowercase() in CODE_FILE_NAMES) return Cat.DOC
        // 没有后缀但一看名字就知道：Makefile / CMakeLists.txt / Dockerfile / debian/control …
        if (e.isEmpty() && CodeLangMore.isSourceName(fileName)) return Cat.DOC
        return when {
            // .md 绝大多数是 Markdown 文档；只有文件头真是世嘉 ROM 才按游戏处理
            e == "md" -> Cat.DOC
            // 罗根自己的 LGX1 容器：后缀决定外壳类别（里面是什么由头部 kind 决定）
            e in Lgx.EXTS -> Lgx.catOfExt(e)
            // apk / xapk 本质是 zip，但类型必须显示成应用，不能被当成压缩包
            // 只认后缀/真实包结构，不再只凭 MIME：部分 ROM 会把 PDF 的 MIME 错报成
            // application/vnd.android.package-archive，结果 PDF 混进「安装包」分类。
            e == "apk" || e == "xapk" || e == "apks" || e == "apkm" -> Cat.APP
            // 华为 HWT / 小米 MTZ 是主题包外壳，vivo ITZ 里既可能是字体包也可能是音轨；
            // 不能一律丢进压缩包或音频，列表先按字体/主题包展示，打开时再按包内结构判断
            e == "hwt" || e == "mtz" -> Cat.DOC
            e == "itz" -> Cat.DOC
            e in IMAGE_EXT || e in TypeDetectExtra.IMAGE_EXT || e in TypeDetectWide.IMAGE_EXT || e in TypeDetectUltra.IMAGE_EXT || e in TypeDetectUltra3.U3_IMAGE || e in TypeDetectUltra4.U4_IMAGE || mime.startsWith("image/") -> Cat.IMAGE
            // 播放列表 / 字幕清单 / SYLK 表格本质上都是文本，别丢给播放器或压缩包
            e in setOf("m3u", "m3u8", "pls", "wpl", "asx", "xspf", "slk", "mpd", "smi", "srt", "ass", "ssa", "vtt") -> Cat.DOC
            // .ts 既是 MPEG-TS 视频也是 TypeScript；明确视频 MIME 或包头像传输流才当视频
            // CUE 是纯文本索引（FILE/TRACK/INDEX），不是音频；进文本预览才看得懂它指向哪个 bin/img
            e == "cue" -> Cat.DOC
            // CloneCD 的 .ccd 也是文本描述
            e == "ccd" -> Cat.DOC
            // .sub 有两种：MicroDVD 文字字幕（纯文本）与 VobSub 图形字幕（二进制子通道）——都不能当压缩包
            e == "sub" -> Cat.DOC
            // 电子书 / 漫画包：真实 MIME 常常是 application/epub+zip，不能被 zip 判据抢走
            e in setOf("epub", "epub3", "cbz", "kepub", "mobi", "azw", "azw3", "fb2", "djvu", "ibooks") ||
                mime.contains("epub") || mime.contains("comicbook") -> Cat.DOC
            // OLE2 复合文档（doc/xls/ppt/msi 同一外壳）统一按文档
            e == "ole2" -> Cat.DOC
            // OpenDocument 家族是 zip 外壳，但用户眼里是文档，不能当压缩包
            e in setOf("odt", "ods", "odp", "odg", "odf", "odc", "odi", "odm", "odb", "ott", "ots", "otp", "otg", "sxw", "sxc", "sxi", "sxd", "sdc", "sfc", "fodt", "fods", "fodp", "fodg") -> Cat.DOC
            e == "ts" && isTsCode(mime) -> Cat.DOC
            e in VIDEO_EXT || e in TypeDetectExtra.VIDEO_EXT || e in TypeDetectWide.VIDEO_EXT || e in TypeDetectUltra.VIDEO_EXT || e in TypeDetectUltra3.U3_VIDEO || e in TypeDetectUltra4.U4_VIDEO || mime.startsWith("video/") -> Cat.VIDEO
            e in AUDIO_EXT || e in TypeDetectExtra.AUDIO_EXT || e in TypeDetectWide.AUDIO_EXT || e in TypeDetectUltra.AUDIO_EXT || e in TypeDetectUltra3.U3_AUDIO || e in TypeDetectUltra4.U4_AUDIO || mime.startsWith("audio/") -> Cat.AUDIO
            e in ARCHIVE_EXT || e in TypeDetectExtra.ARCHIVE_EXT || e in TypeDetectWide.ARCHIVE_EXT || e in TypeDetectUltra.ARCHIVE_EXT || e in TypeDetectUltra3.U3_ARCHIVE || e.matches(Regex("(\\d{3}|r\\d{2}|z\\d{2})")) ||
                mime.contains("zip") || mime.contains("compressed") || mime.contains("x-7z") -> Cat.ARCHIVE
            e in DOC_EXT || e in TypeDetectExtra.DOC_EXT || e in TypeDetectWide.DOC_EXT || e in TypeDetectExtra.TEXT_EXT || e in TypeDetectWide.TEXT_EXT ||
                e in CodeLangMore.EXT || e in FormatMore.DOC_EXT || e in TypeDetectUltra.DOC_EXT || e in TypeDetectUltra2.DOC_EXT || e in TypeDetectUltra3.U3_DOC || e in TypeDetectUltra4.U4_DOC ||
                e in TypeDetectUltra3.LANG_EXT || mime.startsWith("text/") || mime.contains("pdf") ||
                mime.contains("word") || mime.contains("sheet") || mime.contains("presentation") ||
                mime.contains("officedocument") -> Cat.DOC
            else -> ExtMime.mimeOf(e)?.let { ExtMime.catOfMime(it) } ?: Cat.FILE
        }
    }

    // 列表每一行、每次重绘都会问一次“这个文件是哪一类”；而 .ogg 要读 512KB 包头、
    // .ts/.img 要读文件头，同一个文件重复扫会把列表拖卡。按 路径|大小|修改时间 缓存。
    private val fileCatCache = object : LinkedHashMap<String, Cat>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Cat>?) = size > 400
    }

    /** 结合文件头判断真实类型：没有后缀、后缀被改过的文件也能识别 */
    fun catOfFile(f: File, mime: String = ""): Cat {
        val key = f.absolutePath + "|" + f.length() + "|" + f.lastModified() + "|" + mime
        synchronized(fileCatCache) { fileCatCache[key]?.let { return it } }
        val r = try { computeCatOfFile(f, mime) } catch (_: Throwable) { Cat.FILE }
        synchronized(fileCatCache) { fileCatCache[key] = r }
        return r
    }

    private fun computeCatOfFile(f: File, mime: String): Cat {
        // LGX1 容器：以头部写的 kind 为准，后缀被改也不影响
        if (f.name.substringAfterLast('.', "").lowercase() in Lgx.EXTS || Lgx.isLgx(f)) {
            if (Lgx.isLgx(f)) return Lgx.catOfFile(f)
        }
        // 后缀被改过、但文件头确实是 sfnt（TTF/OTF/TTC）：不管叫什么，都按字体打开。
        // 只读 12 字节，列表滚动也不会因为嗅探字体而变慢。
        if (FontMeta.isSfnt(f)) return Cat.DOC
        val extName0 = f.name.substringAfterLast('.', "").lowercase()
        // vivo 的 .itz 主题/字体包是 zip；真正的 Impulse Tracker 音轨不是 zip，仍按音频。
        // ZIP 里没找到字体也只是“主题包没字体”，不能误判成音频。
        if (extName0 == "itz") return if (FontPack.looksLikeZip(f)) Cat.DOC else Cat.AUDIO
        val byName = catOf(f.name, mime)
        // .md 先看文件头：0x100 有 SEGA 才是世嘉 ROM，否则才是 Markdown
        if (f.name.substringAfterLast('.', "").equals("md", true) && GameRom.looksSegaRom(f)) return Cat.FILE
        // .ts 名称上算代码，但内容真是 MPEG-TS 传输流就按视频
        if (f.name.substringAfterLast('.', "").lowercase() == "ts" && looksMpegTs(f)) return Cat.VIDEO
        // Ogg 家族（ogg/oga/ogv/ogx/ogm/opus/spx）：同一个容器既能装音频也能装视频，
        // 后缀常被改错，按包头里的编码标记判断（Theora=视频，Vorbis/Opus=音频）
        val extName = f.name.substringAfterLast('.', "").lowercase()
        if (extName in OggProbe.EXT) {
            try { OggProbe.kind(f)?.let { return it } } catch (_: Throwable) {}
        }
        // .img 两种身份：光盘/磁盘镜像 vs 图片。不再只看体积，真去读卷描述符/扇区，
        // 是光盘（PS1/PS2/PSP/GC/数据盘）就当镜像，认不出才是图片
        if (byName == Cat.IMAGE && f.name.substringAfterLast('.', "").lowercase() == "img") {
            return when (ImageDiskKind.kindOf(f)) {
                // 真图片（照片改名成 .img、BMP/GIF/JPEG/PNG 内容）继续按图片走
                ImageDiskKind.Kind.PHOTO, ImageDiskKind.Kind.GEM -> Cat.IMAGE
                // 有 MBR/GPT/FAT/ext/ISO 等结构，或大体积未知裸镜像：按镜像浏览，绝不丢给 BitmapFactory
                ImageDiskKind.Kind.DISK -> Cat.ARCHIVE
                // 很小的未知 .img 仍先按图片试一次，避免把少见的小图片误判成镜像
                ImageDiskKind.Kind.UNKNOWN -> Cat.IMAGE
            }
        }
        // .bin 不一定是镜像：isolinux.bin、固件、裸二进制都很常见。
        // 只有读到 MBR/GPT/FAT/ext/ISO 等真实磁盘结构才继续按镜像/压缩包走；
        // 否则归到普通文件，交给二进制/文本查看器，不再弹“已识别为磁盘镜像”误导用户。
        if (byName == Cat.ARCHIVE && extName == "bin") {
            val looksDisk = try {
                DiscProbe.probe(f).isDisc || ImageDiskKind.hasDiskStructure(f)
            } catch (_: Throwable) { false }
            if (!looksDisk) return Cat.FILE
        }
        // .vhd 既是虚拟硬盘也是 VHDL 源码：文本（library/entity/-- 注释）就按代码看
        if (byName == Cat.ARCHIVE && f.name.substringAfterLast('.', "").lowercase() == "vhd") {
            try { if (looksText(f)) return Cat.DOC } catch (_: Throwable) {}
        }
        // .dts 既是 DTS 音频也是设备树源码：真去读内容，文本就按代码打开，别甩给播放器
        if (byName == Cat.AUDIO && f.name.substringAfterLast('.', "").lowercase() == "dts") {
            try { if (looksText(f)) return Cat.DOC } catch (_: Throwable) {}
        }
        // 下载站/脚本常把 PDF 直接改名成 .apk：后缀不可信，文件头是 %PDF 就必须按文档走，
        // 不能凭 .apk 后缀塞进「安装包」分类。真正的 APK 文件头是 ZIP，不会命中这里。
        if (byName == Cat.APP) {
            val headKind = try { detectByMagic(f) } catch (_: Throwable) { null }
            if (headKind == "pdf") return Cat.DOC
        }
        if (byName != Cat.FILE) return byName
        val magic = try { detectByMagic(f) } catch (_: Throwable) { null } ?: return Cat.FILE
        if (magic == "txt") return Cat.DOC
        // 更深的识别层：包里装了什么 / 复合文档里有哪些流
        try {
            if (magic == "ole2") DeepId.oleKind(f)?.let { return catOf("x.$it", mime) }
            if (magic == "zip") {
                val k = DeepId.zipKind(f)
                if (k != null && k != "zip") return catOf("x.$k", mime)
            }
        } catch (_: Throwable) {}
        return catOf("x." + magic, mime)
    }

    private fun head(f: File, len: Int = 16): ByteArray {
        val out = ByteArray(len)
        try {
            RandomAccessFile(f, "r").use { raf ->
                val n = raf.read(out)
                if (n < len) return out.copyOf(n.coerceAtLeast(0))
            }
        } catch (_: Exception) {
        }
        return out
    }

    private fun ascii(b: ByteArray, from: Int, to: Int): String {
        val sb = StringBuilder()
        for (i in from until minOf(to, b.size)) {
            val c = b[i].toInt() and 0xFF
            if (c in 32..126) sb.append(c.toChar())
        }
        return sb.toString()
    }

    /** 通过文件头（magic bytes）识别真实类型，返回推测扩展名，识别不出返回 null */
    fun detectByMagic(f: File): String? {
        if (!f.isFile || f.length() < 8) return null
        val b = head(f, 32)
        fun m(i: Int) = b[i].toInt() and 0xFF

        // 罗根容器 LGX1
        if (m(0) == 0x4C && m(1) == 0x47 && m(2) == 0x58 && m(3) == 0x31) return "lgx"
        // SQLite 数据库（含 WAL 预写日志）
        if (m(0) == 0x53 && m(1) == 0x51 && m(2) == 0x4C && m(3) == 0x69 && m(4) == 0x74 && m(5) == 0x65) return "sqlite"
        // 图片
        if (m(0) == 0xFF && m(1) == 0xD8 && m(2) == 0xFF) return "jpg"
        if (m(0) == 0x89 && m(1) == 0x50 && m(2) == 0x4E && m(3) == 0x47) return "png"
        if (m(0) == 0x47 && m(1) == 0x49 && m(2) == 0x46 && m(3) == 0x38) return "gif"
        if (m(0) == 0x42 && m(1) == 0x4D && b.size >= 18) {
            val dib = m(14) or (m(15) shl 8)
            if (dib in setOf(12, 16, 40, 52, 56, 64, 108, 124)) return "bmp"
        }
        if ((m(0) == 0x49 && m(1) == 0x49 && m(2) == 0x2A && m(3) == 0x00) ||
            (m(0) == 0x4D && m(1) == 0x4D && m(2) == 0x00 && m(3) == 0x2A)) return "tiff"
        // RIFF 家族
        if (m(0) == 0x52 && m(1) == 0x49 && m(2) == 0x46 && m(3) == 0x46) {
            // 认得出的 RIFF 子类型直接返回；认不出（CDXA 的 .dat、QLCM 的 .qcp 等）
            // 不能 return null，否则后面的魔数全被短路
            when (ascii(b, 8, 12)) {
                "WEBP" -> return "webp"
                "WAVE" -> return "wav"
                "AVI " -> return "avi"
                "ACON" -> return "ani"
            }
        }
        // ISO BMFF: [size][ftyp]
        if (ascii(b, 4, 8) == "ftyp") {
            val brand = ascii(b, 8, 12)
            return when {
                brand.startsWith("heic") || brand.startsWith("heix") || brand.startsWith("mif1") -> "heic"
                brand.startsWith("avif") -> "avif"
                brand.startsWith("qt") -> "mov"
                brand.startsWith("M4A") -> "m4a"
                brand.startsWith("3g2") -> "3g2"
                brand.startsWith("3gp") -> "3gp"
                else -> "mp4"
            }
        }
        if (m(0) == 0x1A && m(1) == 0x45 && m(2) == 0xDF && m(3) == 0xA3) return "mkv"
        if (m(0) == 0x4F && m(1) == 0x67 && m(2) == 0x67 && m(3) == 0x53) return "ogg"
        if (ascii(b, 0, 4) == "fLaC") return "flac"
        if (ascii(b, 0, 3) == "ID3") return "mp3"
        // 文档
        if (ascii(b, 0, 4) == "%PDF") return "pdf"
        if (ascii(b, 0, 4) == "Rar!") return "rar"
        if (m(0) == 0x37 && m(1) == 0x7A && m(2) == 0xBC && m(3) == 0xAF) return "7z"
        // ustar 魔数在偏移 257，head() 只读了 16 字节，必须另读
        try {
            RandomAccessFile(f, "r").use { raf ->
                if (raf.length() > 262) {
                    raf.seek(257)
                    val tb = ByteArray(5)
                    raf.readFully(tb)
                    if (String(tb, Charsets.ISO_8859_1) == "ustar") return "tar"
                }
            }
        } catch (_: Throwable) {}
        if (m(0) == 0x37 && m(1) == 0x7A && m(2) == 0xBC && m(3) == 0xAF) return "7z"
        if (m(0) == 0x50 && m(1) == 0x4B) {
            // 必须是 ZIP 的三种合法开头之一；光有 PK 两个字母的普通文本不能算压缩包
            val zipSig = (m(2) == 0x03 && m(3) == 0x04) || (m(2) == 0x05 && m(3) == 0x06) ||
                (m(2) == 0x07 && m(3) == 0x08)
            if (zipSig) return "zip"
        }
        if (m(0) == 0x1F && m(1) == 0x8B) return "gz"
        if (m(0) == 0x42 && m(1) == 0x5A && m(2) == 0x68) return "bz2"
        if (m(0) == 0xFD && m(1) == 0x37 && m(2) == 0x7A && m(3) == 0x58 && m(4) == 0x5A && m(5) == 0x00) return "xz"
        // 第二批格式（数据库、字体、安装包、证书镜像等）
        try { TypeDetectUltra2.magicOf(b) } catch (_: Throwable) { null }?.let { return it }
        try { TypeDetectWide.magicOf(b) } catch (_: Throwable) { null }?.let { return it }
        try { TypeDetectExtra.magicOf(b) } catch (_: Throwable) { null }?.let { return it }
        // 第三批魔数（视频/音频/字体/可执行/抓包/镜像/归档）
        try { MagicMore.detect(f) } catch (_: Throwable) { null }?.let { return it }
        // VHD 的 cookie 在文件最后 512 字节，不在文件头；放最后查，避免和 VHDL 源码抢 .vhd
        try {
            if (f.length() >= 512) {
                RandomAccessFile(f, "r").use { raf ->
                    raf.seek(f.length() - 512)
                    val v = ByteArray(8)
                    raf.readFully(v)
                    if (String(v, Charsets.ISO_8859_1) == "conectix") return "vhd"
                }
            }
        } catch (_: Throwable) {}
        // 纯文本：前 64 字节可打印比例
        return if (looksText(f)) "txt" else null
    }

    /**
     * 深嗅探：只看文件内容，连后缀都不需要。
     * zip 家族会再往里翻一层，所以把 .apk/.docx/.xlsx/.pptx/.odt/.epub 的后缀删掉也认得出。
     * 这就是「重命名成没有后缀的名字，也照样归到对的分类、用对的查看器打开」的底座。
     */
    fun detectDeep(f: File): String? {
        val base = try { detectByMagic(f) } catch (_: Throwable) { null }
        if (base != "zip") return base
        var zf: java.util.zip.ZipFile? = null
        try {
            zf = java.util.zip.ZipFile(f)
            val names = HashSet<String>()
            val en = zf.entries()
            var n = 0
            while (en.hasMoreElements() && n < 5000) {
                names.add(en.nextElement().name)
                n++
            }
            fun has(p: String) = names.contains(p)
            fun mimeLine(): String = try {
                val e = zf.getEntry("mimetype")
                if (e == null) "" else zf.getInputStream(e).use { TextRead.prefix(it, 8 * 1024 * 1024) }
            } catch (_: Throwable) { "" }
            // APK：清单 + 代码/资源，缺一不可，避免把普通 zip 误判成安装包
            if (has("AndroidManifest.xml") && (has("classes.dex") || has("resources.arsc"))) return "apk"
            if (has("word/document.xml")) return "docx"
            if (has("xl/workbook.xml")) return "xlsx"
            if (has("ppt/presentation.xml")) return "pptx"
            if (has("content.xml") && has("META-INF/manifest.xml")) {
                val m = mimeLine()
                return when {
                    m.contains("spreadsheet") -> "ods"
                    m.contains("presentation") -> "odp"
                    else -> "odt"
                }
            }
            if (mimeLine().contains("epub")) return "epub"
            // 更细的包内指纹：jar/war/xpi/ipa/kra/ora/3mf/vsdx/iWork/sketch
            return try { DeepId.zipKind(f) ?: "zip" } catch (_: Throwable) { "zip" }
        } catch (_: Throwable) {
            return base
        } finally {
            try { zf?.close() } catch (_: Throwable) {}
        }
    }

    /** 这个文件「实际是什么」：有后缀信后缀（用户故意改成 .txt 就当 txt），没后缀才看内容 */
    fun looksText(f: File): Boolean {
        if (f.length() == 0L) return true
        if (f.length() > 8L * 1024 * 1024) return false
        try {
            if (TextSniff.isTextFile(f)) return true
        } catch (_: Throwable) {}
        return try {
            f.bufferedReader().use { r ->
                val sample = StringBuilder()
                var c = r.read()
                var n = 0
                while (c != -1 && n < 4096) {
                    sample.append(c.toChar())
                    c = r.read()
                    n++
                }
                val s = sample.toString()
                if (s.isEmpty()) return true
                val bad = s.count { it.code < 9 || (it.code in 14..31) }
                bad.toDouble() / s.length < 0.02
            }
        } catch (_: Exception) {
            false
        }
    }

    /** 常见但不是“图片/视频/文档”系统的文件，也给它一个看得懂的名字 */
    private val EXT_LABEL = mapOf(
        "exe" to "Windows 可执行程序", "com" to "DOS 可执行程序", "scr" to "Windows 屏保程序",
        "msi" to "Windows 安装包", "msix" to "Windows 应用包", "msixbundle" to "Windows 应用包合集",
        "appx" to "Windows 应用包", "appxbundle" to "Windows 应用包合集", "appinstaller" to "Windows 应用安装器",
        "bat" to "Windows 批处理脚本", "cmd" to "Windows 命令脚本", "ps1" to "PowerShell 脚本",
        "psm1" to "PowerShell 模块", "vbs" to "VBScript 脚本", "vbe" to "VBScript 编码脚本", "wsf" to "Windows 脚本",
        "dll" to "动态链接库", "sys" to "系统驱动文件", "drv" to "设备驱动", "ocx" to "ActiveX 控件",
        "cpl" to "控制面板项", "inf" to "驱动安装信息", "reg" to "注册表文件", "cab" to "Windows 压缩包",
        "iso" to "光盘镜像 · ISO", "esd" to "Windows 系统镜像 · ESD", "wim" to "Windows 系统镜像 · WIM",
        "img" to "磁盘镜像 / 图片", "dmg" to "macOS 磁盘映像", "toast" to "macOS 光盘映像",
        "deb" to "Debian/Ubuntu 安装包", "rpm" to "Linux RPM 安装包", "appimage" to "Linux AppImage 程序",
        "flatpak" to "Linux Flatpak 包", "snap" to "Linux Snap 包", "ipa" to "iOS 应用包",
        "apkg" to "Anki 卡包", "xapk" to "安卓 XAPK 安装包", "apks" to "安卓 APKS 安装包", "obb" to "安卓 OBB 数据包",
        "vhd" to "虚拟硬盘", "vhdx" to "虚拟硬盘 · VHDX", "vmdk" to "VMware 虚拟磁盘",
        "qcow2" to "QEMU 虚拟磁盘", "ova" to "虚拟机导出包", "ovf" to "虚拟机描述文件",
        "nrg" to "光盘镜像 · NRG", "mdf" to "光盘镜像 · MDF", "mds" to "光盘镜像索引", "cue" to "光盘音轨索引",
        "vcd" to "虚拟光盘", "bwi" to "BlindWrite 镜像", "ccd" to "CloneCD 镜像",
        "torrent" to "BT 种子文件", "magnet" to "磁力链接文件",
        "cer" to "证书文件", "crt" to "证书文件", "pem" to "证书/密钥", "p12" to "证书密钥库", "pfx" to "证书密钥库",
        "der" to "证书文件", "key" to "密钥/Keynote", "csr" to "证书请求", "asc" to "签名文件", "sig" to "签名文件",
        "ttf" to "字体文件", "otf" to "字体文件", "woff" to "网页字体", "woff2" to "网页字体", "ttc" to "字体合集",
        "fon" to "点阵字体", "pfb" to "PostScript 字体",
        "psd" to "Photoshop 源文件", "psb" to "Photoshop 大文件", "ai" to "Illustrator 源文件",
        "indd" to "InDesign 排版文件", "sketch" to "Sketch 设计文件", "fig" to "Figma 设计文件",
        "xd" to "Adobe XD 设计文件", "cdr" to "CorelDRAW 文件", "eps" to "EPS 矢量图",
        "afdesign" to "Affinity Designer 文件", "afphoto" to "Affinity Photo 文件", "afpub" to "Affinity Publisher 文件",
        "kra" to "Krita 绘画文件", "clip" to "Clip Studio 绘画文件", "sai" to "SAI 绘画文件",
        "blend" to "Blender 工程", "stl" to "3D 打印模型", "obj" to "3D 模型", "fbx" to "3D 模型",
        "3ds" to "3D 模型", "dae" to "3D 模型", "glb" to "glTF 3D 模型", "gltf" to "glTF 3D 模型",
        "dwg" to "AutoCAD 图纸", "dxf" to "CAD 交换图纸", "step" to "STEP 三维模型", "stp" to "STEP 三维模型",
        "iges" to "IGES 三维模型", "igs" to "IGES 三维模型", "skp" to "SketchUp 模型", "max" to "3ds Max 工程",
        "c4d" to "Cinema 4D 工程", "ma" to "Maya 工程", "mb" to "Maya 工程",
        "apk" to "APK 安装包", "aab" to "Android App Bundle",
        "sqlite" to "SQLite 数据库", "sqlite3" to "SQLite 数据库", "db" to "数据库文件", "db3" to "数据库文件",
        "mdb" to "Access 数据库", "accdb" to "Access 数据库", "dbf" to "dBASE 数据库",
        "parquet" to "Parquet 数据文件", "avro" to "Avro 数据文件", "orc" to "ORC 数据文件",
        "bak" to "备份文件", "tmp" to "临时文件", "part" to "未完成下载", "crdownload" to "Chrome 未完成下载",
        "download" to "未完成下载", "lock" to "锁文件",
        "lnk" to "Windows 快捷方式", "url" to "网页快捷方式", "webloc" to "网页快捷方式",
        "msu" to "Windows 更新包", "msp" to "Windows 补丁包", "msc" to "Windows 管理控制台",
        "mui" to "Windows 多语言资源", "mun" to "Windows 资源文件", "msstyles" to "Windows 主题样式",
        "theme" to "Windows 主题", "themepack" to "Windows 主题包", "deskthemepack" to "Windows 桌面主题包",
        "diagcab" to "Windows 诊断包", "job" to "计划任务", "scf" to "Windows 资源管理器命令",
        "so" to "Linux 动态库", "ko" to "Linux 内核模块", "o" to "编译目标文件", "a" to "静态库",
        "la" to "Libtool 库", "lib" to "静态库", "exp" to "导出库", "ilk" to "编译中间文件",
        "dex" to "Dalvik 可执行文件", "smali" to "Smali 代码", "aab" to "Android App Bundle",
        "mobileprovision" to "iOS 描述文件", "provisioningprofile" to "iOS 描述文件",
        "mobileconfig" to "Apple 配置描述文件", "ipsw" to "iOS 固件", "car" to "iOS 资源包",
        "pkg" to "macOS 安装包", "mpkg" to "macOS 安装包", "flatpakref" to "Flatpak 引用",
        "flatpakrepo" to "Flatpak 仓库", "run" to "Linux 可执行安装包", "app" to "macOS 应用程序",
        "appimage" to "Linux AppImage 程序", "vdi" to "VirtualBox 虚拟硬盘", "vbox" to "VirtualBox 配置",
        "vmx" to "VMware 虚拟机配置", "vag" to "VirtualBox 配置",
        "gba" to "GBA 游戏 ROM", "gb" to "Game Boy ROM", "gbc" to "GBC 游戏 ROM", "nds" to "NDS 游戏 ROM",
        "3ds" to "3DS 游戏 ROM", "nes" to "FC 游戏 ROM", "sfc" to "SFC 游戏 ROM", "smc" to "SMC 游戏 ROM",
        "z64" to "N64 游戏 ROM", "n64" to "N64 游戏 ROM", "cso" to "PSP 压缩镜像", "chd" to "MAME 硬盘镜像",
        "pbp" to "PSP 游戏包", "azw" to "Kindle 电子书", "azw4" to "Kindle 电子书", "prc" to "电子书",
        "tcr" to "电子书", "sup" to "蓝光字幕", "idx" to "字幕索引", "smi" to "SAMI 字幕",
        "m4p" to "iTunes 音频", "aa" to "Audible 有声书", "aax" to "Audible 有声书",
        "ifo" to "DVD 信息文件", "bup" to "DVD 备份文件",
        "odg" to "OpenDocument 图形", "ott" to "OpenDocument 模板", "ots" to "OpenDocument 表格模板",
        "otp" to "OpenDocument 演示模板", "fodt" to "Flat ODF 文本", "fods" to "Flat ODF 表格",
        "fodp" to "Flat ODF 演示", "sxw" to "OpenOffice 文本", "sxc" to "OpenOffice 表格",
        "sxi" to "OpenOffice 演示", "wpd" to "WordPerfect 文档",
        "sol" to "Solidity 合约", "move" to "Move 合约", "cairo" to "Cairo 代码", "nim" to "Nim 代码",
        "zig" to "Zig 代码", "ex" to "Elixir 代码", "exs" to "Elixir 脚本", "erl" to "Erlang 代码",
        "hrl" to "Erlang 头文件", "clj" to "Clojure 代码", "cljs" to "ClojureScript 代码",
        "hs" to "Haskell 代码", "lhs" to "Literate Haskell", "ml" to "OCaml 代码", "mli" to "OCaml 接口",
        "fsx" to "F# 脚本", "pas" to "Pascal 代码", "pp" to "Pascal 代码", "dpr" to "Delphi 工程",
        "bas" to "Basic 代码", "cob" to "COBOL 代码", "ada" to "Ada 代码", "adb" to "Ada 代码",
        "ads" to "Ada 规范", "forth" to "Forth 代码", "f" to "Fortran 代码", "for" to "Fortran 代码",
        "pro" to "Pro 工程/脚本", "tcl" to "Tcl 脚本", "awk" to "AWK 脚本", "sed" to "sed 脚本"
    )

    /** 第二批扩展名标签，覆盖办公、电子书、设计、三维、镜像、数据等更细的类型 */
    private val EXT_LABEL_MORE = mapOf(
        "docm" to "Word 启用宏文档", "dotm" to "Word 启用宏模板", "docxf" to "ONLYOFFICE 表单",
        "xlsm" to "Excel 启用宏工作簿", "xltm" to "Excel 启用宏模板", "xlam" to "Excel 加载项",
        "pptm" to "PowerPoint 启用宏演示", "potm" to "PowerPoint 启用宏模板", "ppam" to "PowerPoint 加载项",
        "ppsx" to "PowerPoint 放映文件", "ppsm" to "PowerPoint 启用宏放映", "sldx" to "PowerPoint 幻灯片",
        "sldm" to "PowerPoint 启用宏幻灯片", "pages" to "Apple Pages 文档", "numbers" to "Apple Numbers 表格",
        "key" to "Apple Keynote 演示", "hwp" to "韩文 HWP 文档", "hwpx" to "韩文 HWPX 文档",
        "wps" to "WPS 文字文档", "et" to "WPS 表格", "dps" to "WPS 演示", "ofd" to "OFD 版式文档",
        "xps" to "XPS 版式文档", "oxps" to "OpenXPS 版式文档", "one" to "OneNote 笔记",
        "onetoc2" to "OneNote 目录", "epub" to "EPUB 电子书", "mobi" to "Kindle MOBI 电子书",
        "azw" to "Kindle 电子书", "azw3" to "Kindle KF8 电子书", "fb2" to "FictionBook 电子书",
        "cbz" to "漫画包 · CBZ", "cbr" to "漫画包 · CBR", "cb7" to "漫画包 · CB7",
        "djvu" to "DjVu 扫描文档", "lit" to "Microsoft Reader 电子书", "tex" to "LaTeX 源文件",
        "ltx" to "LaTeX 文档", "bib" to "BibTeX 参考文献", "typ" to "Typst 文档", "cls" to "LaTeX 类文件",
        "sty" to "LaTeX 样式", "ris" to "RIS 文献数据", "enw" to "EndNote 文献", "nbib" to "PubMed 文献",
        "vhd" to "虚拟硬盘 · VHD", "vhdx" to "虚拟硬盘 · VHDX", "vmdk" to "VMware 虚拟磁盘",
        "qcow" to "QEMU 虚拟磁盘", "qcow2" to "QEMU 虚拟磁盘 · QCOW2", "ova" to "虚拟机导出包 · OVA",
        "ovf" to "虚拟机描述 · OVF", "hdd" to "虚拟机硬盘 · HDD", "vbox" to "VirtualBox 配置",
        "pvm" to "Parallels 虚拟机", "sparseimage" to "macOS 稀疏磁盘映像",
        "aab" to "Android App Bundle", "apkm" to "APKM 拆分安装包", "ipa" to "iOS 应用包",
        "jar" to "Java 归档/JAR", "war" to "Java Web 归档", "ear" to "Java 企业归档",
        "aar" to "Android 库归档", "bundle" to "macOS 插件包", "framework" to "macOS 框架",
        "msu" to "Windows 更新包", "msp" to "Windows 补丁包", "mst" to "Windows 安装变换",
        "appref-ms" to "ClickOnce 应用引用", "website" to "网站快捷方式", "url" to "网址快捷方式",
        "webloc" to "macOS 网址快捷方式", "psb" to "Photoshop 大文档", "xcf" to "GIMP 工程",
        "kra" to "Krita 绘画工程", "ora" to "OpenRaster 绘画工程", "clip" to "Clip Studio 工程",
        "csp" to "Clip Studio 绘画", "sai" to "SAI 绘画工程", "sai2" to "SAI2 绘画工程",
        "afdesign" to "Affinity Designer 工程", "afphoto" to "Affinity Photo 工程",
        "afpub" to "Affinity Publisher 工程", "sketch" to "Sketch 设计稿", "fig" to "Figma 设计稿",
        "xd" to "Adobe XD 设计稿", "indd" to "InDesign 排版文档", "idml" to "InDesign 交换文档",
        "qxd" to "QuarkXPress 文档", "cdr" to "CorelDRAW 图形", "vsd" to "Visio 绘图",
        "vsdx" to "Visio 绘图 · VSDX", "dwg" to "CAD 图纸 · DWG", "dxf" to "CAD 交换图纸",
        "dwf" to "CAD 轻量图纸", "skp" to "SketchUp 模型", "rvt" to "Revit 建筑模型",
        "rfa" to "Revit 族文件", "ifc" to "BIM 建筑模型 · IFC", "step" to "STEP 三维模型",
        "stp" to "STEP 三维模型", "iges" to "IGES 三维模型", "igs" to "IGES 三维模型",
        "3ds" to "3ds Max 场景", "max" to "3ds Max 工程", "blend" to "Blender 工程",
        "blend1" to "Blender 备份工程", "ma" to "Maya 场景", "mb" to "Maya 二进制场景",
        "c4d" to "Cinema 4D 工程", "lxo" to "Modo 场景", "fbx" to "FBX 三维模型",
        "obj" to "OBJ 三维模型", "dae" to "Collada 三维模型", "gltf" to "glTF 三维模型",
        "glb" to "GLB 三维模型", "stl" to "STL 三维模型", "parquet" to "Parquet 数据表",
        "avro" to "Avro 数据文件", "orc" to "ORC 列式数据", "feather" to "Feather 数据表",
        "arrow" to "Arrow 数据表", "hdf5" to "HDF5 科学数据", "h5" to "HDF5 科学数据",
        "nc" to "NetCDF 气象数据", "mat" to "MATLAB 数据", "sav" to "SPSS 数据 / 游戏存档",
        "dta" to "Stata 数据", "sas7bdat" to "SAS 数据", "xpt" to "SAS 传输数据",
        "rdata" to "R 数据", "rds" to "R 数据 · RDS", "otf" to "OpenType 字体",
        "woff" to "Web 字体 · WOFF", "woff2" to "Web 字体 · WOFF2", "eot" to "嵌入式字体 · EOT",
        "fon" to "Windows 点阵字体", "fnt" to "点阵字体", "ttc" to "字体合集 · TTC",
        "pfb" to "Type1 字体", "pfm" to "Type1 字体度量", "afm" to "字体度量文件",
        "cer" to "X.509 证书", "crt" to "安全证书", "der" to "DER 编码证书", "p7b" to "PKCS#7 证书链",
        "p7c" to "PKCS#7 证书", "p12" to "PKCS#12 证书库", "pfx" to "PFX 证书库",
        "jks" to "Java 密钥库", "keystore" to "密钥库", "gpg" to "GnuPG 加密文件",
        "asc" to "ASCII 签名/密钥", "sig" to "数字签名", "pem" to "PEM 证书/密钥",
        "toast" to "Toast 光盘映像", "b5t" to "BlindWrite 光盘映像", "b6t" to "BlindWrite 光盘映像",
        "ccd" to "CloneCD 光盘描述", "cue" to "光盘轨道表 · CUE", "mds" to "Alcohol 光盘描述",
        "mdf" to "Alcohol 光盘镜像 / SQL 数据库", "nrg" to "Nero 光盘映像", "cdi" to "DiscJuggler 光盘映像",
        "daa" to "PowerISO 光盘映像", "uif" to "MagicISO 光盘映像", "isz" to "压缩光盘映像"
    )

    private fun moreLabel(e: String): String? = EXT_LABEL_MORE[e]


    /** 第三批：影音、图像、系统、虚拟机、数据库等细分类标签 */
    private val EXT_LABEL_MORE2 = mapOf(
        "jp2" to "JPEG 2000 图片",
        "j2k" to "JPEG 2000 图片",
        "jpx" to "JPEG 2000 图片",
        "jpm" to "JPEG 2000 图片",
        "pnm" to "PNM 位图",
        "pbm" to "PBM 黑白位图",
        "pgm" to "PGM 灰度位图",
        "ppm" to "PPM 彩色位图",
        "pcx" to "PCX 位图",
        "tga" to "TGA 位图",
        "sgi" to "SGI 位图",
        "rgba" to "SGI RGBA 位图",
        "dpx" to "DPX 电影帧",
        "cin" to "Cineon 电影帧",
        "exr" to "OpenEXR 高动态图片",
        "hdr" to "Radiance HDR 图片",
        "m2v" to "MPEG-2 视频",
        "m1v" to "MPEG-1 视频",
        "mpv" to "MPEG 视频流",
        "y4m" to "YUV4MPEG 视频",
        "h264" to "H.264 视频流",
        "264" to "H.264 视频流",
        "h265" to "H.265 视频流",
        "265" to "H.265 视频流",
        "hevc" to "H.265 视频流",
        "av1" to "AV1 视频流",
        "ivf" to "AV1/VP 视频流",
        "mka" to "Matroska 音频",
        "ac3" to "Dolby AC-3 音频",
        "eac3" to "Dolby E-AC-3 音频",
        "dts" to "DTS 音频",
        "thd" to "Dolby TrueHD 音频",
        "mlp" to "MLP 无损音频",
        "m4b" to "M4B 有声书",
        "m4r" to "iPhone 铃声",
        "opus" to "Opus 音频",
        "ape" to "Monkey's Audio 无损",
        "wv" to "WavPack 无损",
        "tta" to "TTA 无损",
        "aif" to "AIFF 音频",
        "aiff" to "AIFF 音频",
        "amr" to "AMR 语音",
        "spx" to "Speex 语音",
        "dsf" to "DSD 音频",
        "dff" to "DSD 音频",
        "har" to "HTTP 抓包数据",
        "ipynb" to "Jupyter 笔记本",
        "rmd" to "R Markdown 文档",
        "qmd" to "Quarto 文档",
        "xopp" to "Xournal++ 手写笔记",
        "torrent" to "BT 种子",
        "nzb" to "Usenet 下载任务",
        "sfx" to "自解压压缩包",
        "theme" to "Windows 主题",
        "themepack" to "Windows 主题包",
        "deskthemepack" to "Windows 桌面主题包",
        "mui" to "Windows 多语言资源",
        "mun" to "Windows 资源",
        "acl" to "Windows 权限模板",
        "pol" to "Windows 组策略模板",
        "mobileconfig" to "Apple 配置描述文件",
        "mobileprovision" to "iOS 描述文件",
        "provisionprofile" to "Apple 描述文件",
        "sla" to "Scribus 排版文档",
        "scd" to "Scribus 文档",
        "pub" to "Publisher 出版物",
        "oxps" to "OpenXPS 文档",
        "djvu" to "DjVu 扫描文档",
        "kepub" to "Kobo 电子书",
        "ibooks" to "Apple 电子书",
        "pdb" to "Palm 文档 / 调试符号",
        "xmind" to "XMind 思维导图",
        "mmd" to "Mermaid 图表",
        "puml" to "PlantUML 图表",
        "drawio" to "draw.io 图表",
        "vsdx" to "Visio 绘图",
        "mpp" to "Project 项目计划",
        "gantt" to "甘特图",
        "mermaid" to "Mermaid 图表",
        "ldb" to "LevelDB 数据",
        "mdb" to "Access 数据库",
        "accdb" to "Access 数据库",
        "db3" to "SQLite 数据库",
        "sqlite-wal" to "SQLite 日志",
        "sqlite-shm" to "SQLite 共享内存",
        "frm" to "MySQL 表结构",
        "ibd" to "MySQL 表数据",
        "myd" to "MySQL 数据",
        "myi" to "MySQL 索引",
        "ndf" to "SQL Server 数据",
        "ldf" to "SQL Server 日志",
        "ova" to "虚拟应用包",
        "ovf" to "虚拟系统描述",
        "vmem" to "虚拟机内存快照",
        "vmsn" to "VMware 快照",
        "vmsd" to "VMware 快照配置",
        "nvram" to "虚拟机 NVRAM",
        "vmss" to "VMware 挂起状态",
        "vmx" to "VMware 配置",
        "vbox-prev" to "VirtualBox 备份配置",
        "pvi" to "Parallels 虚拟磁盘",
        "hdd" to "Parallels 硬盘"
    )

    private fun more2Label(e: String): String? = EXT_LABEL_MORE2[e]


    /** 第四批：游戏 ROM、AI 模型、CAD/打印、字体、资源包、抓包与转储等 */
    private val EXT_LABEL_MORE3 = mapOf(
        "gba" to "Game Boy Advance 游戏",
        "gbc" to "Game Boy Color 游戏",
        "gb" to "Game Boy 游戏",
        "nds" to "NDS 游戏",
        "3ds" to "3DS 游戏",
        "cia" to "3DS CIA 安装包",
        "nsp" to "Switch 游戏包",
        "xci" to "Switch 卡带镜像",
        "wad" to "WAD 资源包",
        "wbfs" to "Wii 备份镜像",
        "cso" to "PSP 压缩镜像",
        "pbp" to "PSP 游戏包",
        "vpk" to "PS Vita 应用包 / Valve 资源包",
        "xex" to "Xbox 360 可执行",
        "god" to "Xbox 360 GOD 包",
        "rpx" to "Wii U 可执行",
        "wud" to "Wii U 光盘镜像",
        "wux" to "Wii U 压缩镜像",
        "rvz" to "Dolphin RVZ 镜像",
        "gcm" to "GameCube 镜像",
        "nes" to "FC/NES 游戏",
        "snes" to "SFC/SNES 游戏",
        "smc" to "SNES 游戏",
        "sfc" to "SNES 游戏",
        "n64" to "N64 游戏",
        "z64" to "N64 游戏",
        "v64" to "N64 游戏",
        "md" to "Markdown 文档",
        "gen" to "Genesis 游戏",
        "sms" to "Master System 游戏",
        "gg" to "Game Gear 游戏",
        "pce" to "PC Engine 游戏",
        "sgx" to "SuperGrafx 游戏",
        "32x" to "32X 游戏",
        "a26" to "Atari 2600 游戏",
        "a52" to "Atari 5200 游戏",
        "a78" to "Atari 7800 游戏",
        "j64" to "Atari Jaguar 游戏",
        "jag" to "Atari Jaguar 游戏",
        "col" to "ColecoVision 游戏",
        "int" to "Intellivision 游戏",
        "vec" to "Vectrex 游戏",
        "d64" to "Commodore 64 磁盘",
        "t64" to "C64 磁带镜像",
        "tap" to "磁带镜像 / 数控代码",
        "prg" to "C64 程序",
        "crt" to "C64 卡带",
        "d81" to "C64 磁盘",
        "adf" to "Amiga 磁盘",
        "ipf" to "Amiga IPF 磁盘",
        "st" to "Atari ST 磁盘",
        "stx" to "Atari ST 镜像",
        "msa" to "Atari ST 镜像",
        "f3d" to "Fusion 360 工程",
        "fcstd" to "FreeCAD 工程",
        "ipt" to "Inventor 零件",
        "iam" to "Inventor 装配",
        "prt" to "CAD 零件",
        "asm" to "CAD 装配",
        "sldprt" to "SolidWorks 零件",
        "sldasm" to "SolidWorks 装配",
        "slddrw" to "SolidWorks 工程图",
        "catpart" to "CATIA 零件",
        "catproduct" to "CATIA 装配",
        "x_t" to "Parasolid 模型",
        "x_b" to "Parasolid 模型",
        "3mf" to "3D 打印模型",
        "bgcode" to "Bambu G-code",
        "gx" to "GX 打印文件",
        "lbrn" to "LightBurn 工程",
        "lbrn2" to "LightBurn 工程",
        "art" to "ArtCAM 工程 / ART 运行时",
        "nc" to "数控 G-code / NetCDF 数据",
        "ncc" to "数控代码",
        "apt" to "APT 数控代码",
        "dfx" to "DFX 模型",
        "amf" to "AMF 3D 模型",
        "gcode" to "3D 打印 G-code",
        "dfont" to "macOS 数据字体",
        "suit" to "macOS 字体 suitcase",
        "pfa" to "PostScript 字体",
        "bdf" to "BDF 位图字体",
        "pcf" to "PCF 位图字体",
        "psf" to "PSF 控制台字体",
        "otc" to "OpenType 字体合集",
        "arc" to "ARC 压缩包",
        "pak" to "游戏资源包",
        "pk3" to "Quake III 资源包",
        "pk4" to "Quake 4 资源包",
        "mpq" to "Blizzard MPQ 资源包",
        "scs" to "SCS 资源包",
        "bsa" to "Bethesda 资源包",
        "ba2" to "Bethesda 资源包",
        "big" to "EA BIG 资源包",
        "rpa" to "Ren'Py 资源包",
        "love" to "LÖVE 游戏包",
        "dat" to "通用数据文件",
        "sav" to "游戏存档",
        "srm" to "模拟器存档",
        "state" to "模拟器状态",
        "kdb" to "KeePass 1.x 密码库",
        "opvault" to "1Password 密码库",
        "keychain" to "macOS 钥匙串",
        "psafe3" to "Password Safe 密码库",
        "sxf" to "SafeExchange 加密文件",
        "realm" to "Realm 数据库",
        "couch" to "CouchDB 数据",
        "lmdb" to "LMDB 数据库",
        "mdbx" to "MDBX 数据库",
        "dmp" to "Windows 内存转储",
        "minidump" to "迷你内存转储",
        "hprof" to "Java 堆转储",
        "heap" to "堆快照",
        "jfr" to "Java 飞行记录",
        "trace" to "性能跟踪",
        "perf" to "性能采样",
        "etl" to "Windows 事件跟踪",
        "pcap" to "网络抓包 · PCAP",
        "pcapng" to "网络抓包 · PCAPNG",
        "cap" to "网络抓包",
        "saz" to "Fiddler 抓包",
        "onnx" to "ONNX 模型",
        "pt" to "PyTorch 模型",
        "pth" to "PyTorch 模型",
        "ckpt" to "模型检查点",
        "safetensors" to "SafeTensors 模型",
        "tflite" to "TensorFlow Lite 模型",
        "mlmodel" to "Core ML 模型",
        "gguf" to "GGUF 大模型",
        "ggml" to "GGML 模型",
        "keras" to "Keras 模型",
        "joblib" to "Joblib 模型",
        "pkl" to "Python 序列化数据",
        "pickle" to "Python 序列化数据",
        "npy" to "NumPy 数组",
        "npz" to "NumPy 压缩数组",
        "pb" to "TensorFlow 图模型",
        "meta" to "模型元数据",
        "index" to "模型索引",
        "vocab" to "模型词表",
        "sentinel" to "模型分片标记",
        "ot" to "OpenType 字体",
        "ttc" to "字体合集",
        "woff2" to "Web 字体"
    )

    private fun more3Label(e: String): String? = EXT_LABEL_MORE3[e]


    /** 第五批：剪辑/音频工程、地图、取证、系统日志、代码产物等 */
    private val EXT_LABEL_MORE4 = mapOf(
        "aep" to "After Effects 工程",
        "aepx" to "After Effects XML 工程",
        "prproj" to "Premiere 工程",
        "mogrt" to "Premiere 动态图形模板",
        "veg" to "Vegas 工程",
        "vf" to "Vegas 工程",
        "drp" to "DaVinci Resolve 工程",
        "fcpxml" to "Final Cut Pro XML 工程",
        "fcpxmld" to "Final Cut Pro 资源包",
        "imovieproj" to "iMovie 工程",
        "wlmp" to "Windows Live 影音项目",
        "camproj" to "Camtasia 工程",
        "camrec" to "Camtasia 录制",
        "vpj" to "VideoPad 工程",
        "tvpp" to "TVPaint 工程",
        "mlt" to "MLT 视频工程",
        "kdenlive" to "Kdenlive 工程",
        "osp" to "OpenShot 工程",
        "sfk" to "Sound Forge 峰值",
        "aup" to "Audacity 工程",
        "sesx" to "Audition 会话",
        "sf2" to "SoundFont 音色库",
        "sfz" to "SFZ 音色",
        "dls" to "DLS 音色库",
        "gig" to "GigaStudio 音色",
        "rx2" to "Reason 音色",
        "rex" to "REX 循环",
        "wproj" to "Wavosaur 工程",
        "vrm" to "VRM 虚拟形象",
        "vrml" to "VRML 模型",
        "wrl" to "VRML 模型",
        "x3d" to "X3D 模型",
        "mbtiles" to "离线地图包",
        "pmtiles" to "PMTiles 地图包",
        "osm" to "OpenStreetMap 数据",
        "pbf" to "地图 PBF 数据",
        "shp" to "Shapefile 地图",
        "shx" to "Shapefile 索引",
        "sbn" to "Shapefile 空间索引",
        "sbx" to "Shapefile 索引",
        "prj" to "坐标投影文件",
        "cpg" to "Shapefile 编码",
        "qgs" to "QGIS 工程",
        "qgz" to "QGIS 压缩工程",
        "mxd" to "ArcMap 文档",
        "aprx" to "ArcGIS Pro 工程",
        "lyr" to "ArcGIS 图层",
        "lyrx" to "ArcGIS Pro 图层",
        "style" to "地图样式",
        "hap" to "HarmonyOS 应用包",
        "hsp" to "HarmonyOS 共享包",
        "vsix" to "VS Code 扩展包",
        "nupkg" to "NuGet 包",
        "xpi" to "Firefox 扩展包",
        "oxt" to "LibreOffice 扩展",
        "sb3" to "Scratch 3 项目",
        "love" to "LÖVE 游戏",
        "cba" to "漫画包 · CBA",
        "cbt" to "漫画包 · CBT",
        "cb7" to "漫画包 · CB7",
        "cbr" to "漫画包 · CBR",
        "cbz" to "漫画包 · CBZ",
        "evtx" to "Windows 事件日志",
        "evt" to "Windows 事件日志",
        "etl" to "Windows 跟踪日志",
        "bkf" to "Windows 备份",
        "bkp" to "备份文件",
        "backup" to "备份文件",
        "ab" to "Android 备份",
        "adb" to "Android 调试备份",
        "crypt12" to "WhatsApp 加密备份",
        "crypt14" to "WhatsApp 加密备份",
        "crypt15" to "WhatsApp 加密备份",
        "e01" to "EnCase 取证镜像",
        "aff" to "AFF 取证镜像",
        "aff4" to "AFF4 取证镜像",
        "dd" to "DD 磁盘镜像",
        "pkpass" to "Apple 钱包卡券",
        "p7s" to "分离式数字签名",
        "p7m" to "S/MIME 加密邮件",
        "rpy" to "Ren'Py 脚本",
        "rpyc" to "Ren'Py 编译脚本",
        "renpy" to "Ren'Py 工程",
        "pyc" to "Python 字节码",
        "pyo" to "Python 优化字节码",
        "pyd" to "Python 扩展模块",
        "class" to "Java 字节码",
        "dex" to "Dalvik 字节码",
        "odex" to "优化 Dalvik 字节码",
        "vdex" to "VDEX 字节码",
        "art" to "ART 运行时镜像",
        "wasm" to "WebAssembly 模块",
        "wat" to "WebAssembly 文本",
        "so" to "共享库",
        "dylib" to "macOS 动态库",
        "lib" to "静态库",
        "a" to "静态库"
    )

    private fun more4Label(e: String): String? = EXT_LABEL_MORE4[e]

    /** 第六批：压缩/镜像/模型/医学影像/工程/邮件/电子书/统计/芯片固件等补充 */
    private val EXT_LABEL_MORE5 = mapOf(
        "zst" to "Zstandard 压缩文件", "zstd" to "Zstandard 压缩文件", "tzst" to "TAR.ZST 压缩包",
        "lz4" to "LZ4 压缩文件", "tlz4" to "TAR.LZ4 压缩包",
        "br" to "Brotli 压缩文件", "tbr" to "TAR.BR 压缩包",
        "lzo" to "LZO 压缩文件", "lzop" to "LZOP 压缩文件", "dz" to "Dzip 压缩文件",
        "zpaq" to "ZPAQ 压缩包", "arc" to "ARC 压缩包", "ark" to "ARK 压缩包",
        "pak" to "PAK 资源包", "pk3" to "Quake III PAK", "pk4" to "Quake IV PAK",
        "wad" to "WAD 游戏资源包", "bsa" to "Bethesda BSA 资源包", "ba2" to "Bethesda BA2 资源包",
        "vpk" to "PS Vita 应用包 / Valve 资源包",
        "gguf" to "GGUF 大模型权重", "ggml" to "GGML 大模型权重", "safetensors" to "SafeTensors 模型权重",
        "ckpt" to "TensorFlow/PyTorch 检查点", "pt" to "PyTorch 模型", "pth" to "PyTorch 模型权重",
        "onnx" to "ONNX 模型", "tflite" to "TensorFlow Lite 模型", "mlmodel" to "Core ML 模型",
        "npy" to "NumPy 数组", "npz" to "NumPy 压缩数组", "pkl" to "Python 序列化数据", "joblib" to "Joblib 模型",
        "h5" to "HDF5 数据", "hdf5" to "HDF5 数据", "pb" to "TensorFlow 冻结模型 / 协议数据",
        "dcm" to "DICOM 医学影像", "dicom" to "DICOM 医学影像", "nii" to "NIfTI 医学影像",
        "nii.gz" to "NIfTI 压缩医学影像", "mha" to "MetaImage 医学影像", "mhd" to "MetaImage 头文件",
        "nrrd" to "NRRD 医学影像", "fits" to "FITS 天文数据", "fts" to "FITS 天文数据",
        "las" to "LAS 点云数据", "laz" to "LAZ 压缩点云", "dem" to "DEM 高程数据",
        "asc" to "ASCII 网格 / 高程数据", "hgt" to "SRTM 高程瓦片", "grib" to "GRIB 气象数据",
        "grib2" to "GRIB2 气象数据", "zarr" to "Zarr 数组数据", "pmtiles" to "PMTiles 离线地图",
        "osm.pbf" to "OpenStreetMap PBF 数据",
        "pst" to "Outlook 邮件存档", "ost" to "Outlook 离线邮件", "olm" to "Outlook for Mac 邮件",
        "nsf" to "Lotus Notes 邮件库", "mbx" to "邮箱数据文件",
        "kdbx" to "KeePass 密码数据库", "keychain" to "macOS 钥匙串", "1pif" to "1Password 导出",
        "opvault" to "1Password 保险库",
        "vdi" to "VirtualBox 虚拟硬盘", "vhd" to "虚拟硬盘", "vhdx" to "虚拟硬盘 · VHDX",
        "vmdk" to "VMware 虚拟磁盘", "qcow2" to "QEMU 虚拟磁盘", "qco" to "QEMU 虚拟磁盘",
        "hdd" to "Parallels 虚拟硬盘", "vbox" to "VirtualBox 配置", "pvm" to "Parallels 虚拟机",
        "rom" to "ROM 固件/游戏镜像", "uf2" to "UF2 固件", "hex" to "Intel HEX 固件",
        "s19" to "Motorola S-record 固件", "mot" to "Motorola S-record 固件", "elf" to "ELF 可执行/固件",
        "cap" to "网络抓包文件",
        "ipynb" to "Jupyter Notebook", "rmd" to "R Markdown 文档", "qmd" to "Quarto 文档",
        "rdata" to "R 数据文件", "rds" to "R 数据文件", "rda" to "R 数据文件",
        "mat" to "MATLAB 数据文件", "dta" to "Stata 数据文件", "por" to "SPSS 便携数据",
        "flp" to "FL Studio 工程", "als" to "Ableton Live 工程", "aup3" to "Audacity 3 工程",
        "rpp" to "REAPER 工程", "ptx" to "Pro Tools 工程", "ptf" to "Pro Tools 会话",
        "omf" to "OMF 音频交换工程", "aaf" to "AAF 音视频交换工程",
        "cpr" to "Cubase 工程", "npr" to "Nuendo 工程", "band" to "GarageBand 工程",
        "logicx" to "Logic Pro 工程", "sesx" to "Adobe Audition 会话",
        "3mf" to "3MF 3D 打印模型", "amf" to "AMF 3D 打印模型", "ply" to "PLY 3D 模型/点云",
        "usd" to "Universal Scene Description", "usda" to "USD 文本场景", "usdc" to "USD 二进制场景",
        "usdz" to "USDZ AR 模型", "abc" to "Alembic 三维缓存",
        "gcode" to "3D 打印 G-code", "gco" to "3D 打印 G-code", "ngc" to "数控 G-code",
        "dgn" to "MicroStation 图纸", "rvt" to "Revit 工程", "rfa" to "Revit 族文件",
        "ifc" to "IFC 建筑模型", "sat" to "ACIS 三维模型", "sldprt" to "SolidWorks 零件",
        "sldasm" to "SolidWorks 装配体", "ipt" to "Inventor 零件", "iam" to "Inventor 装配体",
        "catpart" to "CATIA 零件", "catproduct" to "CATIA 装配体",
        "3dm" to "Rhino 3D 模型", "3dmbak" to "Rhino 备份模型",
        "pkg" to "macOS 安装包", "mpkg" to "macOS 多包安装器", "xip" to "macOS 签名归档",
        "flatpakref" to "Flatpak 引用文件", "snap" to "Snap 安装包",
        "ttml" to "TTML 字幕", "dfxp" to "DFXP 字幕", "sbv" to "SBV 字幕", "rt" to "RealText 字幕",
        "fodt" to "Flat ODF 文本文档", "fods" to "Flat ODF 表格", "fodp" to "Flat ODF 演示",
        "kdb" to "Keypass/KeePass 数据库", "age" to "age 加密文件"
    )

    private fun more5Label(e: String): String? = EXT_LABEL_MORE5[e]

    private val EXT_LABEL_MORE6 = mapOf(
        // —— 编程 / 工程 / 构建 ——
        "hpp" to "C++ 头文件", "hh" to "C++ 头文件", "hxx" to "C++ 头文件", "cxx" to "C++ 源文件",
        "cc" to "C/C++ 源文件", "c++" to "C++ 源文件", "ipp" to "C++ 内联实现", "inl" to "C++ 内联文件",
        "tpp" to "C++ 模板实现", "txx" to "C++ 模板源文件", "nasm" to "NASM 汇编源码",
        "wat" to "WebAssembly 文本格式", "ll" to "LLVM IR 中间代码",
        "cu" to "CUDA 源码", "cuh" to "CUDA 头文件", "hip" to "HIP 源码 / Houdini 工程",
        "sol" to "Solidity 智能合约", "move" to "Move 智能合约", "cairo" to "Cairo 智能合约",
        "vy" to "Vyper 智能合约", "rego" to "OPA Rego 策略", "tf" to "Terraform 配置",
        "tfvars" to "Terraform 变量", "tfstate" to "Terraform 状态", "tfplan" to "Terraform 计划",
        "hcl" to "HCL 配置", "nix" to "Nix 表达式", "dhall" to "Dhall 配置",
        "jsonnet" to "Jsonnet 配置", "libsonnet" to "Jsonnet 库", "graphqls" to "GraphQL Schema",
        "ps1xml" to "PowerShell 类型扩展", "clixml" to "PowerShell CLI XML", "http" to "HTTP 请求文件",
        "rest" to "REST 请求文件", "gyp" to "GYP 构建配置", "gypi" to "GYP 包含配置",
        "gn" to "GN 构建配置", "gni" to "GN 包含配置", "bzl" to "Bazel Starlark 脚本",
        "bazel" to "Bazel 构建文件", "star" to "Starlark 脚本", "mak" to "Make 构建文件",
        "ninja" to "Ninja 构建文件", "sbt" to "SBT 构建文件", "pom" to "Maven POM 配置",
        "ivy" to "Ivy 依赖配置", "sln" to "Visual Studio 解决方案", "csproj" to "C# 项目文件",
        "fsproj" to "F# 项目文件", "vbproj" to "VB 项目文件", "vcxproj" to "Visual C++ 项目文件",
        "vcproj" to "Visual C++ 旧版项目", "pbxproj" to "Xcode 工程文件", "xcconfig" to "Xcode 构建配置",
        "entitlements" to "Apple 授权配置", "podspec" to "CocoaPods 描述文件",
        "gemspec" to "RubyGem 描述文件", "nuspec" to "NuGet 包描述", "cabal" to "Haskell Cabal 配置",
        "opam" to "OCaml OPAM 配置", "rockspec" to "LuaRocks 描述文件", "spec" to "软件包规范文件",
        "sum" to "校验和清单",

        // —— 文档 / 电子书 / 笔记 ——
        "xlsb" to "Excel 二进制工作簿", "dotx" to "Word 模板", "potx" to "PowerPoint 模板",
        "xltx" to "Excel 模板", "xltm" to "Excel 宏模板", "thmx" to "Office 主题",
        "odc" to "OpenDocument 图表", "odb" to "OpenDocument 数据库", "odf" to "OpenDocument 公式",
        "odg" to "OpenDocument 图形", "odi" to "OpenDocument 图像", "odm" to "OpenDocument 主文档",
        "ott" to "OpenDocument 文本模板", "ots" to "OpenDocument 表格模板",
        "otp" to "OpenDocument 演示模板", "otg" to "OpenDocument 图形模板",
        "otm" to "OpenDocument 宏模板", "kfx" to "Kindle KFX 电子书", "prc" to "Palm/PRC 电子书",
        "ceb" to "Apabi 电子书", "xeb" to "Apabi 电子书", "lrf" to "索尼 LRF 电子书",
        "rb" to "Rocket eBook 电子书", "acsm" to "Adobe ACSM 授权文件",
        "enex" to "Evernote 导出笔记", "xoj" to "Xournal 手写笔记", "joplin" to "Joplin 笔记",
        "note" to "笔记文件", "gnote" to "Gnote 笔记", "zim" to "ZIM 离线维基",
        "tldr" to "tldr 帮助文档", "man" to "Man 手册", "me" to "README/说明文件",
        "diz" to "说明文件", "abw" to "AbiWord 文档", "gnumeric" to "Gnumeric 表格",
        "sxw" to "StarOffice 文档", "sxc" to "StarOffice 表格", "sxi" to "StarOffice 演示",
        "sxd" to "StarOffice 图形", "stw" to "StarOffice 文档模板", "stc" to "StarOffice 表格模板",
        "sti" to "StarOffice 演示模板", "sdd" to "StarOffice 演示", "sdp" to "StarOffice 演示",
        "vor" to "StarOffice 公式",

        // —— 数据 / 数据库 / 地理 ——
        "feather" to "Apache Arrow Feather 数据", "hdt" to "HDT 压缩 RDF 数据",
        "rdf" to "RDF 语义数据", "ttl" to "Turtle RDF 数据", "nt" to "N-Triples 数据",
        "nq" to "N-Quads 数据", "trig" to "TriG 数据", "trix" to "TriX 数据",
        "jsonld" to "JSON-LD 数据", "topojson" to "TopoJSON 地理数据", "kml" to "KML 地理标记",
        "kmz" to "KMZ 压缩地理标记", "gpx" to "GPX 轨迹", "tcx" to "TCX 运动轨迹",
        "fit" to "FIT 运动数据", "sbf" to "SBF 原始导航数据", "ubx" to "u-blox 原始导航数据",
        "rtcm" to "RTCM 差分定位数据", "rinex" to "RINEX 卫星观测数据", "obs" to "GNSS 观测数据",
        "sp3" to "SP3 精密星历", "clk" to "CLK 精密钟差", "nav" to "GNSS 导航电文",
        "shp" to "Shapefile 矢量数据", "shx" to "Shapefile 索引", "prj" to "GIS 投影定义",
        "cpg" to "Shapefile 编码定义", "qgz" to "QGIS 压缩工程", "qgs" to "QGIS 工程",
        "mxd" to "ArcMap 地图文档", "aprx" to "ArcGIS Pro 工程", "lyr" to "ArcGIS 图层",
        "lyrx" to "ArcGIS Pro 图层", "tab" to "MapInfo 表", "mif" to "MapInfo 交换格式",
        "gml" to "GML 地理标记", "osm" to "OpenStreetMap 数据",
        "sqlite3" to "SQLite 数据库", "db3" to "SQLite 数据库", "frm" to "MySQL 表结构",
        "ibd" to "MySQL InnoDB 表空间", "myd" to "MySQL MyISAM 数据", "myi" to "MySQL MyISAM 索引",
        "ldf" to "SQL Server 日志", "ndf" to "SQL Server 辅助数据", "dmp" to "数据库导出 / 内存转储",
        "realm" to "Realm 数据库", "duckdb" to "DuckDB 数据库", "lmdb" to "LMDB 数据库",
        "mdbx" to "MDBX 数据库", "leveldb" to "LevelDB 数据",
        "sav" to "SPSS 数据", "zsav" to "SPSS 压缩数据", "sas7bdat" to "SAS 数据",
        "sas7bcat" to "SAS 目录", "xpt" to "SAS XPORT 数据", "jmp" to "JMP 数据",
        "nc" to "NetCDF 科学数据", "nc4" to "NetCDF-4 数据", "cdf" to "CDF 科学数据",
        "he5" to "HDF5 科学数据", "bufr" to "BUFR 气象数据", "grb" to "GRIB 气象数据",
        "edf" to "EDF 生理信号", "gdf" to "GDF 生理信号", "vhdr" to "BrainVision 数据头",
        "vmrk" to "BrainVision 标记", "eeg" to "EEG 脑电数据", "cnt" to "EEG 连续数据",
        "avg" to "EEG 平均数据", "set" to "EEG 数据集", "fdt" to "EEG 数据", "lay" to "EEG 布局",
        "snirf" to "SNIRF 近红外数据",

        // —— 音频 / 音乐工程 / 视频工程 ——
        "sf2" to "SoundFont 2 音色库", "sfz" to "SFZ 音色定义", "dls" to "DLS 音色库",
        "gig" to "GigaStudio 音色库", "nki" to "Kontakt 音色", "fxp" to "VST 预设",
        "fxb" to "VST 预设库", "vst" to "VST 插件", "vst3" to "VST3 插件", "axt" to "Audio Unit 插件",
        "aup" to "Audacity 旧版工程", "cwp" to "Cakewalk 工程", "ses" to "Adobe Audition 会话",
        "prproj" to "Premiere Pro 工程", "veg" to "Vegas 视频工程", "vf" to "Vegas 视频工程",
        "fcpxml" to "Final Cut Pro XML 工程", "kdenlive" to "Kdenlive 视频工程",
        "mlt" to "MLT 视频工程", "wlmp" to "Windows Live 影音工程", "dvp" to "DV 视频工程",
        "drp" to "DaVinci Resolve 工程", "aep" to "After Effects 工程", "aepx" to "After Effects XML 工程",
        "hiplc" to "Houdini 非商业工程", "nk" to "Nuke 工程",
        "nukescript" to "Nuke 脚本", "camproj" to "Camtasia 工程", "camrec" to "Camtasia 录制",
        "screenflow" to "ScreenFlow 工程", "fla" to "Flash 工程", "xfl" to "Flash 工程目录",

        // —— 图像 / 3D / CAD / 游戏资源 ——
        "ora" to "OpenRaster 分层图像", "krz" to "Krita 笔刷", "ase" to "Aseprite 精灵",
        "aseprite" to "Aseprite 工程", "pixel" to "Pixel 图像", "piskel" to "Piskel 精灵",
        "3ds" to "3DS ROM / 3D Studio 模型", "dae" to "Collada 3D 模型", "wrl" to "VRML 3D 模型",
        "vrml" to "VRML 3D 模型", "x3d" to "X3D 3D 模型", "x3db" to "X3D 二进制模型",
        "pcd" to "PCD 点云", "pts" to "PTS 点云", "xyz" to "XYZ 点云", "e57" to "E57 点云",
        "skp" to "SketchUp 模型", "nwd" to "Navisworks 模型", "nwc" to "Navisworks 缓存",
        "nwf" to "Navisworks 文件集", "pck" to "Godot 资源包", "unitypackage" to "Unity 资源包",
        "unity3d" to "Unity 资源包", "assetbundle" to "Unity AssetBundle", "resS" to "Unity 资源数据",
        "uasset" to "Unreal 资源", "umap" to "Unreal 地图", "uexp" to "Unreal 资源数据",
        "ubulk" to "Unreal 批量数据",
        "nes" to "NES ROM", "sfc" to "SNES ROM", "smc" to "SNES ROM", "gb" to "Game Boy ROM",
        "gbc" to "Game Boy Color ROM", "gba" to "GBA ROM", "nds" to "Nintendo DS ROM",
        "cia" to "3DS CIA 安装包", "3dsx" to "3DS 自制程序", "nsp" to "Switch NSP 包",
        "xci" to "Switch XCI 镜像", "wbfs" to "Wii WBFS 镜像", "wud" to "Wii U 磁盘",
        "wup" to "Wii U 更新包", "rpx" to "Wii U 可执行文件", "dol" to "GameCube/Wii 可执行文件",
        "chd" to "MAME CHD 镜像", "gdi" to "Dreamcast GDI 镜像", "gcz" to "GameCube GCZ 镜像",
        "rvz" to "Dolphin RVZ 镜像", "wia" to "Wii WIA 镜像", "nkit" to "NKit 压缩镜像",

        // —— 安装包 / 安全 / 系统配置 ——
        "msix" to "MSIX 安装包", "appx" to "AppX 安装包", "appxbundle" to "AppX 捆绑包",
        "msixbundle" to "MSIX 捆绑包", "appinstaller" to "App Installer 描述",
        "nupkg" to "NuGet 包", "vsix" to "VS Code 扩展包", "xpi" to "Firefox 扩展包",
        "crx" to "Chrome 扩展包", "whl" to "Python Wheel 包", "egg" to "Python Egg 包",
        "gem" to "RubyGem 包", "crate" to "Rust Crate 包", "apkm" to "APKM 安装包",
        "appimage" to "AppImage 便携程序", "flatpak" to "Flatpak 包", "run" to "Linux 安装程序",
        "csr" to "证书签名请求", "p10" to "PKCS#10 证书请求", "p7b" to "PKCS#7 证书链",
        "p7c" to "PKCS#7 证书", "spc" to "软件发布证书", "pvk" to "私钥文件",
        "ppk" to "PuTTY 私钥", "pub" to "公钥文件", "gpg" to "GnuPG 加密/签名文件",
        "pgp" to "PGP 加密/签名文件", "asc" to "ASCII 签名/密钥", "sig" to "数字签名",
        "ovpn" to "OpenVPN 配置", "rdp" to "远程桌面配置", "nmconnection" to "NetworkManager 连接",
        "network" to "网络配置", "netdev" to "systemd 网络设备", "link" to "systemd 网络链路",
        "mount" to "systemd 挂载单元", "automount" to "systemd 自动挂载",
        "path" to "systemd 路径单元", "slice" to "systemd 资源切片", "scope" to "systemd 作用域",
        "target" to "systemd 启动目标", "device" to "systemd 设备单元",
        "pf" to "Prefetch 预读取文件", "evtx" to "Windows 事件日志", "etl" to "Windows 跟踪日志",
        "mdmp" to "Windows 小型转储", "hdmp" to "Windows 堆转储",
        "torrent" to "BitTorrent 种子", "aria2" to "aria2 下载任务",
        "part" to "未完成下载", "crdownload" to "Chrome 未完成下载",
        "download" to "未完成下载", "opdownload" to "Opera 未完成下载",
        "swp" to "Vim 交换文件", "swo" to "Vim 交换文件"
    )

    private fun more6Label(e: String): String? = EXT_LABEL_MORE6[e]

    private val EXT_LABEL_MORE7 = mapOf(
        // —— 办公 / 出版 / 邮件 / 电子书 ——
        "indt" to "InDesign 模板", "indb" to "InDesign 图书", "qxp" to "QuarkXPress 工程",
        "vsdm" to "Visio 宏绘图", "vssx" to "Visio 模具", "vstx" to "Visio 模板",
        "vssm" to "Visio 宏模具", "vstm" to "Visio 宏模板", "mpt" to "Project 模板",
        "mpx" to "Project 交换文件", "onepkg" to "OneNote 包",
        "dbx" to "Outlook Express 邮件库", "msf" to "Thunderbird 邮件索引",
        "emlx" to "Apple Mail 邮件", "olk14" to "Outlook Mac 邮件库", "olk15" to "Outlook Mac 邮件库",
        "ldif" to "LDIF 目录数据", "vcard" to "vCard 联系人", "nws" to "Windows Mail 邮件",
        "tpz" to "Topaz 电子书", "topaz" to "Topaz 电子书", "imp" to "Impression 电子书",
        "hlv" to "Hiebook 电子书", "lrs" to "索尼 LRS 电子书", "lrx" to "索尼 LRX 电子书",
        "ebk" to "eBook 电子书", "mbp" to "Mobipocket 笔记",

        // —— 视频 / 音频 ——
        "m2p" to "MPEG-2 视频", "ps" to "MPEG 程序流 / PostScript 文档", "mpe" to "MPEG 视频",
        "r3d" to "RED 摄像机视频", "braw" to "Blackmagic RAW 视频", "ari" to "ARRIRAW 视频",
        "ism" to "Smooth Streaming 清单", "f4m" to "Adobe HDS 清单",
        "mp2" to "MP2 音频", "mpa" to "MPEG 音频", "tak" to "TAK 无损音频",
        "ofr" to "OptimFROG 音频", "ofs" to "OptimFROG 流", "dss" to "DSS 录音",
        "ds2" to "DS2 录音", "msv" to "Memory Stick 录音", "vox" to "VOX 语音",
        "sam" to "SAM 音频", "slk" to "SILK 音频 / SYLK 表格",
        "dct" to "DCT 录音", "cda" to "CD 音轨", "ram" to "RealAudio 链接",

        // —— 数据 / 数据库 / GIS ——
        "jsonl" to "JSON Lines 数据", "psv" to "竖线分隔数据", "sqlitedb" to "SQLite 数据库",
        "db4" to "SQLite 数据库", "fmp12" to "FileMaker 12 数据库", "fp7" to "FileMaker 7 数据库",
        "4dd" to "4D 数据库", "rdb" to "Redis 快照", "aof" to "Redis 追加日志",
        "sst" to "LevelDB 表文件", "h2.db" to "H2 数据库", "mv.db" to "H2 MVStore 数据库",
        "qix" to "MapInfo 空间索引", "qml" to "QGIS 图层样式", "sld" to "OGC 样式描述",
        "gdb" to "ESRI 文件地理数据库",

        // —— 生物 / 医学 / 科学 ——
        "bam" to "BAM 比对数据", "bai" to "BAM 索引", "cram" to "CRAM 压缩比对数据",
        "gtf" to "GTF 基因注释", "gff" to "GFF 基因注释", "gff3" to "GFF3 基因注释",
        "bed" to "BED 基因组区间", "bigwig" to "BigWig 基因组轨道", "bw" to "BigWig 基因组轨道",
        "fasta" to "FASTA 序列", "fa" to "FASTA 序列", "fna" to "FASTA 核酸序列", "faa" to "FASTA 蛋白序列",
        "fastq" to "FASTQ 测序数据", "fq" to "FASTQ 测序数据",
        "mzml" to "mzML 质谱数据", "mzxml" to "mzXML 质谱数据", "wiff" to "SCIEX 质谱数据",
        "hl7" to "HL7 医疗消息", "nirs" to "NIRS 近红外数据",

        // —— 3D / CAD ——
        "lwo" to "LightWave 模型", "lws" to "LightWave 场景", "geo" to "Geometry 模型",
        "mtl" to "OBJ 材质库", "x3dv" to "X3D VRML 模型", "off" to "OFF 3D 网格",
        "jt" to "JT 3D 模型",

        // —— 图像 / 矢量 ——
        "cpt" to "Corel Photo-Paint 图像", "pat" to "Photoshop 图案", "grd" to "Photoshop 渐变",
        "svgz" to "压缩 SVG 矢量图", "emf" to "EMF 矢量图", "wmf" to "WMF 矢量图",
        "cgm" to "CGM 矢量图", "fh11" to "FreeHand 11 图形", "fh10" to "FreeHand 10 图形",

        // —— 压缩 / 安全 / 安装 / 配置 ——
        "lzx" to "LZX 压缩文件", "winzip" to "WinZip 压缩包", "zoo" to "Zoo 压缩包",
        "bz" to "BZIP2 压缩文件", "tb2" to "TAR.BZ2 压缩包", "tlz" to "TAR.LZMA 压缩包",
        "txz" to "TAR.XZ 压缩包", "kpdx" to "KeePass 1.x 数据库",
        "enc" to "加密文件", "crypt" to "加密文件", "locked" to "锁定文件",
        "gitattributes" to "Git 属性配置", "gitmodules" to "Git 子模块配置",
        "gitconfig" to "Git 配置", "dockerignore" to "Docker 忽略清单",
        "editorconfig" to "EditorConfig 配置", "clang-format" to "clang-format 配置",
        "clang-tidy" to "clang-tidy 配置", "eslintrc" to "ESLint 配置",
        "prettierrc" to "Prettier 配置", "stylelintrc" to "Stylelint 配置",
        "babelrc" to "Babel 配置", "pylintrc" to "Pylint 配置",
        "flake8" to "Flake8 配置", "coveragerc" to "Coverage 配置",

        // —— 字幕 / 快捷方式 ——
        "sami" to "SAMI 字幕", "jss" to "JSS 字幕", "mpl2" to "MPL2 字幕",
        "qtxt" to "QT 文本字幕", "bookmark" to "浏览器书签", "desktop" to "Linux 桌面入口"
    )

    private fun more7Label(e: String): String? = EXT_LABEL_MORE7[e]

    /** 两段/三段组合后缀的完整说明，详情和列表都用这个 */
    // 一个后缀对应两种以上真实格式时，把两种都写出来（用户要“信息精准、符合逻辑”）
    private val AMBIGUOUS_LABEL = mapOf(
        "dts" to "DTS 音频 / 设备树源码（DTS）",
        "smi" to "SAMI 字幕 / SMILES 分子式",
        "sub" to "字幕 · SUB（文本字幕或 VobSub 子通道）",
        "pdb" to "PDB 分子结构 / 调试符号 / Palm 数据库",
        "pb" to "Protobuf 定义 / TensorFlow 冻结模型",
        "sav" to "游戏存档 / SPSS 数据文件",
        "te" to "泰卢固语文本 / SELinux 策略",
        "am" to "Automake 脚本 / 阿姆哈拉语文本",
        "pt" to "PyTorch 权重 / 图纸模板",
        "prt" to "CAD 零件图 / 打印模板",
        "dat" to "通用数据文件（能认内容就按内容展示）",
        "ole2" to "OLE2 复合文档（Office 97-2003 / MSI / WPS）",
        "macho" to "Mach-O 可执行文件（macOS / iOS）",
        "elf" to "ELF 可执行文件 / 共享库（Linux）",
        "class" to "Java 字节码",
        "dex" to "Dalvik 字节码（安卓 DEX）",
        "riff" to "RIFF 容器（AVI / WAV / WebP）",
        "iff" to "IFF 交换格式（AIFF / ILBM）",
        "j2k" to "JPEG 2000 图像",
        "pcap" to "网络抓包 · PCAP",
        "pcapng" to "网络抓包 · PCAPNG",
        "fits" to "FITS 天文数据",
        "squashfs" to "SquashFS 只读文件系统镜像",
        "lha" to "LHA / LZH 压缩包",
        "arj" to "ARJ 压缩包",
        "torrent" to "BitTorrent 种子",
        "pem" to "PEM 证书 / 私钥",
        "asc" to "PGP 公钥 / 签名（ASCII）",
        "gguf" to "GGUF 大模型权重",
        "voc" to "Creative VOC 音频",
        "ani" to "Windows 动态光标",
    )

    private val COMPOUND_LABEL = mapOf(
        "tar.gz" to "TAR.GZ 压缩包", "tar.bz2" to "TAR.BZ2 压缩包", "tar.xz" to "TAR.XZ 压缩包",
        "tar.zst" to "TAR.ZST 压缩包", "tar.lz4" to "TAR.LZ4 压缩包", "tar.lzma" to "TAR.LZMA 压缩包",
        "tar.lz" to "TAR.LZ 压缩包", "tar.z" to "TAR.Z 压缩包", "tar.br" to "TAR.BR 压缩包",
        "7z.001" to "7Z 分卷压缩包（第 1 卷）", "zip.001" to "ZIP 分卷压缩包（第 1 卷）",
        "rar.001" to "RAR 分卷压缩包（第 1 卷）", "tar.001" to "TAR 分卷压缩包（第 1 卷）",
        "tar.gz.001" to "TAR.GZ 分卷压缩包（第 1 卷）",
        "tar.bz2.001" to "TAR.BZ2 分卷压缩包（第 1 卷）",
        "tar.xz.001" to "TAR.XZ 分卷压缩包（第 1 卷）",
        "tar.lzma.001" to "TAR.LZMA 分卷压缩包（第 1 卷）",
        "tar.lz.001" to "TAR.LZ 分卷压缩包（第 1 卷）",
        "tar.z.001" to "TAR.Z 分卷压缩包（第 1 卷）",
        "tar.zst.001" to "TAR.ZST 分卷压缩包（第 1 卷）",
        "tar.lz4.001" to "TAR.LZ4 分卷压缩包（第 1 卷）",
        "tar.br.001" to "TAR.BR 分卷压缩包（第 1 卷）",
        "iso.001" to "ISO 光盘镜像分卷（第 1 卷）",
        "esd.001" to "Windows ESD 系统镜像分卷（第 1 卷）",
        "wim.001" to "Windows WIM 系统镜像分卷（第 1 卷）",
        "img.001" to "磁盘镜像分卷（第 1 卷）",
        "bin.001" to "二进制数据分卷（第 1 卷）",
        "dmg.001" to "macOS 磁盘映像分卷（第 1 卷）",
        "qcow2.001" to "QEMU 虚拟磁盘分卷（第 1 卷）",
        "vmdk.001" to "VMware 虚拟磁盘分卷（第 1 卷）",
        "vhd.001" to "虚拟硬盘分卷（第 1 卷）",
        "vhdx.001" to "虚拟硬盘分卷（第 1 卷）",
        "exe.001" to "Windows 程序分卷（第 1 卷）",
        "nii.gz" to "NIfTI 压缩医学影像",
        "osm.pbf" to "OpenStreetMap PBF 数据",
        "d.ts" to "TypeScript 声明文件", "min.js" to "压缩版 JavaScript", "min.css" to "压缩版 CSS",
        "user.js" to "浏览器用户脚本", "user.css" to "浏览器用户样式", "schema.json" to "JSON Schema 描述文件",
        "go.mod" to "Go 模块文件", "go.sum" to "Go 模块校验", "package.json" to "Node.js 包描述",
        "package-lock.json" to "npm 锁定文件", "Cargo.toml" to "Rust 包描述", "Cargo.lock" to "Rust 锁定文件",
        "build.gradle.kts" to "Gradle Kotlin 构建脚本", "settings.gradle.kts" to "Gradle Kotlin 设置",
        "gradle.properties" to "Gradle 配置", "AndroidManifest.xml" to "Android 清单文件",
        "requirements.txt" to "Python 依赖清单", "Pipfile" to "Pipenv 配置", "Pipfile.lock" to "Pipenv 锁定文件",
        "pyproject.toml" to "Python 项目配置", "poetry.lock" to "Poetry 锁定文件",
        "composer.json" to "Composer 包描述", "composer.lock" to "Composer 锁定文件",
        "Gemfile.lock" to "Bundler 锁定文件", "Podfile.lock" to "CocoaPods 锁定文件",
        "docker-compose.yml" to "Docker Compose 配置", "docker-compose.yaml" to "Docker Compose 配置",
        "h2.db" to "H2 数据库", "mv.db" to "H2 MVStore 数据库"
    ) + (1..99).associate { "%03d".format(it) to "分卷 / 拆分文件（第 $it 卷）" } +
        (0..99).associate { "r%02d".format(it) to "RAR 分卷（第 $it 卷）" } +
        (1..99).associate { "z%02d".format(it) to "ZIP 分卷（第 $it 卷）" }

    /** .ts 双含义：只有明确的 MPEG-TS 视频 MIME 才当视频，其余按 TypeScript 源码处理 */
    /** 188 字节固定包长 + 每包开头 0x47：典型的 MPEG-TS 传输流 */
    private fun looksMpegTs(f: File): Boolean = try {
        if (!f.isFile || f.length() < 188L * 4) false else {
            RandomAccessFile(f, "r").use { raf ->
                val buf = ByteArray(188 * 3)
                var got = 0
                while (got < buf.size) {
                    val r = raf.read(buf, got, buf.size - got)
                    if (r <= 0) break
                    got += r
                }
                got >= buf.size && buf[0].toInt() == 0x47 && buf[188].toInt() == 0x47 && buf[376].toInt() == 0x47
            }
        }
    } catch (_: Throwable) { false }

    private fun isTsCode(mime: String): Boolean {
        val m = mime.lowercase()
        return !(m.contains("mp2t") || m.contains("mpegts") || m.contains("m2ts"))
    }


    /** 任意第 N 卷的显示：ISO.002 也要显示“ISO 光盘镜像分卷（第 2 卷）” */
    private fun splitVolumeLabel(name: String): String? {
        val m = Regex("(.+)\\.(\\d{3})").matchEntire(name) ?: return null
        val base = m.groupValues[1]
        val index = m.groupValues[2].toIntOrNull() ?: return null
        val inner = extOf(base)
        if (inner.isEmpty()) return null
        val kind = when (inner) {
            "iso" -> "ISO 光盘镜像"
            "esd" -> "Windows ESD 系统镜像"
            "wim" -> "Windows WIM 系统镜像"
            "img" -> "磁盘镜像"
            "dmg" -> "macOS 磁盘映像"
            "qcow2" -> "QEMU 虚拟磁盘"
            "vmdk" -> "VMware 虚拟磁盘"
            "vhd", "vhdx" -> "虚拟硬盘"
            "exe" -> "Windows 程序"
            "zip" -> "ZIP 压缩包"
            "rar" -> "RAR 压缩包"
            "7z" -> "7Z 压缩包"
            "tar" -> "TAR 归档"
            "tar.gz", "gz", "tgz" -> "TAR.GZ / GZIP 压缩包"
            "tar.bz2", "bz2", "tbz", "tbz2" -> "TAR.BZ2 / BZIP2 压缩包"
            "tar.xz", "xz", "txz" -> "TAR.XZ / XZ 压缩包"
            "tar.zst", "zst", "tzst" -> "TAR.ZST / Zstandard 压缩包"
            "tar.lz4", "lz4", "tlz4" -> "TAR.LZ4 / LZ4 压缩包"
            "tar.br", "br", "tbr" -> "TAR.BR / Brotli 压缩包"
            "tar.lzma", "lzma", "tlz" -> "TAR.LZMA 压缩包"
            "tar.z", "z" -> "TAR.Z / Unix 压缩包"
            else -> null
        } ?: return null
        return "${kind}分卷（第 $index 卷）"
    }

    /** 人类可读的文件类型标签，一眼看懂；未知扩展给出“未知类型”而不是原样吐 tx2 */
    /** 认得的格式总数（列表页 / 关于页用来给用户看「支持多少种」） */
    fun knownFormatCount(): Int {
        val all = HashSet<String>()
        all.addAll(IMAGE_EXT); all.addAll(VIDEO_EXT); all.addAll(AUDIO_EXT)
        all.addAll(ARCHIVE_EXT); all.addAll(DOC_EXT); all.addAll(TEXT_EXT)
        all.addAll(TypeDetectExtra.IMAGE_EXT); all.addAll(TypeDetectExtra.VIDEO_EXT)
        all.addAll(TypeDetectExtra.AUDIO_EXT); all.addAll(TypeDetectExtra.DOC_EXT)
        all.addAll(TypeDetectExtra.ARCHIVE_EXT); all.addAll(TypeDetectExtra.TEXT_EXT)
        all.addAll(TypeDetectWide.IMAGE_EXT); all.addAll(TypeDetectWide.VIDEO_EXT)
        all.addAll(TypeDetectWide.AUDIO_EXT); all.addAll(TypeDetectWide.DOC_EXT)
        all.addAll(TypeDetectWide.ARCHIVE_EXT); all.addAll(TypeDetectWide.TEXT_EXT)
        all.addAll(TypeDetectWide.LABELS.keys)
        all.addAll(CodeLang.EXT)
        all.addAll(CodeLangMore.EXT)
        all.addAll(FormatMore.EXT)
        all.addAll(TypeDetectUltra.IMAGE_EXT); all.addAll(TypeDetectUltra.VIDEO_EXT)
        all.addAll(TypeDetectUltra.AUDIO_EXT); all.addAll(TypeDetectUltra.DOC_EXT)
        all.addAll(TypeDetectUltra.ARCHIVE_EXT); all.addAll(TypeDetectUltra.DATA_EXT)
        all.addAll(TypeDetectUltra.MISC_EXT)
        all.addAll(TypeDetectUltra2.DOC_EXT); all.addAll(TypeDetectUltra2.MISC_EXT)
        all.addAll(ExtMime.mimeKeys())
        all.addAll(TypeDetectUltra3.allKeys())
        all.addAll(TypeDetectUltra4.allKeys())
        return all.size
    }

    /**
     * 文件头识别行的中文名。
     *
     * 这里必须结合文件名，不能只拿魔术字：ESD、WIM、SWM 共用同一套微软 WIM 容器头
     * （开头都是 "MSWIM"），只看文件头永远只能得出 WIM。真正的 ESD 系统镜像本身就是
     * WIM 容器，所以详情里应显示「ESD（微软 WIM 容器）」，而不是干巴巴一个 WIM，
     * 否则用户会以为软件把 .esd 认错了。
     */
    fun magicLabel(name: String, magic: String?): String {
        if (magic == null) return "无法识别"
        val lower = name.trim().lowercase()
        val ext = extOf(lower)
        val isEsd = ext == "esd" || lower.contains(".esd.")
        val isSwm = ext == "swm" || lower.contains(".swm.")
        val isWim = ext == "wim" || lower.contains(".wim.")
        if (magic.equals("wim", ignoreCase = true)) {
            return when {
                isEsd -> "ESD（微软 WIM 容器）"
                isSwm -> "SWM（WIM 分卷容器）"
                isWim -> "WIM（微软映像容器）"
                else -> "WIM 容器（文件头 MSWIM，扩展名不是 .wim/.esd/.swm）"
            }
        }
        if (magic.equals("lgx", ignoreCase = true)) return "LGX1（罗根容器）"
        return magic.uppercase()
    }

    /** ESD 与 WIM 共用容器头，详情里补一句解释，避免用户误以为识别错了 */
    fun containerNote(name: String, magic: String?): String? {
        if (magic == null || !magic.equals("wim", ignoreCase = true)) return null
        val lower = name.trim().lowercase()
        return when {
            lower.endsWith(".esd") || lower.contains(".esd.") ->
                "ESD 与 WIM 共用微软 WIM 容器头（MSWIM），单看文件头无法区分；这里按扩展名 .esd 判定为 ESD，文件本身是正常的 Windows 系统镜像。"
            lower.endsWith(".swm") || lower.contains(".swm.") ->
                "SWM 是 WIM 的分卷容器，文件头与 WIM 相同；这里按扩展名 .swm 判定为 SWM 分卷。"
            lower.endsWith(".wim") || lower.contains(".wim.") -> null
            else -> "文件头是微软 WIM 容器，但扩展名不是 .wim/.esd/.swm；可能是改名文件，按 WIM 容器处理。"
        }
    }

    // 列表里同一个文件每次重绘都会要一次标签，而 labelOf 会读文件头（sfnt/zip/cue…）。
    // 不缓存的话滑动列表就是一遍遍主线程读盘，越滑越卡。按 路径|大小|修改时间 记 400 条。
    private val labelCache = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 400
    }

    fun labelOf(name: String, mime: String = "", file: File? = null): String {
        val key = try {
            if (file != null) name + "|" + mime + "|" + file.length() + "|" + file.lastModified()
            else name + "|" + mime + "|"
        } catch (_: Throwable) { name + "|" + mime }
        synchronized(labelCache) { labelCache[key]?.let { return it } }
        val r = computeLabelOf(name, mime, file)
        synchronized(labelCache) { labelCache[key] = r }
        return r
    }

    private fun computeLabelOf(name: String, mime: String = "", file: File? = null): String {
        val e = extOf(name)
        val lname = name.trim().lowercase()
        // 后缀被改过的字体：内容就是 sfnt，标签直接按字体说，不再叫“文件”
        if (file != null && e !in FontPack.SINGLE_EXT && FontMeta.isSfnt(file)) {
            return "字体文件（按内容识别 · 原后缀 .${e.ifBlank { "无" }}）"
        }
        // .cache/.cac 的 MIME 表条目是 chemical/x-cache，不能拿它当“分子结构”；
        // 先看目录和文件头：.thumbnails 下通常是 PNG/JPEG 缩略图，其它位置是通用缓存。
        if (e == "cache" || e == "cac") {
            return cacheLabel(e, file)
        }
        // 主题/字体包优先给出真实叫法；.itz 还要看包内是不是真有字体，别把音轨误标成字体包
        if (e == "hwt") return "华为主题/字体包 · HWT"
        if (e == "mtz") return "小米主题/字体包 · MTZ"
        if (e == "itz") {
            if (file != null && FontPack.looksLikeZip(file)) {
                return if (FontPack.zipHasFontEntries(file)) "vivo 主题/字体包 · ITZ"
                else "vivo 主题包 · ITZ（包内没有可读字体）"
            }
            return "IT 压缩音轨 · ITZ"
        }
        // 精准文件名（go.mod / package.json / AndroidManifest.xml…）先查，否则这些键永远查不到
        COMPOUND_LABEL[lname]?.let { return it }
        COMPOUND_LABEL[name.trim()]?.let { return it }
        Lgx.label(e)?.let { return it }
        splitVolumeLabel(name)?.let { return it }
        // .bak/.backup/.orig 这类备份副本：剥掉壳按原文件判断，标签注明是备份
        DeepId.backupLabel(name)?.let { return it }
        if (e == "cue" && file != null) {
            // 只读前 2KB：别为了一个标签把整部大文件读进内存（列表滚动会卡死）
            val txt = try {
                java.io.FileInputStream(file).use { ins ->
                    val buf = ByteArray(2048)
                    val n = ins.read(buf)
                    String(buf, 0, maxOf(n, 0), Charsets.ISO_8859_1)
                }
            } catch (_: Throwable) { "" }
            val data = Regex("FILE\\s+\"([^\"]+)\"").find(txt)?.groupValues?.get(1)
            return if (!data.isNullOrBlank()) "光盘索引 · CUE（文本，指向 $data）" else "光盘索引 · CUE（文本）"
        }
        // .sub 在 CloneCD 光盘旁边是子通道数据，不是字幕
        if (e == "sub" && file != null) {
            val base = file.name.substringBeforeLast('.', file.name)
            val dir = file.parentFile
            if (dir != null && listOf("img", "ccd", "cue").any { File(dir, "$base.$it").exists() })
                return "光盘子通道 · SUB"
        }
        if (e == "vhd" && file != null) {
            val vhdl = try { looksText(file) } catch (_: Throwable) { false }
            if (vhdl) return "VHDL 硬件描述语言源码"
        }
        // CHD 无法内置解压：标签直接说清楚，别让用户以为是能直接玩的镜像
        if (e == "chd") return "压缩光盘镜像 · CHD（内置内核不解 CHD，需转 ISO/CUE）"
        // 光盘镜像按真实内容命名：PSP 盘就叫 PSP 盘，系统盘就叫数据盘，别一律叫“磁盘镜像/图片”
        if (file != null && (e == "iso" || e == "img" || e == "mdf" || e == "bin")) {
            val p = DiscProbe.probe(file)
            if (p.isDisc) {
                return when (p.kind) {
                    DiscProbe.Kind.DATA -> "数据 / 系统光盘镜像 · " + e.uppercase()
                    DiscProbe.Kind.RAW -> "裸光盘镜像 · " + e.uppercase()
                    else -> p.kind.label
                }
            }
            if (e == "img") {
                return when (ImageDiskKind.kindOf(file)) {
                    ImageDiskKind.Kind.GEM -> "GEM 位图 · IMG"
                    ImageDiskKind.Kind.PHOTO -> "图片 · IMG"
                    ImageDiskKind.Kind.DISK -> "磁盘镜像 · IMG（按镜像浏览）"
                    ImageDiskKind.Kind.UNKNOWN -> "图片 · IMG"
                }
            }
        }
        // 多语言资源（values-zh/…、zh-Hans.lproj/…、xxx_zh.po）：直接标出是哪种语言，方便一眼认出
        try {
            com.luogen.filehub.data.LocLang.label(name, file?.absolutePath ?: name)?.let { return it }
        } catch (_: Throwable) {}
        // 后缀有歧义 / 被改名的：先按文件头与包内结构再判断一次
        com.luogen.filehub.data.Ambiguous.label(e, file)?.let { return it }
        COMPOUND_LABEL[e]?.let { return it }
        AMBIGUOUS_LABEL[e]?.let { return it }
        if (e == "ts") return if (!isTsCode(mime) || (file != null && looksMpegTs(file))) "MPEG-TS 视频" else "TypeScript 源码"
        EXT_LABEL[e]?.let { return it }
        SYSTEM_EXT[e]?.let { return it }
        TypeDetectUltra.label(e)?.let { return it }
        TypeDetectUltra4.label(e)?.let { return it }
        TypeDetectUltra3.label(e)?.let { return it }
        TypeDetectUltra2.label(e)?.let { return it }
        moreLabel(e)?.let { return it }
        more2Label(e)?.let { return it }
        more3Label(e)?.let { return it }
        more4Label(e)?.let { return it }
        more5Label(e)?.let { return it }
        more6Label(e)?.let { return it }
        more7Label(e)?.let { return it }
        FormatMore.labelOf(e)?.let { return it }
        ExtMime.label(e)?.let { return it }
        CodeLangMore.labelOf(e)?.let { return it }
        CodeLang.labelOf(e)?.let { return it }
        TypeDetectWide.labelOf(e)?.let { return it }
        TypeDetectExtra.labelOf(e)?.let { return it }
        // 兜底字典：前面所有专门模块都不认识的后缀，这里给一个准确的中文名字（几百种）
        ExtNames.labelOf(e)?.let { return it }
        // 游戏光盘 / 主机固件 / 掌机包 / 音游音频这类后缀，单独一本字典
        GameFormats.labelOf(e)?.let { return it }
        // 谁都不认识的后缀/无后缀：最后按“包里装了什么”给真实身份
        DeepId.label(e, file)?.let { return it }
        val known = when {
            e == "apk" -> "APK 安装包"
            e == "xapk" -> "XAPK 分包安装包"
            e == "apks" -> "APKS 分包安装包"
            e == "apkm" -> "APKM 分包安装包"
            e in IMAGE_EXT -> "图片 · ${e.uppercase()}"
            e in VIDEO_EXT -> "视频 · ${e.uppercase()}"
            e in AUDIO_EXT -> "音频 · ${e.uppercase()}"
            e in ARCHIVE_EXT || e.contains("tar.") || e.matches(Regex("(\\d{3}|r\\d{2}|z\\d{2})")) -> "压缩包 · ${e.uppercase()}"
            e == "pdf" -> "PDF 文档"
            e == "doc" || e == "docx" -> "Word 文档"
            e == "xls" || e == "xlsx" || e == "csv" -> "表格 · ${e.uppercase()}"
            e == "ppt" || e == "pptx" -> "幻灯片 · ${e.uppercase()}"
            e in TEXT_EXT -> "文本 · ${e.uppercase()}"
            e.isEmpty() && mime.startsWith("text/") -> "文本文件"
            else -> ""
        }
        if (known.isNotEmpty()) return known
        if (e.isEmpty() && file != null && file.isFile) {
            val magic = try { detectByMagic(file) } catch (_: Throwable) { null }
            if (magic != null) {
                val c = when {
                    magic in IMAGE_EXT -> "图片"
                    magic in VIDEO_EXT -> "视频"
                    magic in AUDIO_EXT -> "音频"
                    magic in ARCHIVE_EXT -> "压缩包"
                    magic == "pdf" -> "PDF 文档"
                    magic == "txt" -> "文本"
                    else -> "文件"
                }
                return "$c（按内容识别 · ${magic.uppercase()}）"
            }
        }
        return if (e.isEmpty()) "无后缀 · 未知类型" else "文件 · ${e.uppercase()}"
    }

    /**
     * .cache/.cac 不是化学格式。优先看文件头与所在目录：
     * - .thumbnails / thumb / cache 目录里的 PNG/JPEG，是缩略图缓存；
     * - 其它位置的 PNG/JPEG 是图片缓存；
     * - 认不出内容就老老实实叫“缓存文件”，绝不叫“分子结构”。
     */
    private fun cacheLabel(ext: String, file: File?): String {
        val magic = if (file != null) {
            try { detectByMagic(file) } catch (_: Throwable) { null }
        } else null
        val path = file?.absolutePath?.lowercase().orEmpty()
        val thumbDir = path.contains("/.thumbnails/") || path.contains("/thumbnails/") ||
            path.contains("/thumb/") || path.contains("/.thumb/")
        val image = magic != null && magic in IMAGE_EXT
        return when {
            image && thumbDir -> "缩略图缓存 · ${ext.uppercase()}（内容为 ${magic!!.uppercase()} 图片）"
            image -> "图片缓存 · ${ext.uppercase()}（内容为 ${magic!!.uppercase()} 图片）"
            magic != null -> "缓存文件 · ${ext.uppercase()}（内容为 ${magic.uppercase()}）"
            else -> "缓存文件 · ${ext.uppercase()}（未识别出内容类型，不是分子结构）"
        }
    }

    private val CODE_FILE_NAMES = setOf(
        "go.mod", "go.sum", "go.work", "package.json", "package-lock.json", "cargo.toml", "cargo.lock",
        "androidmanifest.xml", "pubspec.yaml", "pubspec.lock", "build.gradle", "build.gradle.kts",
        "settings.gradle", "settings.gradle.kts", "gradle.properties", "dockerfile", "makefile",
        "rakefile", "gemfile", "podfile", "pipfile", "pyproject.toml", "requirements.txt", "composer.json"
    )

    private val ZIP_FAMILY = setOf(
        "zip", "apk", "xapk", "apks", "jar", "war", "docx", "xlsx", "pptx", "epub",
        "odt", "ods", "odp", "whl", "crx", "zipx", "egg", "vsix", "nupkg", "xpi", "oxt",
        "sb3", "love", "rpa", "hap", "hsp", "cba",
        "ipa", "aab", "apkm", "kmz", "3mf", "epub3", "cb7", "ora", "krz", "sketch",
        "hwt", "mtz", "itz",
        // 带宏/模板的 Office、OpenDocument 模板、Visio、思维导图、漫画包同样是 ZIP 外壳：
        // 不列进来会在详情里误报“扩展名与实际内容不符”
        "docm", "dotm", "docxf", "xlsm", "xltm", "xlam", "pptm", "potm", "ppam",
        "ppsx", "ppsm", "sldx", "sldm", "dotx", "potx", "xltx", "thmx",
        "ott", "ots", "otp", "otg", "otm", "fodt", "fods", "fodp", "fodg",
        "vsdx", "xmind", "cbz", "appx", "msix", "usdz"
    )

    /** 读文件头判断真实类型，和扩展名对不上就返回提示，对的返回 null */
    /** 嗅探出来的类型和后缀是不是同一类（.dex 嗅探成 dex 就不该提示"改过后缀"） */
    fun sameFormat(magic: String, ext: String): Boolean {
        val m = magic.lowercase()
        val e = ext.lowercase()
        if (m == e) return true
        // .cache/.cac 是缓存容器，内容本来就可能是 PNG/JPEG/ZIP/文本，不算“改过后缀”。
        if (e == "cache" || e == "cac") return true
        return when (m) {
            "zip" -> e in ZIP_FAMILY
            // ESD/SWM 就是 WIM 容器，不能提示“扩展名与实际内容不符”
            "wim" -> e in setOf("wim", "esd", "swm", "001")
            "jpg" -> e in setOf("jpg", "jpeg", "jfif", "jpe")
            "tiff" -> e in setOf("tif", "tiff")
            "heic" -> e in setOf("heic", "heif")
            "wav" -> e in setOf("wav", "wave")
            "gz" -> e in setOf("gz", "tgz")
            "txt" -> e in setOf(
                "txt", "md", "log", "json", "xml", "html", "htm", "ini", "csv", "yaml", "yml",
                "kt", "kts", "java", "c", "h", "cpp", "hpp", "py", "js", "ts", "sh", "bat",
                "gradle", "properties", "toml", "svg", "sql", "css", "lua", "go", "rs", "php"
            )
            "mp4" -> e in setOf("mp4", "m4v")
            "class" -> e in setOf("class")
            "dex" -> e in setOf("dex")
            "elf" -> e in setOf("elf", "so", "o", "ko")
            "ar" -> e in setOf("a", "lib")
            "tar" -> e in setOf("tar", "cbt")
            else -> false
        }
    }

    fun mismatchHint(f: File): String? {
        if (!f.isFile || f.length() < 12) return null
        val head = ByteArray(16)
        try {
            java.io.FileInputStream(f).use { ins ->
                val n = ins.read(head)
                if (n < 4) return null
            }
        } catch (_: Throwable) { return null }
        val e = extOf(f.name)
        fun sig(vararg b: Int): Boolean {
            for (i in b.indices) if (head[i].toInt() and 0xFF != b[i]) return false
            return true
        }
        val real = when {
            sig(0x50, 0x4B, 0x03, 0x04) || sig(0x50, 0x4B, 0x05, 0x06) || sig(0x50, 0x4B, 0x07, 0x08) -> "zip"
            sig(0x25, 0x50, 0x44, 0x46) -> "pdf"
            sig(0xFF, 0xD8, 0xFF) -> "jpg"
            sig(0x89, 0x50, 0x4E, 0x47) -> "png"
            sig(0x47, 0x49, 0x46, 0x38) -> "gif"
            sig(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07) -> "rar"
            sig(0x37, 0x7A, 0xBC, 0xAF) -> "7z"
            sig(0x66, 0x4C, 0x61, 0x43) -> "flac"
            sig(0x4F, 0x67, 0x67, 0x53) -> "ogg"
            sig(0x1F, 0x8B) -> "gz"
            sig(0xFD, 0x37, 0x7A, 0x58, 0x5A) -> "xz"
            else -> null
        } ?: return null
        // .cache/.cac 的定位就是缓存容器：内容为 PNG/JPEG 是缩略图缓存，与扩展名并不冲突。
        if (e == "cache" || e == "cac") {
            val p = f.absolutePath.lowercase()
            val thumb = p.contains("/.thumbnails/") || p.contains("/thumbnails/") ||
                p.contains("/thumb/") || p.contains("/.thumb/")
            val kind = if (thumb) "缩略图缓存" else "缓存文件"
            return "说明：这是 $kind，内部内容是 ${real.uppercase()}，属于正常缓存，不是把后缀改坏了。"
        }
        val same = when (real) {
            "zip" -> e in ZIP_FAMILY
            "7z" -> e == "7z" || e == "cb7"
            "pdf" -> e == "pdf"
            "jpg" -> e in setOf("jpg", "jpeg", "jfif", "jpe")
            "png" -> e == "png"
            "gif" -> e == "gif"

            "flac" -> e == "flac"
            "ogg" -> e in setOf("ogg", "oga", "opus", "spx")
            "gz" -> e in setOf("gz", "tgz", "tar.gz", "tar.gz.001")
            "xz" -> e in setOf("xz", "txz", "tar.xz")
            "rar" -> e in setOf("rar", "cbr")
            else -> true
        }
        if (same) return null
        val pretty = when (real) {
            "zip" -> if (e == "apk") "APK" else "ZIP/压缩包或 Office 文档"
            else -> real.uppercase()
        }
        return "注意：这个文件内容其实是 $pretty（扩展名 .$e 与实际内容不符，可能是被改过后缀）"
    }

    fun mimeOf(name: String): String {
        val e = extOf(name)
        // 罗根容器：统一一个自注册媒体类型，别的应用/系统“用其他应用打开”时能认出是我们
        if (e in Lgx.EXTS) return "application/vnd.luogen.lgx"
        return when (e) {
            "jpg", "jpeg", "jfif" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "bmp" -> "image/bmp"
            "heic", "heif" -> "image/heic"
            "svg" -> "image/svg+xml"
            "mp4", "m4v" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "avi" -> "video/x-msvideo"
            "mov" -> "video/quicktime"
            "webm" -> "video/webm"
            "3gp" -> "video/3gpp"
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            "flac" -> "audio/flac"
            "aac", "m4a" -> "audio/mp4"
            "ogg", "opus" -> "audio/ogg"
            "pdf" -> "application/pdf"
            "txt", "md", "log" -> "text/plain"
            "json" -> "application/json"
            "xml" -> "text/xml"
            "html", "htm" -> "text/html"
            "exe" -> "application/vnd.microsoft.portable-executable"
            "msi" -> "application/x-msi"
            "dmg" -> "application/x-apple-diskimage"
            "deb" -> "application/vnd.debian.binary-package"
            "rpm" -> "application/x-rpm"
            "iso" -> "application/x-iso9660-image"
            "tar.gz" -> "application/gzip"
            "tar.bz2" -> "application/x-bzip2"
            "tar.xz" -> "application/x-xz"
            "tar.zst" -> "application/zstd"
            "tar.lz4" -> "application/x-lz4"
            "tar.lzma" -> "application/x-lzma"
            "d.ts" -> "text/typescript"
            "min.js", "user.js" -> "application/javascript"
            "min.css", "user.css" -> "text/css"
            "schema.json" -> "application/schema+json"
            "apk" -> "application/vnd.android.package-archive"
            "zip" -> "application/zip"
            "rar" -> "application/x-rar-compressed"
            "7z" -> "application/x-7z-compressed"
            "doc" -> "application/msword"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "xls" -> "application/vnd.ms-excel"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "ppt" -> "application/vnd.ms-powerpoint"
            "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            else -> "application/octet-stream"
        }
    }

}
