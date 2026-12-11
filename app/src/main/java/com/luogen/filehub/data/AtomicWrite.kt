package com.luogen.filehub.data

import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

/** 原子写：先写 .tmp 并 fsync，再整体 rename；rename 不成功就回滚，绝不直接覆盖旧文件 */
object AtomicWrite {

    // 多个页面/协程可能同时保存不同状态文件；固定 .tmp 名会互相踩。
    // 这里串行化所有原子写，并用唯一临时名，保证并发保存不交叉损坏。
    private val writeLock = Any()

    fun text(file: File, text: String): Boolean = bytes(file, text.toByteArray(Charsets.UTF_8))

    fun bytes(file: File, data: ByteArray): Boolean = write(file) { it.write(data) }

    /** 所有覆盖保存的统一入口：同目录临时文件 + fsync + rename；失败绝不先截断原文件 */
    fun write(file: File, writer: (OutputStream) -> Unit): Boolean = synchronized(writeLock) {
        try {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp." + System.nanoTime())
            FileOutputStream(tmp).use { out ->
                writer(out)
                out.flush()
                try { out.fd.sync() } catch (_: Throwable) {}
            }
            if (tmp.renameTo(file)) {
                true
            } else {
                // 某些文件系统/占用场景 rename 会失败：先把旧文件挪成 .bak，再换上去；失败就把旧文件放回
                val bak = File(file.parentFile, file.name + ".bak")
                val hadOld = file.exists()
                if (hadOld && !file.renameTo(bak)) {
                    tmp.delete()
                    false
                } else {
                    if (tmp.renameTo(file)) {
                        if (hadOld) bak.delete()
                        true
                    } else {
                        if (hadOld && bak.exists()) bak.renameTo(file)
                        tmp.delete()
                        false
                    }
                }
            }
        } catch (_: Throwable) {
            // 唯一临时名无法在这里反推，统一清理同目录残留的 .tmp.*
            try {
                file.parentFile?.listFiles()?.forEach { f ->
                    if (f.name.startsWith(file.name + ".tmp.")) f.delete()
                }
            } catch (_: Throwable) {}
            false
        }
    }
}
