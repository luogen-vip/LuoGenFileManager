package com.luogen.filehub.data

import android.content.Context
import android.os.Environment
import com.luogen.filehub.model.FileItem
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

/** 清理中心的一条可清理项。level=安全/谨慎；reason 给用户看证据，不靠文件名瞎猜。 */
data class CleanItem(
    val item: FileItem,
    val level: String,
    val reason: String
)

/** 内容完全相同的文件组。默认按大小分组，再对同大小的文件做 SHA-256。 */
data class DuplicateGroup(
    val size: Long,
    val files: List<FileItem>
) {
    val total: Long get() = size * files.size
    val canFree: Long get() = size * (files.size - 1).coerceAtLeast(0)
}

/**
 * 清理扫描只碰「用户可读的公共目录」，不碰 Android/data 和别的应用私有目录：
 * 普通应用没有权限读/删微信、QQ 的私有缓存，假装能删只会误报。
 */
object CleanScan {
    private val root: File get() = Environment.getExternalStorageDirectory()
    private val topDirs = listOf(
        "Download", "Downloads", "Documents", "Desktop", "Pictures", "DCIM",
        "Movies", "Music", "Bluetooth", "Recordings"
    )
    private val junkExt = setOf("tmp", "temp", "log", "crash", "dmp")

    private fun roots(): List<File> = topDirs.map { File(root, it) }.filter { it.isDirectory }

    private fun walkFiles(limitDirs: Int = 900, limitFiles: Int = 30000, action: (File) -> Unit) {
        var dirs = 0
        var files = 0
        fun walk(d: File, depth: Int) {
            if (dirs >= limitDirs || files >= limitFiles) return
            val list = try { d.listFiles() } catch (_: Throwable) { null } ?: return
            dirs++
            for (f in list) {
                if (dirs >= limitDirs || files >= limitFiles) return
                if (f.isDirectory) {
                    if (depth < 4 && !f.name.startsWith(".") && !f.name.equals("Android", true)) walk(f, depth + 1)
                } else if (f.isFile) {
                    files++
                    action(f)
                }
            }
        }
        roots().forEach { walk(it, 0) }
    }

    /**
     * 只收「有明确证据」的垃圾：
     * - .tmp/.temp/.log/.crash/.dmp
     * - 0 字节空文件
     * - 已下载的安装包（谨慎）
     * - 内容为空的空目录（单独列出）
     * 照片、视频、文档、压缩包不会被当成垃圾。
     */
    fun junk(ctx: Context): List<CleanItem> {
        val out = ArrayList<CleanItem>()
        walkFiles { f ->
            // 隐藏文件（.nomedia/.thumbnails 等）不是垃圾，绝不默认清
            if (f.name.startsWith(".")) return@walkFiles
            val n = f.name.lowercase()
            val ext = n.substringAfterLast('.', "")
            val len = try { f.length() } catch (_: Throwable) { 0L }
            val item = FileItem(path = f.absolutePath, name = f.name, size = len, modified = f.lastModified())
            when {
                ext in junkExt -> out.add(CleanItem(item, "安全", "临时 / 日志 / 崩溃文件（.$ext）"))
                len == 0L -> out.add(CleanItem(item, "安全", "0 字节空文件"))
                ext == "apk" -> out.add(CleanItem(item, "谨慎", "已下载的安装包，安装完成后可删"))
            }
        }
        // 本应用自己的缓存可以安全清；其它应用的 cache 没有权限，绝不冒充能清
        var own = 0L
        try { own = FileOps.sizeOf(ctx.cacheDir) } catch (_: Throwable) {}
        if (own > 0L) {
            out.add(CleanItem(
                FileItem(path = ctx.cacheDir.absolutePath, name = "罗根缓存", size = own, isDir = true, modified = 0L),
                "安全", "本应用自己的临时缓存，可随时重建"
            ))
        }
        // 空目录：只放公共目录里、确实没有任何子项的目录；不作为默认勾选，避免删掉用户准备放东西的空相册
        val empty = ArrayList<FileItem>()
        var dirs = 0
        fun walkEmpty(d: File, depth: Int) {
            if (dirs > 1200 || empty.size >= 120) return
            val list = try { d.listFiles() } catch (_: Throwable) { null } ?: return
            dirs++
            if (list.isEmpty() && depth > 0) {
                empty.add(FileItem(path = d.absolutePath, name = d.name, isDir = true, modified = d.lastModified()))
                return
            }
            list.filter { it.isDirectory && depth < 4 && !it.name.startsWith(".") }.forEach { walkEmpty(it, depth + 1) }
        }
        roots().forEach { walkEmpty(it, 0) }
        empty.forEach { out.add(CleanItem(it, "谨慎", "空文件夹，里面没有任何文件")) }
        return out.distinctBy { it.item.path }.sortedByDescending { it.item.size }
    }

    /** 大文件：只做展示，默认不勾选；阈值 100MB，避免把普通照片/视频全塞进来。 */
    fun largeFiles(minBytes: Long = 100L * 1024 * 1024): List<FileItem> {
        val out = ArrayList<FileItem>()
        walkFiles(limitFiles = 20000) { f ->
            val len = try { f.length() } catch (_: Throwable) { 0L }
            if (len >= minBytes) out.add(FileItem(f.absolutePath, f.name, len, f.lastModified()))
        }
        return out.distinctBy { it.path }.sortedByDescending { it.size }.take(200)
    }

    /**
     * 重复文件：先按大小分组，再对同大小文件算完整 SHA-256。
     * 只收 >=1MB、公共目录里的普通文件；最多 40 组，保证手机不卡死。
     */
    fun duplicates(minBytes: Long = 1024L * 1024L): List<DuplicateGroup> {
        val buckets = HashMap<Long, MutableList<File>>()
        val count = intArrayOf(0)
        walkFiles(limitFiles = 6000) { f ->
            if (count[0] >= 3000) return@walkFiles
            val len = try { f.length() } catch (_: Throwable) { 0L }
            if (len < minBytes) return@walkFiles
            count[0]++
            buckets.getOrPut(len) { ArrayList() }.add(f)
        }
        val out = ArrayList<DuplicateGroup>()
        for ((len, files) in buckets) {
            if (files.size < 2) continue
            // 先算前 32KB 的“头哈希”，只有头也一样才去算完整哈希；
            // 避免一堆同大小但内容不同的视频被整文件读完，手机不会卡死。
            val byHead = HashMap<String, MutableList<File>>()
            for (f in files) {
                val h = try { sha256(f, 32 * 1024) } catch (_: Throwable) { continue }
                byHead.getOrPut(h) { ArrayList() }.add(f)
            }
            val byHash = HashMap<String, MutableList<File>>()
            for (sameHead in byHead.values) {
                if (sameHead.size < 2) continue
                for (f in sameHead) {
                    val h = try { sha256(f) } catch (_: Throwable) { continue }
                    byHash.getOrPut(h) { ArrayList() }.add(f)
                }
            }
            for (same in byHash.values) {
                if (same.size < 2) continue
                out.add(DuplicateGroup(
                    size = len,
                    files = same.map { FileItem(it.absolutePath, it.name, len, it.lastModified()) }
                        .sortedByDescending { it.modified }
                ))
                if (out.size >= 40) break
            }
            if (out.size >= 40) break
        }
        return out.sortedByDescending { it.canFree }
    }

    private fun sha256(f: File, maxBytes: Long = Long.MAX_VALUE): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(f).use { input ->
            val buf = ByteArray(64 * 1024)
            var total = 0L
            while (total < maxBytes) {
                val n = input.read(buf, 0, minOf(buf.size.toLong(), maxBytes - total).toInt())
                if (n <= 0) break
                md.update(buf, 0, n)
                total += n
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
