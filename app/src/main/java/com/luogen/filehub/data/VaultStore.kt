package com.luogen.filehub.data

import android.content.Context
import com.luogen.filehub.model.FileItem
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/** 加密保险箱：文件以 AES-256-GCM 加密存放在应用私有目录 .vault，其他文件管理器不可见 */
object VaultStore {

    fun dir(ctx: Context): File {
        val d = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, ".vault")
        if (!d.exists()) d.mkdirs()
        // 防止系统媒体库/相册索引到这里的加密文件
        try {
            val nm = File(d, ".nomedia")
            if (!nm.exists()) nm.writeText("")
        } catch (_: Throwable) {}
        return d
    }

    private fun metaFile(ctx: Context) = File(dir(ctx), "vault.json")

    data class Entry(
        val id: String,
        val name: String,
        val mime: String,
        val size: Long,
        val time: Long,
        val orig: String = ""
    ) {
        fun toItem(ctx: Context): FileItem {
            val f = File(dir(ctx), id)
            return FileItem(
                path = f.absolutePath, name = name, size = size, modified = time,
                mime = mime, id = id, encrypted = true
            )
        }
    }

    fun list(ctx: Context): List<Entry> {
        val f = metaFile(ctx)
        if (!f.exists()) return emptyList()
        val out = ArrayList<Entry>()
        try {
            val arr = JSONArray(f.readText())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(
                    Entry(
                        id = o.optString("id"), name = o.optString("name"),
                        mime = o.optString("mime"), size = o.optLong("size"),
                        time = o.optLong("time"), orig = o.optString("orig")
                    )
                )
            }
        } catch (_: Exception) {
            // 索引读坏了：留备份，避免下一次 save 把整张表覆盖成空
            try {
                f.renameTo(File(f.parentFile, "vault.json.broken-" + System.currentTimeMillis()))
                // 只保留最近 2 份损坏索引，旧备份不能无限堆着占空间。
                f.parentFile?.listFiles()
                    ?.filter { it.name.startsWith("vault.json.broken-") }
                    ?.sortedByDescending { it.lastModified() }
                    ?.drop(2)
                    ?.forEach { it.delete() }
            } catch (_: Throwable) {}
        }
        return out.sortedByDescending { it.time }
    }

    private fun save(ctx: Context, list: List<Entry>): Boolean {
        val arr = JSONArray()
        list.forEach { e ->
            arr.put(
                JSONObject().put("id", e.id).put("name", e.name).put("mime", e.mime)
                    .put("size", e.size).put("time", e.time).put("orig", e.orig)
            )
        }
        return AtomicWrite.text(metaFile(ctx), arr.toString())
    }

    fun add(ctx: Context, src: File, key: SecretKey): Boolean {
        if (!src.exists() || src.isDirectory) return false
        val id = "v_" + UUID.randomUUID().toString().replace("-", "") + ".enc"
        val target = File(dir(ctx), id)
        val ok = Crypto.encryptFile(src, target, key)
        if (!ok) {
            target.delete()
            return false
        }
        val list = list(ctx).toMutableList()
        list.add(
            Entry(
                id = id, name = src.name, mime = TypeDetect.mimeOf(src.name),
                size = src.length(), time = System.currentTimeMillis(), orig = src.absolutePath
            )
        )
        if (!save(ctx, list)) {
            // 记录没写进去，加密文件也不能留着，否则文件既不在原处也进不了保险箱
            try { target.delete() } catch (_: Throwable) {}
            return false
        }
        return true
    }

    fun exportTo(ctx: Context, entry: Entry, dest: File, key: SecretKey): Boolean {
        val src = File(dir(ctx), entry.id)
        if (!src.exists()) return false
        return Crypto.decryptFile(src, dest, key)
    }

    /** 解密还原：能回原目录就回原目录，否则放 Download；成功后从保险箱移除 */
    fun restore(ctx: Context, entry: Entry, key: SecretKey): String? {
        val src = File(dir(ctx), entry.id)
        if (!src.exists()) return "加密文件缺失"
        val orig = entry.orig.takeIf { it.isNotEmpty() }?.let { File(it) }
        val base = orig?.parentFile?.takeIf { it.exists() && it.isDirectory }
            ?: File(android.os.Environment.getExternalStorageDirectory(), "Download").takeIf { it.exists() }
            ?: android.os.Environment.getExternalStorageDirectory()
        val out = FileOps.uniqueTarget(base, entry.name)
        val ok = Crypto.decryptFile(src, out, key)
        if (!ok) {
            try { out.delete() } catch (_: Throwable) {}
            return "还原失败（文件损坏或密钥不匹配）"
        }
        if (!deleteChecked(ctx, entry)) {
            // 索引已经移除、只是密文没删掉：在同一调用里补删一次，别让用户“再点一次还原”又解出第二份
            val stillIndexed = list(ctx).any { it.id == entry.id }
            if (!stillIndexed) {
                val enc = File(dir(ctx), entry.id)
                try {
                    if (!enc.exists() || enc.delete()) {
                        FileOps.purgeIndex(ctx, enc.absolutePath)
                        return null
                    }
                } catch (_: Throwable) {}
            }
            return "文件已还原，但保险箱记录没移除；请重试"
        }
        return null
    }

    private fun deleteChecked(ctx: Context, entry: Entry): Boolean {
        val old = list(ctx)
        val ok = save(ctx, old.filterNot { it.id == entry.id })
        // 先改索引再删密文：索引失败时密文还在，文件不会凭空消失
        if (!ok) return false
        val enc = File(dir(ctx), entry.id)
        if (enc.exists() && !enc.delete()) {
            // 密文删不掉就把索引加回去，避免留下用户再也处理不了的孤儿 .enc
            try { save(ctx, old) } catch (_: Throwable) {}
            return false
        }
        // 直接 File.delete 不会清 MediaStore 索引，旧记录会一直挂在系统相册/下载列表
        FileOps.purgeIndex(ctx, enc.absolutePath)
        return true
    }

    fun delete(ctx: Context, entry: Entry) { deleteChecked(ctx, entry) }

    fun clear(ctx: Context): Boolean {
        // 先成功写空索引，再删密文；反过来索引失败会留下指向空文件的幽灵条目
        val old = list(ctx)
        if (!save(ctx, emptyList())) return false
        old.forEach {
            val f = File(dir(ctx), it.id)
            f.delete()
            FileOps.purgeIndex(ctx, f.absolutePath)
        }
        return true
    }

    fun totalSize(ctx: Context): Long = list(ctx).sumOf { it.size }
}

/** 保险箱的解锁凭证：数字密码 / 图案密码 / 问答密码，全部只用于包裹同一个随机主密钥 */
object VaultManager {

    data class Cred(
        val id: String,
        val type: String,
        val label: String,
        val salt: String,
        val iter: Int,
        val iv: String,
        val wrapped: String,
        val kdf: String = ""
    )

    fun creds(): List<Cred> {
        val out = ArrayList<Cred>()
        try {
            val arr = JSONArray(Prefs.vaultCredsRaw())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(
                    Cred(
                        id = o.optString("id"),
                        type = o.optString("type"),
                        label = o.optString("label"),
                        salt = o.optString("salt"),
                        iter = o.optInt("iter", Crypto.iter()),
                        iv = o.optString("iv"),
                        wrapped = o.optString("wrapped"),
                        kdf = o.optString("kdf")
                    )
                )
            }
        } catch (_: Exception) {}
        return out
    }

    private fun save(list: List<Cred>) {
        val arr = JSONArray()
        list.forEach { c ->
            arr.put(
                JSONObject().put("id", c.id).put("type", c.type).put("label", c.label)
                    .put("salt", c.salt).put("iter", c.iter).put("iv", c.iv)
                    .put("wrapped", c.wrapped).put("kdf", c.kdf)
            )
        }
        Prefs.setVaultCreds(arr.toString())
    }

    fun hasCreds(): Boolean = creds().isNotEmpty()

    fun types(): List<String> = creds().map { it.type }.distinct()

    /** 用指定类型 + 作答内容尝试解锁，成功返回主密钥 */
    fun unlock(type: String, payload: String): SecretKey? {
        val candidates = creds().filter { it.type == type }
        for (c in candidates) {
            val key = unwrap(c, payload) ?: continue
            return key
        }
        return null
    }

    private fun unwrap(c: Cred, payload: String): SecretKey? {
        val salt = try { Crypto.unb64(c.salt) } catch (_: Throwable) { return null }
        // 老记录没存 kdf：两种算法都试一遍，避免系统升级后保险箱打不开
        val algos = if (c.kdf.isNotEmpty()) listOf(c.kdf, Crypto.otherKdf(c.kdf)) else
            listOf("PBKDF2WithHmacSHA256", "PBKDF2WithHmacSHA1")
        for (a in algos) {
            try {
                val derive = Crypto.deriveKey(payload, salt, c.iter, a)
                val plain = Crypto.decrypt(derive, Crypto.unb64(c.iv) + Crypto.unb64(c.wrapped))
                if (plain != null) return SecretKeySpec(plain, "AES")
            } catch (_: Throwable) {
            }
        }
        return null
    }

    /** 把一种口令包成一条凭证（同一个主密钥），不落盘 */
    private fun wrap(type: String, label: String, payload: String, vaultKey: SecretKey, seq: Int = 0): Cred {
        val salt = Crypto.random(16)
        val derive = Crypto.deriveKey(payload, salt, Crypto.iter())
        val enc = Crypto.encrypt(derive, vaultKey.encoded)
        val iv = enc.copyOfRange(0, 12)
        val wrapped = enc.copyOfRange(12, enc.size)
        return Cred(
            id = "c_" + System.currentTimeMillis() + "_" + seq + "_" + (Math.random() * 1000).toInt(),
            type = type, label = label,
            salt = Crypto.b64(salt), iter = Crypto.iter(), kdf = Crypto.defaultKdf(),
            iv = Crypto.b64(iv), wrapped = Crypto.b64(wrapped)
        )
    }

    /** 新增一个凭证（包裹同一个主密钥） */
    fun addCred(type: String, label: String, payload: String, vaultKey: SecretKey): Boolean {
        return try {
            save(creds() + wrap(type, label, payload, vaultKey))
            true
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * 修改某一条解锁方式：可以同时换类型、换问题、换答案。
     * 先把新凭证全部包好，再一次性写盘（旧记录在同一次 save 里删掉），避免改到一半旧密码没了、新密码又没生效。
     */
    fun replaceCred(oldId: String, items: List<Triple<String, String, String>>, vaultKey: SecretKey): Boolean {
        if (items.isEmpty()) return false
        if (items.any { it.third.isBlank() || it.second.isBlank() }) return false
        return try {
            val list = creds()
            if (list.none { it.id == oldId }) return false
            val fresh = items.mapIndexed { i, (t, l, p) -> wrap(t, l, p, vaultKey, i) }
            // 写盘前先按新口令真解一遍：解不开就整单放弃，旧解锁方式保持原样，绝不把用户锁在门外
            fresh.forEachIndexed { i, c ->
                val k = unwrap(c, items[i].third) ?: return false
                if (!k.encoded.contentEquals(vaultKey.encoded)) return false
            }
            save(list.filterNot { it.id == oldId } + fresh)
            true
        } catch (_: Throwable) {
            false
        }
    }

    data class Recovery(val key: SecretKey, val repaired: Boolean, val newType: String)

    /**
     * 旧版“修改密码”把新口令塞进了旧类型里（例如问答记录里装的是图案串），导致锁屏显示旧方式、新方式又没入口。
     * 这里按用户最后设置的那种方式去试：只要口令能解开任意一条记录，就把那条记录改成正确类型/标签，并返回主密钥。
     * 只是把用户本来就知道的口令重新归类，不会降低安全性。
     */
    fun recoverLegacy(type: String, payload: String, question: String = ""): Recovery? {
        val clean = payload.trim()
        val valid = when (type) {
            "pattern" -> clean.startsWith("p:") && clean.length > 2
            "pin" -> clean.length >= 4 && clean.all { it.isDigit() }
            else -> clean.isNotBlank()
        }
        if (!valid) return null
        var hit: Cred? = null
        var key: SecretKey? = null
        // 只找“类型和最后设置的方式不一致”的记录，避免把另一条本来正常的备用方式误改掉
        creds().filter { it.type != type }.forEach { c ->
            if (key == null) {
                val k = unwrap(c, clean)
                if (k != null) { hit = c; key = k }
            }
        }
        val c = hit ?: return null
        val k = key ?: return null
        val label = when (type) {
            "pattern" -> "图案密码"
            "pin" -> "数字密码"
            else -> question.trim().ifBlank {
                c.label.takeIf { it.isNotBlank() && it != "数字密码" && it != "图案密码" }
                    ?: "问题（旧版恢复）"
            }
        }
        val needFix = c.type != type || c.label != label
        val repaired = if (needFix) replaceCred(c.id, listOf(Triple(type, label, clean)), k) else false
        return Recovery(k, repaired, type)
    }

    fun clearAll() {
        Prefs.setVaultCreds("[]")
    }

    /** 主密钥：每次解锁后由外部持有；这里提供一个随机生成的入口 */
    fun newRandomKey(): SecretKey = SecretKeySpec(Crypto.random(32), "AES")
}
