package com.luogen.filehub.data

import android.os.Environment
import com.luogen.filehub.model.Cat
import com.luogen.filehub.model.FileItem
import java.io.File

/**
 * 分类搜索的磁盘兜底：媒体库索引有延迟（刚下载/刚用别的文件管理器建的文件，
 * MediaStore 里可能几分钟都没有），所以搜索时除了搜内存列表，还要真的去磁盘按名字扫一遍。
 *
 * 这次重做只提速、只增能力，不改已有结果：
 *  - 认文件夹：名字命中的文件夹也会出现在结果里（原来只匹配文件，所以「搜不到文件夹」）；
 *  - 两段式：先扫常用目录（Download/Documents/DCIM/…）几百毫秒内出结果，
 *    再慢慢补全整盘，界面不用等整盘扫完；
 *  - 同一个词短时间重复搜直接吃内存缓存，键盘上打字不会每次都重扫。
 */
object QuickFind {

    private data class Key(val cat: Cat, val q: String, val deep: Boolean)

    private val cache = object : LinkedHashMap<Key, Pair<Long, List<FileItem>>>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, Pair<Long, List<FileItem>>>?): Boolean =
            size > 12
    }
    private const val CACHE_MS = 30_000L
    private val cacheLock = Any()

    private fun cached(k: Key): List<FileItem>? = synchronized(cacheLock) {
        val v = cache[k] ?: return null
        if (System.currentTimeMillis() - v.first > CACHE_MS) {
            cache.remove(k)
            null
        } else v.second
    }

    private fun put(k: Key, list: List<FileItem>) = synchronized(cacheLock) {
        cache[k] = System.currentTimeMillis() to list
    }

    /** 下载/删除/改名后立刻失效，别让搜索结果滞后 30 秒 */
    fun clear() = synchronized(cacheLock) { cache.clear() }

    fun dirsFor(cat: Cat): List<File> {
        val download = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val root = Environment.getExternalStorageDirectory()
        return when (cat) {
            Cat.DOWNLOAD -> listOf(
                download, File(root, "Download"), File(root, "下载"), File(root, "BaiduNetdisk"), File(root, "Quark")
            )
            Cat.DOC -> listOf(root)
            Cat.ARCHIVE, Cat.FILE -> listOf(root)
            else -> listOf(root)
        }.filter { it.exists() }
    }

    /** 常用目录：刚建的文件最可能落在这里，先扫它们，几十到几百毫秒就能出结果 */
    private fun hotDirs(cat: Cat): List<File> {
        val root = Environment.getExternalStorageDirectory()
        val base = listOf(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM),
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
            File(root, "Desktop"), File(root, "桌面"),
            File(root, "Download"), File(root, "Downloads"), File(root, "下载"), File(root, "文档"),
            File(root, "微信"), File(root, "WeChat"), File(root, "Tencent"), File(root, "Telegram"),
            File(root, "BaiduNetdisk"), File(root, "Quark"), root
        )
        return if (cat == Cat.DOWNLOAD) base.take(10) else base
    }

    /** 只有「我的文件」这种全量搜索才显示文件夹；音频/图片/文档等分类只显示对应文件。 */
    private fun dirAllowed(cat: Cat): Boolean = cat == Cat.FILE

    /** 快的那一段：只扫常用目录（含浅层子目录），有时间上限 */
    fun searchQuick(cat: Cat, q: String, limit: Int = 200): List<FileItem> {
        val needle = q.trim()
        if (needle.isEmpty()) return emptyList()
        val k = Key(cat, needle, false)
        cached(k)?.let { return it }
        val date = DateSearch.parse(needle)
        val out = ArrayList<FileItem>()
        val seen = HashSet<String>()
        val skip = setOf("Android", ".trash", "LOST.DIR", "System Volume Information", ".thumbnails", ".cache")
        var dirs = 0
        val deadline = System.currentTimeMillis() + 220L

        fun addFile(f: File) {
            val name = f.name
            if (!name.contains(needle, true) && date?.matches(f.lastModified()) != true) return
            val ext = name.substringAfterLast('.', "")
            val c = try { TypeDetect.catOf(name) } catch (_: Throwable) { Cat.FILE }
            if (cat != Cat.DOWNLOAD && cat != Cat.FILE && c != cat) return
            if (!seen.add(f.absolutePath)) return
            out.add(
                FileItem(
                    path = f.absolutePath, name = name, size = f.length(),
                    modified = f.lastModified(), isDir = false, mime = "", extra = ext
                )
            )
        }

        fun addDir(f: File) {
            if (!dirAllowed(cat)) return
            if (!f.name.contains(needle, true) && date?.matches(f.lastModified()) != true) return
            if (!seen.add(f.absolutePath)) return
            out.add(FileItem(path = f.absolutePath, name = f.name, size = 0L, modified = f.lastModified(), isDir = true))
        }

        fun walk(dir: File, depth: Int) {
            if (out.size >= limit || dirs > 400 || System.currentTimeMillis() > deadline) return
            val list = try { dir.listFiles() } catch (_: Throwable) { null } ?: return
            dirs++
            for (f in list) {
                if (out.size >= limit) return
                if (f.isDirectory) {
                    addDir(f)
                    if (depth < 2 && f.name !in skip && !f.name.startsWith(".")) walk(f, depth + 1)
                } else addFile(f)
            }
        }

        for (h in hotDirs(cat)) {
            if (!h.exists() || out.size >= limit) continue
            try { walk(h, 0) } catch (_: Throwable) {}
        }
        put(k, out)
        return out
    }

    /** 全盘那一段：结果更全（含深层目录与新文件夹），跑完再合并 */
    fun searchDeep(cat: Cat, q: String, limit: Int = 400): List<FileItem> {
        val needle = q.trim()
        if (needle.isEmpty()) return emptyList()
        val k = Key(cat, needle, true)
        cached(k)?.let { return it }
        val date = DateSearch.parse(needle)
        val out = ArrayList<FileItem>()
        var dirs = 0
        val skip = setOf("Android", ".trash", "LOST.DIR", "System Volume Information", ".thumbnails", ".cache")
        val seen = HashSet<String>()
        for (rootDir in dirsFor(cat)) {
            val stack = ArrayDeque<Pair<File, Int>>()
            stack.addLast(rootDir to 0)
            while (stack.isNotEmpty() && out.size < limit) {
                val (dir, depth) = stack.removeLast()
                dirs++
                if (dirs > 12000) break
                val list = try { dir.listFiles() } catch (_: Throwable) { null } ?: continue
                for (f in list) {
                    val name = f.name
                    if (f.isDirectory) {
                        if ((name.contains(needle, true) || date?.matches(f.lastModified()) == true) && dirAllowed(cat)) {
                            if (seen.add(f.absolutePath)) {
                                out.add(FileItem(path = f.absolutePath, name = name, size = 0L, modified = f.lastModified(), isDir = true))
                            }
                        }
                        if (depth < 8 && name !in skip && !name.startsWith(".")) stack.addLast(f to depth + 1)
                    } else {
                        if (name.contains(needle, true) || date?.matches(f.lastModified()) == true) {
                            val ext = name.substringAfterLast('.', "")
                            val catOf = try { TypeDetect.catOf(name) } catch (_: Throwable) { Cat.FILE }
                            if (cat == Cat.DOWNLOAD || cat == Cat.FILE || catOf == cat) {
                                if (seen.add(f.absolutePath)) {
                                    out.add(
                                        FileItem(
                                            path = f.absolutePath, name = name, size = f.length(),
                                            modified = f.lastModified(), isDir = false, mime = "", extra = ext
                                        )
                                    )
                                }
                            }
                        }
                    }
                    if (out.size >= limit) break
                }
            }
            if (out.size >= limit) break
        }
        put(k, out)
        return out
    }
}
