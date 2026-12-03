package com.luogen.filehub.data

/**
 * 第三批格式识别（继续扩充）：把专业软件、行业工具、老格式、冷门格式也认出来。
 * 只做「认得出 + 叫得准 + 分对类」，任何一类都可以在这里继续加，不影响已有逻辑。
 */
object TypeDetectWide {

    val IMAGE_EXT = setOf(
        // 老式与专业位图 / 矢量 / 相机原始
        "sgi", "rgb", "rgba", "bw", "int", "inta", "vda", "icb", "vst", "pix", "pct", "pict", "pic",
        "gem", "img", "tim", "spu", "viff", "fpx", "jbig", "jbg", "jb2", "mng", "jng", "bpg", "hif",
        "hif2", "heifs", "heics", "avifs", "svgz", "xpm", "xbm", "xwd", "rle", "dib", "emf", "wmf",
        "jp2", "j2k", "jpx", "jpm", "jpf", "jxr", "hdp", "wdp", "qoi", "dds", "ktx", "ktx2", "basis",
        "astc", "pvr", "pkm", "crn", "dds2", "exr", "hdr", "dpx", "cin", "tga", "psb", "xcf", "kra", "ora",
        "csp", "clip", "sai", "sai2", "pdn", "mypaint", "afphoto", "afdesign", "afpub",
        // 相机原始（继续补齐）
        "3fr", "ari", "arw", "bay", "cr2", "cr3", "crw", "dcr", "dcs", "dng", "erf", "fff", "iiq",
        "k25", "kdc", "mef", "mos", "mrw", "nef", "nrw", "orf", "pef", "raf", "raw", "rw2", "rwl",
        "rwz", "sr2", "srf", "srw", "x3f"
    )

    val VIDEO_EXT = setOf(
        "3g2", "3gpp2", "amv", "asf", "avchd", "avs", "bik", "bk2", "cavs", "cine", "crm", "dnxhd",
        "dv", "dvr", "dvr-ms", "dxv", "evo", "f4p", "f4v", "gxf", "h261", "h263", "hdf", "hdmov",
        "ismv", "ivf", "lxf", "m1v", "m2p", "m2t", "m2ts", "m2v", "m4s", "m4v", "mjpeg", "mjpg",
        "mk3d", "mkv3d", "mlv", "mpe", "mpeg", "mpg", "mpv", "mts", "mve", "mvi", "mxf", "nsv",
        "nut", "ogm", "ogv", "pss", "pva", "r3d", "braw", "rpl", "roq", "sdv", "smi2", "smk",
        "svi", "tod", "tp", "trp", "ts", "usm", "vob", "vro", "vp6", "vp8", "vp9", "vvc", "webm",
        "wmv", "wtv", "y4m", "yuv", "264", "265", "h264", "h265", "hevc", "av1", "vvc2", "str"
    )

    val AUDIO_EXT = setOf(
        "8svx", "aa", "aax", "ac3", "adts", "aifc", "aiff", "alac", "amr", "amr-wb", "ape", "au",
        "awb", "caf", "cda", "dct", "dff", "ds2", "dsf", "dss", "dts", "dtshd", "dtsma", "eac3",
        "gsm", "gsrt", "iklax", "ivs", "m4b", "m4p", "m4r", "mka", "mmf", "mogg", "mod", "mp2",
        "mp3", "mp4a", "mpa", "mpc", "mpeg2audio", "msv", "ofr", "ofs", "oga", "ogg", "opus",
        "pcm", "qcp", "ra", "rf64", "rm", "s16", "sam", "sbx", "sd2", "sln", "smp", "snd", "sou",
        "spx", "sph", "ssnd", "sw", "tak", "thd", "tta", "ulw", "vox", "vqf", "w64", "wavpack",
        "wma", "wv", "wvc", "wvpk", "xm", "it", "s3m", "kar", "smf", "mid", "midi", "mlp"
    )

    val ARCHIVE_EXT = setOf(
        "001", "arj", "arc", "ark", "bh", "br", "cab", "cpio", "deb", "dz", "gca", "ha", "hqx",
        "ice", "kgb", "lha", "lzh", "lz", "lzh2", "lzma", "lzo", "lzop", "lz4", "mzp", "nupkg",
        "paq", "pea", "rar5", "r00", "r01", "s7z", "sar", "shar", "sit", "sitx", "tar", "tbz",
        "tbz2", "tgz", "tlz", "txz", "tzst", "uu", "uue", "xx", "xxe", "xz", "z", "zipx",
        "zoo", "zpaq", "zst", "zstd", "pak", "pk3", "pk4", "vpk", "wad", "bsa", "ba2",
        "love", "rpa", "sb3", "xap", "hap", "hsp", "apkm", "apks", "xapk", "msix", "msixbundle",
        "appx", "appxbundle", "vsix", "xpi", "crx", "oxt", "ipa", "bundle", "apkg", "pkg2"
    )

    val DOC_EXT = setOf(
        // 电子书 / 阅读
        "azw", "azw4", "cb7", "cba", "cbz", "cbr", "comic", "djv", "djvu", "fbz", "fb3", "htmlz",
        "ibooks", "kepub", "kfx", "lit", "lrf", "mobi", "pdb", "prc", "rb", "snb", "tcr", "tpz",
        "topaz", "xeb", "ceb", "acsm", "oebzip", "epub3", "epub2",
        // 办公 / 版式
        "abw", "cdr", "cgm", "dps", "et", "fh11", "fodg", "fodp", "fods", "fodt", "gdoc", "gnumeric",
        "gsheet", "gslides", "hwp", "hwpx", "indd", "indt", "key", "numbers", "odc", "odf", "odg",
        "odi", "odm", "ofd", "one", "onetoc2", "pages", "pub", "qxp", "sda", "sdd", "sdp", "sldx",
        "sldm", "stw", "sxc", "sxi", "sxw", "vsd", "vsdm", "vsdx", "vssx", "vstx", "wps", "xps",
        "oxps", "xlsb", "xltm", "xlam", "docm", "dotm", "pptm", "potm", "ppam", "ppsm", "ppsx",
        // 思维导图 / 流程图 / 笔记
        "drawio", "dio", "gantt", "jex", "jexl", "joplin", "md2", "mermaid", "mind", "mm", "mmd",
        "mpp", "mpx", "mpt", "plantuml", "puml", "smmx", "vnote", "vsdx2", "xmind", "xoj", "zim",
        "enex", "gnote", "note", "tldr", "man", "info", "texi",
        // 字幕 / 歌词（继续补）
        "dfxp", "gsub", "idx", "jss", "lrc", "mpl2", "pgs", "sami", "sbv", "smi", "ssa", "sub",
        "sup", "suprip", "ttml", "ttxt", "vobsub", "vtt", "ass", "srt",
        // 代码 / 配置（继续补）
        "ax", "bzl", "cabal", "caffemodel", "clang-format", "clang-tidy", "cmake", "conf2", "cu",
        "cuh", "dart", "dhall", "edn", "ejs", "erb", "ex", "exs", "fbs", "fish", "fsx", "gql",
        "graphql", "graphqls", "groovy", "hcl", "hjson", "hlsl", "hpp", "hs", "hxx", "idr", "ino",
        "j2", "jinja", "jinja2", "jl", "jsonc", "jsonl", "jsonnet", "jsx", "ktm", "kts", "less",
        "liquid", "ll", "lua", "mak", "mk", "ml", "mli", "mustache", "nim", "nix", "nsi", "nsh",
        "nu", "pasm", "pas", "php3", "php4", "php5", "phtml", "pkl", "pl", "pm", "pod", "pp",
        "proto", "prototxt", "ps1", "psd1", "psm1", "pug", "pyc2", "pyi", "r", "raku", "rb",
        "rego", "res", "resx", "rmd", "rqt", "rs", "rst", "sass", "scala", "scss", "sol", "srv",
        "styl", "svelte", "swift", "tcl", "tf", "tfvars", "thrift", "tsx", "twig", "v", "vala",
        "vb", "vbs", "vh", "vhd2", "vsv", "vue", "wasm", "wat", "xaml", "zig", "zsh"
    )

    val TEXT_EXT = setOf(
        "arff", "bson", "cbor", "csv2", "dif", "hl7", "ibd", "jsonl", "ldif", "msgpack", "n3",
        "ndjson", "nq", "nt", "owl", "psv", "rdf", "rss", "slk", "trig", "trix", "tsv", "ttl",
        "vcf", "vcard", "xsd", "xslt", "yaml2", "yml2", "log2", "out", "err", "dump", "trace",
        "sqlite3", "trn", "opt", "ldbf", "h5p", "parquet2", "sum", "sha1", "sha256", "md5",
        "sig", "asc", "pem", "crt", "cer", "der", "csr", "gpg", "pgp", "kdbx2", "torrent",
        "magnet", "meta4", "ics", "vcf2", "eml", "msg2", "mbox", "emlx", "oft", "nws"
    )

    /** 准确的中文叫法（列表、详情、简介页都直接用） */
    val LABELS: Map<String, String> = mapOf(
        // 3D / CAD / 建模
        "obj" to "3D 模型 · OBJ", "stl" to "3D 模型 · STL", "ply" to "3D 模型 · PLY",
        "fbx" to "3D 模型 · FBX", "dae" to "3D 模型 · COLLADA", "gltf" to "3D 模型 · glTF",
        "glb" to "3D 模型 · glTF 二进制", "3ds" to "3D 模型 · 3DS", "blend" to "Blender 工程",
        "c4d" to "Cinema 4D 工程", "max" to "3ds Max 工程", "ma" to "Maya 工程", "mb" to "Maya 二进制工程",
        "usd" to "3D 场景 · USD", "usda" to "3D 场景 · USDA", "usdc" to "3D 场景 · USDC",
        "usdz" to "AR 模型 · USDZ", "abc" to "Alembic 动画缓存", "vrm" to "VRM 虚拟形象",
        "step" to "CAD 模型 · STEP", "stp" to "CAD 模型 · STEP", "iges" to "CAD 模型 · IGES",
        "igs" to "CAD 模型 · IGES", "dwg" to "CAD 图纸 · DWG", "dxf" to "CAD 图纸 · DXF",
        "dgn" to "CAD 图纸 · DGN", "skp" to "SketchUp 模型", "rvt" to "Revit 工程",
        "3dm" to "Rhino 模型", "3mf" to "3D 打印 · 3MF", "amf" to "3D 打印 · AMF",
        "gcode" to "3D 打印刀路 · GCODE", "sla" to "SLA 切片", "ctb" to "光固化切片 · CTB",
        // 字体
        "ttf" to "字体 · TTF", "otf" to "字体 · OTF", "ttc" to "字体集合 · TTC",
        "otc" to "字体集合 · OTC", "dfont" to "字体 · DFONT", "woff" to "网页字体 · WOFF",
        "woff2" to "网页字体 · WOFF2", "pfb" to "字体 · Type1", "pfm" to "字体度量 · PFM",
        "afm" to "字体度量 · AFM", "bdf" to "点阵字体 · BDF", "pcf" to "点阵字体 · PCF",
        // 地理 / 地图 / 轨迹
        "shp" to "GIS 矢量 · Shapefile", "shx" to "GIS 索引 · SHX", "prj" to "GIS 投影 · PRJ",
        "kml" to "地图 · KML", "kmz" to "地图 · KMZ", "gpx" to "GPS 轨迹 · GPX",
        "tcx" to "运动轨迹 · TCX", "fit" to "运动数据 · FIT", "gml" to "地理标记 · GML",
        "osm" to "OpenStreetMap 数据", "pbf" to "地图瓦片 / PBF 数据", "mbtiles" to "离线地图 · MBTiles",
        "geojson" to "地理数据 · GeoJSON", "topojson" to "地理数据 · TopoJSON",
        // 数据 / 机器学习
        "parquet" to "列式数据 · Parquet", "avro" to "数据序列化 · Avro", "orc" to "列式数据 · ORC",
        "feather" to "数据帧 · Feather", "arrow" to "数据帧 · Arrow", "hdf5" to "科学数据 · HDF5",
        "h5" to "科学数据 · HDF5", "nc" to "气象数据 · NetCDF", "nc4" to "气象数据 · NetCDF4",
        "fits" to "天文数据 · FITS", "mat" to "MATLAB 数据", "rdata" to "R 数据", "rds" to "R 数据",
        "sav" to "SPSS 数据", "dta" to "Stata 数据", "por" to "SPSS 便携数据", "xpt" to "SAS 传输数据",
        "arff" to "Weka 数据集", "bson" to "BSON 数据", "cbor" to "CBOR 数据", "msgpack" to "MessagePack 数据",
        "onnx" to "AI 模型 · ONNX", "pt" to "AI 模型 · PyTorch", "pth" to "AI 模型 · PyTorch",
        "pb" to "AI 模型 · TensorFlow", "tflite" to "AI 模型 · TFLite", "caffemodel" to "AI 模型 · Caffe",
        "prototxt" to "模型描述 · Prototxt", "npy" to "NumPy 数组", "npz" to "NumPy 压缩数组",
        "pkl" to "Python 序列化对象", "joblib" to "Python 模型缓存", "gguf" to "AI 模型 · GGUF",
        "safetensors" to "AI 模型 · SafeTensors", "ckpt" to "AI 模型检查点",
        // 医学 / 生物 / 科研
        "dcm" to "医学影像 · DICOM", "nii" to "医学影像 · NIfTI", "nii.gz" to "医学影像 · NIfTI 压缩",
        "mha" to "医学影像 · MHA", "mhd" to "医学影像 · MHD", "nrrd" to "医学影像 · NRRD",
        "fasta" to "序列数据 · FASTA", "fa" to "序列数据 · FASTA", "fastq" to "测序数据 · FASTQ",
        "fq" to "测序数据 · FASTQ", "vcf2" to "基因变异 · VCF", "bed" to "基因组区间 · BED",
        "gtf" to "基因注释 · GTF", "gff" to "基因注释 · GFF", "mzml" to "质谱数据 · mzML",
        // 程序 / 二进制 / 反编译
        "dex" to "Android 字节码 · DEX", "smali" to "Smali 源码", "class" to "Java 字节码",
        "jar" to "Java 包 · JAR", "aar" to "Android 库 · AAR", "so" to "动态库 · SO",
        "elf" to "可执行文件 · ELF", "o" to "目标文件 · OBJ", "ko" to "内核模块 · KO",
        "dll" to "动态库 · DLL", "sys" to "驱动 · SYS", "vxd" to "旧版驱动 · VXD",
        "wasm" to "WebAssembly 模块", "wat" to "WebAssembly 文本", "il" to "IL 中间码",
        "pyc" to "Python 字节码", "luac" to "Lua 字节码", "beam" to "Erlang 字节码",
        "hex" to "固件 · HEX", "bin" to "二进制 / 固件", "img" to "磁盘镜像 · IMG",
        "efi" to "EFI 启动文件", "rom" to "ROM 固件", "fw" to "固件 · FW",
        // 光盘 / 虚拟磁盘（补齐）
        "vhd" to "虚拟硬盘 · VHD", "vhdx" to "虚拟硬盘 · VHDX", "vmdk" to "虚拟硬盘 · VMDK",
        "vdi" to "VirtualBox 虚拟硬盘", "qcow" to "QEMU 磁盘 · QCOW", "qcow2" to "QEMU 磁盘 · QCOW2",
        "ova" to "虚拟设备 · OVA", "ovf" to "虚拟设备描述 · OVF", "vbox" to "虚拟机配置 · VBOX",
        "wim" to "系统镜像 · WIM", "esd" to "系统镜像 · ESD", "swm" to "系统镜像分卷 · SWM",
        "iso" to "光盘镜像 · ISO", "dmg" to "macOS 磁盘映像 · DMG", "toast" to "光盘镜像 · Toast",
        "nrg" to "光盘镜像 · NRG", "mdf" to "光盘镜像 · MDF", "mds" to "光盘镜像索引 · MDS",
        "ccd" to "光盘镜像 · CCD", "cue" to "光盘镜像索引 · CUE", "cdi" to "光盘镜像 · CDI",
        "adf" to "Amiga 软盘镜像", "d64" to "Commodore 磁盘镜像", "atr" to "Atari 磁盘镜像",
        // 邮件 / 通讯录 / 密码库
        "pst" to "Outlook 邮件库 · PST", "ost" to "Outlook 离线邮件库 · OST", "dbx" to "Outlook Express 邮件库",
        "olk14" to "Outlook 2011 邮件库", "olk15" to "Outlook 2015 邮件库", "msf" to "Thunderbird 索引",
        "ldif" to "目录数据 · LDIF", "kdbx" to "密码库 · KeePass", "keychain" to "macOS 钥匙串",
        // 下载 / 种子
        "torrent" to "BT 种子", "magnet" to "磁力链接", "meta4" to "下载元数据 · Metalink",
        "part" to "未下载完成", "crdownload" to "Chrome 未完成下载", "download" to "未完成下载",
        "!ut" to "未完成下载（uTorrent）", "aria2" to "aria2 控制文件",
        // 安装包（补齐）
        "apkm" to "APKM 分包安装包", "apks" to "APKS 分包安装包", "aab" to "Android App Bundle",
        "hap" to "鸿蒙安装包 · HAP", "hsp" to "鸿蒙共享包 · HSP", "appx" to "Windows 应用包 · APPX",
        "appxbundle" to "Windows 应用包合集", "msix" to "Windows 应用包 · MSIX",
        "msixbundle" to "Windows 应用包合集 · MSIX", "msi" to "Windows 安装包 · MSI",
        "msp" to "Windows 补丁包", "vsix" to "VS Code 扩展", "nupkg" to "NuGet 包",
        "xpi" to "Firefox 扩展", "crx" to "Chrome 扩展", "oxt" to "LibreOffice 扩展",
        "deb" to "Debian 安装包", "rpm" to "RPM 安装包", "appimage" to "Linux 便携程序",
        "flatpak" to "Flatpak 包", "snap" to "Snap 包", "pkg" to "macOS 安装包", "ipa" to "iOS 安装包",
        // 影视 / 字幕工程
        "prproj" to "Premiere 工程", "aep" to "After Effects 工程", "drp" to "DaVinci 工程",
        "fcpxml" to "Final Cut 工程", "veg" to "Vegas 工程", "kdenlive" to "Kdenlive 工程",
        "mlt" to "MLT 工程", "camproj" to "Camtasia 工程", "cpr" to "Cubase 工程",
        "als" to "Ableton 工程", "flp" to "FL Studio 工程", "logicx" to "Logic 工程",
        "band" to "GarageBand 工程", "ptx" to "Pro Tools 工程", "rpp" to "REAPER 工程",
        "sesx" to "Audition 工程", "aup3" to "Audacity 工程",
        // 电子表格 / 数据文件别名
        "numbers" to "Apple Numbers 表格", "gnumeric" to "Gnumeric 表格", "ods" to "OpenDocument 表格",
        "xlsb" to "Excel 二进制工作簿", "xlsm" to "Excel 启用宏工作簿", "csv" to "CSV 表格",
        "tsv" to "TSV 表格", "psv" to "竖线分隔表格", "dif" to "数据交换格式 · DIF", "slk" to "符号链接表格 · SYLK",
        // 网页 / 站点
        "mhtml" to "网页归档 · MHTML", "mht" to "网页归档 · MHT", "webarchive" to "Safari 网页归档",
        "har" to "HTTP 抓包归档", "warc" to "网页归档 · WARC", "atom" to "Atom 订阅",
        "rss" to "RSS 订阅", "opml" to "订阅清单 · OPML", "webloc" to "网址快捷方式",
        "url" to "网址快捷方式",
        "qoi" to "图片 · QOI（Quite OK Image）", "tga" to "图片 · TGA / Targa",
        "targa" to "图片 · Targa", "pbm" to "图片 · PBM 单色位图",
        "pgm" to "图片 · PGM 灰度图", "ppm" to "图片 · PPM 真彩位图",
        "pnm" to "图片 · PNM 任意位图", "pam" to "图片 · PAM 带透明位图",
        "pfm" to "图片 · PFM 浮点图", "ff" to "图片 · farbfeld",
        "farbfeld" to "图片 · farbfeld", "wbmp" to "图片 · WBMP 无线位图",
        "xbm" to "图片 · XBM 位图", "xpm" to "图片 · XPM 位图",
        "pcx" to "图片 · PCX 位图", "dds" to "图片 · DDS 纹理",
        "icns" to "图标 · Apple ICNS", "cur" to "光标 · Windows CUR",
        "ani" to "光标动画 · ANI", "icon" to "图标 · ICON",
        // 浏览器 / 前端资源
        "css" to "样式表 · CSS", "scss" to "样式表 · SCSS", "sass" to "样式表 · Sass",
        "less" to "样式表 · LESS", "styl" to "样式表 · Stylus",
        "js" to "脚本 · JavaScript", "mjs" to "模块脚本 · JavaScript", "cjs" to "CommonJS 脚本",
        "jsx" to "组件 · JSX", "ts" to "脚本 · TypeScript", "tsx" to "组件 · TSX",
        "json" to "数据 · JSON", "jsonc" to "数据 · JSON with Comments", "json5" to "数据 · JSON5",
        "yaml" to "配置 · YAML", "yml" to "配置 · YAML",
        "ico" to "图标 · ICO", "cur" to "光标 · CUR", "icns" to "图标 · ICNS",
        "webmanifest" to "网页应用清单 · Web App Manifest", "htaccess" to "服务器配置 · .htaccess",
        "browserslistrc" to "浏览器兼容清单", "babelrc" to "Babel 配置",
        "robots" to "爬虫规则 · robots.txt", "sitemap" to "站点地图 · Sitemap"
    )

    fun labelOf(ext: String): String? = LABELS[ext.lowercase()]

    /** 第三批文件头识别 */
    fun magicOf(b: ByteArray): String? {
        if (b.size < 8) return null
        fun a(from: Int, to: Int): String {
            val sb = StringBuilder()
            for (i in from until minOf(to, b.size)) sb.append((b[i].toInt() and 0xFF).toChar())
            return sb.toString()
        }
        fun m(i: Int) = b[i].toInt() and 0xFF

        // 3D
        if (a(0, 4) == "glTF") return "glb"
        if (a(0, 6) == "solid ") return "stl"
        // CAD
        if (a(0, 4) == "AC10") return "dwg"
        // 科学 / 医学
        if (a(0, 4) == "PAR1") return "parquet"
        if (a(0, 3) == "DIC") return "dcm"
        if (m(0) == 0x4F && m(1) == 0x62 && m(2) == 0x6A && m(3) == 0x01) return "avro"
        if (a(0, 4) == "ORC!") return "orc"
        if (a(0, 4) == "GGUF") return "gguf"
        if (a(0, 2) == "PK" && b.size > 30) {
            // 交给上层继续判断（zip 家族）
            return null
        }
        // 字体
        if (a(0, 4) == "true" || a(0, 4) == "typ1") return "ttf"
        // 密码库
        if (m(0) == 0x03 && m(1) == 0xD9 && m(2) == 0xA2 && m(3) == 0x9A) return "kdbx"
        // 邮件
        if (a(0, 4) == "!BDN") return "pst"
        // 光盘
        if (b.size > 0x8006 && a(0x8001, 0x8006) == "CD001") return "iso"
        // 音频
        if (a(0, 4) == "MO3 ") return "mo3"
        if (a(0, 4) == "MAC ") return "ape"
        return null
    }
}
