package com.luogen.filehub.data

import android.content.Context
import android.util.Base64
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import com.luogen.filehub.model.toSizeText

/**
 * 版权加密音频（DRM 私有容器）识别。
 *
 * 判断原则：**先看内容，再看名字**。
 * 1. 真 FLAC 一定以 "fLaC" 开头，真 MP3 以 ID3 或 0xFF 帧同步开头，真 M4A 以 "ftyp" 开头…；
 * 2. 后缀写着 flac/mp3/m4a，但文件头对不上 —— 说明外面套了一层壳（加密容器），
 *    这时才去认它的壳是谁的（酷狗 KGG/KGM、网易云 NCM、QQ 音乐 QMC、酷我 KWM、Apple M4P、Audible AAX…）；
 * 3. 名字里只是“碰巧带个 .kgg”但内容是真 FLAC（比如用户自己改的名 “你好.kgg.flac”），
 *    头部校验通过 → 当作正常 FLAC，照常播放，不提示任何“去客户端播放”。
 */
object DrmAudio {

    data class Verdict(
        val vendor: String,       // 酷狗音乐 / 网易云音乐 / QQ音乐 / 酷我音乐 / Apple / Audible / 未知
        val tag: String,          // KGG / KGM / NCM / QMC / M4P / AAX …
        val formatHint: String,   // 壳里大概是 FLAC / MP3 / 未知
        val locked: Boolean,
        val headline: String,
        val reason: String,
        val advice: String
    ) {
        /** 列表/详情里应该显示的“格式” */
        val display: String get() = if (locked) "$vendor 加密音频（$tag）" else "$tag"
    }

    private val cache = ConcurrentHashMap<String, Any>()
    private const val NONE = "none"

    private fun cached(path: String, size: Long, mtime: Long): Verdict? {
        val k = "$path|$size|$mtime"
        val v = cache[k] ?: return null
        @Suppress("UNCHECKED_CAST")
        return if (v == NONE) null else v as Verdict
    }

    private fun put(path: String, size: Long, mtime: Long, v: Verdict?) {
        if (cache.size > 800) cache.clear()
        cache["$path|$size|$mtime"] = v ?: NONE
    }

    /** 是否是会被这类壳包装的音频后缀 */
    fun audioExt(name: String): String = name.substringAfterLast('.', "").lowercase()

    fun relevant(name: String): Boolean {
        val e = audioExt(name)
        if (e in setOf("flac", "mp3", "m4a", "m4b", "aac", "ogg", "oga", "opus", "wav", "ape", "wma", "aif", "aiff", "amr", "mka")) return true
        // 单个后缀就是壳（song.kgg / song.ncm / song.qflac …）
        val tokens = name.lowercase().split('.')
        return tokens.any { it in SHELL_EXTS }
    }

    private val SHELL_EXTS = setOf(
        "kgg", "kgm", "kgma", "kgtemp",            // 酷狗
        "ncm",                                      // 网易云
        "qmc", "qmc0", "qmc2", "qmc3", "qmcflac", "qmcogg", "qflac", "mflac", "mgg", "mflac0", "tm0", "tm2", "tm3", "tm6", // QQ 音乐
        "kwm",                                      // 酷我
        "xm",                                       // 虾米（已停服）
        "m4p",                                      // Apple FairPlay
        "aax", "aa",                                // Audible
        "dm", "dcf"                                 // 其他 DRM
    )

    fun probe(name: String, f: File): Verdict? {
        val size = try { f.length() } catch (_: Throwable) { 0L }
        val mtime = try { f.lastModified() } catch (_: Throwable) { 0L }
        cached(f.absolutePath, size, mtime)?.let { return it }
        val head = try {
            f.inputStream().use { ins ->
                val buf = ByteArray(16 * 1024)
                val n = ins.read(buf)
                if (n <= 0) ByteArray(0) else buf.copyOf(n)
            }
        } catch (_: Throwable) { null }
        val v = if (head == null || head.isEmpty()) null else classify(name, f, head)
        put(f.absolutePath, size, mtime, v)
        return v
    }

    private fun classify(name: String, f: File, head: ByteArray): Verdict? {
        val ext = audioExt(name)
        val tokens = name.lowercase().split('.')
        // 1) 强特征壳（内容级）
        if (head.size >= 8 && ascii(head, 0, 8) == "CTENFDAM") return ncm(f)
        if (head.size >= 4 && u(head, 0) == 0x7CD532EB.toInt()) return kgm(f)
        if (head.size >= 16 && ascii(head, 4, 4) == "ftyp") {
            val brand = ascii(head, 8, 4)
            if (brand == "M4P " || brand == "M4P\u0000" || brand.startsWith("M4P")) return m4p(f)
        }
        // 2) 内容本身就是标准音频（哪怕后缀被改过，比如 WAV 改名成 .mp3）：
        //    没有加密壳就应当直接播，不能因为“后缀对不上”拦下来
        val realKind = contentAudioKind(head)
        if (realKind != null) return null
        // 3) 内容像不像“它自称的格式”
        val looksReal = when (ext) {
            "flac" -> ascii(head, 0, 4) == "fLaC"
            "mp3" -> startsWith(head, "ID3") || (head.size > 2 && (head[0].toInt() and 0xFF) == 0xFF && (head[1].toInt() and 0xE0) == 0xE0)
            "m4a", "m4b" -> ascii(head, 4, 4) == "ftyp"
            "aac" -> ascii(head, 4, 4) == "ftyp" || startsWith(head, "ADIF") || startsWith(head, "ADTS")
            "ogg", "oga", "opus" -> startsWith(head, "OggS")
            "wav" -> startsWith(head, "RIFF") && ascii(head, 8, 4) == "WAVE"
            "ape" -> startsWith(head, "MAC ")
            "wma" -> head.size >= 4 && u(head, 0) == 0x3026B275.toInt()
            "aif", "aiff" -> startsWith(head, "FORM")
            "amr" -> startsWith(head, "#!AMR")
            "mka" -> head.size >= 4 && u(head, 0) == 0x1A45DFA3
            else -> true
        }
        if (looksReal) return null   // 内容自洽：正常播放，哪怕名字里带 .kgg
        // 3) 内容是壳、名字能说明是谁的壳
        val token = tokens.firstOrNull { it in SHELL_EXTS }
        return when (token) {
            "kgg", "kgm", "kgma", "kgtemp" -> kgm(f, token!!.uppercase())
            "ncm" -> ncm(f)
            "qmc", "qmc0", "qmc2", "qmc3", "qmcflac", "qmcogg", "qflac", "mflac", "mgg", "mflac0", "tm0", "tm2", "tm3", "tm6" -> qq(f)
            "kwm" -> kuwo(f)
            "xm" -> xiami(f)
            "m4p" -> m4p(f)
            "aax", "aa" -> audible(f)
            "dm", "dcf" -> generic(f, "未知 DRM 加密音频", token!!.uppercase(), "可能来自某个音乐/阅读平台的加密下载")
            // 认不出厂商、内容也不是标准音频：不拦，交给播放器试；真放不了会按“坏文件”跳过并提示
            else -> null
        }
    }

    // ---------- 各家壳 ----------

    private fun kgm(f: File, tag: String = "KGM"): Verdict {
        val inner = innerGuess(f)
        return Verdict(
            "酷狗音乐", tag, inner, true,
            "这是酷狗的加密音频",
            "酷狗下载的歌曲外面套了一层自己的加密壳（$tag），壳里才是${if (inner == "未知") "原始音频" else inner}。普通播放器读到壳就停了，所以进度条是 0:00、也放不出声——文件本身没坏，是锁着。",
            "用酷狗音乐手机端或电脑客户端直接播放；要通用格式，就在酷狗里把「下载格式」改成 MP3/FLAC 重新下载。"
        )
    }

    private fun ncm(f: File): Verdict = Verdict(
        "网易云音乐", "NCM", innerGuess(f), true,
        "这是网易云的加密音频",
        "网易云下载的歌曲是 NCM 容器（开头是 CTENFDAM），里面才是 MP3/FLAC，外面这层只有网易云能解。",
        "用网易云音乐客户端播放；或换非加密格式重新下载。"
    )

    private fun qq(f: File): Verdict = Verdict(
        "QQ音乐", "QMC", innerGuess(f), true,
        "这是 QQ 音乐的加密音频",
        "QQ 音乐下载的歌曲用 QMC 系（QMC0/QMC3/QMFLAC/MFLAC/MGG）加密，必须在 QQ 音乐里播。",
        "用 QQ 音乐客户端播放；或改下载格式后重新下载。"
    )

    private fun kuwo(f: File): Verdict = Verdict(
        "酷我音乐", "KWM", innerGuess(f), true,
        "这是酷我的加密音频",
        "酷我下载的歌曲是 KWM 加密容器，只有酷我客户端能解。",
        "用酷我音乐客户端播放；或换通用格式重新下载。"
    )

    private fun xiami(f: File): Verdict = Verdict(
        "虾米音乐", "XM", innerGuess(f), true,
        "虾米（已停服）的加密音频",
        "这是虾米音乐早期的 XM 加密文件。虾米已经在 2021 年停服，官方客户端也不能再解密了。",
        "这类文件基本无法再解开，只能找同曲目的通用格式重新获取。"
    )

    private fun m4p(f: File): Verdict = Verdict(
        "Apple", "M4P", "M4A（FairPlay 加密）", true,
        "这是 Apple 的 FairPlay 加密音频",
        "M4P 是 iTunes Store 早期带 FairPlay DRM 的 AAC。它的容器是标准 MP4，但音频数据被 FairPlay 加密，非 Apple 设备/授权账号解不开。",
        "在登录同一 Apple ID 的 Apple 设备上播放；或购买无 DRM 版本。"
    )

    private fun audible(f: File): Verdict = Verdict(
        "Audible", if (audioExt(f.name) == "aa") "AA" else "AAX", "AA/AAX（有声书）", true,
        "这是 Audible 的有声书加密文件",
        "AA/AAX 是 Audible 的有声书格式，带账号绑定加密，需要 Audible 官方 App + 授权账号才能播。",
        "用 Audible App 播放；或在 Audible 里导出兼容格式。"
    )

    private fun generic(f: File, name: String, tag: String, reason: String): Verdict = Verdict(
        "未知平台", tag, innerGuess(f), true,
        name,
        "$reason。后缀写着 ${audioExt(f.name).uppercase()}，但文件头不是该格式的标准头，所以按音频播会 0:00 / 没声音。",
        "先用官方客户端或原始来源打开；确认不是加密的话，可能是文件损坏或没下载完，重新下载一次。"
    )

    /** 壳里到底是什么：看壳里能不能翻出标准音频头，翻不到就未知 */
    private fun innerGuess(f: File): String {
        return try {
            f.inputStream().use { ins ->
                val buf = ByteArray(64 * 1024)
                val n = ins.read(buf)
                if (n <= 0) return "未知"
                val s = String(buf, 0, n, Charsets.ISO_8859_1)
                when {
                    s.contains("fLaC") -> "FLAC"
                    s.contains("OggS") -> "OGG/Opus"
                    s.contains("ID3") -> "MP3"
                    s.contains("ftyp") -> "M4A/AAC"
                    s.contains("RIFF") -> "WAV"
                    else -> "未知"
                }
            }
        } catch (_: Throwable) { "未知" }
    }

    // ---------- 说明页 ----------

    fun page(ctx: Context, path: String, v: Verdict): String {
        val f = File(path)
        val name = f.name
        val size = try { f.length().toSizeText() } catch (_: Throwable) { "未知" }
        val html = StringBuilder()
        html.append("""<!doctype html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<style>
:root{color-scheme:dark}
body{margin:0;background:#101318;color:#e8ecf3;font:16px/1.7 -apple-system,"Noto Sans SC",sans-serif;padding:28px 22px 40px}
.card{background:#171c24;border:1px solid #232a35;border-radius:18px;padding:20px}
h1{font-size:20px;margin:0 0 4px}
.sub{color:#8b96a8;font-size:13px;margin-bottom:18px}
.k{color:#8b96a8;font-size:13px;margin-top:16px}
.v{font-size:15px;word-break:break-all}
.badge{display:inline-block;background:#2a1f12;color:#f0b45c;border:1px solid #4a3418;border-radius:999px;font-size:12px;padding:3px 10px;margin-top:10px}
.reason{margin-top:18px;color:#c8d1de}
.advice{margin-top:16px;background:#12241c;border:1px solid #1e3a2c;color:#a9e3c4;border-radius:12px;padding:12px 14px}
.foot{color:#66707f;font-size:12px;margin-top:22px}
</style></head><body><div class="card">""")
        html.append("<h1>${esc(v.headline)}</h1>")
        html.append("<div class=\"sub\">${esc(name)}</div>")
        html.append("<div class=\"badge\">${esc(v.vendor)} · ${esc(v.tag)}</div>")
        html.append("<div class=\"k\">文件大小</div><div class=\"v\">${esc(size)}</div>")
        html.append("<div class=\"k\">壳里音频</div><div class=\"v\">${esc(v.formatHint)}</div>")
        html.append("<div class=\"k\">位置</div><div class=\"v\">${esc(f.parent ?: "")}</div>")
        html.append("<div class=\"reason\">${esc(v.reason)}</div>")
        html.append("<div class=\"advice\">${esc(v.advice)}</div>")
        html.append("<div class=\"foot\">罗根只做识别，不去破解版权加密。识别依据：文件头 + 后缀，不只看名字。</div>")
        html.append("</div></body></html>")
        // WebView 页面参数要的是「文件路径」：先落到缓存里，再把这个路径交出去
        return try {
            val dir = File(ctx.cacheDir, "drmview").apply { mkdirs() }
            val out = File(dir, "drm_" + Integer.toHexString(path.hashCode()) + "_" + f.length() + ".html")
            out.writeText(html.toString(), Charsets.UTF_8)
            out.absolutePath
        } catch (_: Throwable) { "" }
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    /** 按文件头判断“这确实是一段音频”，与后缀无关 */
    fun contentAudioKind(head: ByteArray): String? {
        if (head.size < 4) return null
        return when {
            ascii(head, 0, 4) == "fLaC" -> "FLAC"
            startsWith(head, "ID3") -> "MP3"
            (head[0].toInt() and 0xFF) == 0xFF && (head[1].toInt() and 0xE0) == 0xE0 -> "MP3/AAC"
            ascii(head, 4, 4) == "ftyp" -> "M4A/AAC"
            ascii(head, 0, 4) == "OggS" -> "OGG/Opus"
            ascii(head, 0, 4) == "RIFF" && ascii(head, 8, 4) == "WAVE" -> "WAV"
            startsWith(head, "MAC ") -> "APE"
            head.size >= 4 && u(head, 0) == 0x3026B275.toInt() -> "WMA"
            startsWith(head, "FORM") -> "AIFF"
            startsWith(head, "#!AMR") -> "AMR"
            head.size >= 4 && u(head, 0) == 0x1A45DFA3.toInt() -> "MKA/WebM"
            else -> null
        }
    }

    /** 只给详情用：文件头真实格式（用于“后缀写 X，内容是 Y”的提示） */
    fun contentFormat(f: File): String? = try {
        f.inputStream().use { ins ->
            val b = ByteArray(16); val n = ins.read(b)
            if (n < 4) null else contentAudioKind(if (n == 16) b else b.copyOf(n))
        }
    } catch (_: Throwable) { null }

    // ---------- 工具 ----------

    private fun u(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) shl 24) or ((b[off + 1].toInt() and 0xFF) shl 16) or
            ((b[off + 2].toInt() and 0xFF) shl 8) or (b[off + 3].toInt() and 0xFF)

    private fun ascii(b: ByteArray, off: Int, len: Int): String {
        if (off + len > b.size) return ""
        return String(b, off, len, Charsets.ISO_8859_1)
    }

    private fun startsWith(b: ByteArray, s: String): Boolean {
        if (b.size < s.length) return false
        for (i in s.indices) if ((b[i].toInt() and 0xFF) != s[i].code) return false
        return true
    }
}
