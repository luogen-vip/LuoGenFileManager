package com.luogen.filehub.data

import java.io.ByteArrayOutputStream

/**
 * 直接改 APK 里的二进制清单（AndroidManifest.xml 的 AXML 格式）。
 *
 * 为什么不整份重新编码：AXML 里有字符串池、资源映射和一堆内部下标，重新生成很容易做出
 * “看起来对、包管理器却解析不了”的文件。这里的做法是——
 *   1. 只在字符串池尾部追加新字符串，原有字符串的下标全部不变；
 *   2. 再定点改写需要改的那几个属性（rawValue / 类型 / 数据），其它字节一律不动。
 * 改完的清单结构和原包完全一致，只是值变了。
 */
object AxmlRewrite {

    private const val CHUNK_XML = 0x0003
    private const val CHUNK_STRING_POOL = 0x0001
    private const val CHUNK_START_ELEMENT = 0x0102
    private const val CHUNK_END_ELEMENT = 0x0103

    private const val ATTR_STRING = 0x03
    private const val ATTR_INT_DEC = 0x10

    data class Request(
        /** 新包名；null 表示不改 */
        val newPackage: String? = null,
        val newVersionName: String? = null,
        val newVersionCode: Long? = null,
        /** 应用名（写成字面量，不再指向 @string 资源） */
        val newLabel: String? = null,
        /** 把挂在旧包名下的 provider authorities / 自定义权限一起改名（共存必须） */
        val renamePackageRefs: Boolean = true
    )

    data class Result(
        val bytes: ByteArray,
        val oldPackage: String,
        /** 没能改的项，如实告诉用户 */
        val warnings: List<String>
    )

    fun rewrite(manifest: ByteArray, req: Request, debug: Boolean = false): Result? {
        fun bail(why: String): Result? {
            if (debug) println("AXML_RETURN=$why")
            return null
        }
        if (manifest.size < 32 || u16(manifest, 0) != CHUNK_XML) return bail("不是二进制 XML")

        // ---- 1. 定位字符串池 ----
        var poolAt = -1
        var poolSize = 0
        var p = 8
        while (p + 8 <= manifest.size) {
            val t = u16(manifest, p)
            val hs = u16(manifest, p + 2)
            val cs = u32(manifest, p + 4).toInt()
            if (hs < 8 || cs < hs || p + cs > manifest.size) return bail("池定位时 chunk 非法@$p")
            if (t == CHUNK_STRING_POOL) { poolAt = p; poolSize = cs; break }
            p += cs
        }
        if (poolAt < 0) return bail("没有字符串池")

        val strCount = u32(manifest, poolAt + 8).toInt()
        val styleCount = u32(manifest, poolAt + 12).toInt()
        val flags = u32(manifest, poolAt + 16)
        val stringsStart = u32(manifest, poolAt + 20).toInt()
        val stylesStart = u32(manifest, poolAt + 24).toInt()
        if (strCount <= 0 || strCount > 300000 || stringsStart <= 0 || stringsStart >= poolSize) return bail("池头字段异常 sc=" + strCount + " ss=" + stringsStart + " ps=" + poolSize)
        val utf8 = (flags and 0x100L) != 0L

        val oldStrings = ArrayList<String>(strCount)
        for (i in 0 until strCount) {
            val off = u32(manifest, poolAt + 28 + i * 4).toInt()
            val at = poolAt + stringsStart + off
            if (at < 0 || at >= manifest.size) { oldStrings.add(""); continue }
            oldStrings.add(
                try { if (utf8) utf8String(manifest, at) else utf16String(manifest, at) }
                catch (_: Throwable) { "" }
            )
        }

        val oldPkg = readPackage(manifest, poolAt, poolSize, oldStrings) ?: return bail("读不到 package 属性")
        val newPkg = req.newPackage

        // ---- 2. 第一遍扫描：只统计「要不要改」「要新增哪些字符串」 ----
        val need = LinkedHashSet<String>()
        requestStrings(req).forEach { if (it.isNotBlank()) need.add(it) }
        val seen = BooleanArray(3)
        walk(manifest, oldStrings) { tag, attr, value -> }
        // 需要改名的引用（authorities / 自定义权限）先把目标字符串算出来
        val refRenames = if (req.renamePackageRefs && newPkg != null && newPkg != oldPkg)
            collectRefRenames(manifest, poolAt, poolSize, oldStrings, oldPkg, newPkg) else emptyMap()
        refRenames.keys.forEach { need.add(refRenames[it]!!) }

        // ---- 3. 重建字符串池（新串追加在尾部，旧下标不动）----
        // 结构是 [头部][偏移表][字符串数据][样式数据]，所有偏移都是「相对字符串池起点」的。
        // 必须统一用绝对位置来切文件：之前把相对偏移(stylesStart/poolSize)和绝对位置(poolAt+poolSize)
        // 混着比，结果在池子后面多抄了 8 个字节（那是下一个 chunk 的开头），
        // 池长度字段却没把这 8 字节算进去 —— 系统解析器一到这就崩，我们自己的解析器太宽松看不出来。
        val strStartAbs = poolAt + stringsStart
        val strEndAbs = if (styleCount > 0 && stylesStart in 1..poolSize) poolAt + stylesStart else poolAt + poolSize
        val additions = ArrayList<Pair<String, Int>>()
        val addedBytes = ArrayList<ByteArray>()
        val addedRel = ArrayList<Int>()
        var addLen = 0
        val baseRel = (strEndAbs - strStartAbs).toLong()
        for (x in need) {
            val idx = strCount + additions.size
            val enc = if (utf8) encUtf8(x) else encUtf16(x)
            additions.add(x to idx)
            addedBytes.add(enc)
            addedRel.add((baseRel + addLen).toInt())
            addLen += enc.size
        }
        val indexOf = HashMap<String, Int>(additions.size * 2)
        additions.forEach { indexOf[it.first] = it.second }

        val poolExtra = additions.size * 4
        var newPoolSize = poolSize + poolExtra + addLen
        while (newPoolSize % 4 != 0) newPoolSize++          // 池子长度补到 4 字节，后面 chunk 才不会从奇数偏移开始
        val pad = newPoolSize - (poolSize + poolExtra + addLen)

        val pool = ByteArrayOutputStream(newPoolSize)
        w16(pool, CHUNK_STRING_POOL)
        w16(pool, u16(manifest, poolAt + 2))
        w32(pool, newPoolSize.toLong())
        w32(pool, (strCount + additions.size).toLong())
        w32(pool, styleCount.toLong())
        w32(pool, flags)
        w32(pool, (stringsStart + poolExtra).toLong())
        // 样式数据排在新增字符串之后，中间的空隙补零也必须算进 stylesStart，
        // 否则解析器会按 stylesStart 读到「新增字符串」而不是真正的样式表
        w32(pool, if (stylesStart == 0) 0L else (stylesStart + poolExtra + addLen + pad).toLong())
        pool.write(manifest, poolAt + 28, strCount * 4)      // 旧偏移，原样
        addedRel.forEach { w32(pool, it.toLong()) }          // 新偏移
        val midStart = poolAt + 28 + strCount * 4
        if (strStartAbs > midStart) pool.write(manifest, midStart, strStartAbs - midStart)  // 表与数据间的空隙
        pool.write(manifest, strStartAbs, strEndAbs - strStartAbs)                          // 旧字符串数据
        addedBytes.forEach { pool.write(it) }                                               // 新字符串
        repeat(pad) { pool.write(0) }                                                       // 补零（在样式数据之前，和上面的 stylesStart 对齐）
        if (strEndAbs < poolAt + poolSize) pool.write(manifest, strEndAbs, poolAt + poolSize - strEndAbs)  // 样式数据
        val poolBytes = pool.toByteArray()
        if (poolBytes.size != newPoolSize) throw IllegalStateException("字符串池拼装长度对不上：${poolBytes.size} != $newPoolSize")

        if (debug) println("POOL sc=$strCount add=${additions.size} addLen=$addLen newPool=$newPoolSize bytes=${poolBytes.size}")

        // ---- 4. 拼回整份清单 ----
        val out = ByteArrayOutputStream(manifest.size + poolBytes.size)
        out.write(manifest, 0, 8)
        out.write(poolBytes)
        out.write(manifest, poolAt + poolSize, manifest.size - (poolAt + poolSize))
        val nm = out.toByteArray()
        put32(nm, 4, nm.size.toLong())                        // XML chunk 的总长度
        if (debug) println("NM size=${nm.size} u16@8=${u16(nm,8)} cs@12=${u32(nm,12)}")

        // ---- 5. 第二遍：定点改属性 ----
        val strings = oldStrings                            // 属性名/标签名都是旧串，下标没变
        val warnings = ArrayList<String>(2)
        val hit = BooleanArray(4)                           // 0=包名 1=版本名 2=版本号 3=应用名
        var q = 8
        while (q + 8 <= nm.size) {
            val t = u16(nm, q)
            val hs = u16(nm, q + 2)
            val cs = u32(nm, q + 4).toInt()
            if (hs < 8 || cs < hs || q + cs > nm.size) break
            if (t == CHUNK_START_ELEMENT) {
                val tag = strings.getOrNull(u32(nm, q + 20).toInt()).orEmpty()
                if (debug) println("P2 q=$q tag=$tag hs=$hs cs=$cs")
                val attrStart = u16(nm, q + 24)
                val attrSize = u16(nm, q + 26)
                val attrCount = u16(nm, q + 28)
                if (attrSize >= 20) {
                    val attrsPos = q + 16 + attrStart
                    for (i in 0 until attrCount) {
                        val a = attrsPos + i * attrSize
                        if (a + 20 > nm.size) break
                        val aname = strings.getOrNull(u32(nm, a + 4).toInt()).orEmpty()
                        when {
                            tag == "manifest" && aname == "package" && newPkg != null -> {
                                val i2 = indexOf[newPkg] ?: continue
                                setStr(nm, a, i2); hit[0] = true
                            }
                            tag == "manifest" && aname == "versionName" && req.newVersionName != null -> {
                                val i2 = indexOf[req.newVersionName] ?: continue
                                setStr(nm, a, i2); hit[1] = true
                            }
                            tag == "manifest" && aname == "versionCode" && req.newVersionCode != null -> {
                                nm[a + 15] = ATTR_INT_DEC.toByte()
                                put32(nm, a + 16, req.newVersionCode); hit[2] = true
                            }
                            tag == "application" && aname == "label" && req.newLabel != null -> {
                                val i2 = indexOf[req.newLabel] ?: continue
                                setStr(nm, a, i2); hit[3] = true
                            }
                            else -> {
                                val key = attrKey(tag, aname, attrValue(nm, a, strings))
                                val nv = refRenames[key]
                                if (nv != null) {
                                    val i2 = indexOf[nv] ?: continue
                                    setStr(nm, a, i2)
                                }
                            }
                        }
                    }
                }
            }
            q += cs
        }

        if (newPkg != null && !hit[0]) return bail("没找到 manifest 的 package 属性")
        if (req.newVersionName != null && !hit[1]) warnings.add("原包没写版本名，这一项没改")
        if (req.newVersionCode != null && !hit[2]) warnings.add("原包没写版本号，这一项没改")
        if (req.newLabel != null && !hit[3]) warnings.add("应用名不在 application 上，这一项没改")

        return Result(nm, oldPkg, warnings)
    }

    /**
     * 结构自检：把改完的清单当「别人写的文件」重新读一遍。
     * 系统解析器和 aapt 都是这么读的，这里先自己把关，出问题能说出具体哪一步不对，
     * 而不是只给一句「系统解析不了」。
     */
    fun selfCheck(b: ByteArray): String? {
        if (b.size < 32) return "清单太小"
        if (u16(b, 0) != CHUNK_XML) return "不是二进制 XML"
        if (u32(b, 4).toInt() != b.size) return "XML 总长度字段 ${u32(b, 4)} 与实际 ${b.size} 不一致"

        val poolAt = 8
        if (u16(b, poolAt) != CHUNK_STRING_POOL) return "第一个 chunk 不是字符串池"
        val poolSize = u32(b, poolAt + 4).toInt()
        if (poolSize <= 28 || poolAt + poolSize > b.size) return "字符串池长度不合法 ($poolSize)"
        if (poolSize % 4 != 0) return "字符串池长度 $poolSize 不是 4 的倍数"
        val strCount = u32(b, poolAt + 8).toInt()
        if (strCount <= 0 || strCount > 300000) return "字符串数量异常 ($strCount)"
        val flags = u32(b, poolAt + 16)
        val utf8 = (flags and 0x100L) != 0L
        val stringsStart = u32(b, poolAt + 20).toInt()
        val stylesStart = u32(b, poolAt + 24).toInt()
        if (stringsStart <= 0 || stringsStart >= poolSize) return "字符串数据起点不合法 ($stringsStart)"
        if (28 + strCount * 4 > stringsStart) return "偏移表压到了字符串数据上"
        if (stylesStart != 0 && (stylesStart <= stringsStart || stylesStart >= poolSize)) {
            return "样式数据起点不合法 ($stylesStart)"
        }

        var prev = -1
        for (i in 0 until strCount) {
            val off = u32(b, poolAt + 28 + i * 4).toInt()
            if (off < 0 || stringsStart + off >= poolSize) return "第 $i 个字符串偏移越界 ($off)"
            if (off < prev) return "第 $i 个字符串偏移没有递增"
            prev = off
            val at = poolAt + stringsStart + off
            val str = try {
                if (utf8) utf8String(b, at) else utf16String(b, at)
            } catch (t: Throwable) {
                return "第 $i 个字符串读不出来"
            }
            if (str.indexOf('\u0000') >= 0) return "第 $i 个字符串含 NUL"
        }

        var p = 8
        var chunks = 0
        while (p + 8 <= b.size) {
            val hs = u16(b, p + 2)
            val cs = u32(b, p + 4).toInt()
            if (hs < 8 || cs < hs || p + cs > b.size) return "chunk@$p 长度不合法 (size=$cs)"
            if (cs % 4 != 0) return "chunk@$p 长度 $cs 不是 4 的倍数"
            p += cs
            chunks++
        }
        if (p != b.size) return "chunk 链没铺满整个文件（停在 $p / ${b.size}）"
        if (chunks < 3) return "chunk 数量太少 ($chunks)"
        return null
    }

    private fun requestStrings(req: Request): List<String> =
        listOfNotNull(req.newPackage, req.newVersionName, req.newLabel)

    /** 收集「值里带旧包名、需要跟着改名」的属性，key 是(标签|属性名|原值) */
    private fun collectRefRenames(
        b: ByteArray,
        poolAt: Int,
        poolSize: Int,
        strings: List<String>,
        oldPkg: String,
        newPkg: String
    ): Map<String, String> {
        val out = HashMap<String, String>()
        var p = poolAt + poolSize
        while (p + 8 <= b.size) {
            val t = u16(b, p)
            val hs = u16(b, p + 2)
            val cs = u32(b, p + 4).toInt()
            if (hs < 8 || cs < hs || p + cs > b.size) break
            if (t == CHUNK_START_ELEMENT) {
                val tag = strings.getOrNull(u32(b, p + 20).toInt()).orEmpty()
                val attrStart = u16(b, p + 24)
                val attrSize = u16(b, p + 26)
                val attrCount = u16(b, p + 28)
                if (attrSize >= 20) {
                    for (i in 0 until attrCount) {
                        val a = p + 16 + attrStart + i * attrSize
                        if (a + 20 > b.size) break
                        val aname = strings.getOrNull(u32(b, a + 4).toInt()).orEmpty()
                        val cur = attrValue(b, a, strings)
                        val nv = renamed(tag, aname, cur, oldPkg, newPkg) ?: continue
                        out[attrKey(tag, aname, cur)] = nv
                    }
                }
            }
            p += cs
        }
        return out
    }

    private fun attrKey(tag: String, attr: String, value: String) = "$tag|$attr|$value"

    /** 类名得是 com.a.B$C 这种，逐段合法才敢写进清单 */
    private fun isClassName(s: String): Boolean {
        if (s.length > 300) return false
        return s.split('.').all { p ->
            p.isNotEmpty() && (p[0].isLetter() || p[0] == '_' || p[0] == '$') &&
                p.all { it.isLetterOrDigit() || it == '_' || it == '$' }
        }
    }

    /** 这些属性值是「类名」，相对写法要按旧包名补全 */
    private fun isClassAttr(tag: String, attr: String): Boolean = when (tag) {
        "application" -> attr == "name" || attr == "backupAgent" ||
            attr == "manageSpaceActivity" || attr == "appComponentFactory"
        "activity", "activity-alias", "service", "receiver", "provider", "instrumentation" -> attr == "name"
        else -> false
    } || (tag == "activity-alias" && attr == "targetActivity")

    /**
     * 只有这几类才跟着包名改：
     *  · provider 的 authorities（不改会和原版冲突，装不上）
     *  · 应用自己定义/申请的权限名（同名不同签名的权限会让安装直接失败）
     * 组件类名（android:name 指向 com.xxx.ClassName）绝对不能动，动了就 ClassNotFound。
     */
    private fun renamed(tag: String, attr: String, value: String, oldPkg: String, newPkg: String): String? {
        if (value.isEmpty()) return null
        if (attr == "authorities") {
            if (!value.contains(oldPkg)) return null
            return value.split(';').joinToString(";") { one ->
                val t = one.trim()
                when {
                    t == oldPkg -> newPkg
                    t.startsWith("$oldPkg.") -> newPkg + t.substring(oldPkg.length)
                    else -> one
                }
            }
        }
        // 组件/应用类名：清单里写 ".MainActivity"、"MainActivity" 这种相对名时，
        // 系统是按「清单 package」去补全的。包名一改，它就变成 新包名.MainActivity ——
        // 类根本不存在，装是能装上，一点开就 ClassNotFoundException。
        // 所以改包名时必须先把相对类名补成完整类名（旧包名.原类名），类名本身不动。
        if (isClassAttr(tag, attr)) {
            // 资源引用（@string/xxx）、URI、带分隔符的都不是类名，别动，动了就是「组件名非法」
            if (value.startsWith("@") || value.contains('/') || value.contains(':') ||
                value.contains(';') || value.contains(' ')
            ) return null
            val v = when {
                value.startsWith(".") -> oldPkg + value
                !value.contains('.') -> "$oldPkg.$value"
                else -> return null      // 已经是绝对类名，类还在包里，保持原样
            }
            return if (isClassName(v)) v else null
        }
        if (attr == "name" && (tag == "permission" || tag == "permission-tree" ||
                tag == "uses-permission" || tag == "uses-permission-sdk-23")) {
            return when {
                value == oldPkg -> newPkg
                value.startsWith("$oldPkg.") -> newPkg + value.substring(oldPkg.length)
                else -> null
            }
        }
        return null
    }

    private fun setStr(b: ByteArray, a: Int, idx: Int) {
        put32(b, a + 8, idx.toLong())
        b[a + 15] = ATTR_STRING.toByte()
        put32(b, a + 16, idx.toLong())
    }

    private fun readPackage(b: ByteArray, poolAt: Int, poolSize: Int, strings: List<String>): String? {
        var p = poolAt + poolSize
        while (p + 8 <= b.size) {
            val t = u16(b, p)
            val hs = u16(b, p + 2)
            val cs = u32(b, p + 4).toInt()
            if (hs < 8 || cs < hs || p + cs > b.size) return null
            if (t == CHUNK_START_ELEMENT) {
                val tag = strings.getOrNull(u32(b, p + 20).toInt()).orEmpty()
                if (tag == "manifest") {
                    val attrStart = u16(b, p + 24)
                    val attrSize = u16(b, p + 26)
                    val attrCount = u16(b, p + 28)
                    for (i in 0 until attrCount) {
                        val a = p + 16 + attrStart + i * attrSize
                        if (a + 20 > b.size) break
                        val aname = strings.getOrNull(u32(b, a + 4).toInt()).orEmpty()
                        if (aname == "package") return attrValue(b, a, strings)
                    }
                    return null
                }
                if (tag.isNotEmpty()) return null
            }
            p += cs
        }
        return null
    }

    private fun walk(b: ByteArray, strings: List<String>, onAttr: (String, String, String) -> Unit) {
        var p = 8
        while (p + 8 <= b.size) {
            val t = u16(b, p)
            val hs = u16(b, p + 2)
            val cs = u32(b, p + 4).toInt()
            if (hs < 8 || cs < hs || p + cs > b.size) return
            if (t == CHUNK_START_ELEMENT) {
                val tag = strings.getOrNull(u32(b, p + 20).toInt()).orEmpty()
                val attrStart = u16(b, p + 24)
                val attrSize = u16(b, p + 26)
                val attrCount = u16(b, p + 28)
                if (attrSize >= 20) {
                    for (i in 0 until attrCount) {
                        val a = p + 16 + attrStart + i * attrSize
                        if (a + 20 > b.size) break
                        val aname = strings.getOrNull(u32(b, a + 4).toInt()).orEmpty()
                        onAttr(tag, aname, attrValue(b, a, strings))
                    }
                }
            }
            p += cs
        }
    }

    private fun attrValue(b: ByteArray, a: Int, strings: List<String>): String {
        val type = b[a + 15].toInt() and 0xff
        val data = u32(b, a + 16).toInt()
        return when (type) {
            ATTR_STRING -> strings.getOrNull(data).orEmpty()
            else -> {
                val raw = u32(b, a + 8).toInt()
                if (raw >= 0 && raw < strings.size) strings[raw] else ""
            }
        }
    }

    // ---------------- 编解码 ----------------

    private fun encUtf8(s: String): ByteArray {
        val body = s.toByteArray(Charsets.UTF_8)
        val o = ByteArrayOutputStream()
        val chars = s.length
        if (chars > 0x7f) { o.write(0x80 or (chars shr 8)); o.write(chars and 0xff) } else o.write(chars)
        if (body.size > 0x7f) { o.write(0x80 or (body.size shr 8)); o.write(body.size and 0xff) } else o.write(body.size)
        o.write(body)
        o.write(0)
        return o.toByteArray()
    }

    private fun encUtf16(s: String): ByteArray {
        val len = s.length
        val o = ByteArrayOutputStream()
        if (len > 0x7fff) {
            w16(o, 0x8000 or (len shr 16)); w16(o, len and 0xffff)
        } else w16(o, len)
        for (i in 0 until len) {
            val c = s[i].code
            o.write(c and 0xff); o.write((c shr 8) and 0xff)
        }
        w16(o, 0)
        return o.toByteArray()
    }

    private fun utf8String(b: ByteArray, at: Int): String {
        var p = at
        fun skip() {
            val first = b[p].toInt() and 0xff
            p++
            if (first and 0x80 != 0) p++
        }
        skip(); skip()
        var end = p
        while (end < b.size && b[end].toInt() != 0) end++
        return String(b, p, end - p, Charsets.UTF_8)
    }

    private fun utf16String(b: ByteArray, at: Int): String {
        var p = at
        var len = u16(b, p)
        p += 2
        if (len and 0x8000 != 0) {
            len = (len and 0x7fff) shl 16
            len = len or u16(b, p)
            p += 2
        }
        if (len > (b.size - p) / 2) len = (b.size - p) / 2
        if (len <= 0) return ""
        val chars = CharArray(len)
        for (i in 0 until len) {
            if (p + 2 > b.size) return String(chars, 0, i)
            chars[i] = u16(b, p).toChar()
            p += 2
        }
        return String(chars)
    }

    private fun u16(b: ByteArray, p: Int): Int {
        if (p + 2 > b.size) return 0
        return (b[p].toInt() and 0xff) or ((b[p + 1].toInt() and 0xff) shl 8)
    }

    private fun u32(b: ByteArray, p: Int): Long {
        if (p + 4 > b.size) return 0
        return (b[p].toLong() and 0xff) or
            ((b[p + 1].toLong() and 0xff) shl 8) or
            ((b[p + 2].toLong() and 0xff) shl 16) or
            ((b[p + 3].toLong() and 0xff) shl 24)
    }

    private fun put32(b: ByteArray, p: Int, v: Long) {
        b[p] = (v and 0xff).toByte()
        b[p + 1] = ((v shr 8) and 0xff).toByte()
        b[p + 2] = ((v shr 16) and 0xff).toByte()
        b[p + 3] = ((v shr 24) and 0xff).toByte()
    }

    private fun w16(o: ByteArrayOutputStream, v: Int) {
        o.write(v and 0xff); o.write((v shr 8) and 0xff)
    }

    private fun w32(o: ByteArrayOutputStream, v: Long) {
        o.write((v and 0xff).toInt())
        o.write(((v shr 8) and 0xff).toInt())
        o.write(((v shr 16) and 0xff).toInt())
        o.write(((v shr 24) and 0xff).toInt())
    }
}
