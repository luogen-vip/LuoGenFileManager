package com.luogen.filehub.ui

import android.content.Context
import android.net.Uri
import android.os.Environment
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.luogen.filehub.data.TypeDetect
import com.luogen.filehub.model.Cat
import com.luogen.filehub.model.FileItem
import com.luogen.filehub.model.toSizeText
import java.io.File
import java.net.URLDecoder

/**
 * 系统目录守门员：/data/app（已安装应用的 apk）、/data/data 私有目录、系统分区……
 * 这些地方普通应用一律读写不了。提前认出来，就不用等操作失败才解释。
 */
object PathGuard {
    private val roots = listOf(
        "/data/app", "/data/data", "/data/user", "/data/dalvik-cache", "/data/misc",
        "/data/local", "/data/adb", "/data/system", "/data/tombstones",
        "/system", "/system_ext", "/product", "/vendor", "/odm", "/apex", "/root"
    )

    fun isLocked(path: String): Boolean {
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
                "这是系统分区里的文件，普通应用没有读写权限，打不开也删不掉。想清理对应功能，请用「清理」里的系统项。"
        }
    }
}

/** 把用户粘贴的绝对路径/相对路径解析成真实文件；支持 file:// 和 /sdcard 前缀 */
object PathJump {
    fun looksLikePath(raw: String): Boolean {
        val s = raw.trim()
        if (s.isEmpty() || !s.contains('/')) return false
        return s.startsWith("/") || s.startsWith("file://") || s.startsWith("content://") ||
            s.startsWith("storage/", true) || s.startsWith("sdcard/", true) ||
            s.startsWith("Download/", true) || s.startsWith("下载/")
    }

    /** 把一条路径展开成候选 File（/sdcard 与 /storage/emulated/0 互认） */
    fun candidates(raw: String): List<File> {
        var s = raw.trim()
        if (!looksLikePath(s)) return emptyList()
        try {
            if (s.startsWith("file://", true)) s = Uri.parse(s).path ?: s
            else if (s.startsWith("content://", true)) {
                // 内容 URI 尝试通过显示名落回常用目录；拿不到就交给系统
                return emptyList()
            } else s = URLDecoder.decode(s, "UTF-8")
        } catch (_: Throwable) {}
        s = s.trim().trimEnd('/')
        if (s.isEmpty()) return emptyList()
        val ext = Environment.getExternalStorageDirectory()
        val list = ArrayList<File>()
        if (s.startsWith("/")) {
            list.add(File(s))
            if (s.startsWith("/sdcard/", true)) list.add(File(ext, s.removePrefix("/sdcard/")))
        } else {
            list.add(File(ext, s))
            list.add(File("/storage/emulated/0", s))
            list.add(File("/sdcard", s))
        }
        return list
    }

    fun resolve(ctx: Context, raw: String): File? =
        candidates(raw).firstOrNull { it.exists() }

    fun itemOf(f: File): FileItem = FileItem(
        path = f.absolutePath,
        name = f.name,
        size = if (f.isDirectory) 0L else f.length(),
        modified = f.lastModified(),
        isDir = f.isDirectory,
        mime = if (f.isDirectory) "" else TypeDetect.mimeOf(f.name)
    )
}

/**
 * 路径探测：区分“不是路径 / 路径不存在 / 存在但没权限 / 是文件 / 是文件夹”，
 * 这样搜索页能按真实情况提示，而不是一律说“没有结果”。
 */
object PathProbe {
    const val NONE = 0
    const val MISSING = 1
    const val LOCKED = 2
    const val FILE = 3
    const val DIR = 4

    class Result(
        val kind: Int,
        val file: File? = null,
        val items: List<FileItem> = emptyList(),
        val note: String = ""
    )

    fun probe(raw: String): Result {
        if (!PathJump.looksLikePath(raw)) return Result(NONE)
        val cands = PathJump.candidates(raw)
        if (cands.isEmpty()) return Result(NONE)
        val head = cands.first()
        if (PathGuard.isLocked(head.absolutePath)) {
            return Result(LOCKED, head, emptyList(), PathGuard.reason(head.absolutePath))
        }
        val target = cands.firstOrNull { it.exists() }
        if (target == null) {
            val p = head.absolutePath.lowercase()
            val priv = p.contains("/android/data") || p.contains("/android/obb") ||
                p.startsWith("/data/") || p.startsWith("/root")
            return if (priv) Result(
                LOCKED, head, emptyList(),
                "这个路径在其他应用的私有目录里，系统不允许本应用读取，所以看不到里面的内容"
            ) else Result(
                MISSING, head, emptyList(),
                "这个路径在手机里不存在，可能被移动、改名或删除了"
            )
        }
        if (target.isDirectory) {
            val kids = try {
                target.listFiles()
            } catch (_: Throwable) {
                null
            } ?: return Result(LOCKED, target, emptyList(), "这个文件夹确实存在，但系统没给本应用读取权限")
            val list = kids.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
                .map { PathJump.itemOf(it) }
            return Result(DIR, target, list, if (list.isEmpty()) "这个文件夹是空的，里面没有文件" else "")
        }
        if (!target.canRead()) return Result(LOCKED, target, emptyList(), "这个文件确实存在，但没有读取权限")
        return Result(FILE, target, listOf(PathJump.itemOf(target)), "")
    }
}

/** 路径不存在 / 没权限时的提示条，避免让人误以为是“没有匹配的文件” */
@Composable
fun PathHintBar(text: String, modifier: Modifier = Modifier) {
    Surface(
        color = WarnAmber.copy(alpha = 0.14f),
        shape = RoundedCornerShape(14),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Filled.Info, null, tint = WarnAmber, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(text, fontSize = 12.sp, color = TextMain)
        }
    }
}

/**
 * 搜索结果上方的“按路径跳转”条：全局搜索/我的文件直接跳，分类里类型不一致会先询问。
 */
@Composable
fun PathJumpBar(nav: NavStack, query: String, cat: Cat, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val target = remember(query) { PathJump.resolve(ctx, query) } ?: return
    // 系统目录（/data/app 等）不显示“按路径打开”，改由下方提示条解释原因
    if (PathGuard.isLocked(target.absolutePath)) return
    var pending by remember { mutableStateOf<FileItem?>(null) }

    fun open(f: File) {
        if (PathGuard.isLocked(f.absolutePath)) {
            android.widget.Toast.makeText(ctx, PathGuard.reason(f.absolutePath), android.widget.Toast.LENGTH_LONG).show()
            return
        }
        if (f.isDirectory) {
            nav.push(Screen.Browse(f.absolutePath))
        } else {
            openItem(ctx, nav, PathJump.itemOf(f), listOf(PathJump.itemOf(f)))
        }
    }

    Surface(
        color = SurfaceDark,
        shape = RoundedCornerShape(14),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
    ) {
        Row(
            Modifier
                .clickable {
                    if (target.isDirectory || cat == Cat.FILE || cat == Cat.FAV || cat == Cat.TRASH ||
                        cat == Cat.DOWNLOAD || cat == Cat.CLEAN
                    ) {
                        open(target)
                    } else {
                        val fi = PathJump.itemOf(target)
                        val realCat = TypeDetect.catOf(target.name, fi.mime)
                        if (realCat == cat) open(target) else pending = fi
                    }
                }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                if (target.isDirectory) Icons.Filled.FolderOpen else Icons.Filled.InsertDriveFile,
                null, tint = BrandBlue, modifier = Modifier.size(22.dp)
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (target.isDirectory) "按路径打开文件夹" else "按路径打开文件",
                    fontSize = 13.sp, color = BrandBlue, maxLines = 1
                )
                Text(
                    target.absolutePath,
                    fontSize = 10.sp, color = TextDim,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            if (!target.isDirectory) {
                Text(
                    TypeDetect.labelOf(target.name),
                    fontSize = 10.sp, color = TextDim, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 110.dp)
                )
            }
        }
    }

    pending?.let { fi ->
        val targetCat = TypeDetect.catOf(fi.name, fi.mime)
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("这个路径不是${cat.title}") },
            text = {
                Text("这个路径对应的是「${TypeDetect.labelOf(fi.name)}」，属于${targetCat.title}。仍要打开吗？")
            },
            confirmButton = {
                TextButton(onClick = {
                    pending = null
                    open(File(fi.path))
                }) { Text("仍然打开") }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("取消") } }
        )
    }
}
