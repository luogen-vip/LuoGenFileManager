package com.luogen.filehub.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.luogen.filehub.model.FileItem
import java.io.File

object FileOps {

    /**
     * 给系统安装器/别的应用的 content:// 地址：
     * 先用 FileProvider（应用私有目录、主存储 Download 等）；
     * U 盘/OTG/SD 卡这类 FileProvider 覆盖不到的卷，退回我们自己的 DocumentsProvider。
     * 两者都是 content://，系统安装器都能读，不再要求用户先复制到 Download。
     */
    private fun contentUriFor(ctx: Context, f: File): Uri? {
        return try {
            FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", f)
        } catch (_: Throwable) {
            try {
                com.luogen.filehub.provider.FileHubProvider.uriFor(ctx, f)
            } catch (_: Throwable) {
                null
            }
        }
    }

    /** 最近一次复制/移动的失败原因（全成功时为 null），给界面提示用 */
    var lastOpError: String? = null
        private set

    /** dest 是否在 src 里面（含 src 自身），用来挡住“把文件夹复制/移动到它自己里” */
    private fun inside(child: File, parent: File): Boolean = try {
        val c = child.canonicalPath
        val p = parent.canonicalPath
        c == p || c.startsWith(p + File.separator)
    } catch (_: Throwable) {
        false
    }

    /** 两个 File 是否同一个 inode（大小写不敏感的系统上 a.txt / A.txt 就是同一个） */
    private fun sameFile(a: File, b: File): Boolean = try {
        val x = android.system.Os.stat(a.absolutePath)
        val y = android.system.Os.stat(b.absolutePath)
        x.st_dev == y.st_dev && x.st_ino == y.st_ino
    } catch (_: Throwable) { false }

    fun uniqueTarget(dir: File, rawName: String): File {
        val name = NameSanitizer.file(rawName, "文件")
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

    fun copyRecursive(src: File, dst: File, onBytes: (Long) -> Unit = {}): Boolean {
        return try {
        // 符号链接只处理链接本身：直接 inputStream 会穿透到目标，可能把系统目录整棵复制出来
        if (isLink(src)) return false
        if (src.isDirectory) {
            if (!dst.mkdirs() && !dst.isDirectory) return false
            var all = true
            (src.listFiles() ?: emptyArray()).forEach {
                if (!copyRecursive(it, File(dst, it.name), onBytes)) all = false
            }
            all
        } else {
            dst.parentFile?.mkdirs()
            src.inputStream().use { ins ->
                dst.outputStream().use { fos ->
                    val buf = ByteArray(128 * 1024)
                    var r = ins.read(buf)
                    while (r > 0) {
                        fos.write(buf, 0, r)
                        onBytes(r.toLong())
                        r = ins.read(buf)
                    }
                }
            }
            true
        }
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * 符号链接：isDirectory 会“穿透”链接，递归删/算大小时会跑到链接指向的真实目录，
     * 轻则统计出别人的空间，重则把目标目录里的文件一起删掉；指向父目录的链接还会无限递归撑爆栈。
     * 判断办法：解析后的真实路径和字面路径不同，就当成链接，只处理链接本身、绝不穿进去。
     */
    fun isSymlink(f: File): Boolean = try {
        // /sdcard、/storage/emulated 本身就是软链，canonicalPath 一定和 absolutePath 不同，
        // 用 canonical 判断会把整个外部存储都当成“链接”，从而删除/统计全部失效。
        // lstat 只看这个路径自身，不解引用目标。
        (android.system.Os.lstat(f.absolutePath).st_mode and 0xF000) == 0xA000
    } catch (_: Throwable) { false }

    private fun isLink(f: File): Boolean = isSymlink(f)

    fun deleteRecursive(f: File): Boolean {
        if (f.isDirectory && !isLink(f)) f.listFiles()?.forEach { deleteRecursive(it) }
        return f.delete()
    }

    fun sizeOf(f: File): Long = if (f.isDirectory && !isLink(f)) {
        var s = 0L
        f.listFiles()?.forEach { s += sizeOf(it) }
        s
    } else f.length()

    /** 文件夹真实总大小；读不到（权限/路径消失）返回 null，避免把 0 B 当成真实大小 */
    fun sizeOfOrNull(f: File, depth: Int = 0): Long? {
        if (depth > 64 || !f.exists()) return null
        if (!f.isDirectory || isLink(f)) return f.length()
        val kids = try { f.listFiles() } catch (_: Throwable) { null } ?: return null
        var total = 0L
        for (k in kids) {
            val part = sizeOfOrNull(k, depth + 1) ?: return null
            total += part
        }
        return total
    }

    fun copy(items: List<FileItem>, destDir: File, onProgress: (Long, Long, String) -> Unit = { _, _, _ -> }): Int {
        lastOpError = null
        val total = items.sumOf { sizeOf(File(it.path)) }
        var done = 0L
        var ok = 0
        items.forEach { item ->
            val src = File(item.path)
            if (!src.exists()) return@forEach
            if (src.isDirectory && inside(destDir, src)) {
                lastOpError = "不能把文件夹复制到它自己里面"
                return@forEach
            }
            val target = uniqueTarget(destDir, src.name)
            val before = done
            val success = copyRecursive(src, target) { b ->
                done += b
                onProgress(done, total, src.name)
            }
            if (success) ok++ else {
                done = before
                lastOpError = "有文件没复制完（可能是空间不足或权限被拒）"
                try { deleteRecursive(target) } catch (_: Throwable) {}
            }
        }
        return ok
    }

    fun move(items: List<FileItem>, destDir: File, onProgress: (Long, Long, String) -> Unit = { _, _, _ -> }): Int {
        lastOpError = null
        var ok = 0
        items.forEach { item ->
            val src = File(item.path)
            if (!src.exists()) return@forEach
            // 移到“当前目录”就是原地不动；以前这里拿文件路径和目录路径比，永远不相等，
            // 结果原地“移动”反而生成 name (1)。必须比较父目录。
            val sameParent = try {
                src.parentFile?.canonicalPath == destDir.canonicalPath
            } catch (_: Throwable) {
                src.parentFile?.absolutePath == destDir.absolutePath
            }
            if (sameParent) return@forEach
            if (src.isDirectory && inside(destDir, src)) {
                lastOpError = "不能把文件夹移动到它自己里面"
                return@forEach
            }
            val target = uniqueTarget(destDir, src.name)
            if (inside(target, src)) {
                lastOpError = "目标位置在源文件夹里面，已跳过"
                return@forEach
            }
            if (src.renameTo(target)) {
                ok++
                Prefs.moveOriginal(item.path, target.absolutePath)
                if (Prefs.isFav(item.path)) {
                    Prefs.removeFav(item.path)
                    Prefs.addFav(target.absolutePath)
                }
            } else {
                val success = copyRecursive(src, target) { }
                if (success) {
                    // 复制成功不等于移动成功：源文件被占用/写保护时删不掉，不能报“已移动”，
                    // 更不能把收藏和原路径改到目标，否则用户会看到两份且不知道哪份是新的
                    val removed = deleteRecursive(src) && !src.exists()
                    if (removed) {
                        Prefs.moveOriginal(item.path, target.absolutePath)
                        if (Prefs.isFav(item.path)) {
                            Prefs.removeFav(item.path)
                            Prefs.addFav(target.absolutePath)
                        }
                        ok++
                    } else {
                        lastOpError = "已复制到目标，但原文件没删掉（可能被占用或只读）：两份都保留，请手动确认"
                    }
                } else {
                    lastOpError = "有文件没复制完，源文件已保留（可能是空间不足或权限被拒）"
                    try { deleteRecursive(target) } catch (_: Throwable) {}
                }
            }
        }
        return ok
    }

    /** 最近一次移入回收站的失败原因（全成功时为 null） */
    var lastTrashError: String? = null
        private set

    fun deleteToTrash(ctx: Context, items: List<FileItem>): Int {
        var ok = 0
        var err: String? = null
        items.forEach { item ->
            val src = File(item.path)
            // 幽灵记录（文件早没了、媒体库还挂着）：直接清索引，不能提示“文件不存在”卡住
            if (!src.exists()) {
                purgeIndex(ctx, item.path)
                ok++
                Prefs.removeFav(item.path)
                return@forEach
            }
            val r = TrashStore.moveToTrash(ctx, src)
            if (r == null) {
                ok++
                Prefs.removeFav(item.path)
                purgeIndex(ctx, item.path)
            } else if (err == null) {
                err = r
            }
        }
        lastTrashError = err
        // 删完立刻让系统媒体库重新核对这几条：不通知的话索引里还挂着旧记录，
        // 列表会继续显示已经不存在的文件（再点删除就报“文件不存在”）
        if (ok > 0) {
            try {
                val paths = items.map { it.path }.toTypedArray()
                android.media.MediaScannerConnection.scanFile(ctx, paths, null, null)
            } catch (_: Throwable) { }
        }
        return ok
    }

    /** 从系统媒体库删掉这条记录（按绝对路径匹配，只删这一条，不扫全库） */
    fun purgeIndex(ctx: Context, path: String) {
        try {
            val uri = android.provider.MediaStore.Files.getContentUri("external")
            val where = android.provider.MediaStore.MediaColumns.DATA + "=?"
            ctx.contentResolver.delete(uri, where, arrayOf(path))
        } catch (_: Throwable) {}
    }

    fun deletePermanent(items: List<FileItem>, ctx: Context? = null): Int {
        // 清理页/保险箱会省略 ctx；不能因此跳过 MediaStore 清理，否则相册分类出现幽灵条目。
        val c = ctx ?: Prefs.appCtx
        var ok = 0
        items.forEach { item ->
            val f = File(item.path)
            if (!f.exists()) { c?.let { purgeIndex(it, item.path) }; return@forEach }
            if (deleteRecursive(f)) {
                ok++
                Prefs.removeFav(item.path)
                c?.let { purgeIndex(it, item.path) }
            }
        }
        return ok
    }

    /** 改名成功后通知界面：把列表里这一条立刻换成新名字，不用等重新扫描 */
    var onRenamed: ((oldPath: String, newPath: String) -> Unit)? = null

    /** 重命名，返回错误信息（成功返回 null） */
    fun rename(item: FileItem, newName: String): String? {
        val src = File(item.path)
        if (!src.exists()) return "文件不存在"
        val clean = newName.trim()
        if (clean.isEmpty()) return "名称不能为空"
        if (clean.contains('/') || clean.contains('\\')) return "名称不能包含斜杠"
        if (clean == src.name) return null
        val target = File(src.parentFile, clean)
        if (target.exists()) {
            // 大小写不敏感的文件系统（FAT / 手机内部存储）上，a.txt → A.txt 会被判“已存在”，
            // 但这其实是同一个文件：必须经临时名绕一圈，否则用户永远改不了大小写
            if (!sameFile(src, target)) return "同目录下已存在同名文件"
            Prefs.rememberOriginal(src.absolutePath, src.name)
            val tmp = File(src.parentFile, ".lgx-rename-" + System.nanoTime())
            if (!src.renameTo(tmp)) return "重命名失败（可能被占用或没有权限）"
            if (!tmp.renameTo(target)) {
                try { tmp.renameTo(src) } catch (_: Throwable) {}
                return "重命名失败（可能被占用或没有权限）"
            }
            Prefs.moveOriginal(item.path, target.absolutePath)
            if (Prefs.isFav(item.path)) {
                Prefs.removeFav(item.path)
                Prefs.addFav(target.absolutePath)
            }
            afterRename(item.path, target.absolutePath)
            return null
        }
        // 第一次改名时把真实原名记下来，后面“恢复默认名”才有依据
        Prefs.rememberOriginal(src.absolutePath, src.name)
        if (!src.renameTo(target)) return "重命名失败（可能被占用或没有权限）"
        Prefs.moveOriginal(item.path, target.absolutePath)
        if (Prefs.isFav(item.path)) {
            Prefs.removeFav(item.path)
            Prefs.addFav(target.absolutePath)
        }
        afterRename(item.path, target.absolutePath)
        return null
    }

    /** 改名/恢复默认名之后统一收尾：记映射、让媒体库重新登记、通知界面就地更新 */
    private fun afterRename(oldPath: String, newPath: String) {
        try { Prefs.recordRename(oldPath, newPath) } catch (_: Throwable) {}
        try { Prefs.scanPaths(oldPath, newPath) } catch (_: Throwable) {}
        try { onRenamed?.invoke(oldPath, newPath) } catch (_: Throwable) {}
    }

    /** 这个文件「恢复默认名」之后应该叫什么（不真的改，只算） */
    fun defaultNameOf(item: FileItem): String {
        val f = File(item.path)
        val orig = Prefs.originalOf(item.path) ?: item.name
        val realExt = try { TypeDetect.detectDeep(f) } catch (_: Throwable) { null }
        val origExt = orig.substringAfterLast('.', "")
        return if (origExt.isEmpty() && realExt != null) "$orig.$realExt" else orig
    }

    /** 改名后同步收藏、原始名记录里那条路径 */
    private fun remapPath(oldPath: String, newPath: String) {
        try { Prefs.moveOriginal(oldPath, newPath) } catch (_: Throwable) {}
        try {
            if (Prefs.isFav(oldPath)) { Prefs.removeFav(oldPath); Prefs.addFav(newPath) }
        } catch (_: Throwable) {}
    }

    /** 恢复默认名（原名 + 用文件头识别真实类型修正后缀）；成功或本来就是默认名返回 null */
    fun restoreDefault(item: FileItem): String? {
        val f = File(item.path)
        if (!f.exists()) return "文件不存在"
        val targetName = defaultNameOf(item)
        if (targetName == f.name) return null
        if (targetName.contains('/') || targetName.contains('\\')) return "原名里有非法字符"
        val target = File(f.parentFile, targetName)
        if (target.exists() && target.absolutePath != f.absolutePath) {
            // FAT/exFAT 大小写不敏感：photo.JPG → photo.jpg 是同一个 inode，
            // 不能当成“另一个文件”生成 photo(1).jpg；经临时名绕一圈即可
            if (sameFile(f, target)) {
                val tmp = File(f.parentFile, ".lgx-case-" + System.nanoTime())
                if (!f.renameTo(tmp)) return "恢复失败（可能被占用或没有权限）"
                if (!tmp.renameTo(target)) {
                    try { tmp.renameTo(f) } catch (_: Throwable) {}
                    return "恢复失败（可能被占用或没有权限）"
                }
                remapPath(f.absolutePath, target.absolutePath)
                afterRename(f.absolutePath, target.absolutePath)
                return null
            }
            val parent = f.parentFile ?: return "恢复失败（找不到父目录）"
            val n = uniqueTarget(parent, targetName)
            if (!f.renameTo(n)) return "恢复失败（可能被占用或没有权限）"
            remapPath(f.absolutePath, n.absolutePath)
            afterRename(f.absolutePath, n.absolutePath)
            return null
        }
        if (!f.renameTo(target)) return "恢复失败（可能被占用或没有权限）"
        remapPath(f.absolutePath, target.absolutePath)
        afterRename(f.absolutePath, target.absolutePath)
        return null
    }

    /** 绝对不能用的字符：/ 是路径分隔符，用了一定出错；其余符号看存储格式，先让试 */
    private val HARD_BAD = charArrayOf('/')
    /** 部分存储格式（SD 卡 FAT/exFAT）不认这些，内置存储一般没问题：只提醒，不拦 */
    private val SOFT_BAD = charArrayOf(':', '*', '?', '"', '<', '>', '|', '\\')

    /** 是不是安卓的“外部存储”（/storage/emulated/0 那一套）：这里的名字要兼容 FAT，符号会被底层拒绝 */
    fun onExternalStorage(dir: File): Boolean {
        val p = dir.absolutePath
        return p.startsWith("/storage/") || p.startsWith("/sdcard") ||
            p.startsWith("/mnt/media_rw/") || p == "/sdcard"
    }

    /** 路径里某一段带 FAT 不接受的符号（典型是冒号）：这种目录能建出来，但里面写文件必 EPERM */
    fun pathHasBadChars(path: String): String? {
        val bad = SOFT_BAD.filter { path.contains(it) }
        return if (bad.isEmpty()) null else bad.joinToString(" ")
    }

    /** 硬性不能用的名字；能用返回 null */
    fun nameProblem(dir: File, name: String, isFolder: Boolean): String? {
        val clean = name.trim()
        if (clean.isEmpty()) return "名字不能为空"
        if (HARD_BAD.any { clean.contains(it) }) return "名字里不能有 /（那是文件夹分隔符）"
        if (clean.any { it.code < 32 }) return "名字里不能有换行、制表符这类控制字符"
        if (clean == "." || clean == "..") return "这个名字系统要自己用，换一个吧"
        if (clean.length > 200) return "名字太长了，尽量控制在 200 个字以内"
        // 外部存储（手机存储/SD 卡）底层按 FAT 规则校验：冒号这类符号能建出文件夹，但里面的文件写不进去（EPERM）
        if (onExternalStorage(dir)) {
            val soft = SOFT_BAD.filter { clean.contains(it) }
            if (soft.isNotEmpty()) {
                return "安卓外部存储不允许文件名里有 ${soft.joinToString(" ")}：这种文件夹能建出来，但里面再放文件就会报 EPERM 写不进去。把它们换成中文符号（比如 ：）或直接去掉再试"
            }
        }
        val f = File(dir, clean)
        if (f.exists()) {
            return when {
                f.isDirectory && !isFolder -> "这个位置已经有同名文件夹「$clean」，文件和文件夹不能同名，换个名字吧"
                !f.isDirectory && isFolder -> "这个位置已经有同名文件「$clean」，文件和文件夹不能同名，换个名字吧"
                isFolder -> "同名文件夹已存在，换个名字吧"
                else -> "同名文件已存在，换个名字吧"
            }
        }
        return null
    }

    /** 名字里带了“看情况”的符号：给一句提醒，但不拦着（内置存储多半能建） */
    fun nameSoftWarning(name: String): String? {
        val clean = name.trim()
        val bad = SOFT_BAD.filter { clean.contains(it) }
        if (bad.isEmpty()) return null
        return "名字里有 ${bad.joinToString(" ")}：手机内置存储一般能建，SD 卡/U盘这类 FAT 格式不允许，建不成我会直接告诉你原因"
    }

    /** 建文件夹；失败时给具体原因（名字不合法 / 同名 / 没权限），不再一律说没权限 */
    fun createFolderEx(dir: File, name: String): Pair<File?, String?> {
        nameProblem(dir, name, true)?.let { return null to it }
        val clean = name.trim()
        val f = File(dir, clean)
        val ok = try { dir.mkdirs(); f.mkdirs() || f.isDirectory } catch (_: Throwable) { false }
        return if (ok) f to null else null to createFailReason(dir, clean)
    }

    fun createFileEx(dir: File, name: String, content: String = ""): Pair<File?, String?> {
        nameProblem(dir, name, false)?.let { return null to it }
        val clean = name.trim()
        val f = File(dir, clean)
        return try {
            dir.mkdirs()
            if (!AtomicWrite.text(f, content)) throw java.io.IOException("写入失败")
            f to null
        } catch (t: Throwable) {
            try { f.delete() } catch (_: Throwable) {}
            null to createFailReason(dir, clean, t)
        }
    }

    /** 创建失败的真正原因：名字带符号被存储格式拒绝 / 目录没写权限 */
    private fun createFailReason(dir: File, clean: String, t: Throwable? = null): String {
        pathHasBadChars(dir.absolutePath)?.let { bad ->
            return "所在文件夹的名字里有 $bad —— 安卓外部存储不允许这类符号，所以这个文件夹里写不进任何东西。把文件夹改名（把 $bad 换成中文符号，比如 ：）再试"
        }
        val soft = SOFT_BAD.filter { clean.contains(it) }
        if (soft.isNotEmpty()) {
            return "这个名字里的 ${soft.joinToString(" ")} 不被当前存储位置接受（文件夹能建出来，但里面的文件会写不进去），换成中文符号或去掉再试"
        }
        if (!dir.canWrite()) {
            return "这个目录没有写入权限（请确认已授予「所有文件访问权限」）"
        }
        return "写入失败：${t?.message ?: "系统拒绝了这次创建"}"
    }

    fun createFolder(dir: File, name: String): File? {
        val clean = name.trim()
        if (clean.isEmpty()) return null
        val f = File(dir, clean)
        if (f.exists()) return null
        return if (dir.mkdirs() || f.mkdirs()) f else null
    }

    fun share(ctx: Context, items: List<FileItem>) {
        val uris = ArrayList<Uri>()
        items.forEach { item ->
            val f = File(item.path)
            if (f.exists() && !f.isDirectory) {
                try {
                    contentUriFor(ctx, f)?.let { uris.add(it) }
                } catch (_: Throwable) {}
            }
        }
        if (uris.isEmpty()) return
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                putExtra(Intent.EXTRA_STREAM, uris[0])
                type = items.firstOrNull()?.mime?.ifEmpty { "*/*" } ?: "*/*"
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                type = "*/*"
            }
        }
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(Intent.createChooser(intent, "分享到").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun openWith(ctx: Context, path: String, mime: String = "") {
        val f = File(path)
        if (!f.exists()) return
        val uri = contentUriFor(ctx, f) ?: return
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime.ifEmpty { TypeDetect.mimeOf(f.name) })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            ctx.startActivity(intent)
        } catch (_: Throwable) {
            // 没有可用应用
        }
    }

    /** 转给别的应用打开，但把“自己”从候选里排除，避免选来选去又回到本应用 */
    fun openWithOther(ctx: Context, path: String, mime: String = ""): Boolean {
        val f = File(path)
        if (!f.exists()) return false
        val uri = contentUriFor(ctx, f) ?: return false
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime.ifEmpty { TypeDetect.mimeOf(f.name) })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                putExtra(
                    Intent.EXTRA_EXCLUDE_COMPONENTS,
                    arrayOf(android.content.ComponentName(ctx, com.luogen.filehub.ui.MainActivity::class.java))
                )
            } catch (_: Throwable) {}
        }
        return try {
            ctx.startActivity(intent)
            true
        } catch (_: Throwable) {
            false
        }
    }

    /** 安装 APK：未开启“安装未知应用”时先跳设置 */
    /** 安装 APK；成功返回 null，失败返回原因（人话），不再一律说“请授权” */
    fun installApkWhy(ctx: Context, path: String): String? {
        val f = File(path)
        if (PathGuardCheck.locked(path)) {
            return if (f.canRead())
                "这是系统里正在使用的安装包，应用本身已经装好了，不能直接安装。想重装或备份，请用「提取安装包」复制一份到 Download。"
            else
                "这个安装包在系统安装目录里，本应用读不到，装不了。想重装请用「提取安装包」。"
        }
        if (!f.exists()) return "这个安装包已经不在了（可能被移动或删除）"
        if (!f.canRead()) return "没有读取这个安装包的权限，装不了"
        // 单独一个 split APK 绝不能交给系统安装器：系统只会报
        // INSTALL_FAILED_MISSING_SPLIT（缺分包）。要么装完整容器，要么明确拒绝。
        val peek = ManifestPeek.read(f)
        if (peek?.split?.isNotBlank() == true) {
            return "这是分包 APK（${peek.split}），不能单独安装；请选择完整的 APKS / XAPK / APKM 一起安装"
        }
        if (peek?.requiredSplitTypes?.isNotBlank() == true) {
            return "这个基础安装包需要配套分包（${peek.requiredSplitTypes}），单独安装会缺分包；请选择完整容器安装"
        }
        if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
            try {
                ctx.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Throwable) {}
            return "已跳转授权，请允许安装未知应用后再点一次"
        }
        val uri = contentUriFor(ctx, f)
            ?: return "这个位置的文件没法交给系统安装器。把它复制到 Download 后再装。"
        val intent = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
            data = uri
            putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
            putExtra(Intent.EXTRA_INSTALLER_PACKAGE_NAME, ctx.packageName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            ctx.startActivity(intent)
            null
        } catch (_: Throwable) {
            "系统安装器没响应（可能没有可用的安装程序）"
        }
    }

    /**
     * 第三条通道：ACTION_INSTALL_PACKAGE。
     * 它直接进系统安装器，不经过「用文件打开 APK」那条链路，
     * 荣耀/华为把「未备案 / 境外应用」提示挂在文件打开链路上的时候，这条路常常不触发。
     */
    fun installApkViaInstaller(ctx: Context, path: String): Boolean {
        val f = File(path)
        if (!f.exists()) return false
        if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) return false
        val uri = contentUriFor(ctx, f) ?: return false
        val intent = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
            data = uri
            putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
            putExtra(Intent.EXTRA_INSTALLER_PACKAGE_NAME, ctx.packageName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            ctx.startActivity(intent)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun installApk(ctx: Context, path: String): Boolean {
        val f = File(path)
        if (!f.exists()) return false
        val peek = ManifestPeek.read(f)
        if (peek?.split?.isNotBlank() == true) {
            android.widget.Toast.makeText(ctx, "这是分包 APK（${peek.split}），不能单独安装；请选择完整的 APKS / XAPK / APKM", android.widget.Toast.LENGTH_LONG).show()
            return false
        }
        if (peek?.requiredSplitTypes?.isNotBlank() == true) {
            android.widget.Toast.makeText(ctx, "这个基础安装包需要配套分包（${peek.requiredSplitTypes}），单独装会缺分包；请选择完整容器", android.widget.Toast.LENGTH_LONG).show()
            return false
        }
        if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
            try {
                ctx.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Throwable) {}
            return false
        }
        val uri = contentUriFor(ctx, f) ?: return false
        val intent = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
            data = uri
            putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
            putExtra(Intent.EXTRA_INSTALLER_PACKAGE_NAME, ctx.packageName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            ctx.startActivity(intent)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun uninstall(ctx: Context, packageName: String) {
        try {
            val intent = Intent(Intent.ACTION_DELETE, Uri.parse("package:$packageName"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(intent)
        } catch (_: Throwable) {}
    }

    fun openAppInfo(ctx: Context, packageName: String) {
        try {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(intent)
        } catch (_: Throwable) {}
    }

    /** 返回 null 表示成功，否则是给用户看的具体失败原因 */
    fun launchApp(ctx: Context, packageName: String): String? {
        return try {
            val intent = ctx.packageManager.getLaunchIntentForPackage(packageName)
                ?: return "这个应用没有可打开的界面：它属于系统底层服务（如音频/蓝牙/网络等后台服务），不是普通应用，无法直接启动"
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(intent)
            null
        } catch (t: Throwable) {
            "打开失败：${t.message ?: "系统拒绝启动该应用"}"
        }
    }
}
