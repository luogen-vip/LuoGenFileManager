package com.luogen.filehub.data

import org.bouncycastle.jcajce.provider.keystore.util.JKSKeyStoreSpi
import org.bouncycastle.jcajce.util.DefaultJcaJceHelper
import org.bouncycastle.jce.provider.BouncyCastleProvider
import java.io.File
import java.io.IOException
import java.io.FileInputStream
import java.security.Key
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import javax.crypto.SecretKey
import java.security.cert.X509Certificate
import java.security.interfaces.DSAPublicKey
import java.security.interfaces.ECPublicKey
import java.security.interfaces.RSAPublicKey
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 密钥库 / 证书仓库只读预览。
 *
 * 支持 JKS、JCEKS、PKCS12/PFX、BKS、UBER、BCFKS 等常见类型；
 * 文件可能有仓库密码、别名私钥密码，二者可以不同。这里只读取元数据和证书，
 * 不导出私钥、不写入原文件、不把密码保存到磁盘。
 */
object KeystoreView {

    val EXT = setOf(
        "keystore", "jks", "jceks", "p12", "pfx", "bks", "ubr", "bcfks",
        "ks", "truststore", "store"
    )

    fun supports(name: String): Boolean =
        name.substringAfterLast('.', "").lowercase() in EXT

    data class CertInfo(
        val subject: String,
        val issuer: String,
        val serial: String,
        val notBefore: String,
        val notAfter: String,
        val sigAlg: String,
        val sigOid: String,
        val publicKey: String,
        val version: String,
        val sha1: String,
        val sha256: String,
        val status: String,
        val selfSigned: Boolean,
        val san: String,
        val keyUsage: String,
        val extendedUsage: String,
        val basicConstraints: String,
        val chainNote: String
    )

    data class EntryInfo(
        val alias: String,
        val type: String,
        val certs: List<CertInfo>,
        val keyAlgorithm: String,
        val keyFormat: String,
        val keyNote: String,
        val chainNote: String
    )

    data class Result(
        val storeType: String,
        val provider: String,
        val entryCount: Int,
        val entries: List<EntryInfo>,
        val notes: List<String>,
        val usedEmptyPassword: Boolean
    )

    sealed class ParseResult {
        data class Ok(val data: Result) : ParseResult()
        data class Err(val message: String, val passwordProblem: Boolean, val triedTypes: List<String>) : ParseResult()
    }

    private val BC by lazy { runCatching { BouncyCastleProvider() }.getOrNull() }

    // Android 原生没有 JKS 实现；BouncyCastle 有 JKS SPI，但默认 Provider 没把它注册成 KeyStore.JKS。
    // 这里只做一个本地 Provider 映射，不改变系统全局 Provider，不影响其他功能。
    class LegacyJksSpi : JKSKeyStoreSpi(DefaultJcaJceHelper())
    private val jksProvider by lazy {
        object : java.security.Provider("LuogenLegacyJKS", 1.0, "JKS read-only preview") {
            init {
                put("KeyStore.JKS", LegacyJksSpi::class.java.name)
            }
        }
    }

    private fun instance(type: String): KeyStore {
        // Android 系统自带的旧 BouncyCastle 可能读不了新版 keytool 生成的
        // PBES2/AES PKCS12（会报 Wrong algorithm: AES or Rijndael required）。
        // 对 PKCS12/BKS/UBER/BCFKS 优先用 App 自带的 BC 1.78，避免系统旧 Provider 抢答。
        val p = BC
        if (p != null && (type == "PKCS12" || type == "BKS" || type == "UBER" || type == "BCFKS")) {
            try { return KeyStore.getInstance(type, p) } catch (_: Throwable) {}
        }
        return try {
            KeyStore.getInstance(type)
        } catch (first: Throwable) {
            if (type == "JKS") {
                try { return KeyStore.getInstance(type, jksProvider) } catch (_: Throwable) {}
            }
            if (p != null) KeyStore.getInstance(type, p) else throw first
        }
    }

    private fun magic(f: File): String? = try {
        FileInputStream(f).use { ins ->
            val b = ByteArray(4)
            if (ins.read(b) != 4) null else b.joinToString("") { "%02X".format(it) }
        }
    } catch (_: Throwable) { null }

    private fun candidateTypes(f: File): List<String> {
        val ext = f.name.substringAfterLast('.', "").lowercase()
        val m = magic(f)
        val byMagic = when (m) {
            "FEEDFEED" -> listOf("JKS", "JCEKS", "PKCS12")
            "CECECECE" -> listOf("JCEKS", "JKS", "PKCS12")
            else -> emptyList()
        }
        val byExt = when (ext) {
            "p12", "pfx" -> listOf("PKCS12", "JKS", "BKS", "JCEKS")
            "jks" -> listOf("JKS", "JCEKS", "PKCS12", "BKS")
            "jceks" -> listOf("JCEKS", "JKS", "PKCS12", "BKS")
            "bks" -> listOf("BKS", "UBER", "BCFKS", "PKCS12", "JKS")
            "ubr" -> listOf("UBER", "BKS", "BCFKS", "PKCS12", "JKS")
            "bcfks" -> listOf("BCFKS", "BKS", "PKCS12", "JKS", "UBER")
            else -> listOf("PKCS12", "JKS", "JCEKS", "BKS", "UBER", "BCFKS")
        }
        return (byMagic + byExt).distinct()
    }

    private fun passwordProblem(t: Throwable): Boolean {
        var e: Throwable? = t
        var depth = 0
        while (e != null && depth++ < 5) {
            val m = (e.message ?: "").lowercase(Locale.ROOT)
            if (m.contains("password") || m.contains("integrity") ||
                m.contains("tamper") || m.contains("mac") ||
                m.contains("decrypt") || m.contains("unrecoverable")
            ) return true
            e = e.cause
        }
        return false
    }

    fun parse(f: File, storePassword: String, keyPassword: String? = null): ParseResult {
        if (!f.exists() || !f.isFile) return ParseResult.Err("文件不存在或不是普通文件", false, emptyList())
        if (f.length() <= 0L) return ParseResult.Err("文件是空的，不是有效密钥库", false, emptyList())
        if (f.length() > 64L * 1024 * 1024) return ParseResult.Err("文件超过 64 MB，不像普通密钥库，已拒绝解析", false, emptyList())

        // JKS 的私钥条目是 Java 专有的加密结构，Android 的 BouncyCastle JKS SPI 只能读证书条目。
        // 这里用公开的 JKS 容器格式直接读别名和证书链，并校验仓库密码；私钥本身只标记、不解密。
        if (magic(f) == "FEEDFEED") {
            return parseJksLegacy(f, storePassword, keyPassword)
        }

        val tried = ArrayList<String>()
        var passwordErr = false
        var lastMsg = ""
        val pass = storePassword.toCharArray()
        for (type in candidateTypes(f)) {
            tried.add(type)
            try {
                val ks = instance(type)
                FileInputStream(f).use { ks.load(it, pass) }
                val entries = readEntries(ks, storePassword, keyPassword)
                val notes = ArrayList<String>()
                notes.add("这是只读预览：不会导出私钥，也不会修改原文件。")
                notes.add("密钥库和密码一旦泄露，别人可能拿它给你的 APK 签名；不要把文件和密码发给别人。")
                val keyCount = entries.count { it.type == "私钥条目" }
                if (keyCount > 0) notes.add("检测到 $keyCount 个私钥条目。私钥密码和仓库密码可能不同。")
                if (type == "JKS" || type == "JCEKS") notes.add("JKS/JCEKS 是较旧的格式；完整性校验失败通常意味着密码不对或文件被改过。")
                if (type == "BKS" || type == "UBER" || type == "BCFKS") notes.add("BKS/UBER/BCFKS 常见于 Android 或旧系统，能否读取取决于本机安全提供程序。")
                return ParseResult.Ok(
                    Result(
                        storeType = ks.type ?: type,
                        provider = runCatching { ks.provider?.name }.getOrNull() ?: "未知",
                        entryCount = entries.size,
                        entries = entries,
                        notes = notes,
                        usedEmptyPassword = storePassword.isEmpty()
                    )
                )
            } catch (t: Throwable) {
                if (passwordProblem(t)) passwordErr = true
                lastMsg = t.message ?: t.javaClass.simpleName
            }
        }
        val reason = when {
            passwordErr -> "密码不正确，或密钥库完整性校验失败。也可能是文件被改过。"
            lastMsg.isNotBlank() -> "密码不对，或无法识别这个密钥库格式；也可能是文件已损坏/被改动。"
            else -> "无法识别这个密钥库格式。"
        }
        return ParseResult.Err(reason, passwordErr, tried)
    }

    /** JKS 只读解析：读别名、证书链、有效期/指纹，并校验完整性密码；不导出、不解密私钥 */
    private fun parseJksLegacy(f: File, storePassword: String, keyPassword: String?): ParseResult {
        val all = try {
            if (f.length() > 8L * 1024 * 1024) throw IllegalStateException("密钥库文件异常大（超过 8 MB）")
            f.readBytes()
        } catch (t: Throwable) {
            return ParseResult.Err("读取文件失败：${t.message ?: "未知原因"}", false, listOf("JKS"))
        }
        if (all.size < 32) return ParseResult.Err("文件太短，不是有效 JKS", false, listOf("JKS"))
        val body = all.copyOfRange(0, all.size - 20)
        val digestActual = all.copyOfRange(all.size - 20, all.size)
        val digest = try {
            MessageDigest.getInstance("SHA-1").apply {
                update(jksPasswordBytes(storePassword))
                update("Mighty Aphrodite".toByteArray(Charsets.UTF_8))
                update(body)
            }.digest()
        } catch (t: Throwable) {
            return ParseResult.Err("系统缺少 SHA-1，无法校验 JKS", false, listOf("JKS"))
        }
        if (!MessageDigest.isEqual(digest, digestActual)) {
            return ParseResult.Err("密码不正确，或 JKS 文件被改过（完整性校验失败）", true, listOf("JKS"))
        }
        val entries = ArrayList<EntryInfo>()
        try {
            java.io.DataInputStream(java.io.ByteArrayInputStream(body)).use { dis ->
                val magic = dis.readInt()
                val version = dis.readInt()
                if (magic != -17957139) return ParseResult.Err("JKS 魔数不正确，文件已损坏", false, listOf("JKS"))
                if (version != 1 && version != 2) return ParseResult.Err("不支持的 JKS 版本：$version", false, listOf("JKS"))
                val count = dis.readInt()
                if (count < 0 || count > 20000) return ParseResult.Err("JKS 记录数异常：$count", false, listOf("JKS"))
                repeat(count) { idx ->
                    val tag = dis.readInt()
                    val alias = readJksUtf(dis)
                    dis.readLong() // entry date, not essential for the preview
                    when (tag) {
                        1 -> {
                            val keyLen = dis.readInt()
                            if (keyLen < 0 || keyLen > 16 * 1024 * 1024) throw IOException("私钥长度异常")
                            val keyBytes = ByteArray(keyLen)
                            dis.readFully(keyBytes)
                            val chainLen = dis.readInt()
                            if (chainLen < 0 || chainLen > 64) throw IOException("证书链数量异常")
                            val certs = ArrayList<X509Certificate>()
                            repeat(chainLen) {
                                val type = if (version == 2) readJksUtf(dis) else "X.509"
                                val len = dis.readInt()
                                if (len < 0 || len > 16 * 1024 * 1024) throw IOException("证书长度异常")
                                val der = ByteArray(len)
                                dis.readFully(der)
                                try {
                                    val cf = java.security.cert.CertificateFactory.getInstance(type.ifBlank { "X.509" })
                                    val c = cf.generateCertificate(java.io.ByteArrayInputStream(der))
                                    if (c is X509Certificate) certs.add(c)
                                } catch (_: Throwable) {}
                            }
                            val protectAlg = try {
                                javax.crypto.EncryptedPrivateKeyInfo(keyBytes).algName
                            } catch (_: Throwable) { "未知" }
                            val keyCheck = verifyJksPrivateKey(keyBytes, storePassword, keyPassword)
                            entries.add(
                                EntryInfo(
                                    alias = alias,
                                    type = "私钥条目",
                                    certs = certs.mapIndexed { i, c -> certInfo(c, i, certs.size) },
                                    keyAlgorithm = keyCheck.algorithm.ifBlank {
                                        certs.firstOrNull()?.publicKey?.algorithm?.let { "$it（按证书公钥）" } ?: "未解密"
                                    },
                                    keyFormat = if (keyCheck.ok) "JKS / $protectAlg · PKCS#8" else "JKS / $protectAlg",
                                    keyNote = keyCheck.note,
                                    chainNote = chainIssue(certs)
                                )
                            )
                        }
                        2 -> {
                            val type = if (version == 2) readJksUtf(dis) else "X.509"
                            val len = dis.readInt()
                            if (len < 0 || len > 16 * 1024 * 1024) throw IOException("证书长度异常")
                            val der = ByteArray(len)
                            dis.readFully(der)
                            val certs = ArrayList<X509Certificate>()
                            try {
                                val cf = java.security.cert.CertificateFactory.getInstance(type.ifBlank { "X.509" })
                                val c = cf.generateCertificate(java.io.ByteArrayInputStream(der))
                                if (c is X509Certificate) certs.add(c)
                            } catch (_: Throwable) {}
                            entries.add(
                                EntryInfo(
                                    alias = alias,
                                    type = "受信任证书条目",
                                    certs = certs.mapIndexed { i, c -> certInfo(c, i, certs.size) },
                                    keyAlgorithm = "",
                                    keyFormat = "",
                                    keyNote = "",
                                    chainNote = chainIssue(certs)
                                )
                            )
                        }
                        else -> throw IOException("未知 JKS 条目类型 $tag（第 ${idx + 1} 条）")
                    }
                }
            }
        } catch (t: Throwable) {
            return ParseResult.Err("JKS 结构解析失败，文件可能已损坏：${t.message ?: t.javaClass.simpleName}", false, listOf("JKS"))
        }
        val notes = ArrayList<String>()
        notes.add("这是只读预览：不会导出私钥，也不会修改原文件。")
        notes.add("JKS 完整性校验已通过，仓库密码正确。")
        notes.add("JKS 私钥使用 Java 专有加密格式保存；本页只在内存中校验私钥密码，不导出、不写回。")
        if (entries.any { it.type == "私钥条目" }) notes.add("检测到私钥条目。私钥密码和仓库密码可能不同；如果只错私钥密码，证书仍会显示，并单独提示。")
        return ParseResult.Ok(
            Result(
                storeType = "JKS",
                provider = "内置只读 JKS 解析器",
                entryCount = entries.size,
                entries = entries,
                notes = notes,
                usedEmptyPassword = storePassword.isEmpty()
            )
        )
    }

    private data class JksKeyCheck(val ok: Boolean, val algorithm: String, val note: String)

    /**
     * JKS 私钥用 Java 的 KeyProtector：salt(20) + XOR(加密私钥) + SHA1(password + 明文私钥)(20)。
     * 这里只在内存里还原一次来校验私钥密码和算法，不保存、不导出、不写回。
     */
    private fun verifyJksPrivateKey(keyBytes: ByteArray, storePassword: String, keyPassword: String?): JksKeyCheck {
        val enc = try {
            javax.crypto.EncryptedPrivateKeyInfo(keyBytes)
        } catch (_: Throwable) {
            return JksKeyCheck(false, "", "JKS 私钥结构无法识别；证书信息仍可查看。")
        }
        val data = enc.encryptedData ?: return JksKeyCheck(false, "", "JKS 私钥数据为空；证书信息仍可查看。")
        if (data.size < 40) return JksKeyCheck(false, "", "JKS 私钥数据太短；证书信息仍可查看。")
        val salt = data.copyOfRange(0, 20)
        val encrypted = data.copyOfRange(20, data.size - 20)
        val checksum = data.copyOfRange(data.size - 20, data.size)
        val candidates = LinkedHashSet<String>()
        if (!keyPassword.isNullOrEmpty()) candidates.add(keyPassword)
        if (storePassword.isNotEmpty()) candidates.add(storePassword)
        candidates.add("")
        for (pwd in candidates) {
            try {
                val pwdBytes = jksPasswordBytes(pwd)
                val xor = ByteArray(encrypted.size)
                var digest = salt
                var off = 0
                while (off < xor.size) {
                    digest = MessageDigest.getInstance("SHA-1").apply {
                        update(pwdBytes)
                        update(digest)
                    }.digest()
                    val n = minOf(20, xor.size - off)
                    System.arraycopy(digest, 0, xor, off, n)
                    off += n
                }
                val plain = ByteArray(encrypted.size) { i -> (encrypted[i].toInt() xor xor[i].toInt()).toByte() }
                val want = MessageDigest.getInstance("SHA-1").apply {
                    update(pwdBytes)
                    update(plain)
                }.digest()
                if (MessageDigest.isEqual(want, checksum)) {
                    val alg = pkcs8Algorithm(plain)
                    return JksKeyCheck(true, alg, "私钥密码正确（只读校验，不会导出或保存私钥）")
                }
            } catch (_: Throwable) {
            }
        }
        return JksKeyCheck(false, "", "这个别名的私钥密码不匹配；证书信息仍可查看。")
    }

    private fun pkcs8Algorithm(der: ByteArray): String {
        for (alg in listOf("RSA", "EC", "DSA", "Ed25519", "Ed448")) {
            try {
                java.security.KeyFactory.getInstance(alg)
                    .generatePrivate(java.security.spec.PKCS8EncodedKeySpec(der))
                    .algorithm?.let { if (it.isNotBlank()) return it }
            } catch (_: Throwable) {
            }
        }
        return "PKCS#8 私钥"
    }

    private fun jksPasswordBytes(password: String): ByteArray {
        val out = ByteArray(password.length * 2)
        var j = 0
        for (c in password) {
            out[j++] = (c.code shr 8).toByte()
            out[j++] = c.code.toByte()
        }
        return out
    }

    private fun readJksUtf(dis: java.io.DataInputStream): String {
        val n = dis.readUnsignedShort()
        if (n == 0) return ""
        val b = ByteArray(n)
        dis.readFully(b)
        val sb = StringBuilder(n)
        var i = 0
        while (i < n) {
            val v = b[i].toInt() and 0xFF
            when {
                v < 0x80 -> { sb.append(v.toChar()); i++ }
                (v and 0xE0) == 0xC0 && i + 1 < n -> {
                    val v2 = b[i + 1].toInt() and 0x3F
                    sb.append((((v and 0x1F) shl 6) or v2).toChar()); i += 2
                }
                (v and 0xF0) == 0xE0 && i + 2 < n -> {
                    val v2 = b[i + 1].toInt() and 0x3F
                    val v3 = b[i + 2].toInt() and 0x3F
                    sb.append((((v and 0x0F) shl 12) or (v2 shl 6) or v3).toChar()); i += 3
                }
                else -> { i++ }
            }
        }
        return sb.toString()
    }

    private fun readEntries(ks: KeyStore, storePass: String, keyPass: String?): List<EntryInfo> {
        val aliases = runCatching { ks.aliases().toList().sorted() }.getOrElse { emptyList() }
        return aliases.map { alias ->
            val isPrivate = runCatching { ks.entryInstanceOf(alias, KeyStore.PrivateKeyEntry::class.java) }.getOrDefault(false)
            val isTrusted = runCatching { ks.entryInstanceOf(alias, KeyStore.TrustedCertificateEntry::class.java) }.getOrDefault(false)
            val isSecret = runCatching { ks.entryInstanceOf(alias, KeyStore.SecretKeyEntry::class.java) }.getOrDefault(false)
            val type = when {
                isPrivate -> "私钥条目"
                isTrusted -> "受信任证书条目"
                isSecret -> "对称密钥条目"
                else -> "其他条目"
            }
            val chain = runCatching { ks.getCertificateChain(alias)?.toList() }.getOrNull()
                ?: runCatching { ks.getCertificate(alias)?.let { listOf(it) } }.getOrNull()
                ?: emptyList()
            val certs = chain.filterIsInstance<X509Certificate>().mapIndexed { i, c ->
                certInfo(c, i, chain.size)
            }
            var keyAlg = ""
            var keyFormat = ""
            var keyNote = ""
            if (isPrivate || isSecret) {
                val candidates = linkedSetOf<String>()
                if (!keyPass.isNullOrEmpty()) candidates.add(keyPass)
                if (storePass.isNotEmpty()) candidates.add(storePass)
                candidates.add("")
                var key: Key? = null
                var lastErr: Throwable? = null
                for (p in candidates) {
                    try {
                        key = ks.getKey(alias, p.toCharArray())
                        if (key != null) break
                    } catch (t: Throwable) { lastErr = t }
                }
                if (key != null) {
                    keyAlg = key.algorithm ?: ""
                    keyFormat = key.format ?: ""
                    keyNote = when (key) {
                        is PrivateKey -> "私钥可读取（只读预览，不会导出）"
                        is SecretKey -> "对称密钥可读取（只读预览，不会导出）"
                        else -> "密钥可读取（只读预览，不会导出）"
                    }
                } else {
                    keyNote = "这个别名的私钥密码不匹配；证书信息仍可查看。"
                    if (lastErr?.message?.isNotBlank() == true) keyNote += "（" + lastErr.message!!.take(80) + "）"
                }
            }
            val chainNote = chainIssue(chain)
            EntryInfo(alias, type, certs, keyAlg, keyFormat, keyNote, chainNote)
        }
    }

    private fun chainIssue(chain: List<java.security.cert.Certificate>): String {
        if (chain.size <= 1) return ""
        for (i in 0 until chain.size - 1) {
            val c = chain[i] as? X509Certificate ?: continue
            val n = chain[i + 1] as? X509Certificate ?: continue
            if (c.issuerX500Principal != n.subjectX500Principal) {
                return "证书链不连续：第 ${i + 1} 张证书的颁发者和第 ${i + 2} 张证书的主体对不上。"
            }
        }
        return ""
    }

    private fun certInfo(c: X509Certificate, index: Int, total: Int): CertInfo {
        val now = Date()
        val status = when {
            runCatching { c.notAfter.before(now) }.getOrDefault(false) -> "已过期"
            runCatching { c.notBefore.after(now) }.getOrDefault(false) -> "尚未生效"
            else -> "有效期内"
        }
        val selfSigned = runCatching { c.subjectX500Principal == c.issuerX500Principal }.getOrDefault(false)
        val san = runCatching {
            c.subjectAlternativeNames?.joinToString("; ") { it.joinToString("=") }.orEmpty()
        }.getOrDefault("")
        val ku = runCatching {
            c.keyUsage?.let { u ->
                val names = listOf("数字签名", "不可否认", "密钥加密", "数据加密", "密钥协商", "证书签名", "CRL 签名", "仅加密", "仅解密")
                names.filterIndexed { i, _ -> u.getOrNull(i) == true }.joinToString("、")
            }.orEmpty()
        }.getOrDefault("")
        val eku = runCatching { c.extendedKeyUsage?.joinToString("、").orEmpty() }.getOrDefault("")
        val bc = runCatching { c.basicConstraints }.getOrDefault(-1)
        val basic = if (bc < 0) "未标注" else if (bc == 0) "是 CA" else "是 CA，路径长度限制 $bc"
        val chainNote = if (selfSigned) "自签名证书（不是公共 CA 签发，不能据此判断受信任）" else ""
        return CertInfo(
            subject = c.subjectX500Principal.name,
            issuer = c.issuerX500Principal.name,
            serial = c.serialNumber.toString(16).uppercase(Locale.ROOT),
            notBefore = fmt(c.notBefore),
            notAfter = fmt(c.notAfter),
            sigAlg = c.sigAlgName,
            sigOid = c.sigAlgOID,
            publicKey = keyText(c.publicKey),
            version = "v" + c.version,
            sha1 = fingerprint(c, "SHA-1"),
            sha256 = fingerprint(c, "SHA-256"),
            status = status,
            selfSigned = selfSigned,
            san = san,
            keyUsage = ku,
            extendedUsage = eku,
            basicConstraints = basic,
            chainNote = chainNote
        )
    }

    private fun fmt(d: Date): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(d)

    private fun fingerprint(c: X509Certificate, alg: String): String = try {
        MessageDigest.getInstance(alg).digest(c.encoded).joinToString(":") {
            "%02X".format(it)
        }
    } catch (_: Throwable) { "" }

    private fun keyText(k: PublicKey): String {
        val bits = when (k) {
            is RSAPublicKey -> k.modulus.bitLength().toString() + " 位"
            is ECPublicKey -> k.params.order.bitLength().toString() + " 位"
            is DSAPublicKey -> k.params.p.bitLength().toString() + " 位"
            else -> ""
        }
        return (k.algorithm ?: "未知") + (if (bits.isNotEmpty()) " · $bits" else "")
    }
}
