package com.luogen.filehub.data

import android.content.Context
import java.io.File

/**
 * PS1 这类光盘游戏：内核只认 .cue/.pbp。
 * 手里是 .img/.bin/.ccd/.sub/.mds/.mdf 时，自动在旁边补一个 .cue 指过去；
 * 写不进原目录（没有存储权限）就退回原文件，内核认不认由它自己决定。
 */
object DiscHelper {
    fun resolve(ctx: Context, path: String): String {
        val f = File(path)
        val e = f.extension.lowercase()
        if (e == "cue" || e == "pbp" || e == "chd") return path
        if (e != "img" && e != "bin" && e != "ccd" && e != "sub" && e != "mds" && e != "mdf") return path
        val dir = f.parentFile ?: return path
        val base = f.name.substringBeforeLast('.', f.name)
        val existingCue = File(dir, "$base.cue")
        if (existingCue.exists()) return existingCue.absolutePath
        // 找同一前缀的数据文件
        val data = listOf("img", "bin").map { File(dir, "$base.$it") }.firstOrNull { it.exists() } ?: return path
        val cue = File(dir, "$base.cue")
        val text = buildString {
            append("FILE \"").append(data.name).append("\" BINARY\n")
            append("  TRACK 01 MODE2/2352\n")
            append("    INDEX 01 00:00:00\n")
        }
        return try {
            cue.writeText(text)
            cue.absolutePath
        } catch (_: Throwable) {
            // 写不进原目录：缓存里放一份 cue，且把数据名写成绝对路径（部分内核能认）
            try {
                val cache = File(ctx.cacheDir, "cue").apply { mkdirs() }
                val c2 = File(cache, "$base.cue")
                c2.writeText("FILE \"${data.absolutePath}\" BINARY\n  TRACK 01 MODE2/2352\n    INDEX 01 00:00:00\n")
                c2.absolutePath
            } catch (_: Throwable) {
                path
            }
        }
    }
}
