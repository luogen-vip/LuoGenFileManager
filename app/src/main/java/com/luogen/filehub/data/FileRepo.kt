package com.luogen.filehub.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.app.usage.StorageStatsManager
import android.app.AppOpsManager
import android.os.Process
import com.luogen.filehub.model.AppUsage
import android.provider.MediaStore
import com.luogen.filehub.model.Cat
import com.luogen.filehub.model.FileItem
import com.luogen.filehub.model.SortMode
import com.luogen.filehub.model.StorageInfo
import com.luogen.filehub.model.VolumeInfo
import com.luogen.filehub.model.extOf
import java.io.File

class FileRepo(private val ctx: Context) {

    private val resolver get() = ctx.contentResolver
    private val pm get() = ctx.packageManager

    // ------------------------- 通用工具 -------------------------

    private val cols = arrayOf(
        MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
        MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED,
        MediaStore.MediaColumns.DATA, MediaStore.MediaColumns.MIME_TYPE
    )

    /**
     * 只读 MediaStore 索引，不再对每条做 File.exists()（15k 文件时这一步会卡十几秒）。
     * 真实存在性在打开文件时再校验。
     */
    private fun query(
        uri: Uri,
        selection: String? = null,
        selectionArgs: Array<String>? = null,
        sort: String? = null,
        limit: Int = 0
    ): List<FileItem> {
        val out = ArrayList<FileItem>()
        try {
            resolver.query(uri, cols, selection, selectionArgs, sort)?.use { c ->
                val idIdx = c.getColumnIndex(MediaStore.MediaColumns._ID)
                val nameIdx = c.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                val sizeIdx = c.getColumnIndex(MediaStore.MediaColumns.SIZE)
                val dateIdx = c.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
                val dataIdx = c.getColumnIndex(MediaStore.MediaColumns.DATA)
                val mimeIdx = c.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)
                while (c.moveToNext()) {
                    val name = if (nameIdx >= 0) c.getString(nameIdx) ?: "" else ""
                    val data = if (dataIdx >= 0) c.getString(dataIdx) ?: "" else ""
                    if (data.isEmpty()) continue
                    val size = if (sizeIdx >= 0) c.getLong(sizeIdx) else 0L
                    val mime = if (mimeIdx >= 0) c.getString(mimeIdx) ?: "" else ""
                    // 文件夹在 MediaStore 里的 SIZE 也是 0；只在 size=0 时做一次目录判断，
                    // 既不把文件夹当 0 B 文件展示，也不给一万多个正常文件逐个加 stat
                    val isDir = mime == "vnd.android.document/directory" ||
                        (size == 0L && try { File(data).isDirectory } catch (_: Throwable) { false })
                    out.add(
                        FileItem(
                            path = data,
                            name = name.ifEmpty { File(data).name },
                            size = size,
                            modified = (if (dateIdx >= 0) c.getLong(dateIdx) else 0L) * 1000L,
                            mime = mime,
                            isDir = isDir,
                            id = if (idIdx >= 0) c.getLong(idIdx).toString() else data
                        )
                    )
                    if (limit > 0 && out.size >= limit) break
                }
            }
        } catch (_: Exception) {
        }
        // 媒体库索引有延迟：刚改完名的文件可能还挂着旧名字/旧路径，这里按改名记录纠正
        return try { Prefs.applyRenames(out) } catch (_: Throwable) { out }
    }

    private fun countUri(uri: Uri, selection: String? = null): Int = try {
        resolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), selection, null, null)?.use { it.count } ?: 0
    } catch (_: Exception) {
        0
    }

    /** 把「没有后缀但内容是这类文件」的条目补进列表，同一个路径只留一份 */
    private fun withExtless(base: List<FileItem>, cat: Cat): List<FileItem> {
        val extra = existingOnly(try { LocalScan.extless(cat) } catch (_: Throwable) { emptyList() })
        if (extra.isEmpty()) return base
        val seen = HashSet<String>(base.size + extra.size)
        val out = ArrayList<FileItem>(base.size + extra.size)
        base.forEach { if (seen.add(it.path)) out.add(it) }
        extra.forEach { if (seen.add(it.path)) out.add(it) }
        return out
    }

    /** 并行判「文件还在不在」：几千条也只要一个来回，慢存储上比串行快好几倍 */
    private fun existingOnly(list: List<FileItem>): List<FileItem> {
        if (list.isEmpty()) return list
        return try {
            list.parallelStream()
                .filter { it.isDir || try { File(it.path).isFile } catch (_: Throwable) { false } }
                .collect(java.util.stream.Collectors.toList())
        } catch (_: Throwable) {
            list.filter { it.isDir || try { File(it.path).isFile } catch (_: Throwable) { false } }
        }
    }

    /**
     * 系统「图片」媒体库只收编常见照片后缀。下载来的 .img/GEM、TGA/PCX 这些
     * 明明能当图片看，却不会出现在 MediaStore.Images 里，于是出现
     * 「搜索能搜到、图片分类里没有」。
     *
     * 这里再查 MediaStore.Files 里的这些非典型图片后缀，并用 catOfFile 按真实文件头
     * 判一次：.img 磁盘镜像不会被混进图片分类，PNG 改名成 .img 又能正常回来。
     */
    private fun extraImages(): List<FileItem> {
        val exts = listOf(
            "img", "gem", "pnm", "ppm", "pgm", "pbm", "pam", "tga", "targa", "pcx",
            "qoi", "dds", "xbm", "wbmp", "ff", "farbfeld", "hdr", "exr", "jxl", "jp2"
        )
        val sel = exts.joinToString(" OR ") { "LOWER(${MediaStore.MediaColumns.DISPLAY_NAME}) LIKE ?" }
        val args = exts.map { "%.$it" }.toTypedArray()
        val rows = query(
            MediaStore.Files.getContentUri("external"),
            selection = sel,
            selectionArgs = args,
            sort = "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
        )
        return rows.filter { row ->
            try {
                !row.isDir && row.path.isNotEmpty() && File(row.path).isFile &&
                    TypeDetect.catOfFile(File(row.path), row.mime) == Cat.IMAGE
            } catch (_: Throwable) { false }
        }
    }

    /** 同样补 MediaStore 分类页漏收的非典型后缀；按真实内容再判一次类别 */
    private fun extraByExts(exts: List<String>, cat: Cat): List<FileItem> {
        if (exts.isEmpty()) return emptyList()
        val sel = exts.joinToString(" OR ") { "LOWER(${MediaStore.MediaColumns.DISPLAY_NAME}) LIKE ?" }
        val rows = query(
            MediaStore.Files.getContentUri("external"),
            selection = sel,
            selectionArgs = exts.map { "%.$it" }.toTypedArray(),
            sort = "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
        )
        return rows.filter { row ->
            try {
                !row.isDir && row.path.isNotEmpty() && File(row.path).isFile &&
                    TypeDetect.catOfFile(File(row.path), row.mime) == cat
            } catch (_: Throwable) { false }
        }
    }

    /** 把最近 7 天真实存在于常用目录、但媒体库还没收编的文件并进分类 */
    private fun mergeRecent(base: List<FileItem>, cat: Cat): List<FileItem> {
        val extra = try { existingOnly(LocalScan.recentByCat(cat)) } catch (_: Throwable) { emptyList() }
        return mergeExtra(base, extra)
    }

    private fun mergeExtra(base: List<FileItem>, extra: List<FileItem>): List<FileItem> {
        if (extra.isEmpty()) return base
        val seen = HashSet<String>(base.size + extra.size)
        val merged = ArrayList<FileItem>(base.size + extra.size)
        base.forEach { if (seen.add(it.path)) merged.add(it) }
        extra.forEach { if (seen.add(it.path)) merged.add(it) }
        return merged
    }

    fun images(): List<FileItem> {
        val base = query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        val extra = existingOnly(extraImages())
        if (extra.isEmpty()) return mergeLgx(mergeRecent(withExtless(existingOnly(base), Cat.IMAGE), Cat.IMAGE), Cat.IMAGE)
        val seen = HashSet<String>(base.size + extra.size)
        val merged = ArrayList<FileItem>(base.size + extra.size)
        base.forEach { if (seen.add(it.path)) merged.add(it) }
        extra.forEach { if (seen.add(it.path)) merged.add(it) }
        return mergeLgx(mergeRecent(withExtless(existingOnly(merged), Cat.IMAGE), Cat.IMAGE), Cat.IMAGE)
    }
    // 音频/视频条目数量有限，逐条核对磁盘真实存在：媒体库删完常留“幽灵记录”，
    // 点开就报“文件不存在”，删也删不掉，还会过一会儿自己冒出来
    fun videos(): List<FileItem> {
        val base = query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
        val extra = existingOnly(extraByExts(
            listOf("mkv", "m2ts", "mts", "ts", "flv", "rmvb", "rm", "asf", "wmv", "f4v", "ogv", "3gp", "webm"),
            Cat.VIDEO
        ))
        return existingOnly(mergeLgx(mergeRecent(withExtless(existingOnly(mergeExtra(base, extra)), Cat.VIDEO), Cat.VIDEO), Cat.VIDEO))
    }

    fun audios(): List<FileItem> {
        val base = query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI)
        val extra = existingOnly(extraByExts(
            listOf("flac", "ape", "wma", "opus", "amr", "m4b", "aiff", "aif", "dsf", "dff", "ogg", "oga"),
            Cat.AUDIO
        ))
        return existingOnly(mergeLgx(mergeRecent(withExtless(existingOnly(mergeExtra(base, extra)), Cat.AUDIO), Cat.AUDIO), Cat.AUDIO))
    }

    /**
     * 罗根容器（.lgxi/.lgxv/.lgxa/…）的 MIME 是我们自己注册的 vnd 类型，
     * 系统的图片/视频/音频集合不会收录它们，这里按磁盘扫描补进来，
     * 保证「转成罗根格式后仍然出现在对应分类里」。
     */
    private fun mergeLgx(base: List<FileItem>, cat: Cat): List<FileItem> {
        val extra = try {
            Lgx.scanContainers().filter { Lgx.catOfExt(extOf(it.name)) == cat }
        } catch (_: Throwable) { emptyList() }
        val seen = HashSet<String>(base.size + extra.size)
        base.forEach { seen.add(it.path) }
        val merged = base + extra.filter { seen.add(it.path) }
        // 顺序必须稳定：先按修改时间、再按名字，否则同一批文件每次刷新都可能换位置
        return merged.sortedWith(compareByDescending<FileItem> { it.modified }.thenBy { it.name.lowercase() })
    }

    /** 按 MIME 前缀取全机文件（选择页分类用），走索引，非常快 */
    fun byMimePrefix(prefix: String, limit: Int = 4000): List<FileItem> = query(
        MediaStore.Files.getContentUri("external"),
        selection = "${MediaStore.MediaColumns.MIME_TYPE} LIKE ?",
        selectionArgs = arrayOf("%s%%".format(prefix)),
        sort = "${MediaStore.MediaColumns.DATE_MODIFIED} DESC",
        limit = limit
    )

    /** 所有文件（MediaStore 索引到的） */
    fun allMediaFiles(): List<FileItem> = query(MediaStore.Files.getContentUri("external"))

    /** 全局搜索：走 MediaStore 索引的 LIKE 查询，不扫全盘 */
    fun searchAll(q: String, limit: Int = 200): List<FileItem> {
        val key = q.trim()
        if (key.isEmpty()) return recent(limit)
        val date = DateSearch.parse(key)
        if (date != null) return searchAllByDate(key, date, limit)
        val uri = MediaStore.Files.getContentUri("external")
        val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?"
        return query(
            uri,
            selection = selection,
            selectionArgs = arrayOf("%$key%"),
            sort = "${MediaStore.MediaColumns.DATE_MODIFIED} DESC",
            limit = limit
        )
    }

    /**
     * 日期搜索的 MediaStore 部分。
     *
     * MediaStore.DATE_MODIFIED 和文件详情里的 lastModified 并不总是一致（索引重建、
     * 拷贝/改名、部分 ROM 的时区处理都会让它偏一天），所以这里不拿媒体库时间当准：
     * 先按范围/±1 天筛候选，再以磁盘真实修改时间复核；范围外偏得更多的由 QuickFind
     * 整盘扫描兜底。同名的文件仍然保留。
     */
    private fun searchAllByDate(key: String, date: DateSearch.Query, limit: Int): List<FileItem> {
        val uri = MediaStore.Files.getContentUri("external")
        // 有年份（包括“今天/昨天”）时先按 DATE_MODIFIED 范围收窄，再对候选做磁盘复核；
        // 没年份（8月23日）只能全表扫，但只 stat“±1 天可能命中”的候选，避免 15k 逐条 stat。
        val range = date.exactYearRange()
        val pad = 86_400_000L
        val all = if (range != null) {
            query(
                uri,
                selection = "${MediaStore.MediaColumns.DATE_MODIFIED} >= ? AND ${MediaStore.MediaColumns.DATE_MODIFIED} < ?",
                selectionArgs = arrayOf(
                    ((range.first - pad).coerceAtLeast(0L) / 1000L).toString(),
                    (((range.last + 1 + pad) / 1000L) + 1L).toString()
                ),
                sort = "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
            )
        } else {
            query(uri, sort = "${MediaStore.MediaColumns.DATE_MODIFIED} DESC")
        }
        val out = ArrayList<FileItem>()
        val seen = HashSet<String>()
        fun add(item: FileItem, actual: Long) {
            if (seen.size >= limit) return
            // 媒体库的幽灵条目：磁盘 stat 失败（文件已删）就不能进日期结果，否则点开报“文件不存在”
            if (actual <= 0L && !try { File(item.path).isFile } catch (_: Throwable) { false }) return
            val fixed = if (actual > 0L && actual != item.modified) item.copy(modified = actual) else item
            if (seen.add(fixed.path)) out.add(fixed)
        }
        for (item in all) {
            if (seen.size >= limit) break
            val nameHit = item.name.contains(key, true)
            if (range == null && !nameHit && !DateSearch.nearMatch(item.modified, date)) continue
            val actual = DateSearch.diskModified(item.path)
            if (date.matches(if (actual > 0L) actual else item.modified) || nameHit) {
                add(item, actual)
            }
        }
        // 同名但修改时间不在目标范围内的文件也要显示
        val byName = query(
            uri,
            selection = "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?",
            selectionArgs = arrayOf("%$key%"),
            sort = "${MediaStore.MediaColumns.DATE_MODIFIED} DESC",
            limit = limit
        )
        for (item in byName) {
            if (seen.size >= limit) break
            val actual = DateSearch.diskModified(item.path)
            if (actual <= 0L && !try { File(item.path).isFile } catch (_: Throwable) { false }) continue
            if (seen.add(item.path)) {
                out.add(if (actual > 0L) item.copy(modified = actual) else item)
            }
        }
        return out
    }

    /**
     * 兜底扫描：MediaStore 还没索引到新文件时（比如刚下载/刚改名），
     * 直接按名字在常用目录里找一遍，保证第一次搜索就能搜到。
     */
    fun scanFallback(q: String, limit: Int = 200): List<FileItem> {
        val key = q.trim()
        if (key.isEmpty()) return emptyList()
        val root = android.os.Environment.getExternalStorageDirectory()
        val bases = listOf(
            File(root, "Download"), File(root, "Documents"), File(root, "DCIM"),
            File(root, "Pictures"), File(root, "Movies"), File(root, "Music"),
            File(root, "Android/media"), File(root, "Telegram"), File(root, "tencent"),
            root   // 根目录也扫一层：别的 App 刚在根目录建的东西也能搜到
        )
        val out = ArrayList<FileItem>()
        val deadline = System.currentTimeMillis() + 1200  // 兜底扫描最多花 1.2 秒：够把刚建的文件所在目录翻到，又不至于卡
        fun walk(dir: File, depth: Int) {
            if (out.size >= limit || System.currentTimeMillis() > deadline) return
            val list = try { dir.listFiles() } catch (_: Throwable) { null } ?: return
            for (f in list) {
                if (out.size >= limit || System.currentTimeMillis() > deadline) return
                if (f.name.contains(key, true)) out.add(FileItem(path = f.absolutePath, name = f.name, size = f.length(), modified = f.lastModified(), isDir = f.isDirectory))
                val isRoot = f.parentFile?.absolutePath == root.absolutePath
                if (f.isDirectory && depth < 4 && !f.name.startsWith(".") && !(isRoot && f.name == "Android")) walk(f, depth + 1)
            }
        }
        bases.forEach { if (it.exists()) walk(it, 1) }
        return out.distinctBy { it.path }.take(limit)
    }

    /** 最近文件（按修改时间倒序）；已经不存在的条目直接剔除 */
    fun recent(limit: Int = 200): List<FileItem> = query(
        MediaStore.Files.getContentUri("external"),
        sort = "${MediaStore.MediaColumns.DATE_MODIFIED} DESC",
        limit = limit
    ).filter { !it.isDir && File(it.path).isFile }
        .map { it.copy(modified = File(it.path).lastModified().takeIf { m -> m > 0 } ?: it.modified) }

    private val docFilter: (FileItem) -> Boolean = { !it.isDir && it.ext in TypeDetect.DOC_EXT }
    private val archiveFilter: (FileItem) -> Boolean = {
        !it.isDir && it.ext in TypeDetect.ARCHIVE_EXT &&
            it.ext !in setOf("apk", "apks", "xapk", "apkm")
    }
    private val apkFilter: (FileItem) -> Boolean = { it.ext in setOf("apk", "apks", "xapk", "apkm") }

    /**
     * 刚新建/刚改名的文档，媒体库往往还没索引到（甚至一直是 0 字节），
     * 所以文档分类除了媒体库，再直接扫一遍文档相关的几个目录，按磁盘真实时间/大小补齐。
     */
    fun docs(): List<FileItem> {
        // 先只查文档类 MIME，避免每次都把上万条媒体记录全读一遍；查不到再退回全量过滤
        // MediaStore 对 docx/xlsx/pptx/odt/epub 的 MIME 填写很不统一，只按 MIME 查会漏。
        // 和 apkFiles() 一样再按 DISPLAY_NAME 后缀查一遍，两批取并集；后缀是用户能看见的稳定事实。
        val docQueryExts = listOf(
            "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "log", "md", "rtf",
            "csv", "tsv", "json", "xml", "html", "htm", "epub", "mobi", "azw", "azw3", "fb2",
            "odt", "ods", "odp", "odg", "pages", "numbers", "key", "wps", "et", "dps",
            "srt", "ass", "ssa", "vtt", "tex", "typ", "rst", "org"
        )
        val fast = try {
            val byMime = try { query(
                MediaStore.Files.getContentUri("external"),
                selection = "${MediaStore.MediaColumns.MIME_TYPE} LIKE ? OR ${MediaStore.MediaColumns.MIME_TYPE} LIKE ? " +
                    "OR ${MediaStore.MediaColumns.MIME_TYPE} LIKE ? OR ${MediaStore.MediaColumns.MIME_TYPE} LIKE ? " +
                    "OR ${MediaStore.MediaColumns.MIME_TYPE} LIKE ? OR ${MediaStore.MediaColumns.MIME_TYPE} = ? " +
                    "OR ${MediaStore.MediaColumns.MIME_TYPE} LIKE ? OR ${MediaStore.MediaColumns.MIME_TYPE} LIKE ? " +
                    "OR ${MediaStore.MediaColumns.MIME_TYPE} LIKE ?",
                selectionArgs = arrayOf(
                    "text/%", "application/pdf", "application/json", "application/xml", "application/rtf",
                    "application/msword", "application/vnd.openxmlformats-%", "application/vnd.ms-%",
                    "application/vnd.oasis.%"
                )
            ) } catch (_: Throwable) { emptyList() }
            val bySuffix = try { query(
                MediaStore.Files.getContentUri("external"),
                selection = docQueryExts.joinToString(" OR ") { "LOWER(${MediaStore.MediaColumns.DISPLAY_NAME}) LIKE ?" },
                selectionArgs = docQueryExts.map { "%.$it" }.toTypedArray()
            ) } catch (_: Throwable) { emptyList() }
            (byMime + bySuffix).distinctBy { it.path }
        } catch (_: Throwable) { emptyList() }
        // 两个查询都空（极少数 ROM 不支持这些 selection）才退回全量，避免“目录里明明有却空白”
        val media = mergeLgx((if (fast.isNotEmpty()) fast else allMediaFiles()).filter(docFilter), Cat.DOC)
        val local = try { LocalScan.docs() } catch (_: Throwable) { emptyList() }
        val localByPath = local.associateBy { it.path }
        val seen = HashSet<String>(media.size + local.size)
        // 媒体库会把「已经删掉的文件」多留一阵子（幽灵条目）：这里按磁盘真实存在性清一遍，
        // 否则删完文档列表里还挂着、再点删除就提示“文件已不存在”
        val merged = withExtless(
            (media + local).filter { seen.add(it.path) }
                .map { it2 -> localByPath[it2.path] ?: it2 },
            Cat.DOC
        )
        val alive = existingOnly(merged)
        // 媒体库偶尔把 DATE_MODIFIED 记成 0，按时间排序时会沉底、被误认为最旧：用磁盘真实时间补上
        // LocalScan.docs() 内部已经做“最近文档”兜底；再 mergeRecent 会重复整盘扫描，
        // 每次进文档分类/返回都要多等一次。这里只补齐磁盘时间，不再重复扫描。
        return alive.map { it2 ->
            if (it2.modified > 0) it2 else {
                val t = try { File(it2.path).lastModified() } catch (_: Throwable) { 0L }
                if (t > 0) it2.copy(modified = t) else it2
            }
        }
    }

    fun archives(): List<FileItem> {
        // 媒体库索引常常慢半拍：刚建/刚下载的压缩包还没进库，列表就会少几条，
        // 这时记下的“第几条”会错位。这里把磁盘扫描结果按路径并进来，保证列表是完整的。
        val media = allMediaFiles().filter(archiveFilter)
        val disk = try { LocalScan.archivesDisk() } catch (_: Throwable) { emptyList() }
        val byPath = LinkedHashMap<String, FileItem>(media.size + disk.size)
        media.forEach { byPath[it.path] = it }
        disk.forEach { d ->
            val cur = byPath[d.path]
            if (cur == null) byPath[d.path] = d
            else if (cur.modified <= 0L || cur.size <= 0L)
                byPath[d.path] = cur.copy(
                    size = if (cur.size <= 0L) d.size else cur.size,
                    modified = if (cur.modified <= 0L) d.modified else cur.modified
                )
        }
        return mergeLgx(mergeRecent(withExtless(existingOnly(byPath.values.toList()), Cat.ARCHIVE), Cat.ARCHIVE), Cat.ARCHIVE)
    }

    /** 查 .apk 以及 XAPK/APKS/APKM 容器；同时剔除已被删掉的文件 */
    fun apkFiles(): List<FileItem> {
        val fast = query(
            MediaStore.Files.getContentUri("external"),
            selection = "LOWER(${MediaStore.MediaColumns.DISPLAY_NAME}) LIKE ? OR " +
                "LOWER(${MediaStore.MediaColumns.DISPLAY_NAME}) LIKE ? OR " +
                "LOWER(${MediaStore.MediaColumns.DISPLAY_NAME}) LIKE ? OR " +
                "LOWER(${MediaStore.MediaColumns.DISPLAY_NAME}) LIKE ?",
            selectionArgs = arrayOf("%.apk", "%.apks", "%.xapk", "%.apkm"),
            sort = "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
        )
        // 极少数机型/ROM 不支持 LOWER 选择时，退回完整媒体列表，绝不把安装包页变成空白
        val rows = if (fast.isEmpty()) allMediaFiles().filter(apkFilter) else fast
        return mergeRecent(withExtless(
            existingOnly(rows)
                // 有的下载站把 PDF 存成 .apk（文件头仍是 %PDF），这类假安装包不能进「安装包」分类
                .filter { !looksLikePdf(File(it.path)) }
                .map { it.copy(modified = File(it.path).lastModified().takeIf { m -> m > 0 } ?: it.modified) },
            Cat.APP
        ), Cat.APP).sortedByDescending { it.modified }
    }

    /** 下载站有时把 PDF 直接存成 .apk：认清文件头，避免假安装包混进「安装包」分类 */
    private fun looksLikePdf(f: File): Boolean = try {
        java.io.RandomAccessFile(f, "r").use { raf ->
            val b = ByteArray(5)
            raf.read(b) == 5 && b[0].toInt() == 0x25 && b[1].toInt() == 0x50 &&
                b[2].toInt() == 0x44 && b[3].toInt() == 0x46 && b[4].toInt() == 0x2D
        }
    } catch (_: Throwable) { false }

    /** 数据库/附属日志这类系统文件不该混进「下载」列表（就是 .db 老是跳到最上面的原因） */
    private fun looksSystemData(f: File): Boolean {
        val n = f.name.lowercase()
        val ext = n.substringAfterLast('.', "")
        if (ext in setOf("db", "db-wal", "db-shm", "sqlite", "sqlite-wal", "sqlite-shm", "journal", "lock")) return true
        if (n.endsWith("-wal") || n.endsWith("-shm") || n.endsWith("-journal")) return true
        val p = f.absolutePath.lowercase()
        return p.contains("/databases/") || p.contains("/shared_prefs/") || p.contains("/code_cache/")
    }

    /**
     * 下载：Download 集合 + 最近 30 天新增文件（全盘，不限目录）+ 下载目录物理扫描。
     * 物理扫描是为了「刚下载的 txt / zip / apk」——媒体库还没来得及收录时也不会漏。
     * 数据库和它的 -wal/-shm 一律排除，否则截个图之后某个 .db 会莫名变成“最新”。
     */
    fun downloads(): List<FileItem> {
        val map = LinkedHashMap<String, FileItem>()

        fun put(f: File, fbTime: Long = 0L, fbSize: Long = 0L, fbMime: String = "") {
            if (!f.isFile || looksSystemData(f)) return
            val t = f.lastModified().takeIf { it > 0 } ?: fbTime
            map[f.absolutePath] = FileItem(
                path = f.absolutePath,
                name = f.name,
                size = f.length().takeIf { it > 0 } ?: fbSize,
                modified = t,
                mime = fbMime.ifBlank { TypeDetect.mimeOf(f.name) }
            )
        }

        if (Build.VERSION.SDK_INT >= 29) {
            query(MediaStore.Downloads.EXTERNAL_CONTENT_URI).forEach { put(File(it.path), it.modified, it.size, it.mime) }
        }
        val cutoffSec = (System.currentTimeMillis() - 30L * 24 * 3600 * 1000) / 1000L
        // 只让 SQL 返回最近 30 天的行，避免全表扫完再做 File.exists
        query(
            MediaStore.Files.getContentUri("external"),
            selection = "${MediaStore.MediaColumns.DATE_MODIFIED} >= ?",
            selectionArgs = arrayOf(cutoffSec.toString()),
            sort = "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
        ).forEach { put(File(it.path), it.modified, it.size, it.mime) }

        val roots = ArrayList<File>()
        try { Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)?.let { roots.add(it) } } catch (_: Throwable) {}
        try { ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)?.let { roots.add(it) } } catch (_: Throwable) {}
        try { ctx.getExternalFilesDir(null)?.let { roots.add(it) } } catch (_: Throwable) {}

        fun walk(d: File, depth: Int) {
            val kids = try { d.listFiles() } catch (_: Throwable) { null } ?: return
            for (k in kids) {
                if (k.isDirectory) {
                    if (depth < 3 && !k.name.startsWith(".")) walk(k, depth + 1)
                } else put(k)
            }
        }
        roots.forEach { r -> try { if (r.exists() && r.isDirectory) walk(r, 1) } catch (_: Throwable) {} }

        return map.values.sortedByDescending { it.modified }
    }

    fun favorites(): List<FileItem> {
        val set = Prefs.favorites()
        return set.mapNotNull { p ->
            val f = File(p)
            if (!f.exists() || !f.isFile) return@mapNotNull null
            FileItem(
                path = p, name = f.name, size = f.length(), modified = f.lastModified(),
                mime = TypeDetect.mimeOf(f.name)
            )
        }.sortedByDescending { it.modified }
    }

    fun listDir(dir: File): List<FileItem> {
        val files = dir.listFiles() ?: return emptyList()
        val showHidden = Prefs.showHidden()
        return files.filter { showHidden || !it.name.startsWith(".") }
            .map { f ->
                FileItem(
                    path = f.absolutePath, name = f.name, size = if (f.isDirectory) 0L else f.length(),
                    modified = f.lastModified(), isDir = f.isDirectory,
                    mime = if (f.isDirectory) "" else TypeDetect.mimeOf(f.name)
                )
            }
            // 文件夹永远排在文件前面
            .sortedWith(
                compareByDescending<FileItem> { it.isDir }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
            )
    }

    fun installedApps(): List<FileItem> {
        val list = ArrayList<FileItem>()
        try {
            val apps = pm.getInstalledApplications(PackageManager.GET_META_DATA)
            for (ai in apps) {
                val label = pm.getApplicationLabel(ai).toString()
                var version = ""
                var installedAt = 0L
                var updatedAt = 0L
                try {
                    val pi = pm.getPackageInfo(ai.packageName, 0)
                    version = pi.versionName ?: ""
                    installedAt = pi.firstInstallTime
                    updatedAt = pi.lastUpdateTime
                } catch (_: Exception) {}
                val src = ai.publicSourceDir ?: ai.sourceDir ?: ""
                list.add(
                    FileItem(
                        path = src, name = ai.packageName, size = apkSizeOf(src),
                        // 按时间排序就用“首次安装时间”：降序=最新装的在最上面，升序=最早装的在最上面
                        modified = installedAt,
                        id = ai.packageName, label = label, packageName = ai.packageName,
                        versionName = version,
                        extra = if (ai.flags and ApplicationInfo.FLAG_SYSTEM != 0) "系统应用" else "第三方应用",
                        installTime = installedAt,
                        updateTime = updatedAt
                    )
                )
            }
        } catch (_: Exception) {
        }
        return list.sortedBy { it.label.lowercase() }
    }

    /** 是否拿到「使用情况访问」权限；没有就只能显示安装包大小，不能冒充能读全部应用数据 */
    fun hasUsageAccess(): Boolean {
        if (Build.VERSION.SDK_INT < 26) return false
        // 先看 AppOps；部分 ROM 在系统设置里打开后 AppOps 状态不会立刻同步，
        // 再用 StorageStats 真正查一次自己的包，能查到就说明权限已经生效。
        val opOk = try {
            val ops = ctx.getSystemService(AppOpsManager::class.java)
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName) == AppOpsManager.MODE_ALLOWED
        } catch (_: Throwable) { false }
        if (opOk) return true
        return try {
            val ssm = ctx.getSystemService(StorageStatsManager::class.java) ?: return false
            ssm.queryStatsForPackage(StorageManager.UUID_DEFAULT, ctx.packageName, Process.myUserHandle())
            true
        } catch (_: Throwable) { false }
    }

    /**
     * 每个已安装应用的真实占用：APK + 数据 + 缓存。
     * 需要用户在系统「使用情况访问」里授权；未授权时退回安装包大小，绝不编造数据大小。
     */
    fun appUsages(): List<AppUsage> {
        val ssm = if (Build.VERSION.SDK_INT >= 26) ctx.getSystemService(StorageStatsManager::class.java) else null
        val canStats = hasUsageAccess() && ssm != null
        val out = ArrayList<AppUsage>()
        try {
            val apps = pm.getInstalledApplications(PackageManager.GET_META_DATA)
            for (ai in apps) {
                val label = try { pm.getApplicationLabel(ai).toString() } catch (_: Throwable) { ai.packageName }
                val apk = apkSizeOf(ai.publicSourceDir ?: ai.sourceDir ?: "")
                var data = 0L
                var cache = 0L
                var appBytes = apk
                if (canStats && Build.VERSION.SDK_INT >= 26) {
                    try {
                        val stats = ssm!!.queryStatsForPackage(
                            StorageManager.UUID_DEFAULT, ai.packageName, Process.myUserHandle()
                        )
                        appBytes = stats.appBytes
                        data = stats.dataBytes
                        cache = stats.cacheBytes
                    } catch (_: Throwable) {}
                }
                out.add(AppUsage(
                    packageName = ai.packageName,
                    label = label,
                    total = appBytes + data + cache,
                    dataBytes = data,
                    cacheBytes = cache,
                    apkBytes = appBytes,
                    system = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                ))
            }
        } catch (_: Throwable) {}
        return out.sortedByDescending { it.total }
    }

    private fun apkSizeOf(path: String): Long {
        if (path.isEmpty()) return 0L
        val f = File(path)
        val direct = try { if (f.exists()) f.length() else 0L } catch (_: Throwable) { 0L }
        return direct
    }

    fun apkInfo(path: String): FileItem {
        val f = File(path)
        val ext = f.name.substringAfterLast('.', "").lowercase()
        var label = f.name
        var pkg = ""
        var ver = ""
        if (ext == "apk") {
            try {
                val info = pm.getPackageArchiveInfo(path, 0)
                if (info != null) {
                    val ai = info.applicationInfo
                    if (ai != null) {
                        ai.publicSourceDir = path
                        ai.sourceDir = path
                        label = pm.getApplicationLabel(ai).toString()
                    }
                    pkg = info.packageName
                    ver = info.versionName ?: ""
                }
            } catch (_: Exception) {}
        } else if (ext in SplitApk.CONTAINER_EXT) {
            val q = SplitApk.quickMeta(ctx, path)
            if (q.label.isNotEmpty()) label = q.label
            pkg = q.packageName
            ver = q.versionName
        }
        return FileItem(
            path = path, name = f.name, size = f.length(), modified = f.lastModified(),
            mime = "application/vnd.android.package-archive", label = label,
            packageName = pkg, versionName = ver,
            extra = when (ext) {
                "xapk" -> "XAPK 分包安装包"
                "apks" -> "APKS 分包安装包"
                "apkm" -> "APKM 分包安装包"
                else -> ""
            }
        )
    }

    fun load(cat: Cat): List<FileItem> = when (cat) {
        Cat.IMAGE -> images()
        Cat.VIDEO -> videos()
        Cat.AUDIO -> audios()
        Cat.DOC -> docs()
        Cat.ARCHIVE -> archives()
        Cat.APP -> apkFiles()
        Cat.FAV -> favorites()
        Cat.DOWNLOAD -> downloads()
        Cat.TRASH -> emptyList()
        Cat.VAULT -> emptyList()
        Cat.FILE -> emptyList()
        Cat.CLEAN -> emptyList()
    }

    fun storage(): StorageInfo {
        var total = 0L
        var free = 0L
        try {
            val stat = StatFs(Environment.getExternalStorageDirectory().path)
            total = stat.blockCountLong * stat.blockSizeLong
            free = stat.availableBlocksLong * stat.blockSizeLong
        } catch (_: Exception) {
        }
        // 部分机型 StatFs 只给出 data 分区，容量偏小；尝试用 StorageStatsManager 拿到整机总容量
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                val ssm = ctx.getSystemService(StorageStatsManager::class.java)
                val bigger = ssm.getTotalBytes(StorageManager.UUID_DEFAULT)
                if (bigger > total) {
                    total = bigger
                    free = ssm.getFreeBytes(StorageManager.UUID_DEFAULT)
                }
            } catch (_: Throwable) {
            }
        }
        return StorageInfo(total = total, free = free)
    }

    /** 外部存储卷：内部存储 + U 盘 / SD 卡（插拔后调用可即时反映） */
    fun volumes(): List<VolumeInfo> {
        val out = ArrayList<VolumeInfo>()
        try {
            val sm = ctx.getSystemService(StorageManager::class.java)
            val ssm = if (Build.VERSION.SDK_INT >= 26) ctx.getSystemService(StorageStatsManager::class.java) else null
            val primary = Environment.getExternalStorageDirectory().absolutePath
            sm.storageVolumes.forEach { v ->
                var dir: File? = null
                try {
                    if (Build.VERSION.SDK_INT >= 30) dir = v.directory
                    else {
                        val m = v.javaClass.getMethod("getPathFile")
                        dir = m.invoke(v) as? File
                    }
                } catch (_: Throwable) {
                }
                val state = v.state
                if (dir == null || !dir.exists() || state != Environment.MEDIA_MOUNTED) return@forEach
                var total = 0L; var free = 0L
                // 统一用 getUuidForPath 拿卷的 UUID：内部存储、SD 卡都对，也不用碰 API 26 才有的 UUID_DEFAULT
                if (ssm != null && Build.VERSION.SDK_INT >= 26) {
                    try {
                        val uuid = sm.getUuidForPath(dir)
                        total = ssm.getTotalBytes(uuid)
                        free = ssm.getFreeBytes(uuid)
                    } catch (_: Throwable) {
                        total = 0L; free = 0L
                    }
                }
                if (total <= 0) {
                    try {
                        val st = StatFs(dir.absolutePath)
                        total = st.blockCountLong * st.blockSizeLong
                        free = st.availableBlocksLong * st.blockSizeLong
                    } catch (_: Throwable) {}
                }
                val isPrimary = dir.absolutePath == primary
                val label = try { v.getDescription(ctx) } catch (_: Throwable) { "" }
                out.add(
                    VolumeInfo(
                        id = v.uuid ?: dir.absolutePath,
                        name = if (isPrimary) "内部存储" else label.ifEmpty { "U盘 / SD卡" },
                        path = dir.absolutePath,
                        total = total, free = free, removable = v.isRemovable
                    )
                )
            }
        } catch (_: Throwable) {
        }
        if (out.none { it.path == Environment.getExternalStorageDirectory().absolutePath }) {
            val s = storage()
            out.add(0, VolumeInfo(id = "primary", name = "内部存储",
                path = Environment.getExternalStorageDirectory().absolutePath,
                total = s.total, free = s.free, removable = false))
        }
        return out.sortedBy { it.removable }
    }

    /** 首页统计：只统计数量，不加载列表、不做 File.exists() */
    fun counts(): Map<Cat, Int> {
        val map = HashMap<Cat, Int>()
        map[Cat.IMAGE] = countUri(MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        map[Cat.VIDEO] = countUri(MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
        map[Cat.AUDIO] = countUri(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI)

        var doc = 0
        var archive = 0
        var apk = 0
        try {
            resolver.query(
                MediaStore.Files.getContentUri("external"),
                arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
                null, null, null
            )?.use { c ->
                while (c.moveToNext()) {
                    val n = c.getString(0) ?: continue
                    val e = n.substringAfterLast('.', "").lowercase()
                    when {
                        e == "apk" -> apk++
                        e in TypeDetect.ARCHIVE_EXT -> archive++
                        e in TypeDetect.DOC_EXT -> doc++
                    }
                }
            }
        } catch (_: Exception) {
        }
        map[Cat.DOC] = doc
        map[Cat.ARCHIVE] = archive
        map[Cat.APP] = apk + try { pm.getInstalledApplications(0).size } catch (_: Throwable) { 0 }
        map[Cat.FAV] = favorites().size
        map[Cat.DOWNLOAD] = if (Build.VERSION.SDK_INT >= 29) countUri(MediaStore.Downloads.EXTERNAL_CONTENT_URI) else 0
        return map
    }
}

object Sorter {
    /**
     * 排序规则（这次重写，保证「最新的一定在最上面」）：
     *  - 时间：拿不到修改时间（0）的永远沉底，升序降序都一样，不会冒到最前面骗人
     *  - 时间/名称/大小比完还相同的，一律按名称升序收尾，顺序稳定、不会因为刷新跳来跳去
     *  - 文件夹优先只在「我的文件」这种混排里用，且文件夹内部也按同一套规则排
     */
    fun sort(items: List<FileItem>, mode: SortMode, asc: Boolean, dirsFirst: Boolean = false): List<FileItem> {
        val byName = Comparator<FileItem> { a, b ->
            String.CASE_INSENSITIVE_ORDER.compare(a.label.ifEmpty { a.name }, b.label.ifEmpty { b.name })
        }
        val cmp: Comparator<FileItem> = when (mode) {
            SortMode.TIME -> {
                if (asc) Comparator { a, b ->
                    val ta = if (a.modified > 0) a.modified else Long.MAX_VALUE
                    val tb = if (b.modified > 0) b.modified else Long.MAX_VALUE
                    val c = ta.compareTo(tb)
                    if (c != 0) c else byName.compare(a, b)
                } else Comparator { a, b ->
                    val ta = if (a.modified > 0) a.modified else Long.MIN_VALUE
                    val tb = if (b.modified > 0) b.modified else Long.MIN_VALUE
                    val c = tb.compareTo(ta)
                    if (c != 0) c else byName.compare(a, b)
                }
            }
            SortMode.SIZE -> {
                if (asc) Comparator { a, b ->
                    val c = a.size.compareTo(b.size)
                    if (c != 0) c else byName.compare(a, b)
                } else Comparator { a, b ->
                    val c = b.size.compareTo(a.size)
                    if (c != 0) c else byName.compare(a, b)
                }
            }
            SortMode.NAME -> if (asc) byName else Comparator { a, b -> byName.compare(b, a) }
        }
        val sorted = items.sortedWith(cmp)
        return if (dirsFirst) sorted.sortedWith(Comparator { a, b ->
            if (a.isDir == b.isDir) 0 else if (a.isDir) -1 else 1
        }) else sorted
    }
}
