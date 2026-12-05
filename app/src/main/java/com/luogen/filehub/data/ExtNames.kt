package com.luogen.filehub.data

/**
 * 后缀名兜底字典：前面那些专门模块认不出来的，只要在这里登记过，也能显示成人话，
 * 而不是统统变成「文件」。只放「确定含义」的后缀，含义冲突的不放，交给文件头判断。
 */
object ExtNames {

    private val MAP: Map<String, String> = mapOf(
        // ---------- 办公 / 文档 ----------
        "doc" to "Word 文档", "docx" to "Word 文档", "docm" to "Word 宏文档", "dot" to "Word 模板", "dotx" to "Word 模板",
        "xls" to "Excel 表格", "xlsx" to "Excel 表格", "xlsm" to "Excel 宏表格", "xlt" to "Excel 模板", "xltx" to "Excel 模板",
        "ppt" to "PowerPoint 幻灯片", "pptx" to "PowerPoint 幻灯片", "pptm" to "PowerPoint 宏幻灯片", "pot" to "幻灯片模板", "potx" to "幻灯片模板",
        "pps" to "幻灯片放映", "ppsx" to "幻灯片放映", "odt" to "OpenDocument 文本文档", "ods" to "OpenDocument 表格",
        "odp" to "OpenDocument 演示", "odg" to "OpenDocument 图形", "odf" to "OpenDocument 公式",
        "wps" to "WPS 文字", "et" to "WPS 表格", "dps" to "WPS 演示", "rtf" to "RTF 富文本", "tex" to "LaTeX 源文件",
        "ltx" to "LaTeX 源文件", "bib" to "BibTeX 参考文献", "sty" to "LaTeX 样式", "cls" to "LaTeX 类文件",
        "pages" to "Pages 文稿", "numbers" to "Numbers 表格", "key" to "Keynote 演示", "keynote" to "Keynote 演示",
        "xps" to "XPS 版式文档", "oxps" to "OpenXPS 文档", "ofd" to "OFD 版式文档", "epub" to "EPUB 电子书",
        "mobi" to "Kindle 电子书", "azw" to "Kindle 电子书", "azw3" to "Kindle 电子书", "fb2" to "FictionBook 电子书",
        "lit" to "Microsoft Reader 电子书", "ibooks" to "iBooks 电子书", "djvu" to "DjVu 扫描书", "djv" to "DjVu 扫描书",
        "chm" to "CHM 帮助文档", "hlp" to "Windows 帮助文件", "man" to "man 手册", "nfo" to "NFO 说明文件",
        "md" to "Markdown 文档", "markdown" to "Markdown 文档", "rst" to "reStructuredText 文档", "adoc" to "AsciiDoc 文档",
        "txt" to "纯文本", "text" to "纯文本", "log" to "日志文件", "csv" to "CSV 表格", "tsv" to "TSV 表格",
        "pdf" to "PDF 文档", "ps" to "PostScript 文件", "eps" to "EPS 矢量图", "ai" to "Illustrator 矢量图",
        "indd" to "InDesign 排版", "idml" to "InDesign 交换文档", "qxd" to "QuarkXPress 排版", "pub" to "Publisher 出版物",
        // ---------- 图片 / 设计 ----------
        "jpg" to "JPEG 图片", "jpeg" to "JPEG 图片", "jpe" to "JPEG 图片", "jfif" to "JPEG 图片", "png" to "PNG 图片",
        "apng" to "动态 PNG 图片", "gif" to "GIF 图片", "webp" to "WebP 图片", "avif" to "AVIF 图片", "heic" to "HEIC 图片",
        "heif" to "HEIF 图片", "bmp" to "BMP 位图", "dib" to "BMP 位图", "tif" to "TIFF 图片", "tiff" to "TIFF 图片",
        "ico" to "图标文件", "icns" to "macOS 图标", "cur" to "Windows 光标", "ani" to "动态光标",
        "psd" to "Photoshop 工程", "psb" to "Photoshop 大型工程", "xcf" to "GIMP 工程", "kra" to "Krita 工程",
        "clip" to "Clip Studio 工程", "csp" to "Clip Studio 工程", "sai" to "SAI 工程", "sai2" to "SAI2 工程",
        "procreate" to "Procreate 画布", "sketch" to "Sketch 设计稿", "fig" to "Figma 设计稿", "xd" to "Adobe XD 设计稿",
        "afdesign" to "Affinity Designer 工程", "afphoto" to "Affinity Photo 工程", "afpub" to "Affinity Publisher 工程",
        "cdr" to "CorelDRAW 工程", "cmx" to "Corel 交换图", "wmf" to "Windows 图元文件", "emf" to "增强型图元文件",
        "svg" to "SVG 矢量图", "svgz" to "压缩 SVG 矢量图", "emfz" to "压缩图元文件", "cgm" to "计算机图形元文件",
        "pbm" to "PBM 位图", "pgm" to "PGM 灰度图", "ppm" to "PPM 像素图", "pnm" to "PNM 图片", "pam" to "PAM 图片",
        "pfm" to "PFM 浮点图", "exr" to "OpenEXR 高动态图", "hdr" to "Radiance HDR 图", "rgbe" to "Radiance HDR 图",
        "dds" to "DirectDraw 纹理", "ktx" to "KTX 纹理", "ktx2" to "KTX2 纹理", "astc" to "ASTC 纹理", "pkm" to "PKM 纹理",
        "basis" to "Basis 通用纹理", "crn" to "Crunch 压缩纹理", "qoi" to "QOI 快速无损图", "farbfeld" to "Farbfeld 图片",
        "wbmp" to "WBMP 单色图", "xbm" to "XBM 位图", "xpm" to "XPM 像素图", "pcx" to "PCX 图片", "tga" to "TGA 图片",
        "jxl" to "JPEG XL 图片", "jp2" to "JPEG 2000 图片", "j2k" to "JPEG 2000 码流", "jpx" to "JPEG 2000 图片",
        "mng" to "MNG 动画", "jng" to "JNG 图片", "flif" to "FLIF 无损图", "bpg" to "BPG 图片",
        // ---------- 相机原片 ----------
        "cr2" to "佳能 RAW 原片", "cr3" to "佳能 RAW 原片", "crw" to "佳能 RAW 原片", "nef" to "尼康 RAW 原片",
        "nrw" to "尼康 RAW 原片", "arw" to "索尼 RAW 原片", "srf" to "索尼 RAW 原片", "sr2" to "索尼 RAW 原片",
        "dng" to "Adobe DNG 原片", "orf" to "奥林巴斯 RAW 原片", "rw2" to "松下 RAW 原片", "pef" to "宾得 RAW 原片",
        "srw" to "三星 RAW 原片", "raf" to "富士 RAW 原片", "3fr" to "哈苏 RAW 原片", "iiq" to "飞思 RAW 原片",
        "x3f" to "适马 RAW 原片", "mrw" to "美能达 RAW 原片", "kdc" to "柯达 RAW 原片", "dcr" to "柯达 RAW 原片",
        "erf" to "爱普生 RAW 原片", "mef" to "玛米亚 RAW 原片", "mos" to "Leaf RAW 原片", "rwl" to "徕卡 RAW 原片",
        // ---------- 音频 ----------
        "mp3" to "MP3 音频", "wav" to "WAV 音频", "flac" to "FLAC 无损音频", "ape" to "APE 无损音频",
        "wv" to "WavPack 无损音频", "tta" to "TTA 无损音频", "alac" to "ALAC 无损音频", "aac" to "AAC 音频",
        "m4a" to "M4A 音频", "m4b" to "M4B 有声书", "m4r" to "iPhone 铃声", "ogg" to "Ogg 音频", "oga" to "Ogg 音频",
        "opus" to "Opus 音频", "spx" to "Speex 语音", "wma" to "WMA 音频", "aiff" to "AIFF 音频", "aif" to "AIFF 音频",
        "aifc" to "AIFF 音频", "au" to "AU 音频", "snd" to "AU 音频", "ra" to "RealAudio 音频", "rm" to "RealMedia 音频",
        "amr" to "AMR 录音", "awb" to "AMR-WB 录音", "3ga" to "3GPP 音频", "caf" to "Core Audio 音频",
        "dts" to "DTS 多声道音频", "ac3" to "AC-3 音频", "eac3" to "E-AC-3 音频", "thd" to "杜比 TrueHD 音轨",
        "mlp" to "MLP 无损音轨", "mp2" to "MP2 音频", "mpa" to "MPEG 音频", "voc" to "Creative VOC 音频",
        "gsm" to "GSM 语音", "dss" to "数码录音笔音频", "ds2" to "数码录音笔音频", "msv" to "记忆棒录音",
        "mid" to "MIDI 音乐", "midi" to "MIDI 音乐", "kar" to "MIDI 卡拉OK", "rmi" to "RIFF MIDI",
        "mod" to "MOD 音乐模块", "xm" to "XM 音乐模块", "it" to "IT 音乐模块", "s3m" to "S3M 音乐模块",
        "mtm" to "MTM 音乐模块", "med" to "MED 音乐模块", "far" to "FAR 音乐模块", "okt" to "OKT 音乐模块",
        "stm" to "STM 音乐模块", "669" to "669 音乐模块", "dsm" to "DSM 音乐模块", "ptm" to "PTM 音乐模块",
        "ult" to "ULT 音乐模块", "umx" to "UMX 音乐模块", "sf2" to "SoundFont 音色库", "sfz" to "SFZ 音色定义",
        "dls" to "DLS 音色库", "gig" to "GigaSampler 音色库", "nki" to "Kontakt 音色", "omf" to "OMF 工程",
        "aaf" to "AAF 工程", "musx" to "Finale 工程", "mscz" to "MuseScore 工程", "sib" to "Sibelius 工程",
        "dsf" to "DSD 音频（DSF）", "dff" to "DSD 音频（DFF）", "tak" to "TAK 无损音频", "ofr" to "OptimFROG 音频",
        "mpc" to "Musepack 音频", "mka" to "Matroska 音频", "m3u" to "M3U 播放列表", "m3u8" to "M3U8 播放列表",
        "pls" to "PLS 播放列表", "cue" to "CUE 分轨表", "xspf" to "XSPF 播放列表", "wpl" to "WPL 播放列表",
        // ---------- 视频 ----------
        "mp4" to "MP4 视频", "m4v" to "M4V 视频", "mov" to "QuickTime 视频", "qt" to "QuickTime 视频",
        "mkv" to "Matroska 视频", "webm" to "WebM 视频", "avi" to "AVI 视频", "wmv" to "WMV 视频", "asf" to "ASF 视频",
        "flv" to "FLV 视频", "f4v" to "Flash 视频", "swf" to "Flash 动画", "3gp" to "3GP 视频", "3g2" to "3G2 视频",
        "mpg" to "MPEG 视频", "mpeg" to "MPEG 视频", "mpe" to "MPEG 视频", "vob" to "DVD 视频", "ifo" to "DVD 信息文件",
        "ts" to "MPEG-TS 视频", "m2ts" to "蓝光视频", "mts" to "AVCHD 视频", "m2v" to "MPEG-2 视频", "m1v" to "MPEG-1 视频",
        "rmvb" to "RealMedia 视频", "divx" to "DivX 视频", "xvid" to "Xvid 视频", "ogv" to "Ogg 视频", "ogm" to "Ogg 媒体",
        "dv" to "DV 摄像机视频", "hdv" to "HDV 视频", "mxf" to "MXF 专业视频", "r3d" to "RED 摄影机素材", "braw" to "Blackmagic RAW",
        "crm" to "佳能 Cinema RAW", "mts2" to "AVCHD 视频", "wtv" to "Windows 录制视频", "dvr-ms" to "Windows 录制视频",
        "srt" to "SRT 字幕", "ass" to "ASS 字幕", "ssa" to "SSA 字幕", "vtt" to "WebVTT 字幕", "sub" to "MicroDVD 字幕",
        "idx" to "VobSub 索引", "sup" to "蓝光字幕", "ttml" to "TTML 字幕", "sami" to "SAMI 字幕",
        // ---------- 压缩 / 镜像 ----------
        "zip" to "ZIP 压缩包", "rar" to "RAR 压缩包", "7z" to "7-Zip 压缩包", "tar" to "TAR 归档",
        "gz" to "Gzip 压缩", "tgz" to "Tar+Gzip 压缩", "bz2" to "Bzip2 压缩", "tbz" to "Tar+Bzip2 压缩",
        "xz" to "XZ 压缩", "txz" to "Tar+XZ 压缩", "zst" to "Zstandard 压缩", "tzst" to "Tar+Zstd 压缩",
        "lz4" to "LZ4 压缩", "lzma" to "LZMA 压缩", "lz" to "Lzip 压缩", "z" to "Unix compress 压缩",
        "br" to "Brotli 压缩", "cab" to "CAB 压缩包", "arj" to "ARJ 压缩包", "lzh" to "LZH 压缩包", "ace" to "ACE 压缩包",
        "sit" to "StuffIt 压缩包", "sitx" to "StuffIt X 压缩包", "cpio" to "CPIO 归档", "ar" to "ar 归档",
        "deb" to "Debian 安装包", "rpm" to "RPM 安装包", "msi" to "Windows 安装包", "msix" to "MSIX 安装包",
        "appx" to "Appx 安装包", "appxbundle" to "Appx 套件", "msixbundle" to "MSIX 套件", "pkg" to "macOS 安装包",
        "dmg" to "macOS 磁盘映像", "iso" to "光盘镜像", "img" to "磁盘镜像", "bin" to "二进制镜像 / 数据",
        "cue/bin" to "光盘镜像", "nrg" to "Nero 镜像", "mdf" to "Alcohol 镜像", "mds" to "Alcohol 描述文件",
        "toast" to "Roxio 镜像", "cdr" to "Corel 镜像", "udf" to "UDF 镜像", "wim" to "WIM 系统镜像",
        "esd" to "ESD 系统镜像", "swm" to "拆分 WIM 镜像", "vhd" to "虚拟硬盘", "vhdx" to "虚拟硬盘",
        "vmdk" to "VMware 虚拟磁盘", "vdi" to "VirtualBox 虚拟磁盘", "qcow" to "QEMU 虚拟磁盘", "qcow2" to "QEMU 虚拟磁盘",
        "hdd" to "Parallels 虚拟磁盘", "ova" to "虚拟化归档", "ovf" to "虚拟化描述", "vbox" to "VirtualBox 配置",
        // ---------- 代码 / 配置 / 数据 ----------
        "json" to "JSON 数据", "json5" to "JSON5 数据", "jsonl" to "JSON Lines 数据", "ndjson" to "NDJSON 数据",
        "xml" to "XML 文档", "yaml" to "YAML 配置", "yml" to "YAML 配置", "toml" to "TOML 配置", "ini" to "INI 配置",
        "cfg" to "配置文件", "conf" to "配置文件", "properties" to "Java 属性文件", "env" to "环境变量文件",
        "plist" to "苹果属性列表", "strings" to "iOS 本地化字符串", "stringsdict" to "iOS 复数规则",
        "html" to "HTML 网页", "htm" to "HTML 网页", "xhtml" to "XHTML 网页", "css" to "CSS 样式表",
        "scss" to "SCSS 样式", "sass" to "Sass 样式", "less" to "Less 样式", "styl" to "Stylus 样式",
        "js" to "JavaScript 脚本", "mjs" to "ES 模块脚本", "cjs" to "CommonJS 脚本", "jsx" to "React JSX",
        "ts" to "TypeScript 源码", "tsx" to "React TSX", "vue" to "Vue 单文件组件", "svelte" to "Svelte 组件",
        "php" to "PHP 脚本", "py" to "Python 脚本", "pyw" to "Python 窗口程序", "pyi" to "Python 类型存根",
        "ipynb" to "Jupyter 笔记本", "rb" to "Ruby 脚本", "go" to "Go 源码", "rs" to "Rust 源码",
        "java" to "Java 源码", "kt" to "Kotlin 源码", "kts" to "Kotlin 脚本", "scala" to "Scala 源码",
        "cs" to "C# 源码", "vb" to "VB 源码", "c" to "C 源码", "h" to "C 头文件", "cpp" to "C++ 源码",
        "cc" to "C++ 源码", "cxx" to "C++ 源码", "hpp" to "C++ 头文件", "m" to "Objective-C 源码",
        "mm" to "Objective-C++ 源码", "swift" to "Swift 源码", "dart" to "Dart 源码", "lua" to "Lua 脚本",
        "pl" to "Perl 脚本", "pm" to "Perl 模块", "r" to "R 脚本", "jl" to "Julia 源码", "hs" to "Haskell 源码",
        "ex" to "Elixir 源码", "exs" to "Elixir 脚本", "erl" to "Erlang 源码", "clj" to "Clojure 源码",
        "fs" to "F# 源码", "ml" to "OCaml 源码", "nim" to "Nim 源码", "zig" to "Zig 源码", "v" to "V 源码 / Verilog",
        "asm" to "汇编源码", "s" to "汇编源码", "sh" to "Shell 脚本", "bash" to "Bash 脚本", "zsh" to "Zsh 脚本",
        "fish" to "Fish 脚本", "ps1" to "PowerShell 脚本", "psm1" to "PowerShell 模块", "bat" to "批处理",
        "cmd" to "命令脚本", "awk" to "AWK 脚本", "sed" to "Sed 脚本", "sql" to "SQL 脚本", "graphql" to "GraphQL 查询",
        "proto" to "Protobuf 定义", "thrift" to "Thrift 定义", "gradle" to "Gradle 构建脚本", "groovy" to "Groovy 源码",
        "mk" to "Makefile", "cmake" to "CMake 脚本", "dockerfile" to "Docker 构建文件", "tf" to "Terraform 配置",
        "hcl" to "HCL 配置", "nix" to "Nix 表达式", "vim" to "Vim 脚本", "el" to "Emacs Lisp", "lisp" to "Lisp 源码",
        "scm" to "Scheme 源码", "rkt" to "Racket 源码", "f" to "Fortran 源码", "f90" to "Fortran 源码",
        "f95" to "Fortran 源码", "for" to "Fortran 源码", "pas" to "Pascal 源码", "dpr" to "Delphi 工程",
        "bas" to "Basic 源码", "vbx" to "VB 控件", "ada" to "Ada 源码", "adb" to "Ada 源码", "pro" to "Prolog / Qt 工程",
        // ---------- 科学数据 ----------
        "fits" to "天文数据（FITS）", "fit" to "天文数据（FITS）", "fts" to "天文数据（FITS）",
        "h5" to "HDF5 科学数据", "hdf5" to "HDF5 科学数据", "he5" to "HDF5 科学数据", "hdf" to "HDF4 科学数据",
        "nc" to "NetCDF 科学数据", "nc4" to "NetCDF-4 数据", "cdf" to "CDF 科学数据", "grib" to "GRIB 气象数据",
        "grib2" to "GRIB2 气象数据", "mat" to "MATLAB 数据", "sav" to "SPSS 数据 / 存档", "dta" to "Stata 数据",
        "por" to "SPSS 便携数据", "arrow" to "Arrow 数据表", "parquet" to "Parquet 列式数据",
        "avro" to "Avro 数据", "orc" to "ORC 列式数据", "feather" to "Feather 数据表", "sqlite" to "SQLite 数据库",
        "sqlite3" to "SQLite 数据库", "db3" to "SQLite 数据库", "mdb" to "Access 数据库", "accdb" to "Access 数据库",
        "dbf" to "dBASE 表", "frm" to "MySQL 表结构", "myd" to "MySQL 数据文件", "myi" to "MySQL 索引文件",
        "ibd" to "MySQL InnoDB 表", "realm" to "Realm 数据库", "cbor" to "CBOR 数据", "msgpack" to "MessagePack 数据",
        "bson" to "BSON 数据", "ndjson2" to "NDJSON 数据", "npy" to "NumPy 数组", "npz" to "NumPy 压缩数组",
        "pkl" to "Python 序列化对象", "pickle" to "Python 序列化对象", "joblib" to "Joblib 模型", "onnx" to "ONNX 模型",
        "pt" to "PyTorch 模型", "pth" to "PyTorch 权重", "ckpt" to "训练检查点", "h5model" to "Keras 模型",
        "tflite" to "TensorFlow Lite 模型", "pb" to "TensorFlow 冻结模型", "mlmodel" to "Core ML 模型",
        "gguf" to "GGUF 大模型权重", "ggml" to "GGML 模型权重", "safetensors" to "SafeTensors 权重",
        "bin.model" to "模型权重", "caffemodel" to "Caffe 模型", "prototxt" to "Caffe 网络定义",
        "nrrd" to "NRRD 医学影像", "nii" to "NIfTI 神经影像", "mrc" to "MRC 电镜数据", "mrcs" to "MRC 电镜栈",
        "dcm" to "DICOM 医学影像", "dicom" to "DICOM 医学影像", "nii.gz" to "压缩 NIfTI 影像",
        "stl" to "STL 3D 模型", "obj" to "OBJ 3D 模型", "ply" to "PLY 点云/模型", "off" to "OFF 3D 网格",
        "gltf" to "glTF 3D 模型", "glb" to "GLB 3D 模型", "fbx" to "FBX 3D 模型", "dae" to "COLLADA 3D 模型",
        "3ds" to "3ds Max 场景", "max" to "3ds Max 工程", "blend" to "Blender 工程", "c4d" to "Cinema 4D 工程",
        "ma" to "Maya ASCII 场景", "mb" to "Maya 二进制场景", "lwo" to "LightWave 模型", "lws" to "LightWave 场景",
        "usd" to "USD 场景", "usda" to "USD ASCII 场景", "usdc" to "USD 二进制场景", "usdz" to "USDZ 增强现实模型",
        "abc" to "Alembic 缓存", "vdb" to "OpenVDB 体积", "3mf" to "3MF 打印模型", "amf" to "AMF 打印模型",
        "step" to "STEP CAD 模型", "stp" to "STEP CAD 模型", "iges" to "IGES CAD 模型", "igs" to "IGES CAD 模型",
        "dwg" to "AutoCAD 图纸", "dxf" to "DXF 图纸", "dwf" to "DWF 设计文件", "skp" to "SketchUp 模型",
        "rvt" to "Revit 工程", "ifc" to "IFC 建筑模型", "shp" to "Shapefile 矢量数据", "shx" to "Shapefile 索引",
        "prj" to "投影定义文件", "kml" to "Google Earth 地标", "kmz" to "压缩 KML", "gpx" to "GPS 轨迹",
        "geojson" to "GeoJSON 地理数据", "topojson" to "TopoJSON 地理数据", "osm" to "OpenStreetMap 数据",
        "pbf" to "地图矢量瓦片 / Protobuf", "mbtiles" to "离线地图包", "pmtiles" to "单文件地图包",
        "dem" to "数字高程模型", "hgt" to "地形高程数据", "las" to "激光点云", "laz" to "压缩点云",
        "e57" to "点云交换格式", "ply2" to "点云", "xyz" to "点云坐标", "pcd" to "PCL 点云",
        // ---------- 字体 ----------
        "ttf" to "TrueType 字体", "otf" to "OpenType 字体", "ttc" to "字体集合", "otc" to "OpenType 集合",
        "woff" to "WOFF 网页字体", "woff2" to "WOFF2 网页字体", "eot" to "EOT 网页字体", "fon" to "Windows 点阵字体",
        "fnt" to "点阵字体", "bdf" to "BDF 点阵字体", "pcf" to "PCF 点阵字体", "pfb" to "Type1 字体",
        "pfm" to "Type1 字体度量", "afm" to "Adobe 字体度量", "vfb" to "FontLab 工程", "glyphs" to "Glyphs 字体工程",
        // ---------- 游戏 / 资源 ----------
        "pak" to "游戏资源包（PAK）", "wad" to "游戏资源包（WAD）", "vpk" to "Source 引擎资源包",
        "bsp" to "Quake 地图", "md3" to "Quake III 模型", "mdl" to "GoldSrc 模型", "mdl2" to "模型文件",
        "vox" to "MagicaVoxel 体素模型", "qb" to "Qubicle 体素", "kv6" to "Voxel 体素模型",
        "ase" to "Aseprite 像素画", "aseprite" to "Aseprite 像素画", "tps" to "Tile 像素图",
        "tgs" to "Telegram 动态贴纸", "lottie" to "Lottie 动画", "json.lottie" to "Lottie 动画",
        "spine" to "Spine 骨骼动画", "skel" to "Spine 骨骼数据", "atlas" to "图集描述",
        "bvh" to "BVH 动作捕捉", "fbx2" to "动作数据", "anim" to "Unity 动画", "controller" to "Unity 动画控制器",
        "prefab" to "Unity 预制体", "unitypackage" to "Unity 资源包", "asset" to "Unity 资源", "assets" to "资源包",
        "resS" to "Unity 资源数据", "bundle" to "资源包", "obb" to "Android 扩展包",
        // ---------- 可执行 / 系统 ----------
        "exe" to "Windows 程序", "dll" to "Windows 动态库", "sys" to "Windows 驱动", "drv" to "Windows 驱动",
        "ocx" to "ActiveX 控件", "cpl" to "控制面板项", "scr" to "屏幕保护程序", "efi" to "UEFI 固件",
        "msstyles" to "Windows 主题样式", "theme" to "主题文件", "mui" to "多语言资源",
        "elf" to "ELF 可执行文件", "so" to "Linux/Android 动态库", "ko" to "Linux 内核模块", "o" to "目标文件",
        "a" to "静态库", "lib" to "静态库", "dylib" to "macOS 动态库", "class" to "Java 字节码",
        "jar" to "Java 归档", "war" to "Java Web 应用", "ear" to "Java 企业应用", "dex" to "Android 字节码",
        "vdex" to "Android VDEX", "odex" to "Android ODEX", "oat" to "Android ART 产物", "art" to "Android 运行时镜像",
        "apk" to "Android 安装包", "aab" to "Android App Bundle", "apks" to "APKS 安装包", "xapk" to "XAPK 安装包",
        "apkm" to "APKM 安装包", "ipa" to "iOS 应用包", "app" to "应用包", "dmg2" to "磁盘映像",
        "lnk" to "Windows 快捷方式", "url" to "网址快捷方式", "desktop" to "Linux 桌面入口", "reg" to "注册表文件",
        "inf" to "安装信息文件", "cat" to "安全目录", "cer" to "证书", "crt" to "证书", "pem" to "PEM 证书/密钥",
        "der" to "DER 证书", "p12" to "PKCS#12 密钥库", "pfx" to "PKCS#12 密钥库", "jks" to "Java 密钥库",
        "keystore" to "密钥库", "csr" to "证书签名请求", "crl" to "证书吊销列表", "asc" to "PGP 签名",
        "gpg" to "GPG 密钥", "pgp" to "PGP 加密文件", "kdbx" to "KeePass 密码库", "ovpn" to "OpenVPN 配置",
        "mobileprovision" to "iOS 描述文件", "provisionprofile" to "macOS 描述文件", "entitlements" to "权限声明",
        "plist2" to "属性列表", "xcconfig" to "Xcode 配置", "pbxproj" to "Xcode 工程文件", "xcworkspace" to "Xcode 工作区",
        "gradle2" to "Gradle 配置", "iml" to "IDE 模块文件", "sln" to "Visual Studio 解决方案",
        "vcxproj" to "Visual Studio 工程", "csproj" to "C# 工程", "xcodeproj" to "Xcode 工程",
        // ---------- 网络 / 抓包 / 日志 ----------
        "pcap" to "网络抓包（pcap）", "cap" to "网络抓包（pcap）", "pcapng" to "网络抓包（pcapng）",
        "har" to "HTTP 归档", "wsdl" to "Web 服务描述", "wadl" to "REST 描述", "torrent" to "BT 种子",
        "magnet" to "磁力链接", "nzb" to "Usenet 索引", "eml" to "邮件文件", "msg" to "Outlook 邮件",
        "mbox" to "邮箱归档", "pst" to "Outlook 数据文件", "ost" to "Outlook 离线文件", "ics" to "日历事件",
        "vcf" to "电子名片", "vcard" to "电子名片", "ldif" to "LDAP 数据交换", "sql2" to "SQL 脚本",
        // ---------- 其它 ----------
        "apk.txt" to "说明文本", "sha1" to "SHA1 校验值", "sha256" to "SHA256 校验值", "md5" to "MD5 校验值",
        "sfv" to "CRC 校验文件", "torrent2" to "种子", "part" to "未完成下载", "crdownload" to "未完成下载",
        "download" to "未完成下载", "tmp" to "临时文件", "temp" to "临时文件", "bak" to "备份文件",
        "old" to "旧版本文件", "orig" to "原始备份", "swp" to "Vim 交换文件", "lock" to "锁文件"
    )


    // ---------- 第二批：更细的后缀（约 260 条） ----------
    private val MAP2: Map<String, String> = mapOf(
        // 光盘 / 磁盘映像
        "iso" to "光盘映像", "img" to "磁盘映像", "imz" to "软盘映像", "vhd" to "虚拟硬盘", "vhdx" to "虚拟硬盘",
        "vdi" to "VirtualBox 磁盘", "vmdk" to "VMware 磁盘", "qcow" to "QEMU 磁盘", "qcow2" to "QEMU 磁盘",
        "ova" to "虚拟机归档", "ovf" to "虚拟机描述", "hdd" to "虚拟机磁盘", "dsk" to "磁盘映像",
        "adf" to "Amiga 磁盘映像", "ccd" to "CloneCD 索引", "cue" to "CUE 轨道表", "mds" to "Alcohol 索引",
        "mdf" to "Alcohol 映像", "nrg" to "Nero 映像", "b5t" to "BlindWrite 映像", "b6t" to "BlindWrite 映像",
        "bwt" to "BlindWrite 映像", "toast" to "Toast 映像", "sparseimage" to "稀疏磁盘映像", "sif" to "Singularity 镜像",
        "efi" to "EFI 启动镜像", "rom" to "ROM 镜像", "rom2" to "BIOS 镜像",
        // 压缩 / 打包
        "7z" to "7-Zip 压缩包", "rar" to "RAR 压缩包", "zipx" to "ZIP 压缩包", "tar" to "TAR 打包文件",
        "tgz" to "TAR.GZ 压缩包", "tbz" to "TAR.BZ2 压缩包", "tbz2" to "TAR.BZ2 压缩包", "txz" to "TAR.XZ 压缩包",
        "tlz" to "TAR.LZMA 压缩包", "gz" to "GZip 压缩文件", "bz2" to "BZip2 压缩文件", "xz" to "XZ 压缩文件",
        "lz" to "Lzip 压缩文件", "lz4" to "LZ4 压缩文件", "lzma" to "LZMA 压缩文件", "zst" to "Zstandard 压缩文件",
        "br" to "Brotli 压缩文件", "cab" to "CAB 压缩包", "arj" to "ARJ 压缩包", "lha" to "LHA 压缩包",
        "lzh" to "LZH 压缩包", "ace" to "ACE 压缩包", "zoo" to "Zoo 压缩包", "arc" to "ARC 压缩包",
        "sit" to "StuffIt 压缩包", "sitx" to "StuffIt 压缩包", "cpt" to "Compact Pro 压缩包", "dar" to "DAR 归档",
        "wim" to "WIM 系统映像", "swm" to "WIM 分卷", "esd" to "ESD 系统映像", "squashfs" to "SquashFS 镜像",
        "cpio" to "CPIO 归档", "rpm" to "RPM 安装包", "deb" to "Debian 安装包", "jar" to "Java 归档",
        "war" to "Java Web 归档", "ear" to "Java 企业归档", "xpi" to "Firefox 扩展包", "crx" to "Chrome 扩展包",
        "nupkg" to "NuGet 包", "vsix" to "VS Code 扩展", "whl" to "Python Wheel 包", "gem" to "Ruby Gem 包",
        "pkg" to "安装包", "msu" to "Windows 更新包", "cab2" to "更新包",
        // 音频
        "m4a" to "M4A 音频", "m4b" to "M4B 有声书", "aac" to "AAC 音频", "flac" to "FLAC 无损音频",
        "ape" to "APE 无损音频", "wav" to "WAV 音频", "ogg" to "OGG 音频", "oga" to "OGG 音频",
        "opus" to "Opus 音频", "wma" to "WMA 音频", "aiff" to "AIFF 音频", "aif" to "AIFF 音频",
        "au" to "AU 音频", "snd" to "SND 音频", "mid" to "MIDI 音乐", "midi" to "MIDI 音乐",
        "kar" to "MIDI 卡拉OK", "amr" to "AMR 录音", "awb" to "AWB 录音", "ac3" to "AC-3 音频",
        "dts" to "DTS 音频", "mka" to "Matroska 音频", "ra" to "RealAudio 音频", "spx" to "Speex 音频",
        "caf" to "Core Audio 音频", "tta" to "TTA 无损音频", "wv" to "WavPack 无损音频", "mod" to "MOD 音乐模块",
        "xm" to "XM 音乐模块", "it" to "Impulse Tracker 模块", "s3m" to "ScreamTracker 模块", "mtm" to "MTM 音乐模块",
        "voc" to "VOC 音频", "gsm" to "GSM 音频", "m4p" to "受保护音频", "m4r" to "iPhone 铃声",
        // 视频
        "m4v" to "M4V 视频", "mkv" to "Matroska 视频", "avi" to "AVI 视频", "mov" to "QuickTime 视频",
        "wmv" to "WMV 视频", "flv" to "Flash 视频", "f4v" to "Flash 视频", "webm" to "WebM 视频",
        "mpg" to "MPEG 视频", "mpeg" to "MPEG 视频", "m2ts" to "蓝光视频", "mts" to "AVCHD 视频",
        "ts" to "MPEG-TS 流", "vob" to "DVD 视频", "ogv" to "OGG 视频", "ogm" to "OGG 视频",
        "3gp" to "3GP 视频", "3g2" to "3G2 视频", "asf" to "ASF 视频", "divx" to "DivX 视频",
        "rmvb" to "RealMedia 视频", "mxf" to "MXF 专业视频", "dv" to "DV 视频", "wtv" to "Windows 录制的电视",
        "ivf" to "IVF 视频", "y4m" to "YUV4MPEG 视频", "h264" to "H.264 裸流", "h265" to "H.265 裸流",
        "hevc" to "HEVC 裸流", "264" to "H.264 裸流", "265" to "H.265 裸流",
        // 字幕
        "srt" to "SRT 字幕", "ass" to "ASS 字幕", "ssa" to "SSA 字幕", "vtt" to "WebVTT 字幕",
        "sub" to "MicroDVD 字幕", "idx" to "VobSub 索引", "sup" to "PGS 字幕", "smi" to "SAMI 字幕",
        "sami" to "SAMI 字幕", "ttml" to "TTML 字幕", "dfxp" to "DFXP 字幕", "sbv" to "YouTube 字幕",
        "stl" to "Spruce 字幕", "usf" to "USF 字幕", "rt" to "RealText 字幕",
        // 源代码
        "kt" to "Kotlin 源码", "kts" to "Kotlin 脚本", "java" to "Java 源码", "c" to "C 源码",
        "h" to "C 头文件", "hpp" to "C++ 头文件", "cpp" to "C++ 源码", "cc" to "C++ 源码",
        "cxx" to "C++ 源码", "m" to "Objective-C 源码", "mm" to "Objective-C++ 源码", "swift" to "Swift 源码",
        "go" to "Go 源码", "rs" to "Rust 源码", "rb" to "Ruby 源码", "php" to "PHP 源码",
        "js" to "JavaScript 脚本", "mjs" to "ES 模块脚本", "cjs" to "CommonJS 脚本", "jsx" to "React JSX",
        "ts" to "TypeScript 源码", "tsx" to "React TSX", "py" to "Python 源码", "pyw" to "Python 窗口脚本",
        "pyc" to "Python 字节码", "pyo" to "Python 优化字节码", "pl" to "Perl 脚本", "pm" to "Perl 模块",
        "lua" to "Lua 脚本", "r" to "R 语言脚本", "jl" to "Julia 源码", "scala" to "Scala 源码",
        "clj" to "Clojure 源码", "cljs" to "ClojureScript 源码", "cs" to "C# 源码", "vb" to "Visual Basic 源码",
        "fs" to "F# 源码", "fsx" to "F# 脚本", "dart" to "Dart 源码", "sh" to "Shell 脚本",
        "bash" to "Bash 脚本", "zsh" to "Zsh 脚本", "fish" to "Fish 脚本", "ksh" to "Korn 脚本",
        "csh" to "Csh 脚本", "bat" to "Windows 批处理", "cmd" to "Windows 批处理", "ps1" to "PowerShell 脚本",
        "psm1" to "PowerShell 模块", "psd1" to "PowerShell 数据", "vbs" to "VBScript 脚本", "awk" to "AWK 脚本",
        "sed" to "sed 脚本", "tcl" to "Tcl 脚本", "ahk" to "AutoHotkey 脚本", "asm" to "汇编源码",
        "s" to "汇编源码", "nasm" to "NASM 汇编", "nim" to "Nim 源码", "zig" to "Zig 源码",
        "v" to "V 语言源码", "groovy" to "Groovy 源码", "ex" to "Elixir 源码", "exs" to "Elixir 脚本",
        "erl" to "Erlang 源码", "hrl" to "Erlang 头文件", "hs" to "Haskell 源码", "ml" to "OCaml 源码",
        "tex2" to "TeX 源码", "sol" to "Solidity 合约", "vue" to "Vue 组件", "svelte" to "Svelte 组件",
        // 配置 / 标记
        "json" to "JSON 数据", "json5" to "JSON5 数据", "jsonc" to "带注释 JSON", "yaml" to "YAML 配置",
        "yml" to "YAML 配置", "toml" to "TOML 配置", "ini" to "INI 配置", "cfg" to "配置文件",
        "conf" to "配置文件", "properties" to "属性配置", "env" to "环境变量文件", "xml" to "XML 文档",
        "xsl" to "XSL 样式表", "xslt" to "XSLT 转换", "xsd" to "XML 架构", "dtd" to "DTD 定义",
        "html" to "HTML 网页", "htm" to "HTML 网页", "xhtml" to "XHTML 网页", "shtml" to "SHTML 网页",
        "css" to "CSS 样式表", "scss" to "SCSS 样式表", "sass" to "Sass 样式表", "less" to "Less 样式表",
        "styl" to "Stylus 样式表", "hbs" to "Handlebars 模板", "mustache" to "Mustache 模板", "ejs" to "EJS 模板",
        "erb" to "ERB 模板", "twig" to "Twig 模板", "jinja" to "Jinja 模板", "jinja2" to "Jinja2 模板",
        "liquid" to "Liquid 模板", "pug" to "Pug 模板", "jade" to "Jade 模板", "haml" to "Haml 模板",
        "slim" to "Slim 模板", "graphql" to "GraphQL 查询", "gql" to "GraphQL 查询", "proto" to "Protobuf 定义",
        "thrift" to "Thrift 定义", "avsc" to "Avro 模式", "capnp" to "Cap'n Proto 模式",
        // 数据库 / 数据集
        "sqlite" to "SQLite 数据库", "sqlite3" to "SQLite 数据库", "db" to "数据库文件", "db3" to "SQLite 数据库",
        "mdb" to "Access 数据库", "accdb" to "Access 数据库", "dbf" to "dBase 数据表", "realm" to "Realm 数据库",
        "parquet" to "Parquet 数据", "avro" to "Avro 数据", "orc" to "ORC 数据", "arrow" to "Arrow 数据",
        "feather" to "Feather 数据", "pickle" to "Python 序列化数据", "pkl" to "Python 序列化数据",
        "npy" to "NumPy 数组", "npz" to "NumPy 压缩数组", "h5" to "HDF5 数据", "hdf" to "HDF 数据",
        "cdf" to "CDF 数据", "rdata" to "R 数据", "rds" to "R 数据", "sav" to "SPSS 数据",
        "dta" to "Stata 数据", "sas7bdat" to "SAS 数据", "xpt" to "SAS 传输数据", "ldb" to "LevelDB 数据",
        // 3D / CAD / 建模
        "obj" to "Wavefront 3D 模型", "mtl" to "材质定义文件", "fbx" to "Autodesk FBX 模型", "dae" to "COLLADA 模型",
        "3ds" to "3ds Max 模型", "max" to "3ds Max 工程", "blend" to "Blender 工程", "c4d" to "Cinema 4D 工程",
        "ma" to "Maya 工程", "mb" to "Maya 二进制工程", "lwo" to "LightWave 模型", "lws" to "LightWave 场景",
        "ply" to "PLY 点云/模型", "stl" to "STL 3D 模型", "step" to "STEP 模型", "stp" to "STEP 模型",
        "iges" to "IGES 模型", "igs" to "IGES 模型", "dwg" to "AutoCAD 图纸", "dxf" to "DXF 图纸",
        "dgn" to "MicroStation 图纸", "skp" to "SketchUp 模型", "3dm" to "Rhino 模型", "3mf" to "3MF 模型",
        "amf" to "AMF 3D 模型", "gltf" to "glTF 模型", "glb" to "glTF 二进制模型", "usd" to "USD 场景",
        "usda" to "USD 文本场景", "usdc" to "USD 二进制场景", "usdz" to "USDZ 增强现实模型", "abc" to "Alembic 缓存",
        "vtk" to "VTK 可视化数据", "vtp" to "VTK 多边形数据", "off" to "OFF 网格模型", "x3d" to "X3D 场景",
        "wrl" to "VRML 场景", "vrml" to "VRML 场景", "ifc" to "IFC 建筑模型", "rvt" to "Revit 工程",
        "rfa" to "Revit 族文件", "f3d" to "Fusion 360 设计", "scad" to "OpenSCAD 模型",
        // GIS / 地图
        "shp" to "Shapefile 矢量数据", "shx" to "Shapefile 索引", "prj" to "坐标投影文件", "cpg" to "字符编码说明",
        "geojson" to "GeoJSON 地理数据", "topojson" to "TopoJSON 地理数据", "kml" to "KML 地标文件",
        "kmz" to "KMZ 地标压缩包", "gpx" to "GPX 轨迹", "tcx" to "TCX 轨迹", "fit" to "FIT 运动记录",
        "osm" to "OpenStreetMap 数据", "pbf" to "PBF 瓦片/数据", "mbtiles" to "MBTiles 离线地图",
        "gpkg" to "GeoPackage 数据", "sid" to "MrSID 影像", "ecw" to "ECW 影像", "dem" to "DEM 高程数据",
        // 字体
        "ttf" to "TrueType 字体", "otf" to "OpenType 字体", "ttc" to "字体集合", "otc" to "OpenType 集合",
        "woff" to "WOFF 网页字体", "woff2" to "WOFF2 网页字体", "eot" to "EOT 网页字体", "pfb" to "PostScript 字体",
        "pfm" to "PostScript 字体度量", "afm" to "字体度量文件", "fon" to "位图字体", "fnt" to "位图字体",
        "bdf" to "BDF 位图字体", "pcf" to "PCF 位图字体", "dfont" to "Mac 字体", "suit" to "Mac 字体套件",
        // 电子书 / 漫画
        "cbz" to "漫画压缩包（ZIP）", "cbr" to "漫画压缩包（RAR）", "cb7" to "漫画压缩包（7Z）",
        "cbt" to "漫画压缩包（TAR）", "cba" to "漫画压缩包（ACE）", "ibooks" to "iBooks 电子书",
        // 虚拟化 / 容器
        "vbox" to "VirtualBox 配置", "vagrantfile" to "Vagrant 配置", "dockerfile" to "Docker 构建文件",
        "sif2" to "容器镜像",
        // 邮件 / 日历 / 名片
        "oft" to "Outlook 模板", "mbx" to "邮箱归档", "dbx" to "Outlook Express 邮件库", "nsf" to "Lotus Notes 数据库",
        "ical" to "iCalendar 日历", "ifb" to "空闲时间信息",
        // 游戏 / ROM
        "nes" to "NES 游戏 ROM", "sfc" to "SFC 游戏 ROM", "smc" to "SNES 游戏 ROM", "gba" to "GBA 游戏 ROM",
        "gb" to "Game Boy ROM", "gbc" to "GBC 游戏 ROM", "nds" to "NDS 游戏 ROM", "3ds" to "3DS 游戏 ROM",
        "cia" to "3DS 安装包", "n64" to "N64 游戏 ROM", "z64" to "N64 游戏 ROM", "v64" to "N64 游戏 ROM",
        "cso" to "压缩 ISO", "chd" to "压缩光盘映像", "gcm" to "GameCube 映像", "wbfs" to "Wii 备份",
        "wad" to "WAD 游戏数据", "unitypackage" to "Unity 资源包", "uasset" to "虚幻资源", "umap" to "虚幻关卡",
        "bnk" to "音频库", "wem" to "Wwise 音频", "usm" to "USM 视频", "pak2" to "游戏数据包",
        // 可执行 / 库 / 固件
        "exe" to "Windows 程序", "dll" to "Windows 动态库", "so" to "Linux 动态库", "dylib" to "macOS 动态库",
        "sys" to "系统驱动", "ocx" to "ActiveX 控件", "cpl" to "控制面板项", "scr" to "屏幕保护程序",
        "msi" to "Windows 安装包", "msix" to "MSIX 安装包", "appx" to "AppX 安装包", "appxbundle" to "AppX 打包",
        "msixbundle" to "MSIX 打包", "elf" to "ELF 可执行文件", "hex" to "Intel HEX 固件", "srec" to "SREC 固件",
        "uf2" to "UF2 固件", "bin" to "二进制数据", "dat" to "数据文件", "raw" to "原始数据",
        // 网络 / 抓包
        "pcapng" to "网络抓包（pcapng）", "snoop" to "Solaris 抓包", "net" to "网络抓包", "cap2" to "抓包文件",
        // 其它专业
        "dcm" to "DICOM 医学影像", "nii" to "NIfTI 医学影像", "nrrd" to "NRRD 医学影像", "mrc" to "MRC 冷冻电镜",
        "fits" to "FITS 天文数据", "dsf" to "DSD 音频", "dff" to "DSD 音频", "pkm" to "PKM 纹理",
        "astc" to "ASTC 纹理", "ktx" to "KTX 纹理", "ktx2" to "KTX2 纹理", "dds" to "DDS 纹理",
        "basis" to "Basis 纹理", "exr" to "OpenEXR 图像", "hdr" to "HDR 图像", "xcf" to "GIMP 工程",
        "psd" to "Photoshop 工程", "psb" to "Photoshop 大文档", "kra" to "Krita 工程", "clip" to "Clip Studio 工程",
        "sai" to "SAI 工程", "procreate" to "Procreate 画稿", "afdesign" to "Affinity Designer 工程",
        "afphoto" to "Affinity Photo 工程", "afpub" to "Affinity Publisher 工程", "sketch" to "Sketch 设计稿",
        "fig" to "Figma 设计稿", "xd" to "Adobe XD 设计稿", "ase" to "Aseprite 精灵", "aseprite" to "Aseprite 工程"
    )

    // ---------- 第三批：冷门但真实的后缀（约 200 条） ----------
    private val MAP3: Map<String, String> = mapOf(
        // 图像（更多编解码 / 位图 / 矢量）
        "jxl" to "JPEG XL 图片", "j2k" to "JPEG 2000 图片", "j2c" to "JPEG 2000 图片", "jp2" to "JPEG 2000 图片",
        "jpx" to "JPEG 2000 图片", "jpf" to "JPEG 2000 图片", "mj2" to "Motion JPEG 2000", "ico" to "Windows 图标",
        "icns" to "macOS 图标", "cur" to "鼠标指针", "ani" to "动态鼠标指针", "tga" to "Targa 图片",
        "pcx" to "PCX 位图", "ppm" to "PPM 位图", "pgm" to "PGM 灰度图", "pbm" to "PBM 位图",
        "pnm" to "PNM 位图", "xpm" to "XPM 位图", "xbm" to "XBM 位图", "sgi" to "SGI 图片",
        "ras" to "Sun 光栅图", "pict" to "PICT 图片", "pct" to "PICT 图片", "emf" to "EMF 矢量图",
        "wmf" to "WMF 矢量图", "svg" to "SVG 矢量图", "svgz" to "压缩 SVG", "cgm" to "CGM 矢量图",
        "thm" to "缩略图", "aae" to "照片编辑记录", "xmp" to "XMP 元数据", "dop" to "DxO 编辑记录",
        "pp3" to "RawTherapee 参数", "lrp" to "Lightroom 预览",
        // 音频补充
        "aifc" to "AIFF-C 音频", "mpc" to "Musepack 音频", "mpp" to "Musepack 音频", "ofr" to "OptimFROG 音频",
        "shn" to "Shorten 音频", "tak" to "TAK 无损音频", "vqf" to "TwinVQ 音频", "aa" to "Audible 有声书",
        "aax" to "Audible 有声书", "m4b2" to "有声书", "spx2" to "Speex 音频",
        // 视频补充
        "m2v" to "MPEG-2 视频", "mpv" to "MPEG 视频", "m1v" to "MPEG-1 视频", "m4s" to "分段视频",
        "dav" to "DVR 录像", "hdmov" to "HD QuickTime 视频", "roq" to "ROQ 视频", "yuv" to "YUV 原始视频",
        // 压缩补充
        "tzst" to "TAR.ZSTD 压缩包", "tl4" to "TAR.LZ4 压缩包", "sfx" to "自解压压缩包", "z01" to "ZIP 分卷",
        "r00" to "RAR 分卷", "001" to "分卷压缩包", "002" to "分卷压缩包", "rev" to "恢复卷",
        // 文档补充
        "wpd" to "WordPerfect 文档", "abw" to "AbiWord 文档", "sxw" to "OpenOffice 文本文档",
        "stw" to "OpenOffice 文本模板", "sxc" to "OpenOffice 表格", "sxi" to "OpenOffice 演示",
        "sdw" to "StarWriter 文档", "sdc" to "StarCalc 表格", "sdd" to "StarImpress 演示",
        "hwp" to "韩文 HWP 文档", "hwpx" to "韩文 HWPX 文档", "dotm" to "Word 宏模板",
        "xltm" to "Excel 宏模板", "potm" to "幻灯片宏模板", "ppam" to "PowerPoint 加载项",
        // 代码补充
        "ino" to "Arduino 工程", "pde" to "Processing 工程", "f90" to "Fortran 源码",
        "f95" to "Fortran 源码", "for" to "Fortran 源码", "f77" to "Fortran 源码",
        "pas" to "Pascal 源码", "pp" to "Pascal 源码", "bas" to "BASIC 源码", "cls" to "VB 类模块",
        "frm" to "VB 窗体", "ctl" to "VB 控件", "rc" to "Windows 资源脚本", "def" to "模块定义文件",
        "map" to "链接映射文件", "pdb" to "调试符号", "ilk" to "增量链接文件", "exp" to "导出库",
        "lib" to "静态库", "a" to "静态库", "o" to "目标文件", "class" to "Java 字节码",
        "dex" to "Dalvik 字节码", "smali" to "Smali 反汇编", "ninja" to "Ninja 构建文件",
        "mk" to "Makefile 片段", "cmake" to "CMake 脚本", "am" to "Automake 脚本", "m4" to "M4 宏",
        "patch" to "补丁文件", "diff" to "差异文件", "rej" to "补丁冲突文件",
        // 配置补充
        "editorconfig" to "EditorConfig 配置", "gitignore" to "Git 忽略规则", "gitattributes" to "Git 属性规则",
        "npmrc" to "npm 配置", "yarnrc" to "Yarn 配置", "babelrc" to "Babel 配置", "eslintrc" to "ESLint 配置",
        "prettierrc" to "Prettier 配置", "stylelintrc" to "Stylelint 配置", "dockerignore" to "Docker 忽略规则",
        "htaccess" to "Apache 配置", "htpasswd" to "Apache 密码文件", "crontab" to "定时任务表",
        "service" to "systemd 服务", "socket" to "systemd 套接字", "timer" to "systemd 定时器",
        // 数据补充
        "jsonl" to "JSON Lines 数据", "ndjson" to "NDJSON 数据", "msgpack" to "MessagePack 数据",
        "bson" to "BSON 数据", "cbor" to "CBOR 数据", "ubjson" to "UBJSON 数据", "smile" to "Smile 数据",
        "psv" to "竖线分隔表格", "tab" to "制表符分隔表格",
        // 科研 / 分子 / 天文
        "cif" to "晶体结构文件", "mol" to "分子结构文件", "mol2" to "分子结构文件", "sdf" to "结构数据文件",
        "smi" to "SMILES 分子式", "xyz" to "XYZ 坐标文件", "gjf" to "Gaussian 输入", "cube" to "Gaussian 立方体数据",
        "wfn" to "波函数文件", "fchk" to "Gaussian 格式化检查点", "molden" to "Molden 分子轨道",
        "xsf" to "XCrySDen 结构", "poscar" to "VASP 结构", "band" to "能带数据", "eig" to "本征值数据",
        "hgt" to "SRTM 高程瓦片", "las" to "LiDAR 点云", "laz" to "压缩 LiDAR 点云", "e57" to "E57 点云",
        "tfw" to "TIFF 世界坐标", "jgw" to "JPEG 世界坐标", "pgw" to "PNG 世界坐标", "wld" to "世界坐标文件",
        "aux" to "辅助坐标文件", "vat" to "VAT 索引", "lyr" to "图层文件", "qgs" to "QGIS 工程",
        "qgz" to "QGIS 压缩工程", "mxd" to "ArcMap 文档", "aprx" to "ArcGIS Pro 工程",
        "qpj" to "投影文件", "sbn" to "空间索引", "sbx" to "空间索引", "atx" to "属性索引",
        // 游戏 / 引擎资源
        "bsp" to "游戏地图（BSP）", "mdl" to "游戏模型", "vpk" to "Valve 资源包", "vdf" to "Valve 数据文件",
        "smd" to "Studiomdl 模型", "qc" to "模型编译脚本", "iwd" to "id Tech 资源包",
        "upk" to "虚幻包", "udk" to "虚幻包", "ucas" to "虚幻资源容器", "utoc" to "虚幻资源索引",
        "usmap" to "虚幻映射", "locres" to "本地化资源", "uexp" to "虚幻导出数据", "ubulk" to "虚幻批量数据",
        "pk3" to "id Tech 3 资源包", "pk4" to "id Tech 4 资源包",
        // 证书 / 密钥补充
        "p7b" to "PKCS#7 证书链", "p7c" to "PKCS#7 证书", "p7m" to "签名邮件", "p7s" to "签名文件",
        "spc" to "软件发布证书", "pvk" to "私钥文件", "snk" to "强名称密钥", "bks" to "BKS 密钥库",
        "jceks" to "JCEKS 密钥库", "age" to "age 加密文件", "enc" to "加密文件",
        // 虚拟机补充
        "vmx" to "VMware 配置", "vmsd" to "VMware 快照描述", "vmsn" to "VMware 快照状态",
        "nvram" to "虚拟机 NVRAM", "vmem" to "虚拟机内存转储", "pvm" to "Parallels 虚拟机",
        "hds" to "Parallels 磁盘", "qed" to "QEMU 增强磁盘",
        // 备份 / 镜像
        "bkf" to "Windows 备份", "bkp" to "备份文件", "gho" to "Ghost 镜像", "tib" to "Acronis 备份",
        "v2i" to "DriveSnapshot 镜像", "mrimg" to "Macrium 镜像", "pbd" to "Paragon 备份",
        // 机器学习 / 数据集
        "bag" to "ROS 数据包", "tfrecord" to "TFRecord 数据", "recordio" to "RecordIO 数据",
        "lmdb" to "LMDB 数据库", "onnx" to "ONNX 模型", "pt" to "PyTorch 模型", "pth" to "PyTorch 权重",
        "ckpt" to "模型检查点", "safetensors" to "Safetensors 权重", "tflite" to "TensorFlow Lite 模型",
        "pb" to "TensorFlow 模型", "mlmodel" to "Core ML 模型", "h5model" to "Keras 模型",
        // 桌面 / 快捷方式 / 其它
        "webloc" to "macOS 网址快捷方式", "website" to "网站快捷方式", "inetloc" to "Internet 位置",
        "m3u" to "M3U 播放列表", "m3u8" to "HLS 播放列表", "pls" to "PLS 播放列表", "wpl" to "WPL 播放列表",
        "asx" to "ASX 播放列表", "xspf" to "XSPF 播放列表", "po" to "gettext 翻译", "mo" to "gettext 编译翻译",
        "xliff" to "XLIFF 翻译", "xlf" to "XLIFF 翻译", "resx" to "资源文件", "strings" to "字符串资源",
        "storyboard" to "iOS 界面故事板", "xib" to "iOS 界面文件", "car" to "编译资源包",
        "metal" to "Metal 着色器", "metallib" to "Metal 着色器库", "glsl" to "GLSL 着色器",
        "hlsl" to "HLSL 着色器", "wgsl" to "WGSL 着色器", "spv" to "SPIR-V 着色器", "fx" to "着色器效果",
        "vert" to "顶点着色器", "frag" to "片元着色器", "shader" to "着色器源码",
        "gcode" to "3D 打印 G 代码", "nc" to "数控 G 代码", "tap" to "数控代码", "lbrn" to "LightBurn 工程",
        "eot2" to "网页字体"
    )


    // ---------- 第四批：更多语言 / 专业数据格式（约 200 条） ----------
    private val MAP4: Map<String, String> = mapOf(
        // 编程语言（细分到语言名）
        "ada" to "Ada 源码", "adb" to "Ada 源码", "ads" to "Ada 规范文件", "agda" to "Agda 证明脚本",
        "applescript" to "AppleScript 脚本", "scpt" to "AppleScript 脚本", "as" to "ActionScript 源码",
        "as3" to "ActionScript 3 源码", "bal" to "Ballerina 源码", "bb" to "BitBake 配方",
        "carbon" to "Carbon 源码", "ceylon" to "Ceylon 源码", "chpl" to "Chapel 源码",
        "cob" to "COBOL 源码", "cbl" to "COBOL 源码", "cr" to "Crystal 源码", "d" to "D 语言源码",
        "eiffel" to "Eiffel 源码", "elm" to "Elm 源码", "4th" to "Forth 源码", "forth" to "Forth 源码",
        "fsi" to "F# 接口文件", "gd" to "Godot 脚本", "gdscript" to "GDScript 脚本",
        "hx" to "Haxe 源码", "hxml" to "Haxe 构建配置", "idr" to "Idris 源码", "io" to "Io 语言源码",
        "janet" to "Janet 源码", "jsonnet" to "Jsonnet 配置", "libsonnet" to "Jsonnet 库",
        "kql" to "Kusto 查询", "lean" to "Lean 证明脚本", "lisp" to "Lisp 源码", "el" to "Emacs Lisp 源码",
        "lsp" to "Lisp 源码", "matlab" to "MATLAB 脚本", "mercury" to "Mercury 源码",
        "moon" to "MoonScript 源码", "moonscript" to "MoonScript 源码", "nix" to "Nix 表达式",
        "nu" to "Nushell 脚本", "odin" to "Odin 源码", "p6" to "Raku 源码", "raku" to "Raku 源码",
        "pony" to "Pony 源码", "purs" to "PureScript 源码", "q" to "Q 语言脚本", "qml" to "QML 界面脚本",
        "rkt" to "Racket 源码", "racket" to "Racket 源码", "reason" to "Reason 源码", "re" to "Reason 源码",
        "rei" to "Reason 接口文件", "red" to "Red 源码", "ring" to "Ring 源码", "sml" to "Standard ML 源码",
        "st" to "Smalltalk 源码", "sv" to "SystemVerilog 源码", "svh" to "SystemVerilog 头文件",
        "tpl" to "模板文件", "ttl" to "Turtle 本体数据", "vala" to "Vala 源码", "vapi" to "Vala 接口",
        "vhdl" to "VHDL 硬件描述", "vhd" to "VHDL 硬件描述", "wl" to "Wolfram 语言脚本",
        "xq" to "XQuery 查询", "xquery" to "XQuery 查询", "xs" to "XS Perl 扩展",
        "gradle" to "Gradle 构建脚本", "pro" to "Qt 工程文件", "pri" to "Qt 工程包含", "qrc" to "Qt 资源",
        "ui" to "Qt 界面文件", "cmake2" to "CMake 脚本", "bazel" to "Bazel 构建", "bzl" to "Bazel 规则",
        "workspace" to "Bazel 工作区", "ninja2" to "Ninja 构建", "mk2" to "Makefile",
        // 硬件 / 电子
        "sch" to "电路原理图", "brd" to "电路板文件", "pcb" to "PCB 布局", "gerber" to "Gerber 制造文件",
        "gbr" to "Gerber 制造文件", "drl" to "钻孔文件", "net2" to "网表", "cir" to "SPICE 电路",
        "sp" to "SPICE 网表", "v" to "Verilog 源码", "sv2" to "SystemVerilog", "ucf" to "FPGA 约束",
        "xdc" to "Vivado 约束", "qpf" to "Quartus 工程", "sof" to "FPGA 配置文件", "bit" to "FPGA 位流",
        "hex2" to "HEX 固件", "bin2" to "二进制固件", "dfu" to "DFU 固件", "fw" to "固件",
        // 数据 / 数据库补充
        "sqlite-wal" to "SQLite 预写日志", "sqlite-shm" to "SQLite 共享内存", "frm2" to "MySQL 表结构",
        "myd" to "MySQL 数据", "myi" to "MySQL 索引", "ibd" to "InnoDB 表空间", "opt2" to "MySQL 选项",
        "ndf" to "SQL Server 数据", "ldf" to "SQL Server 日志", "mdf2" to "SQL Server 主数据",
        "wal" to "预写日志", "sqlite2" to "SQLite 数据库", "duckdb" to "DuckDB 数据库",
        "h2" to "H2 数据库", "mv.db" to "H2 数据库", "pdb2" to "PDB 数据库",
        // 日志 / 指标 / 追踪
        "trace" to "追踪日志", "etl" to "ETW 追踪日志", "evtx" to "Windows 事件日志",
        "evt" to "Windows 事件日志", "wtmp" to "登录记录", "utmp" to "登录记录", "btmp" to "失败登录记录",
        "jsonl2" to "JSON 行日志", "log1" to "日志", "tsv2" to "制表符表格",
        // 音视频容器细分 / 元数据
        "mka2" to "Matroska 音频", "mk3d" to "Matroska 3D 视频", "tsv3" to "TSV 表格",
        "vtt2" to "WebVTT 字幕", "scc" to "SCC 字幕", "mcc" to "MCC 字幕",
        // 其它真实格式
        "asice" to "ASiC-E 签名容器", "asics" to "ASiC-S 签名容器", "p7s2" to "签名数据",
        "zst2" to "Zstandard 压缩", "lzo" to "LZO 压缩", "lzop" to "LZOP 压缩", "rz" to "Rzip 压缩",
        "uu" to "UUEncode 编码", "uue" to "UUEncode 编码", "b64" to "Base64 文本", "base64" to "Base64 文本",
        "yenc" to "yEnc 编码", "bencode" to "Bencode 数据", "torrent3" to "BT 种子",
        "pkpass" to "Apple 钱包卡券", "mobileconfig" to "Apple 配置描述文件",
        "ipa2" to "iOS 应用包", "car2" to "编译资源包", "xctest" to "测试包",
        "appimage" to "AppImage 程序", "flatpak" to "Flatpak 引用", "snap" to "Snap 包",
        "rw2" to "松下相机原片", "orf" to "奥林巴斯相机原片", "3fr" to "哈苏相机原片",
        "ari" to "ARRIRAW 原片", "dng" to "Adobe 相机原片", "cr3" to "佳能相机原片",
        "nef" to "尼康相机原片", "srw" to "三星相机原片", "pef" to "宾得相机原片",
        "raf" to "富士相机原片", "x3f" to "适马相机原片", "rwl" to "徕卡相机原片",
        "iiq" to "Phase One 原片", "mef" to "Mamiya 原片", "mos" to "Leaf 原片",
        "insp" to "Insta360 全景", "insv" to "Insta360 视频", "lrv" to "GoPro 低码率视频",
        "thm2" to "GoPro 缩略图", "gpr" to "GoPro 原片",
        "dcz" to "DesignCAD 图纸", "dwb" to "CAD 图纸", "dws" to "CAD 标准文件",
        "sldprt" to "SolidWorks 零件", "sldasm" to "SolidWorks 装配", "slddrw" to "SolidWorks 工程图",
        "ipt" to "Inventor 零件", "iam" to "Inventor 装配", "idw" to "Inventor 工程图",
        "catpart" to "CATIA 零件", "catproduct" to "CATIA 装配", "prt" to "Creo 零件",
        "asm" to "Creo 装配", "x_t" to "Parasolid 模型", "x_b" to "Parasolid 模型",
        "dwf" to "DWF 设计包", "dwfx" to "DWFx 设计包", "3dxml" to "3DXML 模型"
    )


    // ---------- 第五批：补齐冷门格式（约 190 条） ----------
    private val MAP5: Map<String, String> = mapOf(
        // 图像补充（相机原片厂商细分 / 其它编码）
        "sr2" to "索尼相机原片", "arw2" to "索尼相机原片", "erf" to "爱普生相机原片", "mrw" to "美能达相机原片",
        "dcr" to "柯达相机原片", "kdc" to "柯达相机原片", "crw" to "佳能相机原片", "srf" to "索尼相机原片",
        "fff" to "哈苏相机原片", "bay" to "卡西欧相机原片", "cap2" to "尼康相机原片", "iiq2" to "飞思原片",
        "wdp" to "JPEG XR 图片", "hdp" to "JPEG XR 图片", "jxr" to "JPEG XR 图片", "pic2" to "PC Paintbrush 图片",
        "pfa" to "PostScript 字体", "cff" to "CFF 字体", "t42" to "Type42 字体", "vfb" to "FontLab 字体",
        // 视频补充（专业 / 摄像机 / 流）
        "avs2" to "AVS2 视频", "vpy" to "VapourSynth 脚本", "dgi" to "DGIndex 工程", "r3d" to "RED 摄影机素材",
        "braw" to "Blackmagic RAW 素材", "crm" to "佳能 Cinema RAW", "m2t" to "MPEG-2 传输流",
        "m2p" to "MPEG-2 节目流", "tp" to "MPEG 传输流", "trp" to "MPEG 传输流", "pvr" to "PVR 录像",
        "sdr2" to "SDR 录像", "cpi" to "AVCHD 片段", "moff" to "Sony 片段元数据", "mod2" to "JVC 录像",
        // 音频补充
        "w64" to "Sony Wave64 音频", "rf64" to "RF64 音频", "bwf" to "广播 WAV", "sd2" to "Sound Designer II",
        "sdii" to "Sound Designer II", "cda" to "CD 音轨", "oma" to "Sony OMA 音频", "aa3" to "ATRAC3 音频",
        "at3" to "ATRAC3 音频", "at9" to "ATRAC9 音频", "mka3" to "Matroska 音频", "mp3pro" to "MP3 Pro 音频",
        // 办公 / 排版补充
        "wri" to "Windows 写字板文档", "wps2" to "WPS 文档", "sxw2" to "OpenOffice 文档",
        "qxb" to "QuarkXPress 文档", "qxl" to "QuarkXPress 图书", "fm" to "FrameMaker 文档",
        "book" to "FrameMaker 图书", "indt" to "InDesign 模板", "inx" to "InDesign 交换文档",
        "pmd" to "PageMaker 文档", "pm6" to "PageMaker 文档", "mif" to "FrameMaker 交换文档",
        // 数据库补充
        "fmp12" to "FileMaker 数据库", "accde" to "Access 编译数据库", "accdr" to "Access 运行时",
        "mde" to "Access 编译数据库", "ade" to "Access 项目", "adp" to "Access 项目",
        "sqlitedb" to "SQLite 数据库", "sqlite3-journal" to "SQLite 回滚日志",
        "db-wal" to "数据库预写日志", "db-shm" to "数据库共享内存", "gdb" to "GDB 调试数据库",
        // 气象 / 地球科学
        "grib" to "GRIB 气象数据", "grib2" to "GRIB2 气象数据", "bufr" to "BUFR 观测数据",
        "hdf4" to "HDF4 科学数据", "sav2" to "SPSS 数据", "zsav" to "SPSS 压缩数据", "por" to "SPSS 便携数据",
        "grb" to "GRIB 气象数据", "nc4" to "NetCDF-4 数据", "ncx" to "NetCDF 索引",
        // 压缩 / 校验 / 分卷补充
        "zpaq" to "ZPAQ 压缩包", "paq8" to "PAQ8 压缩包", "par2" to "PAR2 校验文件", "rcl" to "RAR 恢复记录",
        "rct" to "RAR 恢复卷", "z03" to "ZIP 分卷", "z05" to "ZIP 分卷", "r01" to "RAR 分卷",
        "s00" to "自解压分卷", "sqz" to "SQZ 压缩包", "yz1" to "Yamazaki 压缩包",
        // 安装 / 打包补充
        "appimage2" to "AppImage 程序", "flatpak2" to "Flatpak 包", "snap2" to "Snap 包",
        "pkg2" to "macOS 安装包", "mpkg" to "macOS 组件包", "msix2" to "MSIX 安装包",
        "air" to "Adobe AIR 安装包", "jad" to "JAD 描述文件", "cod" to "COD 描述文件",
        "bar" to "BlackBerry 归档", "sis" to "Symbian 安装包", "sisx" to "Symbian 安装包",
        "cab3" to "CAB 压缩包", "xap" to "Silverlight 安装包", "appxupload" to "Windows 商店上传包",
        // 设计 / 素材补充
        "abr" to "Photoshop 笔刷", "asl" to "Photoshop 样式", "atn" to "Photoshop 动作",
        "pat" to "Photoshop 图案", "grd" to "Photoshop 渐变", "csh" to "Photoshop 自定义形状",
        "8bf" to "Photoshop 插件", "8bi" to "Photoshop 插件", "acb" to "ACB 色板", "aco" to "Photoshop 色板",
        "ase2" to "Adobe 色板", "swatches" to "色板文件", "brushset" to "Procreate 笔刷集",
        "procreate2" to "Procreate 画稿", "afassets" to "Affinity 素材",
        // 音乐 / 工程
        "als" to "Ableton Live 工程", "flp" to "FL Studio 工程", "cpr" to "Cubase 工程",
        "ptx" to "Pro Tools 工程", "ptf" to "Pro Tools 工程", "rpp" to "REAPER 工程",
        "aup" to "Audacity 工程", "aup3" to "Audacity 工程", "sesx" to "Audition 会话",
        "logicx" to "Logic Pro 工程", "band" to "GarageBand 工程", "mus" to "MuseScore 工程",
        "mscz" to "MuseScore 压缩工程", "dorico" to "Dorico 工程", "sib" to "Sibelius 工程",
        "npr" to "Nuendo 工程", "veg" to "Vegas 工程", "fcpxml" to "Final Cut 工程交换",
        // 视频剪辑工程
        "prproj" to "Premiere 工程", "aep" to "After Effects 工程", "aet" to "After Effects 模板",
        "drp" to "DaVinci Resolve 工程", "kdenlive" to "Kdenlive 工程", "mlt" to "MLT 工程",
        "osp" to "OpenShot 工程", "imovieproj" to "iMovie 工程",
        // 其它专业
        "map2" to "地图数据", "mpk" to "地图包", "mpkx" to "ArcGIS 地图包", "lpk" to "图层包",
        "tpk" to "瓦片包", "vtpk" to "矢量瓦片包", "mmpk" to "移动地图包", "nmf" to "导航数据",
        "e00" to "ArcInfo 交换格式", "gml" to "GML 地理标记", "kml2" to "KML 地标",
        "sdc" to "Smart Data Compression", "dgn2" to "MicroStation 图纸"
    )


    // ---------- 第六批：生物信息 / 测绘 / 天文 / 复古游戏 / 追踪器音乐（约 230 条） ----------
    private val MAP6: Map<String, String> = mapOf(
        // 生物信息学
        "fasta" to "FASTA 序列", "fa" to "FASTA 序列", "fna" to "FASTA 核酸序列", "ffn" to "FASTA 蛋白序列",
        "faa" to "FASTA 氨基酸序列", "frn" to "FASTA RNA 序列", "fastq" to "FASTQ 测序数据",
        "fq" to "FASTQ 测序数据", "gbk" to "GenBank 序列", "gbff" to "GenBank 序列", "embl" to "EMBL 序列",
        "genbank" to "GenBank 序列", "vcf" to "VCF 变异数据", "bcf" to "BCF 变异数据",
        "bed" to "BED 基因组区间", "gff" to "GFF 注释", "gff3" to "GFF3 注释", "gtf" to "GTF 注释",
        "wig" to "WIG 基因组数据", "bigwig" to "BigWig 数据", "bw" to "BigWig 数据",
        "bam" to "BAM 比对数据", "sam" to "SAM 比对数据", "cram" to "CRAM 压缩比对",
        "crai" to "CRAM 索引", "bai" to "BAM 索引", "csi" to "CSI 索引", "tbi" to "Tabix 索引",
        "fast5" to "Fast5 测序信号", "pod5" to "Pod5 测序信号", "ab1" to "ABI 测序图谱",
        "phd" to "PHD 测序图谱", "scf" to "SCF 测序图谱", "snapgene" to "SnapGene 质粒文件",
        "dna" to "DNA 序列", "seq" to "序列文件", "hmm" to "HMMER 模型", "newick" to "Newick 进化树",
        "nwk" to "Newick 进化树", "treefile" to "进化树文件", "nex" to "Nexus 进化树",
        "nexus" to "Nexus 进化树", "phyloxml" to "PhyloXML 进化树",
        // 化学 / 材料
        "cdx" to "ChemDraw 结构", "cdxml" to "ChemDraw XML 结构", "skc" to "SKC 化学结构",
        "rxn" to "化学反应文件", "rsmi" to "反应 SMILES", "sdf2" to "结构数据文件",
        "gpr2" to "材料数据", "vasp" to "VASP 输入", "incar" to "VASP 参数", "kpoints" to "VASP K 点",
        // 测绘 / 卫星导航 / 天文
        "sp3" to "SP3 精密星历", "rnx" to "RINEX 观测数据", "obs" to "RINEX 观测文件",
        "nav" to "RINEX 导航文件", "crx" to "Hatanaka 压缩观测", "clk" to "精密钟差",
        "ionex" to "电离层图", "sbf" to "Septentrio 原始数据", "ubx" to "u-blox 原始数据",
        "rtcm" to "RTCM 差分数据", "rcp" to "ReCap 点云工程", "rcs" to "ReCap 点云扫描",
        "fls" to "Faro 点云扫描", "ptx" to "Leica 点云", "ptg" to "Leica 点云",
        "vot" to "VOTable 天文表", "votable" to "VOTable 天文表", "spv" to "SPICE 星历",
        "bsp2" to "SPICE 内核", "tle" to "两行轨道根数", "omm" to "OMM 轨道数据",
        // 时间序列 / 统计
        "arff" to "Weka 数据", "names" to "Weka 字段名", "tsf" to "时间序列数据",
        "mon" to "MON 数据", "dat2" to "数据文件", "rdata2" to "R 数据", "rhistory" to "R 历史记录",
        // 模型 / 权重
        "gguf" to "GGUF 模型", "ggml" to "GGML 模型", "onnx2" to "ONNX 模型",
        "safetensors2" to "Safetensors 权重", "ckpt2" to "模型检查点", "npz2" to "NumPy 压缩数组",
        "model" to "模型文件", "weights" to "模型权重", "vocab" to "词表文件", "tokenizer" to "分词器配置",
        "emb" to "词向量", "vec" to "词向量", "bin4" to "二进制权重",
        // 固件 / 刷机包
        "pac" to "展讯刷机包", "ftf" to "索尼刷机包", "kdz" to "LG 刷机包", "dz" to "LG 刷机包",
        "ozip" to "OPPO 刷机包", "ofp" to "OPPO 刷机包", "mbn" to "高通固件", "nb0" to "刷机镜像",
        "img3" to "Apple 固件", "ipsw" to "iOS 固件", "rpi" to "树莓派镜像", "hex3" to "固件",
        "dfu2" to "DFU 固件", "fw2" to "固件", "sb3" to "Scratch 工程",
        // 复古游戏 / 主机
        "cci" to "3DS 容器", "3dsx" to "3DS 自制程序", "xci" to "Switch 卡带镜像",
        "nsp" to "Switch 安装包", "nsz" to "Switch 压缩包", "nro" to "Switch 可执行",
        "nca" to "Switch 内容", "wud" to "Wii U 光盘镜像", "wux" to "Wii U 压缩镜像",
        "wup" to "Wii U 安装包", "rpx" to "Wii U 程序", "wuhb" to "Wii U 自制程序",
        "rvz" to "Dolphin 压缩镜像", "gcz" to "GameCube 压缩镜像", "wia" to "Wii 压缩镜像",
        "dol" to "GameCube 程序", "gcm2" to "GameCube 镜像",
        // 复古电脑磁盘
        "d64" to "Commodore 磁盘", "d71" to "Commodore 磁盘", "d81" to "Commodore 磁盘",
        "t64" to "Commodore 磁带", "prg" to "Commodore 程序", "p00" to "C64 程序",
        "crt" to "Commodore 卡带", "nib" to "Apple II 磁盘", "woz" to "Apple II 磁盘",
        "hfe" to "HFE 软盘映像", "ipf" to "IPF 软盘映像", "scp" to "SCP 软盘映像",
        "msa" to "Atari 磁盘", "stx" to "Atari 磁盘", "st2" to "Atari 磁盘",
        // 追踪器音乐 / 模块
        "umx" to "Unreal 音乐模块", "far" to "Farandole 模块", "okt" to "Oktalyzer 模块",
        "med" to "OctaMED 模块", "669" to "669 音乐模块", "dsm" to "DSMI 模块",
        "amf" to "AMF 音乐模块", "stm" to "ScreamTracker 模块", "ult" to "UltraTracker 模块",
        "wow" to "Grave Composer 模块", "ptm" to "PolyTracker 模块", "mt2" to "MadTracker 模块",
        "sfx2" to "SFX 音乐模块", "gbs" to "GBS 游戏音乐", "nsf2" to "NSF 游戏音乐",
        "spc" to "SPC 游戏音乐", "vgm" to "VGM 游戏音乐", "vgz" to "压缩 VGM",
        "psf" to "PSF 游戏音乐", "psf2" to "PSF2 游戏音乐", "usf" to "USF 游戏音乐",
        "miniusf" to "迷你 USF", "gsf" to "GSF 游戏音乐", "ssf" to "SSF 游戏音乐",
        "dsf2" to "DSF 游戏音乐", "2sf" to "2SF 游戏音乐", "mus2" to "Doom 音乐",
        // 其它真实格式
        "ldb2" to "LevelDB 数据", "pst2" to "Outlook 数据", "ost2" to "Outlook 离线数据",
        "nsf3" to "Lotus Notes 数据库", "fp7" to "FileMaker 数据库", "fp5" to "FileMaker 数据库",
        "df1" to "DF1 数据", "dbf2" to "dBase 数据表", "ntf" to "Lotus 数据",
        "myd2" to "MySQL 数据", "frm3" to "MySQL 表结构", "trn" to "数据库事务日志",
        "ldf2" to "SQL Server 日志", "mdf3" to "SQL Server 主数据"
    )


    // ---------- 第七批：游戏全谱系 / 字体 / 印刷色彩 / 芯片 / 航空轨道 / 词库（约 220 条） ----------
    private val MAP7: Map<String, String> = mapOf(
        // 现代引擎：Unity / Godot / 虚幻 / Source / Quake / Doom
        "unity3d" to "Unity 资源包", "assetbundle" to "Unity 资源包", "assets" to "Unity 资源清单",
        "ress" to "Unity 资源数据", "resource" to "Unity 资源", "pck" to "Godot 资源包",
        "import" to "Godot 导入配置", "tres" to "Godot 资源", "tscn" to "Godot 场景",
        "vpk" to "Source 资源包", "vmt" to "Source 材质", "vtf" to "Source 贴图",
        "vcd" to "Source 动画数据", "vvd" to "Source 顶点数据", "vtx" to "Source 顶点表",
        "phy" to "Source 碰撞数据", "ani" to "Source 动画", "pcf" to "Source 粒子",
        "md2" to "Quake II 模型", "md3" to "Quake III 模型", "lmp" to "Quake 数据块",
        "wad" to "WAD 游戏数据", "deh" to "Doom 补丁", "mus" to "Doom 音乐",
        "mpq" to "暴雪 MPQ 归档", "casc" to "暴雪 CASC 索引", "blte" to "暴雪数据块",
        "sga" to "Relic 归档", "big" to "EA BIG 归档", "forge" to "Forge 归档",
        "fsb" to "FMOD 音频库", "fev" to "FMOD 事件库", "sab" to "Wwise 音频库",
        "umodel" to "模型查看工程", "gma" to "Garry's Mod 插件包", "vpk2" to "Valve 资源包",
        "loose" to "散装资源目录标记", "sav" to "游戏存档", "es3" to "Easy Save 存档",
        // 主机 / 掌机 ROM
        "vb" to "Virtual Boy ROM", "lnx" to "Atari Lynx ROM", "pce" to "PC Engine ROM",
        "sms" to "Sega Master System ROM", "gg" to "Game Gear ROM", "md" to "Mega Drive ROM",
        "32x" to "32X ROM", "sg" to "SG-1000 ROM", "col" to "ColecoVision ROM",
        "int" to "Intellivision ROM", "a26" to "Atari 2600 ROM", "a52" to "Atari 5200 ROM",
        "a78" to "Atari 7800 ROM", "j64" to "Jaguar ROM", "jag" to "Jaguar ROM",
        "vec" to "Vectrex ROM", "pbp" to "PSP 游戏镜像", "gdi" to "Dreamcast 索引",
        "cdi" to "Dreamcast 镜像", "gcm" to "GameCube 镜像", "dol2" to "GameCube 程序",
        "nds2" to "NDS ROM", "cia2" to "3DS 安装包", "tmd" to "3DS 元数据",
        // 补丁 / 差分
        "xdelta" to "xdelta 差分补丁", "xdelta3" to "xdelta3 差分补丁", "vcdiff" to "VCDIFF 差分补丁",
        "ips" to "IPS 补丁", "bps" to "BPS 补丁", "ups" to "UPS 补丁", "ppf" to "PPF 补丁",
        // 字体变体
        "otb" to "OpenType 位图字体", "psfu" to "Linux 控制台字体", "pfa2" to "PostScript 字体",
        "ufont" to "UFO 字体源", "glyphs" to "Glyphs 字体工程", "vfb2" to "FontLab 工程",
        // 印刷 / 色彩管理
        "icc" to "ICC 色彩配置", "icm" to "ICM 色彩配置", "dcp" to "DNG 相机配置",
        "lcp" to "镜头校正配置", "ppd" to "打印机描述", "cxf" to "色彩交换格式",
        "mxf3" to "印刷色彩数据", "cgats" to "CGATS 色彩测量", "ti3" to "色彩测量数据",
        // 芯片 / EDA / 波形
        "gds" to "GDSII 版图", "gds2" to "GDSII 版图", "oas" to "OASIS 版图", "oasis" to "OASIS 版图",
        "lef" to "LEF 布局抽象", "def" to "DEF 布局文件", "spef" to "SPEF 寄生参数",
        "cdl" to "CDL 网表", "vcd" to "VCD 波形", "fsdb" to "FSDB 波形", "shm" to "SHM 波形",
        "saif" to "SAIF 功耗交换", "sdf2" to "SDF 时序数据", "lib" to "Liberty 时序库",
        "svf" to "SVF 综合记录", "pin" to "引脚约束",
        // 航空 / 轨道 / 交通
        "fpl" to "飞行计划", "acf" to "X-Plane 机型", "air" to "X-Plane 航空数据",
        "bgl" to "飞行模拟地景", "apt" to "机场数据", "gtfs" to "GTFS 公交数据",
        "railml" to "RailML 铁路数据", "sif2" to "交通数据",
        // 词库 / 输入法 / 词典
        "scel" to "搜狗细胞词库", "qpyd" to "QQ 拼音词库", "dict" to "词典文件",
        "dic" to "字典文件", "aff" to "拼写规则", "oxt" to "LibreOffice 扩展",
        "bgl2" to "巴比伦词典", "kdic" to "KDIC 词典", "mdd" to "MDict 资源库",
        "mdx" to "MDict 词典",
        // 其它真实格式
        "pgp" to "PGP 密钥", "asc3" to "PGP 签名", "sig" to "签名文件",
        "kml3" to "KML 地标", "gpx2" to "GPX 轨迹", "fit2" to "FIT 运动数据",
        "tif2" to "TIFF 图片", "jp2" to "JPEG 2000 图片", "j2c" to "JPEG 2000 图片"
    )


    // ---------- 第八批：游戏 ROM / 模拟器全家桶（约 90 条） ----------
    private val MAP8: Map<String, String> = mapOf(
        "ngp" to "Neo Geo Pocket ROM", "ngc" to "Neo Geo Pocket Color ROM", "ngpc" to "Neo Geo Pocket ROM",
        "fds" to "FC 磁碟机 ROM", "unf" to "UNIF 格式 FC ROM", "unif" to "UNIF 格式 FC ROM",
        "sgx" to "PC Engine SuperGrafx ROM", "vb" to "Virtual Boy ROM", "lnx" to "Atari Lynx ROM",
        "a78" to "Atari 7800 ROM", "j64" to "Atari Jaguar ROM", "vec" to "Vectrex ROM",
        "col" to "ColecoVision ROM", "int" to "Intellivision ROM", "sv" to "Supervision ROM",
        "ws" to "WonderSwan ROM", "wsc" to "WonderSwan Color ROM", "ng3" to "Neo Geo ROM",
        "cso" to "PSP 压缩镜像", "pbp" to "PSP 游戏包", "chd" to "光盘压缩镜像（CHD）",
        "wbfs" to "Wii 游戏备份", "wia" to "Wii 压缩镜像", "rvz" to "Dolphin 高压缩镜像",
        "wud" to "Wii U 卡带映像", "wux" to "Wii U 压缩映像", "rpx" to "Wii U 可执行文件",
        "nsp" to "Switch 数字版安装包", "xci" to "Switch 卡带镜像", "nro" to "Switch 自制程序",
        "nsz" to "Switch 压缩安装包", "xcz" to "Switch 压缩卡带镜像", "nca" to "Switch 内容归档",
        "xex" to "Xbox 360 可执行文件", "xbe" to "初代 Xbox 可执行文件", "xiso" to "Xbox 光盘镜像",
        "mame" to "MAME 街机 ROM", "fba" to "FBA 街机 ROM", "srm" to "模拟器存档（SRM）",
        "cht" to "金手指文件", "nv" to "模拟器存档（NV）", "eep" to "模拟器存档（EEP）",
        "fla" to "模拟器存档（FLA）", "mpk" to "N64 存档包", "sa1" to "模拟器即时存档",
        "state" to "模拟器即时存档", "st0" to "模拟器即时存档", "st1" to "模拟器即时存档",
        "zst" to "模拟器即时存档", "mcr" to "记忆卡存档", "mcd" to "记忆卡镜像",
        "ps2" to "PS2 存档", "psu" to "PSU 存档", "max" to "PS2 存档", "cbs" to "CodeBreaker 金手指",
        "pcf2" to "金手指补丁", "ducky" to "BadUSB 脚本", "gct" to "Gecko 金手指",
        "txt2" to "说明文本", "cue2" to "光盘索引", "gdi2" to "Dreamcast 索引"
    )


    private val LONGER: List<Pair<String, String>> by lazy {
        MAP.entries.filter { it.key.contains('.') }.map { it.key to it.value }
    }

    /** 后缀 → 中文名称；认不出返回 null，绝不瞎猜 */
    fun labelOf(ext: String): String? {
        val e = ext.lowercase()
        if (e.isEmpty()) return null
        MAP[e]?.let { return it }
        MAP2[e]?.let { return it }
        MAP3[e]?.let { return it }
        MAP4[e]?.let { return it }
        MAP5[e]?.let { return it }
        MAP6[e]?.let { return it }
        MAP7[e]?.let { return it }
        MAP8[e]?.let { return it }
        // 复合后缀（cue/bin 之类）：先看整段，再看最后一段
        LONGER.firstOrNull { e.endsWith("." + it.first) || e == it.first }?.let { return it.second }
        return null
    }

    val count: Int get() = MAP.size + MAP2.size + MAP3.size + MAP4.size + MAP5.size + MAP6.size + MAP7.size + MAP8.size
}
