package com.luogen.filehub.data

import java.io.File

/**
 * 官方 unrar 的 JNI 封装（RAR4 / RAR5 / 加密文件名 -hp 全都能读能解）。
 * 原生库加载不了时 available=false，上层自动退回 junrar / libarchive。
 */
object Unrar {

    @Volatile private var state = 0 // 0 未尝试 1 可用 2 不可用

    fun available(): Boolean {
        if (state != 0) return state == 1
        state = try {
            System.loadLibrary("unrarjni")
            1
        } catch (t: Throwable) {
            2
        }
        return state == 1
    }

    private external fun nativeList(path: String, pwd: String): Array<String>?
    private external fun nativeExtract(path: String, pwd: String, dest: String, only: String): String?
    private external fun nativeErrorText(code: Int): String

    private fun errOf(code: Int): String = try {
        nativeErrorText(code)
    } catch (_: Throwable) {
        "读取失败（$code）"
    }

    private fun mapCode(code: Int): Throwable? = when (code) {
        0 -> null
        in 1..10 -> null
        22 -> ArchivePasswordRequired()
        24 -> ArchiveWrongPassword()
        else -> ArchiveUnsupported(errOf(code))
    }

    fun list(file: File, password: String?): List<ArchiveEntry> {
        val arr = nativeList(file.absolutePath, password ?: "")
            ?: throw ArchiveUnsupported("这个 RAR 打不开")
        val code = arr.getOrNull(0)?.toIntOrNull() ?: -1
        mapCode(code)?.let { throw it }
        val out = ArrayList<ArchiveEntry>(arr.size)
        for (i in 1 until arr.size) {
            val parts = arr[i].split('\u0001')
            if (parts.size < 4) continue
            out.add(
                ArchiveEntry(
                    name = parts[0],
                    size = parts[1].toLongOrNull() ?: 0L,
                    isDir = parts[2] == "1",
                    encrypted = parts[3] == "1"
                )
            )
        }
        return out
    }

    /** 解压；onlyName 非空只解压那一个条目。返回解压的文件数 */
    fun extract(
        file: File,
        destDir: File,
        password: String?,
        onlyName: String?,
        onProgress: ((Long, String) -> Unit)? = null
    ): Int {
        destDir.mkdirs()
        val res = nativeExtract(file.absolutePath, password ?: "", destDir.absolutePath, onlyName ?: "")
            ?: throw ArchiveUnsupported("这个 RAR 解不开")
        val parts = res.split('\u0001')
        val code = parts.getOrNull(0)?.toIntOrNull() ?: -1
        mapCode(code)?.let { throw it }
        val bytes = parts.getOrNull(1)?.toLongOrNull() ?: 0L
        val count = parts.getOrNull(2)?.toIntOrNull() ?: 0
        onProgress?.invoke(bytes, onlyName ?: "")
        return count
    }
}
