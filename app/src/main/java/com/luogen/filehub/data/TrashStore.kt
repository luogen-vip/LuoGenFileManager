package com.luogen.filehub.data

import android.content.Context
import com.luogen.filehub.model.FileItem
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 回收站：删除的文件先移动到应用私有目录 .trash，可还原 / 彻底删除 */
object TrashStore {

    fun dir(ctx: Context): File {
        val d = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, ".trash")
        if (!d.exists()) d.mkdirs()
        return d
    }

    private fun metaFile(ctx: Context) = File(dir(ctx), "trash.json")

    data class Entry(
        val id: String,
        val name: String,
        val origPath: String,
        val size: Long,
        val time: Long,
        val isDir: Boolean
    ) {
        fun toItem(ctx: Context): FileItem {
            val f = File(dir(ctx), id)
            val mime = TypeDetect.mimeOf(name)
            return FileItem(
                path = f.absolutePath, name = name, size = size, modified = time,
                isDir = isDir, mime = mime, id = id, extra = origPath
            )
        }
    }

    @Synchronized
    fun list(ctx: Context): List<Entry> {
        val f = metaFile(ctx)
        if (!f.exists()) return emptyList()
        val out = ArrayList<Entry>()
        try {
            val arr = JSONArray(f.readText())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(
                    Entry(
                        id = o.optString("id"),
                        name = o.optString("name"),
                        origPath = o.optString("orig"),
                        size = o.optLong("size"),
                        time = o.optLong("time"),
                        isDir = o.optBoolean("isDir")
                    )
                )
            }
        } catch (_: Exception) {
            // 索引读坏了：先留一份备份，别让下一次 save 把旧记录直接盖掉
            try {
                f.renameTo(File(f.parentFile, "trash.json.broken-" + System.currentTimeMillis()))
                // 只保留最近 2 份损坏索引，旧备份不能无限堆着占空间。
                f.parentFile?.listFiles()
                    ?.filter { it.name.startsWith("trash.json.broken-") }
                    ?.sortedByDescending { it.lastModified() }
                    ?.drop(2)
                    ?.forEach { it.delete() }
            } catch (_: Throwable) {}
        }
        return out.sortedByDescending { it.time }
    }

    @Synchronized
    private fun save(ctx: Context, list: List<Entry>): Boolean {
        val arr = JSONArray()
        list.forEach { e ->
            arr.put(
                JSONObject()
                    .put("id", e.id)
                    .put("name", e.name)
                    .put("orig", e.origPath)
                    .put("size", e.size)
                    .put("time", e.time)
                    .put("isDir", e.isDir)
            )
        }
        return AtomicWrite.text(metaFile(ctx), arr.toString())
    }

    /** 把文件移入回收站；成功返回 null，失败返回原因（人话） */
    @Synchronized
    fun moveToTrash(ctx: Context, src: File): String? {
        val path = src.absolutePath
        if (PathGuardCheck.locked(path)) return PathGuardCheck.reason(path)
        if (!src.exists()) return "文件已经不在了（可能刚被别处删掉）"
        val list = list(ctx).toMutableList()
        // 毫秒+随机数在批量删除时可能撞 ID，renameTo 会直接覆盖前一个文件（数据丢失）。
        // 用 UUID 保证唯一，落盘前再防一次已存在。
        var id = "t_" + java.util.UUID.randomUUID().toString()
        var target = File(dir(ctx), id)
        var guard = 0
        while (target.exists() && guard++ < 5) {
            id = "t_" + java.util.UUID.randomUUID().toString()
            target = File(dir(ctx), id)
        }
        val wasDir = src.isDirectory
        val dirStats = if (wasDir) treeStats(src) else null
        // 文件夹也要记真实占用：以前记 0，清理页显示“可释放 0 B”
        val size = if (wasDir) (dirStats?.second ?: 0L) else src.length()
        var copyErr = ""
        var movedByRename = false
        val moved = try {
            when {
                src.renameTo(target) -> { movedByRename = true; true }
                else -> {
                    val copied = copyRecursive(src, target)
                    if (copied) {
                        // 先核对回收站副本完整，再删源；即使源只删掉一部分，也绝不把完整副本删掉
                        val dirOkNow = if (wasDir && dirStats != null) treeStats(target) == dirStats else true
                        if (!dirOkNow || (!wasDir && target.length() != size)) {
                            copyErr = "回收站副本不完整，源文件保持原样"
                            false
                        } else {
                            deleteRecursive(src)
                            if (src.exists()) copyErr = "部分源文件没删掉（可能被占用），完整副本已放进回收站"
                            true
                        }
                    } else {
                        copyErr = "系统不让读取或写入（权限不足）"
                        false
                    }
                }
            }
        } catch (t: Throwable) {
            copyErr = t.message ?: "权限不足"
            false
        }
        if (!moved) {
            // 清掉可能残留的半成品，别留下一条“假回收站记录”
            try { if (target.exists()) deleteRecursive(target) } catch (_: Throwable) {}
            return if (copyErr.isNotEmpty()) "移不进去：$copyErr" else "移不进去：系统拒绝写入（可能没有权限或文件被占用）"
        }
        // 完整性校验只用于 copy 回退：rename 是同一文件系统改名，成功后 target 就是唯一副本。
        // 文件可能还在被别的 App 追加写入，大小变化不能当成“复制不完整”把唯一副本删掉。
        if (!movedByRename) {
            val dirOk = if (wasDir && dirStats != null) treeStats(target) == dirStats else true
            if (!target.exists() || (!wasDir && target.length() != size) || !dirOk) {
                try { if (target.exists()) deleteRecursive(target) } catch (_: Throwable) {}
                return "移不进去：复制结果不完整（可能存储空间不足）"
            }
        }
        list.add(
            Entry(
                id = id, name = src.name, origPath = src.absolutePath,
                size = size, time = System.currentTimeMillis(), isDir = wasDir
            )
        )
        if (!save(ctx, list)) {
            // 索引没写进去就等于没进回收站：把文件放回去；放不回去也绝不删唯一完好的副本
            val back = try { target.renameTo(src) } catch (_: Throwable) { false }
            if (!back) {
                val copiedBack = try { copyRecursive(target, src) } catch (_: Throwable) { false }
                if (!copiedBack) {
                    return "回收站记录写入失败，完整副本还在 ${target.absolutePath}，请勿清理该目录"
                }
            }
            return "移不进去：回收站记录写入失败"
        }
        return if (src.exists()) copyErr.ifEmpty { null } else null
    }

    private fun isLink(f: File): Boolean = FileOps.isSymlink(f)

    private fun copyRecursive(src: File, dst: File): Boolean {
        return try {
        // 绝不穿过符号链接复制：链接可能指向系统目录/其他用户文件，会把无关内容搬进回收站
        if (isLink(src)) return false
        if (src.isDirectory) {
            if (!dst.mkdirs() && !dst.isDirectory) return false
            var all = true
            (src.listFiles() ?: emptyArray()).forEach {
                if (!copyRecursive(it, File(dst, it.name))) all = false
            }
            all
        } else {
            dst.parentFile?.mkdirs()
            src.inputStream().use { ins -> dst.outputStream().use { fos -> ins.copyTo(fos) } }
            true
        }
        } catch (_: Throwable) { false }
    }

    /** 目录里到底有多少个文件、共多少字节：用来核对复制是否完整 */
    private fun treeStats(f: File, depth: Int = 0): Pair<Int, Long> {
        if (depth > 64 || !f.exists() || isLink(f)) return 0 to 0L
        if (!f.isDirectory) return 1 to f.length()
        var files = 0
        var bytes = 0L
        f.listFiles()?.forEach { k ->
            val (n, b) = treeStats(k, depth + 1)
            files += n
            bytes += b
        }
        return files to bytes
    }

    private fun deleteRecursive(f: File) {
        // 只删链接本身，不进入链接目标；否则一个指向相册的链接会把整本相册删掉
        if (!isLink(f) && f.isDirectory) f.listFiles()?.forEach { deleteRecursive(it) }
        f.delete()
    }

    /** 还原到原位置；返回 null 表示成功，否则返回失败原因 */
    @Synchronized
    fun restore(ctx: Context, entry: Entry): String? {
        val src = File(dir(ctx), entry.id)
        if (!src.exists()) {
            removeMeta(ctx, entry.id)
            return "回收站里的文件已经不在了"
        }
        val dest = File(entry.origPath)
        if (PathGuardCheck.locked(entry.origPath)) return PathGuardCheck.reason(entry.origPath)
        val parent = dest.parentFile
        if (parent == null) return "原路径无效：${entry.origPath}"
        try { parent.mkdirs() } catch (_: Throwable) {}
        if (!parent.canWrite()) {
            // 没有写入权限时仍尝试一次（有的机型 canWrite 判断不准）
        }
        val collision = dest.exists()
        val target = if (collision) uniqueFile(parent, dest.name) else dest
        var err = ""
        val ok = try {
            if (src.renameTo(target)) true
            else {
                copyRecursive(src, target).also { done ->
                    if (done) {
                        deleteRecursive(src)
                        if (src.exists()) err = "已还原，但回收站副本没删掉；请再点一次还原或手动清理"
                    } else {
                        // 直写被系统拦下时，走 MediaStore 兜底（Android 10+ 公共目录）
                        if (target.exists()) { try { target.delete() } catch (_: Throwable) {} }
                        // MediaStore 兜底只能写到原始路径：原位置已有同名文件时绝不能走这条，
                        // 否则会把用户现有的那个文件直接覆盖掉（还报“还原成功”）
                        if (!collision && copyViaMediaStore(ctx, src, entry.origPath, entry.name)) {
                            deleteRecursive(src)
                            true
                        } else false
                    }
                }
            }
        } catch (t: Throwable) {
            err = t.message ?: t.javaClass.simpleName
            false
        }
        if (ok && !target.exists()) {
            return "还原失败：写入后没找到该文件（可能没有该位置写入权限）"
        }
        if (ok && target.exists()) {
            // 复制回公共目录时 mtime 会变成“现在”；还原应保留删除前的时间，
            // 否则相册/排序里这个文件会突然跳到最前。
            try { if (!target.isDirectory && entry.time > 0) target.setLastModified(entry.time) } catch (_: Throwable) {}
            // 文件已经回到原位了，不能因为回收站副本没删干净就报“还原失败”，否则用户会重复还原出两份
            if (!src.exists()) {
                if (!removeMeta(ctx, entry.id)) return "文件已还原，但回收站记录没更新；请重试"
                return null
            }
            return "已还原到 ${target.absolutePath}；回收站副本没删干净，请手动清理"
        }
        return "还原失败" + if (err.isNotEmpty()) "：$err" else "（可能没有该位置写入权限）"
    }

    /** 通过 MediaStore 写入公共目录，绕开文件级写入限制 */
    private fun copyViaMediaStore(ctx: Context, src: File, origPath: String, name: String): Boolean {
        if (src.isDirectory) return false
        return try {
            val storageRoot = android.os.Environment.getExternalStorageDirectory().absolutePath
            val relDir = File(origPath).parentFile?.absolutePath?.removePrefix(storageRoot)?.trimStart('/') ?: ""
            val mime = TypeDetect.mimeOf(name).ifEmpty { "application/octet-stream" }
            val collection = when {
                relDir.startsWith("DCIM") -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                relDir.startsWith("Pictures") -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                relDir.startsWith("Movies") -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                relDir.startsWith("Music") -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                relDir.startsWith("Download") && android.os.Build.VERSION.SDK_INT >= 29 -> MediaStore.Downloads.EXTERNAL_CONTENT_URI
                else -> return false
            }
            val values = android.content.ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relDir.ifEmpty { "Download" })
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
            }
            val uri = ctx.contentResolver.insert(collection, values) ?: return false
            ctx.contentResolver.openOutputStream(uri)?.use { out ->
                src.inputStream().use { ins -> ins.copyTo(out) }
            } ?: return false
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                val done = android.content.ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                ctx.contentResolver.update(uri, done, null, null)
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun uniqueFile(dir: File, name: String): File {
        var f = File(dir, name)
        if (!f.exists()) return f
        val base = name.substringBeforeLast('.', name)
        val ext = if (name.contains('.')) "." + name.substringAfterLast('.') else ""
        var i = 1
        while (f.exists()) {
            f = File(dir, "$base($i)$ext")
            i++
        }
        return f
    }

    /** 彻底删除；只有磁盘上真的删掉了才移除索引，返回是否成功 */
    @Synchronized
    fun deletePermanent(ctx: Context, entry: Entry): Boolean {
        val f = File(dir(ctx), entry.id)
        if (f.exists()) deleteRecursive(f)
        if (f.exists()) return false
        return removeMeta(ctx, entry.id)
    }

    @Synchronized
    private fun removeMeta(ctx: Context, id: String): Boolean {
        val list = list(ctx).filterNot { it.id == id }
        return save(ctx, list)
    }

    @Synchronized
    fun clear(ctx: Context) {
        // 先确认空索引写盘成功，再删文件；反过来失败会把记录变成指向空文件的幽灵
        val old = list(ctx)
        if (!save(ctx, emptyList())) return
        old.forEach { deleteRecursive(File(dir(ctx), it.id)) }
    }

    fun totalSize(ctx: Context): Long = list(ctx).sumOf { it.size }
}

/** TrashStore 用的轻量系统目录判定（与 ui/PathGuard 同一套规则，避免数据层依赖界面层） */
object PathGuardCheck {
    private val roots = listOf(
        "/data/app", "/data/data", "/data/user", "/data/dalvik-cache", "/data/misc",
        "/data/local", "/data/adb", "/data/system", "/data/tombstones",
        "/system", "/system_ext", "/product", "/vendor", "/odm", "/apex", "/root"
    )
    fun locked(path: String): Boolean {
        val p = path.trim().lowercase()
        if (p.isEmpty()) return false
        return roots.any { p == it || p.startsWith("$it/") }
    }
    fun reason(path: String): String {
        val p = path.trim().lowercase()
        return when {
            p.startsWith("/data/app") ->
                "这是系统安装目录里的安装包（安装后由系统保管），只有系统能读写：本应用打不开、也删不掉。想把应用移除，请到「应用 → 已安装」点它的「卸载」。"
            p.startsWith("/data/") ->
                "这是应用的私有目录（/data/…），系统不允许本应用读取，所以打不开也删不掉。"
            else ->
                "这是系统分区里的文件，普通应用没有读写权限，打不开也删不掉。"
        }
    }
}
