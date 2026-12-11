package com.luogen.filehub.data

import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

/** 原子写：先写 .tmp 并 fsync，再整体 rename；rename 不成功就回滚，绝不直接覆盖旧文件 */
object AtomicWrite {

    fun text(file: File, text: String): Boolean = bytes(file, text.toByteArray(Charsets.UTF_8))

    fun bytes(file: File, data: ByteArray): Boolean = write(file) { it.write(data) }

    /** 所有覆盖保存的统一入口：同目录临时文件 + fsync + rename；失败绝不先截断原文件 */
    fun write(file: File, writer: (OutputStream) -> Unit): Boolean {
        return try {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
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
            try { File(file.parentFile, file.name + ".tmp").delete() } catch (_: Throwable) {}
            false
        }
    }
}
