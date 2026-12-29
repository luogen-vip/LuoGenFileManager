package com.luogen.filehub.data

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.X509Certificate

/**
 * APK Signature Scheme v2 签名（相当于自己实现了一遍 apksigner 的 v2 部分）。
 *
 * 为什么只做 v2：本应用 minSdk 24，Android 7 起认 v2；v1（JAR 签名）可以不做，
 * 但旧包的 META-INF 签名文件必须删掉——留着的话系统会拿它去校验，必然判定签名无效。
 *
 * 结构（按 AOSP apksigner 的编码方式）：
 *   value  = LP( signer )
 *   signer = LP(signedData) + LP(signatures) + LP(publicKey)
 *   signedData = LP(digests) + LP(certs) + LP(attrs)
 *   digests = [ u32 算法 + LP(摘要) ]；signatures = [ u32 算法 + LP(签名) ]
 * 其中摘要 = 对“除签名块以外的整个 APK”按 1MB 分块，块摘要 0xa5 前缀，汇总 0x5a 前缀。
 */
object ApkSignV2 {

    private const val ALG_RSA_SHA256 = 0x0103L
    private const val PAIR_V2 = 0x7109871aL
    private val MAGIC = "APK Sig Block 42".toByteArray(Charsets.US_ASCII)

    fun sign(apk: File, key: PrivateKey, cert: X509Certificate) {
        RandomAccessFile(apk, "r").use { raf ->
            val len = raf.length()
            val e = ApkZip.eocd(raf) ?: throw IllegalStateException("读不到 zip 目录区，这个包不标准")
            val cdOff = e.cdOffset
            if (cdOff >= 0xFFFFFFFFL || e.cdSize >= 0xFFFFFFFFL) throw IllegalStateException("不支持 4GB 以上的包")

            // ---- 1. 摘要（覆盖签名块之前的全部内容）----
            // 三段：签名块之前 / 中央目录 / 目录尾。签名块还没插进去，所以就是文件本身按目录区切开。
            val digest = apkDigestOfSections(
                raf,
                listOf(
                    longArrayOf(0L, cdOff),
                    longArrayOf(cdOff, e.cdSize),
                    longArrayOf(cdOff + e.cdSize, len - cdOff - e.cdSize)
                )
            )

            // ---- 2. 组装 v2 value ----
            // 一条摘要记录：算法 + LP(摘要)；记录本身也要 LP，再组成摘要序列
            val digestRec = ByteArrayOutputStream()
            digestRec.write(u32(ALG_RSA_SHA256))
            digestRec.write(lp(digest))
            val digests = lp(digestRec.toByteArray())

            val certs = ByteArrayOutputStream()
            certs.write(lp(cert.encoded))

            val signedData = ByteArrayOutputStream()
            signedData.write(lp(digests))
            signedData.write(lp(certs.toByteArray()))
            signedData.write(lp(ByteArray(0)))          // 没有附加属性
            val sd = signedData.toByteArray()

            val sg = Signature.getInstance("SHA256withRSA")
            sg.initSign(key)
            sg.update(sd)
            val sig = sg.sign()

            // 一条签名记录：算法 + LP(签名)；同样记录本身要 LP
            val sigRec = ByteArrayOutputStream()
            sigRec.write(u32(ALG_RSA_SHA256))
            sigRec.write(lp(sig))
            val signatures = lp(sigRec.toByteArray())

            // 一个签名者块 = LP(签名数据) + LP(签名集) + LP(公钥)
            val signerBody = ByteArrayOutputStream()
            signerBody.write(lp(sd))
            signerBody.write(lp(signatures))
            signerBody.write(lp(cert.publicKey.encoded))
            // value = LP(签名者序列)，序列里每个签名者自己再带一层长度前缀
            val value = lp(lp(signerBody.toByteArray()))

            // ---- 3. 签名块 ----
            val pairs = ByteArrayOutputStream()
            pairs.write(u64(4L + value.size))
            pairs.write(u32(PAIR_V2))
            pairs.write(value)
            val pairsBytes = pairs.toByteArray()
            val sizeField = pairsBytes.size.toLong() + 8 + 16          // 对：后面的 size 字段 + magic

            val block = ByteArrayOutputStream()
            block.write(u64(sizeField))
            block.write(pairsBytes)
            block.write(u64(sizeField))
            block.write(MAGIC)
            val blockBytes = block.toByteArray()

            // ---- 4. 写新包：内容 + 签名块 + 目录区 + 目录尾 ----
            val tmp = File(apk.parentFile, apk.name + ".v2")
            RandomAccessFile(tmp, "rw").use { out ->
                out.setLength(0)
                copy(raf, 0, cdOff, out)
                out.write(blockBytes)
                copy(raf, cdOff, len - cdOff, out)
                // 目录区被顶后移，EOCD 里的偏移要跟着改
                val newEocd = cdOff + blockBytes.size + e.cdSize
                out.seek(newEocd + 16)
                out.write(u32(cdOff + blockBytes.size))
            }
            if (!tmp.exists() || tmp.length() <= 0) throw IllegalStateException("签名输出失败")
            apk.delete()
            if (!tmp.renameTo(apk)) {
                tmp.copyTo(apk, overwrite = true)
                tmp.delete()
            }
        }
    }

    /**
     * 按 v2 规则算整包摘要。
     *
     * 关键细节（照 apksigner 的实际做法，跟网上简化描述不一样）：APK 内容要按三段分别分块，
     * 每段都从 0 开始按 1MB 切，段与段之间不拼块：
     *   ① 签名块之前的内容 ② 中央目录 ③ 目录尾（EOCD）
     * 每块摘要 = SHA-256(0xa5 ‖ 块长‖ 块数据)；总摘要 = SHA-256(0x5a ‖ 块数 ‖ 各块摘要)。
     * 因为签名块还没插入，三段就是文件按 cdOffset / cdOffset+cdSize 切开的三段，直接读原文件。
     */
    private fun apkDigestOfSections(raf: RandomAccessFile, sections: List<LongArray>): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(1024 * 1024)
        val chunks = ByteArrayOutputStream()
        var count = 0
        for (sec in sections) {
            var pos = sec[0]
            var left = sec[1]
            while (left > 0) {
                val n = minOf(left, buf.size.toLong()).toInt()
                raf.seek(pos)
                raf.readFully(buf, 0, n)
                val h = MessageDigest.getInstance("SHA-256")
                h.update(0xa5.toByte())
                h.update(u32(n.toLong()))
                h.update(buf, 0, n)
                chunks.write(h.digest())
                count++
                pos += n
                left -= n
            }
        }
        md.update(0x5a.toByte())
        md.update(u32(count.toLong()))
        md.update(chunks.toByteArray())
        return md.digest()
    }

    private fun copy(src: RandomAccessFile, from: Long, count: Long, dst: RandomAccessFile) {
        val buf = ByteArray(256 * 1024)
        var pos = from
        var left = count
        while (left > 0) {
            val n = minOf(left, buf.size.toLong()).toInt()
            src.seek(pos)
            src.readFully(buf, 0, n)
            dst.write(buf, 0, n)
            pos += n
            left -= n
        }
    }

    private fun lp(body: ByteArray): ByteArray {
        val o = ByteArrayOutputStream(body.size + 4)
        o.write(u32(body.size.toLong()))
        o.write(body)
        return o.toByteArray()
    }

    private fun u32(v: Long): ByteArray = byteArrayOf(
        (v and 0xff).toByte(), ((v shr 8) and 0xff).toByte(),
        ((v shr 16) and 0xff).toByte(), ((v shr 24) and 0xff).toByte()
    )

    private fun u64(v: Long): ByteArray = u32(v and 0xFFFFFFFFL) + u32((v ushr 32) and 0xFFFFFFFFL)
}
