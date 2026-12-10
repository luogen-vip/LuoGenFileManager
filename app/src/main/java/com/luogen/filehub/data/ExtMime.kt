package com.luogen.filehub.data

import android.content.Context
import com.luogen.filehub.model.Cat

/**
 * 权威 MIME 扩展表（assets/ext_mime.tsv，1716 条，来源：Apache httpd mime.types + Python mimetypes + 手工补充）。
 *
 * 作用：任何没被前面手写表覆盖的后缀，都能按「标准 MIME 类型」得到正确的分类和中文说明，
 * 不再出现“未知格式 · 什么都没有”这种兜底。
 */
object ExtMime {

    private var loaded = false
    private var table: Map<String, String> = emptyMap()

    fun ensure(ctx: Context) {
        if (loaded) return
        loaded = true
        table = try {
            val m = HashMap<String, String>(2048)
            ctx.assets.open("ext_mime.tsv").bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    val i = line.indexOf('\t')
                    if (i > 0) {
                        val e = line.substring(0, i).trim().lowercase()
                        val mime = line.substring(i + 1).trim().lowercase()
                        if (e.isNotEmpty() && mime.contains('/')) m.putIfAbsent(e, mime)
                    }
                }
            }
            m
        } catch (_: Throwable) {
            emptyMap()
        }
    }

    fun size(): Int = table.size

    fun mimeKeys(): Set<String> = table.keys

    fun mimeOf(ext: String): String? = table[ext]

    /** 家族级分类：image/video/audio/text/font/model/... */
    fun catOfMime(mime: String): Cat? {
        val top = mime.substringBefore('/')
        val sub = mime.substringAfter('/', "")
        return when (top) {
            "image" -> Cat.IMAGE
            "video" -> Cat.VIDEO
            "audio" -> Cat.AUDIO
            "text" -> Cat.DOC
            "message" -> Cat.DOC
            "model" -> Cat.FILE
            "font" -> Cat.FILE
            "chemical" -> Cat.FILE
            "application" -> when {
                // apk 的 MIME 里也含 archive，必须先判，不然永远归压缩包
                sub.contains("vnd.android.package-archive") -> Cat.APP
                sub.contains("zip") || sub.contains("rar") || sub.contains("7z") || sub.contains("tar") ||
                    sub.contains("gzip") || sub.contains("x-gzip") || sub.contains("x-bzip") || sub.contains("x-xz") ||
                    sub.contains("zstd") || sub.contains("compress") || sub.contains("archive") ||
                    sub.contains("x-lzip") || sub.contains("x-lz4") || sub.contains("x-lzma") ||
                    sub.contains("x-apple-diskimage") || sub.contains("x-iso9660") -> Cat.ARCHIVE
                sub.contains("pdf") || sub.contains("msword") || sub.contains("officedocument") ||
                    sub.contains("opendocument") || sub.contains("rtf") || sub.contains("epub") ||
                    sub.contains("ms-excel") || sub.contains("ms-powerpoint") || sub.contains("vnd.wordperfect") -> Cat.DOC
                sub.contains("json") || sub.contains("xml") || sub.contains("yaml") || sub.contains("x-yaml") ||
                    sub.contains("javascript") || sub.contains("sql") || sub.contains("toml") ||
                    sub.contains("x-httpd-php") || sub.contains("graphql") || sub.contains("x-sh") ||
                    sub.contains("x-shellscript") || sub.contains("x-perl") || sub.contains("x-python") ||
                    sub.contains("x-ruby") -> Cat.DOC
                else -> Cat.FILE
            }
            else -> Cat.FILE
        }
    }

    private val SUBTYPE_ZH = mapOf(
        "pdf" to "PDF 文档", "msword" to "Word 文档", "vnd.ms-excel" to "Excel 表格",
        "vnd.ms-powerpoint" to "PowerPoint 幻灯片", "rtf" to "RTF 文档", "epub+zip" to "EPUB 电子书",
        "vnd.oasis.opendocument.text" to "ODT 文本文档", "vnd.oasis.opendocument.spreadsheet" to "ODS 表格",
        "vnd.oasis.opendocument.presentation" to "ODP 幻灯片", "json" to "JSON 数据", "xml" to "XML 文档",
        "yaml" to "YAML 配置", "x-yaml" to "YAML 配置", "toml" to "TOML 配置", "sql" to "SQL 脚本",
        "javascript" to "JavaScript 脚本", "graphql" to "GraphQL 查询", "x-httpd-php" to "PHP 脚本",
        "x-sh" to "Shell 脚本", "x-shellscript" to "Shell 脚本", "x-perl" to "Perl 脚本",
        "x-python" to "Python 脚本", "x-ruby" to "Ruby 脚本", "zip" to "ZIP 压缩包",
        "gzip" to "GZip 压缩", "x-gzip" to "GZip 压缩", "x-tar" to "TAR 归档", "x-7z-compressed" to "7Z 压缩包",
        "vnd.rar" to "RAR 压缩包", "x-rar-compressed" to "RAR 压缩包", "x-bzip2" to "BZip2 压缩",
        "x-xz" to "XZ 压缩", "zstd" to "Zstandard 压缩", "x-lzip" to "Lzip 压缩", "x-lz4" to "LZ4 压缩",
        "x-apple-diskimage" to "Apple 磁盘镜像", "x-iso9660-image" to "ISO 光盘镜像",
        "vnd.android.package-archive" to "安卓安装包", "x-msdownload" to "Windows 可执行文件",
        "x-msi" to "Windows 安装包", "x-deb" to "Debian 软件包", "x-rpm" to "RPM 软件包",
        "x-sqlite3" to "SQLite 数据库", "vnd.sqlite3" to "SQLite 数据库",
        "octet-stream" to "二进制数据", "x-font-ttf" to "TrueType 字体", "x-font-otf" to "OpenType 字体",
        "vnd.tcpdump.pcap" to "网络抓包", "x-pcapng" to "网络抓包",
        "x-ndjson" to "逐行 JSON", "x-www-form-urlencoded" to "表单数据",
        "vnd.google-earth.kml+xml" to "KML 地理标注", "vnd.google-earth.kmz" to "KMZ 地理包",
        "gpx+xml" to "GPX 轨迹", "vnd.ms-fontobject" to "EOT 字体",
        "x-mobipocket-ebook" to "Mobipocket 电子书", "vnd.comicbook+zip" to "漫画包 · CBZ",
        "vnd.comicbook-rar" to "漫画包 · CBR", "x-7z" to "7Z 压缩包",
        "wasm" to "WebAssembly 模块", "x-elf" to "ELF 可执行文件",
        "vnd.apple.mpegurl" to "M3U8 播放列表", "x-mpegurl" to "M3U 播放列表",
        "x-scpls" to "PLS 播放列表", "vnd.recordare.musicxml+xml" to "MusicXML 乐谱",
        "vnd.vectorworks" to "Vectorworks 图纸", "vnd.google-apps.document" to "Google 文档",
        "x-cdf" to "CDF 科学数据", "x-netcdf" to "NetCDF 气象数据",
        "x-matlab-data" to "MATLAB 数据", "x-hdf" to "HDF 科学数据",
        "x-msdos-program" to "DOS 程序", "x-sharedlib" to "共享库",
        "pkcs12" to "PKCS#12 证书库", "x-pkcs12" to "PKCS#12 证书库",
        "pkix-cert" to "X.509 证书", "x-x509-ca-cert" to "X.509 证书",
        "x-pem-file" to "PEM 证书/密钥", "pgp-signature" to "PGP 签名", "pgp-keys" to "PGP 公钥",
        "vnd.mozilla.xul+xml" to "XUL 界面定义", "xhtml+xml" to "XHTML 网页",
        "rss+xml" to "RSS 订阅源", "atom+xml" to "Atom 订阅源",
        "vnd.wap.wml" to "WML 无线标记", "x-www-form-urlencoded " to "表单数据",
        "vnd.openxmlformats-officedocument.wordprocessingml.document" to "Word 文档（DOCX）",
        "vnd.openxmlformats-officedocument.spreadsheetml.sheet" to "Excel 表格（XLSX）",
        "vnd.openxmlformats-officedocument.presentationml.presentation" to "PowerPoint 幻灯片（PPTX）",
    )

    private fun familyZh(top: String): String = when (top) {
        "image" -> "图片"
        "video" -> "视频"
        "audio" -> "音频"
        "text" -> "文本"
        "message" -> "邮件/消息"
        "model" -> "3D 模型"
        "font" -> "字体"
        "chemical" -> "分子结构"
        "multipart" -> "多段数据"
        else -> "文件"
    }

    /** 后缀 → 中文说明（只有前面手写表都没命中时才会到这里） */
    fun label(ext: String): String? {
        val mime = table[ext] ?: return null
        val top = mime.substringBefore('/')
        val sub = mime.substringAfter('/', "")
        SUBTYPE_ZH[mime]?.let { return it }
        SUBTYPE_ZH[sub]?.let { return it }
        val fam = familyZh(top)
        val short = sub.substringAfterLast('.').substringAfterLast('+').uppercase()
        return if (short.isBlank() || short == "OCTET-STREAM") "$fam · ${ext.uppercase()}"
        else "$fam · ${ext.uppercase()}（$short）"
    }
}
