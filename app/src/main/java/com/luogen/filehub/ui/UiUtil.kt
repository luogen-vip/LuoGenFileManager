package com.luogen.filehub.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Drawable
import android.graphics.ImageDecoder
import android.media.ThumbnailUtils
import android.os.Build
import android.util.LruCache
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.luogen.filehub.data.TypeDetect
import com.luogen.filehub.data.SplitApk
import com.luogen.filehub.model.Cat
import com.luogen.filehub.model.FileItem
import com.luogen.filehub.model.extOf
import com.luogen.filehub.model.nameNoExt
import com.luogen.filehub.model.toSizeText
import com.luogen.filehub.model.toRelativeTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 「已安装应用」的 name 是包名（如 com.tencent.mm），最后一个点后面是域名后缀，
 * 不是文件扩展名，不能显示成「扩展名 MM」或「文件 · MM」。
 */
fun isAppPackageEntry(item: FileItem): Boolean =
    // 已安装应用的 name 就是包名（com.xxx.yyy）；安装包/容器的 name 是文件名，
    // 绝不能再拿“不以 .apk 结尾”来判断，否则 .xapk/.apks/.apkm 会被误当成已安装应用，
    // 从「最新安装包」里被排除掉，图标也会走错通道。
    item.packageName.isNotEmpty() && item.name == item.packageName

/** 文件夹：目录的 File.length() 恒为 0，不能拿 0 B 当真实大小；兼容 MediaStore 目录行 */
fun isFolder(item: FileItem): Boolean =
    item.isDir || (item.size == 0L && item.path.isNotEmpty() && try { File(item.path).isDirectory } catch (_: Throwable) { false })

fun catIcon(cat: Cat): ImageVector = when (cat) {
    Cat.IMAGE -> Icons.Filled.Photo
    Cat.VIDEO -> Icons.Filled.Videocam
    Cat.AUDIO -> Icons.Filled.Audiotrack
    Cat.DOC -> Icons.Filled.Article
    Cat.APP -> Icons.Filled.Apps
    Cat.ARCHIVE -> Icons.Filled.FolderZip
    Cat.FAV -> Icons.Filled.Bookmark
    Cat.DOWNLOAD -> Icons.Filled.CloudDownload
    Cat.TRASH -> Icons.Filled.DeleteOutline
    Cat.VAULT -> Icons.Filled.Shield
    Cat.CLEAN -> Icons.Filled.CleaningServices
    Cat.FILE -> Icons.Filled.FolderOpen
}

fun catColor(cat: Cat): Color = when (cat) {
    Cat.IMAGE -> Color(0xFF2563EB)
    Cat.VIDEO -> Color(0xFFDB2777)
    Cat.AUDIO -> Color(0xFF7C3AED)
    Cat.DOC -> Color(0xFF0E9F6E)
    Cat.APP -> Color(0xFFEA580C)
    Cat.ARCHIVE -> Color(0xFFB45309)
    Cat.FAV -> Color(0xFFD97706)
    Cat.DOWNLOAD -> Color(0xFF0284C7)
    Cat.TRASH -> Color(0xFFDC2626)
    Cat.VAULT -> Color(0xFF0F766E)
    Cat.CLEAN -> Color(0xFF475569)
    Cat.FILE -> Color(0xFF2563EB)
}

fun itemCat(item: FileItem): Cat {
    if (item.isDir) return Cat.FILE
    // .cache/.dat/.bin/.tmp 这类后缀本身没有稳定类型；先看文件头再按名称，
    // 否则 .thumbnails 里的 PNG 缩略图会被 MIME 表误判成“分子结构/普通文件”。
    if (item.ext in com.luogen.filehub.data.TypeDetect.CONTENT_PROBE_EXT && item.path.isNotEmpty()) {
        try {
            val f = java.io.File(item.path)
            if (f.isFile) return com.luogen.filehub.data.TypeDetect.catOfFile(f, item.mime)
        } catch (_: Throwable) {}
    }
    // 已安装应用（有包名）或 apk 文件都算“应用”
    if (item.packageName.isNotEmpty() || item.ext == "apk") return Cat.APP
    if (item.ext.isEmpty() && item.path.isNotEmpty()) {
        try {
            val f = java.io.File(item.path)
            if (f.isFile) return com.luogen.filehub.data.TypeDetect.catOfFile(f, item.mime)
        } catch (_: Throwable) {}
    }
    // vivo .itz：zip 外壳才是主题/字体包（没字体也是主题包），IMPM 音轨不是 zip，仍按音频
    if (item.ext == "itz" && item.path.isNotEmpty()) {
        try {
            val f = java.io.File(item.path)
            if (f.isFile) return if (com.luogen.filehub.data.FontPack.looksLikeZip(f)) Cat.DOC else Cat.AUDIO
        } catch (_: Throwable) {}
    }
    val byName = TypeDetect.catOf(item.name, item.mime)
    // 后缀被改掉、但文件头是 sfnt：列表也直接显示字体，而不是“文件”
    if (byName == Cat.FILE && item.path.isNotEmpty() && item.ext !in com.luogen.filehub.data.FontPack.PACK_EXT) {
        try {
            if (com.luogen.filehub.data.FontMeta.isSfnt(java.io.File(item.path))) return Cat.DOC
        } catch (_: Throwable) {}
    }
    return byName
}

fun itemIcon(item: FileItem): ImageVector {
    if (item.isDir) return Icons.Filled.FolderOpen
    return when (itemCat(item)) {
        Cat.IMAGE -> Icons.Filled.Photo
        Cat.VIDEO -> Icons.Filled.Videocam
        Cat.AUDIO -> Icons.Filled.Audiotrack
        Cat.DOC -> {
            // 字体文件以前只在 fileIcon 里有 T 图标，docIcon 里漏了，所以 .ttf 全被画成绿色文章图标；
            // 这里同时补字体分支，并用 fileIcon 兜底，避免“同一格式在不同分类里图标不一样”。
            val doc = docIcon(item.ext)
            if (doc != Icons.Filled.Article) doc
            else fileIcon(item.ext).takeIf { it != Icons.Filled.InsertDriveFile } ?: doc
        }
        Cat.ARCHIVE -> {
            val inner = item.ext.substringBeforeLast('.')
            if (item.ext in setOf("iso", "esd", "wim", "img", "dmg", "vhd", "vhdx", "vmdk", "qcow2") ||
                inner in setOf("iso", "esd", "wim", "img", "dmg", "vhd", "vhdx", "vmdk", "qcow2")
            ) Icons.Filled.Album else Icons.Filled.FolderZip
        }
        Cat.APP -> Icons.Filled.Apps
        else -> fileIcon(item.ext)
    }
}

/**
 * 证书/密钥库专属图标，列表、下载、搜索、压缩包、保险箱和选择器都共用这一处。
 * 形状比默认绿色文档图标更直观：密钥库用钥匙，证书用带对勾的盾牌。
 */
private val KEYSTORE_ICON_EXT = setOf(
    "p12", "pfx", "jks", "jceks", "keystore", "truststore", "bks", "ubr", "bcfks",
    "p8", "pvk", "snk", "keychain", "kdb", "opvault", "psafe3"
)

private val CERT_ICON_EXT = setOf(
    "cer", "crt", "pem", "der", "p7b", "p7c", "csr", "crl", "spc", "asc", "sig"
)

fun certKeyIconFor(name: String): ImageVector? {
    val ext = name.substringAfterLast('.', "").lowercase()
    return when (ext) {
        in KEYSTORE_ICON_EXT -> Icons.Filled.VpnKey
        in CERT_ICON_EXT -> Icons.Filled.VerifiedUser
        else -> null
    }
}

/** “我的文件”里各种叫得上名的格式也给个直观图标，不再一律灰色方块 */
private fun fileIcon(ext: String): ImageVector = when (ext.lowercase()) {
    "exe", "com", "scr", "bat", "cmd", "ps1", "psm1", "vbs", "vbe", "wsf", "msi", "msix", "msixbundle",
    "appx", "appxbundle", "appinstaller" -> Icons.Filled.Terminal
    "dll", "sys", "drv", "ocx", "cpl" -> Icons.Filled.Memory
    "reg", "inf" -> Icons.Filled.Settings
    "iso", "esd", "wim", "img", "dmg", "toast", "vhd", "vhdx", "vmdk", "qcow2", "ova", "ovf",
    "nrg", "mdf", "mds", "cue", "vcd", "bwi", "ccd" -> Icons.Filled.Album
    "deb", "rpm", "appimage", "flatpak", "snap", "ipa", "apkg" -> Icons.Filled.Apps
    "ttf", "otf", "woff", "woff2", "ttc", "otc", "fon", "pfb", "pfm", "bdf", "pcf",
    "hwt", "mtz", "itz", "theme", "hwt2", "ztheme" -> Icons.Filled.TextFields
    "psd", "psb", "ai", "indd", "sketch", "fig", "xd", "cdr", "eps", "kra", "clip", "sai",
    "afdesign", "afphoto", "afpub", "blend", "stl", "obj", "fbx", "3ds", "dae", "glb", "gltf",
    "dwg", "dxf", "step", "stp", "iges", "igs", "skp", "max", "c4d", "ma", "mb" -> Icons.Filled.Brush
    "cer", "crt", "pem", "der", "csr", "asc", "sig" -> Icons.Filled.VerifiedUser
    "p12", "pfx", "jks", "jceks", "bks", "ubr", "bcfks", "keystore", "truststore", "pvk", "snk", "spc", "p8" -> Icons.Filled.VpnKey
    "gba", "gbc", "gb", "nds", "3ds", "cia", "nsp", "xci", "wad", "wbfs", "cso", "pbp",
    "vpk", "xex", "god", "rpx", "wud", "wux", "rvz", "gcm", "nes", "snes", "smc", "sfc",
    "n64", "z64", "v64", "md", "gen", "sms", "gg", "pce", "sgx", "32x", "a26", "a52", "a78",
    "j64", "jag", "col", "int", "vec", "d64", "t64", "crt", "d81", "adf", "ipf", "st", "stx", "msa" -> Icons.Filled.SportsEsports
    "onnx", "pt", "pth", "ckpt", "safetensors", "tflite", "mlmodel", "gguf", "ggml", "keras",
    "joblib", "pkl", "pickle", "npy", "npz", "hprof", "dmp", "minidump", "heap" -> Icons.Filled.Memory
    "aep", "aepx", "prproj", "mogrt", "veg", "vf", "drp", "fcpxml", "fcpxmld", "imovieproj",
    "wlmp", "camproj", "vpj", "tvpp", "mlt", "kdenlive", "osp" -> Icons.Filled.Movie
    "aup", "sesx", "sf2", "sfz", "dls", "gig", "rx2", "rex", "wproj", "sfk" -> Icons.Filled.Audiotrack
    "shp", "shx", "sbn", "sbx", "prj", "cpg", "qgs", "qgz", "mxd", "aprx", "lyr", "lyrx",
    "mbtiles", "pmtiles", "osm", "pbf" -> Icons.Filled.Place
    "pyc", "pyo", "pyd", "class", "dex", "odex", "vdex", "art", "wasm", "wat", "so", "dylib", "lib", "a" -> Icons.Filled.Terminal
    "pcap", "pcapng", "cap", "saz", "kdb", "opvault", "keychain", "psafe3", "sxf",
    "e01", "aff", "aff4", "dd", "p7s", "p7m" -> Icons.Filled.Security
    "sqlite", "sqlite3", "db", "db3", "mdb", "accdb", "dbf", "parquet", "avro", "orc",
    "feather", "arrow", "hdf5", "h5", "nc", "mat", "sav", "dta", "sas7bdat", "xpt", "rdata", "rds" -> Icons.Filled.Storage
    "apk", "xapk", "apks", "aab", "ap", "ipa", "pkg", "mpkg", "flatpakref", "flatpakrepo", "run", "appimage" -> Icons.Filled.Apps
    "lnk", "url", "webloc" -> Icons.Filled.Link
    "msu", "msp", "msc", "msi", "msix", "appx", "diagcab", "job", "scf", "ps1", "psm1", "bat", "cmd", "exe", "com", "scr", "vbs", "vbe", "wsf" -> Icons.Filled.Terminal
    "so", "ko", "o", "a", "la", "lib", "exp", "ilk", "dll", "sys", "drv", "ocx", "cpl", "dex" -> Icons.Filled.Memory
    "vdi", "vbox", "vmx", "vag", "vhd", "vhdx", "vmdk", "qcow2", "ova", "ovf" -> Icons.Filled.Album
    "gba", "gb", "gbc", "nds", "3ds", "nes", "sfc", "smc", "z64", "n64", "cso", "chd", "pbp" -> Icons.Filled.Album
    "pak", "vpk", "unity3d", "uasset", "umap", "assets", "ress", "bundle", "psarc", "sav", "save", "slot", "state" -> Icons.Filled.FolderZip
    "aep", "prproj", "drp", "veg", "fcpxml", "aup", "flp", "als", "cpr", "logicx", "band" -> Icons.Filled.Movie
    "mobileprovision", "provisioningprofile", "mobileconfig", "ipsw", "car" -> Icons.Filled.Security
    "azw", "azw3", "azw4", "prc", "tcr", "fb2", "lit", "epub", "mobi", "cbz", "cbr", "cb7", "kepub" -> Icons.Filled.MenuBook
    "ttf", "otf", "woff", "woff2", "ttc", "otc", "fon", "pfb", "pfm", "bdf", "pcf",
    "hwt", "mtz", "itz", "theme", "hwt2", "ztheme" -> Icons.Filled.TextFields
    "psd", "psb", "ai", "indd", "sketch", "fig", "xd", "cdr", "eps", "kra", "clip", "sai", "afdesign", "afphoto", "afpub" -> Icons.Filled.Brush
    "stl", "obj", "fbx", "3ds", "dae", "glb", "gltf", "dwg", "dxf", "step", "stp", "iges", "igs", "skp", "max", "c4d", "ma", "mb", "blend" -> Icons.Filled.Brush
    "cer", "crt", "pem", "der", "csr", "asc", "sig" -> Icons.Filled.VerifiedUser
    "p12", "pfx", "jks", "jceks", "bks", "ubr", "bcfks", "keystore", "truststore", "pvk", "snk", "spc", "p8" -> Icons.Filled.VpnKey
    "gba", "gbc", "gb", "nds", "3ds", "cia", "nsp", "xci", "wad", "wbfs", "cso", "pbp",
    "vpk", "xex", "god", "rpx", "wud", "wux", "rvz", "gcm", "nes", "snes", "smc", "sfc",
    "n64", "z64", "v64", "md", "gen", "sms", "gg", "pce", "sgx", "32x", "a26", "a52", "a78",
    "j64", "jag", "col", "int", "vec", "d64", "t64", "crt", "d81", "adf", "ipf", "st", "stx", "msa" -> Icons.Filled.SportsEsports
    "onnx", "pt", "pth", "ckpt", "safetensors", "tflite", "mlmodel", "gguf", "ggml", "keras",
    "joblib", "pkl", "pickle", "npy", "npz", "hprof", "dmp", "minidump", "heap" -> Icons.Filled.Memory
    "aep", "aepx", "prproj", "mogrt", "veg", "vf", "drp", "fcpxml", "fcpxmld", "imovieproj",
    "wlmp", "camproj", "vpj", "tvpp", "mlt", "kdenlive", "osp" -> Icons.Filled.Movie
    "aup", "sesx", "sf2", "sfz", "dls", "gig", "rx2", "rex", "wproj", "sfk" -> Icons.Filled.Audiotrack
    "shp", "shx", "sbn", "sbx", "prj", "cpg", "qgs", "qgz", "mxd", "aprx", "lyr", "lyrx",
    "mbtiles", "pmtiles", "osm", "pbf" -> Icons.Filled.Place
    "pyc", "pyo", "pyd", "class", "dex", "odex", "vdex", "art", "wasm", "wat", "so", "dylib", "lib", "a" -> Icons.Filled.Terminal
    "pcap", "pcapng", "cap", "saz", "kdb", "opvault", "keychain", "psafe3", "sxf",
    "e01", "aff", "aff4", "dd", "p7s", "p7m" -> Icons.Filled.Security
    "sqlite", "sqlite3", "db", "db3", "mdb", "accdb", "dbf", "parquet", "avro", "orc",
    "feather", "arrow", "hdf5", "h5", "nc", "mat", "sav", "dta", "sas7bdat", "xpt", "rdata", "rds" -> Icons.Filled.Storage
    "kml", "kmz", "gpx", "fit", "tcx" -> Icons.Filled.Place
    "3mf", "amf", "ply", "gcode", "nc", "stl" -> Icons.Filled.Print
    "ktx", "ktx2", "basis", "dds", "thm", "exr", "hdr" -> Icons.Filled.Photo
    "mht", "mhtml", "webarchive" -> Icons.Filled.Language
    "rss", "atom", "opml", "xbel" -> Icons.Filled.RssFeed
    "kdbx", "wallet", "1pif" -> Icons.Filled.Security
    "pst", "ost", "olm", "eml", "msg", "mbox" -> Icons.Filled.Email
    "lz4", "zst", "br", "zstd" -> Icons.Filled.FolderZip
    "rt", "sbv", "vtt", "ass", "ssa", "srt" -> Icons.Filled.TextSnippet
    else -> Icons.Filled.InsertDriveFile
}

/** 文档按具体格式给小图标，一眼能看出 PDF / 表格 / 幻灯片 / 代码 / 文本 */
fun docIcon(ext: String): ImageVector = when (ext.lowercase()) {
    // 证书/密钥库在“文档”分类里也要一眼看出，不能被统一的文章图标盖掉
    "p12", "pfx", "jks", "jceks", "keystore", "truststore", "bks", "ubr", "bcfks",
    "p8", "pvk", "snk", "keychain", "kdb", "opvault", "psafe3" -> Icons.Filled.VpnKey
    "cer", "crt", "pem", "der", "p7b", "p7c", "csr", "crl", "spc", "asc", "sig" -> Icons.Filled.VerifiedUser
    "pdf" -> Icons.Filled.PictureAsPdf
    "doc", "docx", "odt", "rtf", "pages", "dot", "dotx", "dotm", "docm", "wpd", "sxw" -> Icons.Filled.Description
    "xls", "xlsx", "xlsm", "xlsb", "csv", "tsv", "ods", "numbers", "xlt", "xltx", "xltm", "sxc", "odc" -> Icons.Filled.TableChart
    "ppt", "pptx", "odp", "key", "pot", "potx", "potm", "pps", "ppsx", "pptm", "sxi" -> Icons.Filled.Slideshow
    "jsonl", "ndjson", "qml", "ui" -> Icons.Filled.Code
    "txt", "md", "markdown", "log", "readme", "srt", "vtt", "lrc" -> Icons.Filled.TextSnippet
    "html", "htm", "xml", "json", "yaml", "yml", "toml", "ini", "conf", "cfg" -> Icons.Filled.Code
    "epub", "mobi", "azw", "azw3", "fb2", "cbz", "cbr", "cb7", "djvu", "lit" -> Icons.Filled.MenuBook
    "hwp", "hwpx", "wps", "ofd", "xps", "oxps", "one", "onetoc2", "docxf" -> Icons.Filled.Description
    "hwt", "mtz", "itz", "theme", "hwt2", "ztheme" -> Icons.Filled.TextFields
    "ttf", "otf", "ttc", "otc", "woff", "woff2", "eot", "fon", "fnt", "dfont",
    "pfb", "pfm", "pfa", "bdf", "pcf" -> Icons.Filled.TextFields
    "tex", "ltx", "bib", "typ", "cls", "sty", "d.ts", "min.js", "min.css", "user.js", "user.css", "schema.json" -> Icons.Filled.Code
    "java", "kt", "kts", "py", "js", "ts", "css", "sh", "bat", "c", "cpp", "h", "go", "rs", "php", "sql" -> Icons.Filled.Terminal
    else -> Icons.Filled.Article
}

object Thumbs {
    // 按“字节”计量的缓存：以前默认每条算 1 个，能塞进几万张大图，翻十几张照片就开始 GC 卡顿
    private val cache = object : LruCache<String, ImageBitmap>(
        (Runtime.getRuntime().maxMemory() / 8 / 1024).toInt()
    ) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            (value.width * value.height * 4L / 1024L).toInt().coerceAtLeast(1)
    }
    private val failed: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    // 同时只解 4 张：以前一次滑一屏几十张一起解，CPU 被吃满，整页点半天没反应
    private val gate = kotlinx.coroutines.sync.Semaphore(4)

    fun peek(key: String): ImageBitmap? = cache.get(key)

    /** 原图缓存 key 带指纹，外部查缓存也得用同一套拼法，否则永远查不到 */
    fun peekFull(path: String): ImageBitmap? {
        val stamp = try { val f = File(path); "|${f.length()}|${f.lastModified()}" } catch (_: Throwable) { "" }
        return cache.get("full|$path$stamp")
    }

    /** 让某个 key 的“失败”记录失效，下次还能再试一次 */
    fun forget(key: String) {
        try { failed.remove(key) } catch (_: Throwable) {}
    }

    /** 某个文件换内容了（比如重新上传封面）：把它所有尺寸/时间戳的缓存都清掉 */
    fun forgetPath(path: String) {
        try {
            val snap = cache.snapshot()
            for (k in snap.keys) if (k.contains(path)) cache.remove(k)
        } catch (_: Throwable) {}
        try { for (k in failed.toList()) if (k.contains(path)) failed.remove(k) } catch (_: Throwable) {}
    }

    /** 内存紧的时候把缩略图全丢掉，比被系统直接杀掉好 */
    fun dropAll() {
        try { cache.evictAll() } catch (_: Throwable) {}
        try { failed.clear() } catch (_: Throwable) {}
    }

    /**
     * 原图模式：按原始像素 1:1 解码，且不强制 sRGB（只有真解成 16 位才降级，否则保留原色彩空间）。
     * 只给“放大看细节 / 用户主动点原图”用，普通浏览还是用采样版本，免得吃内存。
     */
    suspend fun loadFull(ctx: Context, path: String): ImageBitmap? {
        // 原图也带指纹：文件被覆盖/改名再进来时不能还显示上一张
        val stamp = try { val f = File(path); "|${f.length()}|${f.lastModified()}" } catch (_: Throwable) { "" }
        val key = "full|$path$stamp"
        cache.get(key)?.let { return it }
        return withContext(Dispatchers.IO) {
            gate.acquire()
            // 罗根图片容器不是真图片：先解出里面的原图，放大/原图才不会空白
            var real = path
            try {
                val lf = File(path)
                if (com.luogen.filehub.data.Lgx.isLgx(lf)) {
                    com.luogen.filehub.data.Lgx.extract(ctx, lf)?.let { real = it.absolutePath }
                }
            } catch (_: Throwable) {}
            var bmp: Bitmap? = try {
                decodeAny(real, 0, keepColor = true)
            } catch (o: OutOfMemoryError) {
                // 超大图万一还是分配失败：先扔掉全部缓存，再退成 1280 边长的高清版，
                // 保证“看原图”永远有东西可看，不会把整个进程带走
                dropAll()
                null
            } catch (_: Throwable) {
                null
            } finally {
                gate.release()
            }
            if (bmp == null) {
                bmp = try {
                    decodeAny(real, 1280, keepColor = true)
                } catch (o: OutOfMemoryError) {
                    dropAll()
                    null
                } catch (_: Throwable) {
                    null
                }
            }
            bmp?.let {
                val ib = it.asImageBitmap()
                try { cache.put(key, ib) } catch (_: Throwable) {}
                ib
            }
        }
    }

    suspend fun load(ctx: Context, path: String, isVideo: Boolean, req: Int = 320): ImageBitmap? {
        // key 带上修改时间和大小：同名同路径但内容被重写（比如重新上传封面）时不能吃旧缓存
        val stamp = try { val f = File(path); "|${f.lastModified()}|${f.length()}" } catch (_: Throwable) { "" }
        val key = "$req|$path$stamp"
        cache.get(key)?.let { return it }
        if (failed.contains(key)) return null
        return withContext(Dispatchers.IO) {
            gate.acquire()
            // 罗根容器本身不是图片/视频：先解出里面的真实文件，封面才有得显示
            var real = path
            try {
                val lf = File(path)
                if (com.luogen.filehub.data.Lgx.isLgx(lf) && lf.length() <= 150L * 1024 * 1024) {
                    com.luogen.filehub.data.Lgx.extract(ctx, lf)?.let { real = it.absolutePath }
                }
            } catch (_: Throwable) {}
            val bmp = try {
                if (isVideo) videoThumb(real, req) else imageThumb(ctx, real, req)
            } catch (_: Throwable) {
                null
            } finally {
                gate.release()
            }
            if (bmp == null) failed.add(key)
            bmp?.let {
                val ib = it.asImageBitmap()
                cache.put(key, ib)
                ib
            }
        }
    }

    private fun videoThumb(path: String, req: Int): Bitmap? {
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                ThumbnailUtils.createVideoThumbnail(File(path), Size(req, req), null)
            } else {
                @Suppress("DEPRECATION")
                ThumbnailUtils.createVideoThumbnail(path, android.provider.MediaStore.Images.Thumbnails.MINI_KIND)
            }
        } catch (_: Throwable) {
            try {
                val mmr = android.media.MediaMetadataRetriever()
                mmr.setDataSource(path)
                val f = mmr.getFrameAtTime(0)
                mmr.release()
                f
            } catch (_: Throwable) {
                null
            }
        }
    }

    private fun imageThumb(ctx: Context, path: String, req: Int): Bitmap? {
        decodeAny(path, req)?.let { return it }
        return null
    }

    /**
     * 统一解码入口。
     *
     * 有些 PNG 带 16 位/广色域（Display P3、iCCP 描述文件），ImageDecoder 会原样
     * 解成 RGBA_F16 位图；这种位图在部分 GPU + Compose 下画出来是全黑或者花屏，
     * 系统图库因为是自己直接喂给 ImageView 才正常。
     * 所以这里统一强制解成 sRGB + ARGB_8888，解不出来再退回 BitmapFactory。
     */
    /**
     * 8000×8000 这种图的真实坑：以前按「短边 / 目标尺寸」取整数采样，
     * 8000/4096 = 1，等于原尺寸解码 —— 一张图就是 256MB 位图，Compose 还要把它当纹理传给 GPU，
     * 超过 GPU 单张纹理上限（常见 4096）会直接把进程干掉，连 Java 异常都抓不到。
     * 所以这里统一按「总像素 + 单边长度」两个上限算 2 的幂采样，保证解出来的图既不会撑爆内存，
     * 也不会超过 GPU 纹理上限；系统相册能看是因为它按屏幕尺寸分块采样，根本不会整张解出来。
     */
    private fun bestSample(w: Int, h: Int): Int {
        if (w <= 0 || h <= 0) return 1
        var s = 1
        // 上限：800 万像素（ARGB 约 32MB）、单边 4096（GPU 纹理上限）
        while (s < 64) {
            val sw = w / s
            val sh = h / s
            if (sw <= 0 || sh <= 0) break
            val px = sw.toLong() * sh.toLong()
            if (px <= 8_000_000L && maxOf(sw, sh) <= 4096) break
            s *= 2
        }
        return s
    }

    fun decodeAny(path: String, req: Int, keepColor: Boolean = false): Bitmap? {
        val f = File(path)
        if (!f.exists() || f.length() == 0L) return null
        var bmp: Bitmap? = null
        if (Build.VERSION.SDK_INT >= 28) {
            try {
                val src = ImageDecoder.createSource(f)
                bmp = ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                    val w = info.size.width
                    val h = info.size.height
                    // 普通缩略图按调用方要的尺寸；原图模式（req<=0）走上面的安全上限
                    val sample = if (req <= 0) bestSample(w, h) else maxOf(bestSample(w, h), (maxOf(w, h) + req - 1) / req)
                    decoder.setTargetSampleSize(sample)
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    if (!keepColor) {
                        try {
                            decoder.setTargetColorSpace(android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB))
                        } catch (_: Throwable) {
                        }
                    }
                }
            } catch (o: OutOfMemoryError) {
                // 解到一半内存不够：先把缩略图缓存全丢掉，再让上层退回收缩图显示，绝不带着半张图继续渲染
                dropAll()
                bmp = null
            } catch (_: Throwable) {
                bmp = null
            }
        }
        if (bmp == null) {
            bmp = try {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, opts)
                val sample = if (req <= 0) bestSample(opts.outWidth, opts.outHeight)
                else maxOf(bestSample(opts.outWidth, opts.outHeight), (maxOf(opts.outWidth, opts.outHeight) + req - 1) / req)
                BitmapFactory.decodeFile(path, BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                })
            } catch (o: OutOfMemoryError) {
                dropAll()
                null
            } catch (_: Throwable) {
                null
            }
        }
        // 系统 BitmapFactory 不认识的老格式（QOI/TGA/PNM/PCX/DDS…）和 GEM .img 再兜一层；
        // 只在这些后缀上尝试，普通 JPEG/PNG 解码失败不在这里耗内存。
        if (bmp == null) {
            val name = f.name
            val ext = name.substringAfterLast('.', "").lowercase()
            if (ext == "img" || com.luogen.filehub.data.ImageDecodeExtra.supports(name)) {
                bmp = try { com.luogen.filehub.data.ImageDecodeExtra.decode(f) } catch (_: Throwable) { null }
            }
        }
        return normalize(bmp)
    }

    /** 16 位/广色域位图转成普通 ARGB_8888，避免画成黑屏 */
    private fun normalize(src: Bitmap?): Bitmap? {
        if (src == null) return null
        val bad = android.os.Build.VERSION.SDK_INT >= 26 && src.config == Bitmap.Config.RGBA_F16
        if (!bad) return src
        return try {
            val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
            android.graphics.Canvas(out).apply {
                drawBitmap(src, 0f, 0f, android.graphics.Paint().apply { isFilterBitmap = true })
            }
            out
        } catch (_: Throwable) {
            src
        }
    }
}

object AppIcons {
    fun peek(item: FileItem, size: Int = 128): ImageBitmap? =
        cache.get((item.packageName.ifEmpty { item.path }) + "@" + size)

    private val cache = object : LruCache<String, ImageBitmap>(
        (Runtime.getRuntime().maxMemory() / 16 / 1024).toInt()
    ) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            (value.width * value.height * 4L / 1024L).toInt().coerceAtLeast(1)
    }

    suspend fun load(ctx: Context, item: FileItem, size: Int = 128): ImageBitmap? {
        val key = (item.packageName.ifEmpty { item.path }) + "@" + size
        cache.get(key)?.let { return it }
        return withContext(Dispatchers.IO) {
            val d: Drawable? = try {
                val ext = item.ext
                val apkPath = when {
                    ext == "apk" -> item.path.takeIf { java.io.File(it).exists() }
                    ext in SplitApk.CONTAINER_EXT ->
                        SplitApk.baseApkForMeta(ctx, java.io.File(item.path))?.absolutePath
                    else -> null
                }
                if (apkPath != null) {
                    val info = ctx.packageManager.getPackageArchiveInfo(apkPath, 0)
                    val ai = info?.applicationInfo
                    if (ai != null) {
                        ai.sourceDir = apkPath
                        ai.publicSourceDir = apkPath
                        ai.loadIcon(ctx.packageManager)
                    } else null
                } else if (ext !in SplitApk.CONTAINER_EXT) {
                    ctx.packageManager.getApplicationIcon(item.packageName)
                } else null
            } catch (_: Throwable) {
                null
            }
            d?.toBitmap(size, size)?.let {
                val ib = it.asImageBitmap()
                cache.put(key, ib)
                ib
            }
        }
    }
}

@Composable
fun ThumbBox(
    modifier: Modifier,
    item: FileItem,
    corner: Int = 10,
    contentScale: androidx.compose.ui.layout.ContentScale = androidx.compose.ui.layout.ContentScale.Crop
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val cat = itemCat(item)
    val coverTick = if (cat == Cat.AUDIO) com.luogen.filehub.data.AudioHub.coverTick else 0
    var bmp by remember(item.path, coverTick) {
        mutableStateOf(if (cat == Cat.APP) AppIcons.peek(item) else Thumbs.peek("320|${item.path}|${item.modified}|${item.size}"))
    }
    LaunchedEffect(item.path, coverTick) {
        if (bmp == null) {
            bmp = when (cat) {
                Cat.APP -> AppIcons.load(ctx, item)
                Cat.AUDIO -> withContext(Dispatchers.IO) { audioCoverOf(ctx, item.path)?.asImageBitmap() }
                else -> Thumbs.load(ctx, item.path, cat == Cat.VIDEO)
            }
        }
    }
    Box(
        modifier
            .clip(RoundedCornerShape(corner.dp))
            .background(SurfaceDark2),
        contentAlignment = Alignment.Center
    ) {
        val b = bmp
        if (b != null) {
            Image(bitmap = b, contentDescription = item.name, modifier = Modifier.fillMaxSize(), contentScale = contentScale)
        } else {
            Icon(
                itemIcon(item),
                contentDescription = null,
                tint = TextDim,
                modifier = Modifier.size(26.dp)
            )
        }
    }
}

/**
 * 当前列表里“最新”那一条的 key。
 * 只算有真实修改时间的东西：文件夹（length 恒为 0、时间是目录 mtime）和已安装应用（没有文件时间）都不参与。
 */
fun newestKeyOf(items: List<FileItem>): String? =
    items.asSequence()
        .filter { it.modified > 0 && !it.isDir && !isAppPackageEntry(it) }
        .maxByOrNull { it.modified }?.key

/** 最新标记的文案：按分类换成更直白的说法，一眼就知道是什么意思。 */
fun newestBadgeOf(cat: Cat?): String = when (cat) {
    Cat.DOWNLOAD -> "最新下载"
    Cat.APP -> "最新安装包"
    Cat.ARCHIVE -> "最新压缩包"
    Cat.DOC -> "最新文档"
    Cat.AUDIO -> "最新音频"
    Cat.VIDEO -> "最新视频"
    Cat.IMAGE -> "最新图片"
    else -> "最新"
}

/** 列表里的“最新”小标签。 */
@Composable
fun NewestPill(text: String) {
    Box(
        Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(BrandBlue.copy(alpha = 0.18f))
            .padding(horizontal = 6.dp, vertical = 1.5.dp)
    ) {
        Text(text, color = BrandBlue, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** 列表里标记“这一首就是当前在放的那首” */
@Composable
fun PlayingPill(text: String, active: Boolean) {
    Row(
        Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(BrandBlue.copy(alpha = if (active) 0.16f else 0.10f))
            .padding(horizontal = 5.dp, vertical = 1.5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            if (active) Icons.Filled.GraphicEq else Icons.Filled.Pause,
            null, tint = BrandBlue, modifier = Modifier.size(11.dp)
        )
        Spacer(Modifier.width(3.dp))
        Text(text, color = BrandBlue, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FileRow(
    item: FileItem,
    selected: Boolean,
    selectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    badge: String? = null,
    /** 音频列表用：1=正在播放 2=暂停在这一首 0=无关 */
    audioState: Int = 0,
    trailing: @Composable (() -> Unit)? = null
) {
    FastLongPress {
    Row(
        Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(start = 14.dp, end = 8.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (selectionMode) {
            androidx.compose.material3.Checkbox(checked = selected, onCheckedChange = { onClick() })
            Spacer(Modifier.width(6.dp))
        }
        Box(
            Modifier.size(44.dp),
            contentAlignment = Alignment.Center
        ) {
            if (itemCat(item) in listOf(Cat.IMAGE, Cat.VIDEO, Cat.APP, Cat.AUDIO)) {
                ThumbBox(Modifier.size(44.dp), item)
            } else {
                Box(
                    Modifier
                        .size(44.dp)
                        .background(catColor(itemCat(item)).copy(alpha = 0.14f), RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(itemIcon(item), null, tint = catColor(itemCat(item)), modifier = Modifier.size(24.dp))
                }
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    item.label.ifEmpty { item.name },
                    color = if (audioState > 0) BrandBlue else MaterialTheme.colorScheme.onBackground,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                // 歌曲正在播/暂停在这首时，只显示播放状态，不再挤“最新”标签，歌名也不会被压成一个省略号
                if (audioState > 0) {
                    Spacer(Modifier.width(6.dp))
                    PlayingPill(if (audioState == 1) "正在播放" else "已暂停", audioState == 1)
                } else if (!badge.isNullOrBlank()) {
                    Spacer(Modifier.width(6.dp))
                    NewestPill(badge)
                }
            }
            Spacer(Modifier.height(3.dp))
            SubtitleLine(item)
        }
        if (trailing != null) trailing()
    }
    }
}


/**
 * 列表副标题：大小 / 版本 / 类型 / 时间。
 *
 * 不再交给 Text 的 ellipsis 去猜——那样会在“版本 2.…”就断掉，明明后面还空着一截。
 * 这里先用 TextMeasurer 按真实字号量宽度：一段一段往里塞，塞不下时再把这一段
 * 一个字一个字地退，退到刚好放下再补“…”；版本号只有在真的一个数字都放不下时才截。
 */
@Composable
fun SubtitleLine(item: FileItem) {
    val folder = isFolder(item)
    val pkgEntry = isAppPackageEntry(item)
    val isPkg = item.ext in setOf("apk", "xapk", "apks", "apkm")
    val ver = item.versionName.trim()
    val time = if (item.modified > 0) item.modified.toRelativeTime() else ""

    // 版本前面那一段：文件夹 / 文件大小（已安装应用不再重复写“已安装应用”，
    // 顶上的分类标签已经说明白了，这几个字反而把版本号挤没了）
    val lead = when {
        pkgEntry -> ""
        folder -> "文件夹"
        else -> item.size.toSizeText()
    }
    // 版本后面那一段：系统/第三方标记，或时间（安装包不再跟一长串类型名，
    // 后缀已经说明是安装包，挤出来只会变成“A…”这种看不懂的半截）
    val tailParts = ArrayList<String>(2)
    if (pkgEntry) {
        // 「第三方应用 / 系统应用」缩成「第三方 / 系统」：一行里省下两个字，够把版本号完整排下
        if (item.extra.isNotEmpty()) {
            tailParts.add(
                when (item.extra) {
                    "第三方应用" -> "第三方"
                    "系统应用" -> "系统"
                    else -> item.extra
                }
            )
        }
    } else {
        // 安装包不再跟一长串类型名（后缀本身就说明是安装包），其它文件照常显示类型
        if (!isPkg && !folder && item.ext.isNotEmpty()) {
            tailParts.add(com.luogen.filehub.data.TypeDetect.labelOf(item.name, item.mime, java.io.File(item.path)))
        }
        if (time.isNotEmpty()) tailParts.add(time)
    }

    val showVer = ver.isNotEmpty() && (pkgEntry || isPkg)
    // 每段带一个“放不下能不能只显示半截”的标记：只有版本号值得半截显示（并补“…”），
    // 大小/类型/时间放不下就整段不显示——不能在版本号后面留一个孤零零的“·…”让人以为版本被截了
    val segs = ArrayList<Pair<String, Boolean>>(4)
    if (lead.isNotEmpty()) segs.add(lead to false)
    if (showVer) segs.add("版本 $ver" to true)
    for (t in tailParts) segs.add(t to false)

    val style = TextStyle(fontSize = 12.sp, color = TextDim)
    BoxWithConstraints {
        val measurer = rememberTextMeasurer(cacheSize = 128)
        val maxPx = constraints.maxWidth
        val shown = remember(segs, maxPx) { fitSubtitle(measurer, style, segs, maxPx) }
        Text(shown, style = style, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip)
    }
}

/** 量一段文字排成一行要占多少像素。 */
private fun textWidthPx(m: TextMeasurer, st: TextStyle, s: String): Int =
    m.measure(AnnotatedString(s), st, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip).size.width

/**
 * 把几段文字按优先级塞进一行：
 * 整段放得下就整段放；放不下时——
 * · 这一段允许半截显示（只有版本号）→ 从尾部一个字一个字退，退到刚好放下再补“…”；
 * · 这一段不允许半截显示（大小/类型/时间）→ 整段丢掉，直接结束，不留“·…”这种尾巴。
 * 这样“版本 2.17.80”显示完就是结束了，后面不会再跟点。
 */
private fun fitSubtitle(
    m: TextMeasurer,
    st: TextStyle,
    segs: List<Pair<String, Boolean>>,
    maxPx: Int
): String {
    if (maxPx <= 0) return ""
    val parts = segs.filter { it.first.isNotEmpty() }
    if (parts.isEmpty()) return ""
    var head = ""
    for ((seg, mayPartial) in parts) {
        val cand = if (head.isEmpty()) seg else "$head · $seg"
        if (textWidthPx(m, st, cand) <= maxPx) {
            head = cand
            continue
        }
        if (!mayPartial) return head
        val sep = if (head.isEmpty()) "" else " · "
        for (n in seg.length - 1 downTo 1) {
            val t = head + sep + seg.substring(0, n) + "…"
            if (textWidthPx(m, st, t) <= maxPx) return t
        }
        return head
    }
    return head
}

@Composable
fun EmptyView(text: String) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 60.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(Icons.Filled.Inbox, null, tint = TextDim, modifier = Modifier.size(46.dp))
        Spacer(Modifier.height(10.dp))
        Text(text, color = TextDim, fontSize = 14.sp)
    }
}

@Composable
fun DayHeader(title: String, count: Int) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(3.dp, 14.dp).background(BrandBlue, RoundedCornerShape(2.dp)))
        Spacer(Modifier.width(8.dp))
        Text(title, color = MaterialTheme.colorScheme.onBackground, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.width(8.dp))
        Text("$count 项", color = TextDim, fontSize = 12.sp)
    }
}


/**
 * 长按判定缩短到 260ms（系统默认约 400ms，按下去要等一小会才有反应）。
 * 只作用在里面的可点区域上，滑动、点按、滚动手感都不变。
 */
@Composable
fun FastLongPress(content: @Composable () -> Unit) {
    val base = androidx.compose.ui.platform.LocalViewConfiguration.current
    val cfg = remember(base) {
        object : androidx.compose.ui.platform.ViewConfiguration by base {
            override val longPressTimeoutMillis: Long get() = 260L
        }
    }
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.ui.platform.LocalViewConfiguration provides cfg,
        content = content
    )
}

/** 音频封面：先用户上传的，再歌曲内嵌的；带小容量缓存，列表滑动不重复解码 */
private val audioCoverCache = android.util.LruCache<String, android.graphics.Bitmap>(40)

fun audioCoverOf(ctx: android.content.Context, path: String): android.graphics.Bitmap? {
    val key = path + "@" + com.luogen.filehub.data.AudioHub.coverTick
    audioCoverCache.get(key)?.let { return it }
    val raw = try { com.luogen.filehub.data.AudioHub.coverBitmap(ctx, path) } catch (_: Throwable) { null } ?: return null
    val scaled = try {
        if (raw.width > 320) android.graphics.Bitmap.createScaledBitmap(raw, 320, (320f * raw.height / raw.width).toInt().coerceAtLeast(1), true)
        else raw
    } catch (_: Throwable) { raw }
    audioCoverCache.put(key, scaled)
    return scaled
}
