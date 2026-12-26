package com.luogen.filehub.provider

import android.content.ContentResolver
import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.util.Base64
import android.webkit.MimeTypeMap
import com.luogen.filehub.data.FileRepo
import java.io.File
import java.io.FileNotFoundException

/**
 * 让「罗根文件管家」出现在系统的文件选择器里（安全框架 SAF）。
 *
 * 效果：别的应用点“上传 / 打开文档 / 选择文件”时，左侧来源列表里会多出「罗根文件管家」，
 * 点进去能看到手机里的文件夹和文件，选中后直接把文件交给对方应用（content:// 授权，不复制）。
 *
 * 权限：只用 MANAGE_DOCUMENTS 作为提供方权限，只有系统选择器能调用，别的 App 拿不到。
 * 可访问范围：只开放 /storage 下的真实文件（含 SD 卡），拒绝任何越界路径。
 */
class FileHubProvider : DocumentsProvider() {

    companion object {
        private const val ROOT_ID = "luogen"
        private const val DOC_ROOT = "root"
        private val DEFAULT_PROJECTION = arrayOf(
            Document.COLUMN_DOCUMENT_ID,
            Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE,
            Document.COLUMN_LAST_MODIFIED,
            Document.COLUMN_FLAGS,
            Document.COLUMN_SUMMARY
        )

        /** SAF 选择器里给 APK 附上真实版本号：同名/哈希名的安装包一眼能分清哪个最新 */
        private val versionCache = object : android.util.LruCache<String, String>(32) {}
        private fun apkVersion(f: File): String {
            if (f.isDirectory || !f.name.endsWith(".apk", true)) return ""
            val key = f.absolutePath + "|" + f.length() + "|" + f.lastModified()
            versionCache.get(key)?.let { return it }
            val v = try {
                val peek = com.luogen.filehub.data.ManifestPeek.read(f)
                peek?.versionName.orEmpty().ifBlank {
                    peek?.versionCode?.toString().orEmpty()
                }
            } catch (_: Throwable) { "" }
            if (v.isNotBlank()) versionCache.put(key, v)
            return v
        }

        /** 给别的 App 用的文件地址（SD 卡等 FileProvider 覆盖不到的路径走这里） */
        fun uriFor(ctx: android.content.Context, f: File): android.net.Uri {
            val id = Base64.encodeToString(f.absolutePath.toByteArray(Charsets.UTF_8), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            return DocumentsContract.buildDocumentUri(ctx.packageName + ".documents", id)
        }
    }

    // ---------------- 编码 ----------------

    private fun encode(f: File): String =
        Base64.encodeToString(f.absolutePath.toByteArray(Charsets.UTF_8), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    private fun decode(id: String): File {
        val raw = String(Base64.decode(id, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING), Charsets.UTF_8)
        return File(raw)
    }

    /** 只允许访问外部存储里的真实文件，防止路径穿越到应用私有目录 */
    private fun allowed(f: File): Boolean {
        val p = try { f.canonicalPath } catch (_: Throwable) { f.absolutePath }
        // U 盘/OTG 的卷经常是 /storage/XXXX-XXXX 的软链，canonicalPath 会落到 /mnt/media_rw；
        // 这两个前缀都要放行，否则系统安装器拿到 uri 后 openDocument 会失败
        return p.startsWith("/storage/") || p.startsWith("/mnt/media_rw/") ||
            p == Environment.getExternalStorageDirectory().canonicalPath
    }

    private fun fileOf(documentId: String): File {
        if (documentId == DOC_ROOT) return Environment.getExternalStorageDirectory()
        val f = decode(documentId)
        if (!allowed(f)) throw FileNotFoundException("不允许访问：${f.absolutePath}")
        if (!f.exists()) throw FileNotFoundException("文件不存在：${f.absolutePath}")
        return f
    }

    private fun mimeOf(f: File): String {
        if (f.isDirectory) return Document.MIME_TYPE_DIR
        val name = f.name
        val ext = name.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }

    // ---------------- 根目录 ----------------

    override fun queryRoots(projection: Array<out String>?): Cursor {
        val base = projection ?: arrayOf(
            Root.COLUMN_ROOT_ID, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_TITLE,
            Root.COLUMN_FLAGS, Root.COLUMN_ICON, Root.COLUMN_SUMMARY, Root.COLUMN_AVAILABLE_BYTES
        )
        // 一定要带上 mime_types 列：告诉系统“这个来源什么类型都能给”。
        // 少了它，带类型过滤的“打开文档”里这个来源会被系统判成不支持该类型而不列出来。
        val cols = if (base.contains(Root.COLUMN_MIME_TYPES)) base
        else (base.toList() + Root.COLUMN_MIME_TYPES).toTypedArray()
        val c = MatrixCursor(cols)
        val primary = Environment.getExternalStorageDirectory()
        // 主存储必须注册成系统 DocumentsUI 的一个来源：
        // 别的 App 用 ACTION_OPEN_DOCUMENT + 类型过滤（选图片、选 PDF）时，系统是拿
        // 提供方的 root 列表当侧边栏的；之前只注册了 SD 卡那一卷，没有 SD 卡的手机上
        // 侧栏里就完全没有“罗根文件管家”，于是“一有过滤就看不到我们”。
        // 点这个来源进的是系统渲染的文件网格（所有 DocumentsProvider 都这样），
        // 但文件是罗根这边给的，选中后同样直接交出 content:// 地址。
        try {
            val pid = encode(primary)
            val names = c.columnNames
            val row = c.newRow()
            // 调用方要的列不一定齐全，缺的列直接跳过——不能让某一列不存在把整个来源搞没
            fun put(k: String, v: Any?) {
                if (names.contains(k)) row.add(k, v)
            }
            put(Root.COLUMN_ROOT_ID, ROOT_ID + ":primary")
            put(Root.COLUMN_DOCUMENT_ID, pid)
            put(Root.COLUMN_TITLE, "罗根文件管家")
            put(Root.COLUMN_SUMMARY, "手机存储 · 全部文件")
            put(Root.COLUMN_ICON, com.luogen.filehub.R.mipmap.ic_launcher)
            put(
                Root.COLUMN_FLAGS,
                Root.FLAG_LOCAL_ONLY or Root.FLAG_SUPPORTS_CREATE or Root.FLAG_SUPPORTS_IS_CHILD
            )
            put(Root.COLUMN_MIME_TYPES, "*/*")
            put(Root.COLUMN_AVAILABLE_BYTES, primary.usableSpace)
        } catch (_: Throwable) {
        }
        // SD 卡等第二存储卷也单独列一个来源，方便直接选
        try {
            val sm = context?.getSystemService(StorageManager::class.java)
            sm?.storageVolumes?.forEach { v ->
                val dir: File? = try {
                    if (android.os.Build.VERSION.SDK_INT >= 30) v.directory else {
                        val m = v.javaClass.getMethod("getPathFile")
                        m.invoke(v) as? File
                    }
                } catch (_: Throwable) { null }
                if (dir != null && dir.exists() && dir.absolutePath != primary.absolutePath &&
                    v.state == Environment.MEDIA_MOUNTED
                ) {
                    val id = encode(dir)
                    c.newRow()
                        .add(Root.COLUMN_ROOT_ID, ROOT_ID + ":" + id)
                        .add(Root.COLUMN_DOCUMENT_ID, id)
                        .add(Root.COLUMN_TITLE, "罗根文件管家（SD 卡）")
                        .add(Root.COLUMN_SUMMARY, v.getDescription(context))
                        .add(Root.COLUMN_ICON, com.luogen.filehub.R.mipmap.ic_launcher)
                        .add(Root.COLUMN_FLAGS, Root.FLAG_SUPPORTS_CREATE or Root.FLAG_SUPPORTS_IS_CHILD or Root.FLAG_LOCAL_ONLY)
                        .add(Root.COLUMN_MIME_TYPES, "*/*")
                        .add(Root.COLUMN_AVAILABLE_BYTES, dir.usableSpace)
                }
            }
        } catch (_: Throwable) {
        }
        return c
    }

    /**
     * 系统选择器带类型过滤时会走这个重载（queryArgs 里塞 MIME 类型）。
     * 以前只实现老的重载＝把整目录都丢出去，选图片时 PDF、压缩包也照样列出来；
     * 这里按调用方要的类型过滤，但文件夹永远保留（不然没法往下翻）。
     */
    override fun queryChildDocuments(
        parentDocumentId: String,
        projection: Array<out String>?,
        queryArgs: android.os.Bundle?
    ): Cursor {
        val wanted = mimeFilterOf(queryArgs)
        if (wanted.isEmpty()) return queryChildDocuments(parentDocumentId, projection, null as String?)
        val parent = fileOf(parentDocumentId)
        val c = MatrixCursor(withSummary(projection))
        val list = try { parent.listFiles()?.toList() ?: emptyList() } catch (_: Throwable) { emptyList() }
        list.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() })).forEach {
            try {
                if (!it.isDirectory) {
                    val m = mimeOf(it)
                    if (!mimeMatches(m, wanted)) return@forEach
                }
                includeFile(c, it)
            } catch (_: Throwable) {}
        }
        return c
    }

    /** 从 queryArgs 里把调用方要的 MIME 类型捞出来（不同系统版本用的键不一样，都试一遍）。 */
    private fun mimeFilterOf(args: android.os.Bundle?): List<String> {
        if (args == null) return emptyList()
        val keys = arrayOf(
            "android:query-arg-mime-types",                 // ContentResolver.QUERY_ARG_MIME_TYPES
            "android.content.extra.MIME_TYPES",             // DocumentsContract.EXTRA_MIME_TYPES
            android.content.Intent.EXTRA_MIME_TYPES         // "android.intent.extra.MIME_TYPES"
        )
        val out = ArrayList<String>(4)
        for (k in keys) {
            val arr = try { args.getStringArray(k) } catch (_: Throwable) { null } ?: continue
            for (t in arr) {
                val v = t.trim()
                if (v.isNotEmpty() && v != "*/*" && !out.contains(v)) out.add(v)
            }
        }
        return out
    }

    /** 支持“大类通配”、具体类型（image/png）、application/pdf 这三种写法。 */
    private fun mimeMatches(docMime: String, wanted: List<String>): Boolean {
        if (wanted.isEmpty()) return true
        val m = docMime.lowercase()
        for (p in wanted) {
            val q = p.lowercase()
            when {
                q == "*/*" -> return true
                q.endsWith("/*") -> if (m.startsWith(q.removeSuffix("*"))) return true
                q == m -> return true
                // 系统给的 application/octet-stream 通常意思是“未知类型，别按类型卡我”
                q == "application/octet-stream" -> return true
            }
        }
        return false
    }

    // ---------------- 单个文档 ----------------

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
        val c = MatrixCursor(withSummary(projection))
        includeFile(c, fileOf(documentId))
        return c
    }

    private fun includeFile(c: MatrixCursor, f: File) {
        val id = encode(f)
        val version = apkVersion(f)
        var flags = 0
        if (f.isDirectory) {
            flags = flags or Document.FLAG_DIR_PREFERS_GRID or Document.FLAG_DIR_SUPPORTS_CREATE
        } else {
            flags = flags or Document.FLAG_SUPPORTS_WRITE
            if (f.canWrite()) flags = flags or Document.FLAG_SUPPORTS_DELETE or Document.FLAG_SUPPORTS_RENAME
        }
        c.newRow()
            .add(Document.COLUMN_DOCUMENT_ID, id)
            .add(Document.COLUMN_DISPLAY_NAME, f.name)
            .add(Document.COLUMN_MIME_TYPE, mimeOf(f))
            .add(Document.COLUMN_SIZE, if (f.isFile) f.length() else null)
            .add(Document.COLUMN_LAST_MODIFIED, f.lastModified())
            .add(Document.COLUMN_FLAGS, flags)
            .add(Document.COLUMN_SUMMARY, if (version.isNotBlank()) "版本 $version" else null)
    }

    /** 不覆盖调用方要的列，只额外补一列 summary（客户端会忽略不认识的列） */
    private fun withSummary(projection: Array<out String>?): Array<String> {
        val base = (projection ?: DEFAULT_PROJECTION).map { it }
        return if (base.contains(Document.COLUMN_SUMMARY)) base.toTypedArray()
        else (base + Document.COLUMN_SUMMARY).toTypedArray()
    }

    override fun getDocumentType(documentId: String): String = mimeOf(fileOf(documentId))

    // ---------------- 子目录 ----------------

    override fun queryChildDocuments(
        parentDocumentId: String,
        projection: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val parent = fileOf(parentDocumentId)
        val c = MatrixCursor(withSummary(projection))
        val list = try {
            parent.listFiles()?.toList() ?: emptyList()
        } catch (_: Throwable) {
            emptyList()
        }
        list.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() })).forEach {
            try { includeFile(c, it) } catch (_: Throwable) {}
        }
        return c
    }

    override fun querySearchDocuments(
        rootId: String?,
        query: String?,
        projection: Array<out String>?
    ): Cursor {
        val c = MatrixCursor(withSummary(projection))
        val q = (query ?: "").trim()
        if (q.isEmpty()) return c
        val base = Environment.getExternalStorageDirectory()
        val hits = ArrayList<File>()
        fun walk(dir: File, depth: Int) {
            if (depth > 6 || hits.size >= 200) return
            val kids = try { dir.listFiles() } catch (_: Throwable) { null } ?: return
            for (k in kids) {
                if (k.name.startsWith(".")) continue
                if (k.name.contains(q, true)) hits.add(k)
                if (k.isDirectory && hits.size < 200) walk(k, depth + 1)
                if (hits.size >= 200) return
            }
        }
        try { walk(base, 0) } catch (_: Throwable) {}
        hits.forEach { try { includeFile(c, it) } catch (_: Throwable) {} }
        return c
    }

    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean {
        return try {
            val p = fileOf(parentDocumentId).canonicalPath
            val child = fileOf(documentId).canonicalPath
            child.startsWith(if (p.endsWith(File.separator)) p else p + File.separator)
        } catch (_: Throwable) {
            false
        }
    }

    // ---------------- 打开文件 ----------------

    override fun openDocument(
        documentId: String,
        mode: String,
        signal: CancellationSignal?
    ): ParcelFileDescriptor {
        val f = fileOf(documentId)
        if (f.isDirectory) throw FileNotFoundException("不能直接打开文件夹")
        val access = when (mode) {
            "r" -> ParcelFileDescriptor.MODE_READ_ONLY
            "w", "wt" -> ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_TRUNCATE or ParcelFileDescriptor.MODE_CREATE
            "wa" -> ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_APPEND or ParcelFileDescriptor.MODE_CREATE
            "rw", "rwt" -> ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE
            else -> ParcelFileDescriptor.MODE_READ_ONLY
        }
        return ParcelFileDescriptor.open(f, access)
    }

    // ---------------- 新建 / 删除 / 改名（完整的提供方能力） ----------------

    private fun safeDisplayName(displayName: String): String {
        // DocumentsProvider 的 displayName 由外部应用传入；带 / 或 .. 会直接拼到路径里，
        // 必须拒绝，否则别的 App 能借本 Provider 在任意目录创建/改名文件。
        if (displayName.isBlank() || displayName.contains('/') || displayName.contains('\\') ||
            displayName.contains("..") || displayName.contains('\u0000')
        ) throw IllegalArgumentException("非法的文件名")
        return displayName
    }

    override fun createDocument(parentDocumentId: String, mimeType: String, displayName: String): String {
        val displayName = safeDisplayName(displayName)
        val parent = fileOf(parentDocumentId)
        if (!parent.isDirectory) throw FileNotFoundException("不是文件夹")
        val target = File(parent, displayName)
        if (!allowed(target)) throw FileNotFoundException("不允许写入这个位置")
        val ok = if (mimeType == Document.MIME_TYPE_DIR) target.mkdirs() else {
            try {
                target.parentFile?.mkdirs()
                target.createNewFile()
            } catch (_: Throwable) { false }
        }
        if (!ok && !target.exists()) throw FileNotFoundException("创建失败：$displayName")
        return encode(target)
    }

    override fun deleteDocument(documentId: String) {
        val f = fileOf(documentId)
        if (!allowed(f)) throw FileNotFoundException("不允许删除")
        if (!f.delete()) throw FileNotFoundException("删除失败：${f.name}")
    }

    override fun renameDocument(documentId: String, displayName: String): String {
        val f = fileOf(documentId)
        // 外部应用能直接调 renameDocument。不校验的话 displayName 可以是 ../../xxx，
        // 等于把任意文件搬出外部存储。先按 createDocument 同一套规则拒绝。
        val safeName = safeDisplayName(displayName)
        val target = File(f.parentFile, safeName)
        if (!allowed(target)) throw FileNotFoundException("不允许改名到该位置")
        if (!f.renameTo(target)) throw FileNotFoundException("改名失败")
        return encode(target)
    }

    // ---------------- 对外工具 ----------------


    // ---------------- 生命周期 ----------------

    override fun onCreate(): Boolean = true
}
