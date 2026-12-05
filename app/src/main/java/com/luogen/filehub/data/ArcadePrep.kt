package com.luogen.filehub.data

import android.content.Context
import java.io.File

/**
 * 街机包启动前的准备。
 *
 * FBNeo 找“父 romset / BIOS”只在**游戏包所在目录**里找，不会去 filesDir/system 找。
 * 所以用户把 pgm.zip、neogeo.zip 导进 system 目录，原来对 kovsh 这种根本没生效。
 * 这里把游戏包 + system 里的 zip + 同目录的其它 zip 一起放进一个工作目录，再把工作目录里的游戏包交给内核。
 */
object ArcadePrep {

    fun prepare(ctx: Context, src: File): File {
        if (!src.exists() || !src.isFile) return src
        return try {
            val dir = File(ctx.cacheDir, "arcade/" + src.name.substringBeforeLast('.'))
            dir.mkdirs()

            // 内容指纹识别：被改成中文/乱名的包，也能还原成 FBNeo 认的标准 setname
            val id = ArcadeId.identify(ctx, src)
            val useName = if (id != null && id != src.name.substringBeforeLast('.').lowercase()) "$id.zip" else src.name
            val dst = File(dir, useName)
            if (!dst.exists() || dst.length() != src.length()) {
                src.copyTo(dst, true)
            }
            if (id != null) EmuLog.log(ctx, "arcade id: ${src.name} -> $id")

            fun pull(z: File) {
                if (!z.isFile || z.length() <= 0 || z.length() > 96L * 1024 * 1024) return
                val d = File(dir, z.name)
                if (d.exists() && d.length() == z.length()) return
                runCatching { z.copyTo(d, true) }
            }

            // 用户导入的 BIOS / 父 romset（system 目录）
            File(ctx.filesDir, "system").listFiles()?.filter { it.isFile && it.name.endsWith(".zip", true) }
                ?.take(8)?.forEach { pull(it) }

            // 同目录的其它 zip 通常就是父 romset（pgm.zip、neogeo.zip 常放一起）
            src.parentFile?.listFiles()
                ?.filter { it.isFile && it.name.endsWith(".zip", true) && it.name != src.name }
                ?.sortedBy { it.length() }?.take(8)?.forEach { pull(it) }

            dst
        } catch (_: Throwable) {
            src
        }
    }
}
