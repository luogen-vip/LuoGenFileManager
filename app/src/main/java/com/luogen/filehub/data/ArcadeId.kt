package com.luogen.filehub.data

import android.content.Context
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile

/**
 * 街机包“内容指纹”识别：不管文件被改成什么名字（三国杀.zip、kovplus2007.zip、sfiii3u.zip），
 * 都能从压缩包里的文件 CRC 反查出 FBNeo 的官方 setname。
 *
 * 索引来自 FBNeo 官方 dat（8907 个街机 set、17 万个 rom 的 CRC），打在 assets/fbneo_crc.idx（1.1MB）。
 */
object ArcadeId {

    private var crcs: IntArray = IntArray(0)
    private var ids: ShortArray = ShortArray(0)
    private var names: Array<String> = emptyArray()
    private var ready = false

    private fun load(ctx: Context): Boolean {
        if (ready) return names.isNotEmpty()
        ready = true
        return try {
            val bytes = ctx.assets.open("fbneo_crc.idx").use { it.readBytes() }
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            if (bytes.size < 12) return false
            bb.position(4)
            val n = bb.int
            val ns = bb.int
            crcs = IntArray(n); ids = ShortArray(n)
            for (i in 0 until n) {
                crcs[i] = bb.int
                ids[i] = bb.short
            }
            names = Array(ns) { "" }
            for (i in 0 until ns) {
                val len = bb.short.toInt()
                val b = ByteArray(len); bb.get(b)
                names[i] = String(b, Charsets.UTF_8)
            }
            names.isNotEmpty()
        } catch (_: Throwable) {
            false
        }
    }

    /** 名字本身就是标准 setname 时直接用 */
    fun knownName(ctx: Context, n: String): Boolean {
        if (!load(ctx)) return false
        val key = n.lowercase()
        return names.any { it == key }
    }

    fun identify(ctx: Context, zip: File): String? {
        if (!load(ctx) || names.isEmpty()) return null
        val votes = HashMap<Int, Int>()
        val total = try {
            ZipFile(zip).use { z ->
                var cnt = 0
                val e = z.entries()
                while (e.hasMoreElements() && cnt < 64) {
                    val en = e.nextElement()
                    if (en.isDirectory || en.size <= 0L || en.crc <= 0L) continue
                    cnt++
                    val crc = en.crc.toInt()
                    var lo = 0; var hi = crcs.size - 1
                    while (lo <= hi) {
                        val mid = (lo + hi) ushr 1
                        val c = crcs[mid]
                        if (c < crc) lo = mid + 1
                        else if (c > crc) hi = mid - 1
                        else {
                            var k = mid
                            while (k >= 0 && crcs[k] == crc) { votes[ids[k].toInt()] = (votes[ids[k].toInt()] ?: 0) + 1; k-- }
                            k = mid + 1
                            while (k < crcs.size && crcs[k] == crc) { votes[ids[k].toInt()] = (votes[ids[k].toInt()] ?: 0) + 1; k++ }
                            break
                        }
                    }
                }
                cnt
            }
        } catch (_: Throwable) { 0 }
        if (total < 2 || votes.isEmpty()) return null
        val best = votes.maxByOrNull { it.value } ?: return null
        // 至少要命中 30%（至少 2 个文件）才算数，避免误判
        if (best.value < 2 || best.value * 100 / total < 30) return null
        return names[best.key]
    }

    /** 给界面用：猜这个名字对不对 */
    fun suggest(ctx: Context, zip: File): String? {
        val id = identify(ctx, zip) ?: return null
        return if (id == zip.name.substringBeforeLast('.').lowercase()) null else id
    }
}
