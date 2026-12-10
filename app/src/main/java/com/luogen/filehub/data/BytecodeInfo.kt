package com.luogen.filehub.data

import java.io.File
import java.io.RandomAccessFile

/**
 * 字节码 / 可执行文件的结构解读：dex、class、elf(.so/.o/.ko)、ar(.a)、vdex、oat。
 * 不反编译，但把「里面有多少类、多少方法、是哪个架构、什么版本」直接摆出来，
 * 让 .dex / .class 这类文件真的能打开看，而不是只丢一句「打不开」。
 */
object BytecodeInfo {

    data class Field(val k: String, val v: String)

    data class Report(
        val kind: String,          // dex / class / elf / ar / vdex / oat
        val title: String,         // 人话标题
        val fields: List<Field>,
        val names: List<String>,   // 类名 / 方法名 / 成员名
        val namesTitle: String,
        val note: String = ""
    )

    fun supports(ext: String): Boolean = ext in setOf(
        "dex", "class", "elf", "so", "o", "ko", "a", "lib", "vdex", "odex", "oat", "art", "deb", "udeb", "ar"
    )

    fun analyze(f: File): Report? {
        if (!f.isFile) return null
        val head = try {
            f.inputStream().use { ins -> ByteArray(8).also { ins.read(it) } }
        } catch (_: Throwable) { return null }
        fun a(i: Int) = head[i].toInt() and 0xFF
        try {
            if (a(0) == 0x64 && a(1) == 0x65 && a(2) == 0x78 && a(3) == 0x0A) return dex(f)
            if (a(0) == 0xCA && a(1) == 0xFE && a(2) == 0xBA && a(3) == 0xBE) return jclass(f)
            if (a(0) == 0x7F && a(1) == 0x45 && a(2) == 0x4C && a(3) == 0x46) return elf(f)
            if (a(0) == 0x21 && a(1) == 0x3C && a(2) == 0x61 && a(3) == 0x72) return ar(f)
            if (a(0) == 0x76 && a(1) == 0x64 && a(2) == 0x65 && a(3) == 0x78) return androidArt(f, "vdex")
            if (a(0) == 0x6F && a(1) == 0x61 && a(2) == 0x74 && a(3) == 0x0A) return androidArt(f, "oat")
        } catch (_: Throwable) {
            return null
        }
        return null
    }

    // ---------------- dex ----------------
    private fun dex(f: File): Report {
        RandomAccessFile(f, "r").use { raf ->
            val h = ByteArray(112)
            raf.readFully(h)
            fun u4(o: Int): Long = (h[o].toLong() and 0xFF) or ((h[o + 1].toLong() and 0xFF) shl 8) or
                ((h[o + 2].toLong() and 0xFF) shl 16) or ((h[o + 3].toLong() and 0xFF) shl 24)
            val version = String(h, 4, 3)
            val fileSize = u4(32)
            val stringIdsSize = u4(56).toInt()
            val stringIdsOff = u4(60).toInt()
            val typeIdsSize = u4(64).toInt()
            val typeIdsOff = u4(68).toInt()
            val protoSize = u4(72).toInt()
            val fieldSize = u4(80).toInt()
            val methodSize = u4(88).toInt()
            val classSize = u4(96).toInt()
            val classOff = u4(100).toInt()

            // DEX 的所有索引/偏移都是小端；RandomAccessFile.readInt() 是大端，必须自己转
            fun le32(off: Long): Int {
                raf.seek(off)
                val q = ByteArray(4)
                raf.readFully(q)
                return (q[0].toInt() and 0xFF) or ((q[1].toInt() and 0xFF) shl 8) or
                    ((q[2].toInt() and 0xFF) shl 16) or ((q[3].toInt() and 0xFF) shl 24)
            }

            fun uleb(off: Int): Pair<Int, Int> {
                raf.seek(off.toLong())
                var result = 0
                var shift = 0
                var read = 0
                while (true) {
                    val b = raf.read()
                    if (b < 0) break
                    read++
                    result = result or ((b and 0x7F) shl shift)
                    if (b and 0x80 == 0) break
                    shift += 7
                    if (read > 4) break
                }
                return result to read
            }

            fun stringAt(idx: Int): String? {
                if (idx < 0 || idx >= stringIdsSize) return null
                val dataOff = le32((stringIdsOff + idx * 4).toLong())
                val (_, used) = uleb(dataOff)
                raf.seek((dataOff + used).toLong())
                val buf = java.io.ByteArrayOutputStream()
                while (true) {
                    val b = raf.read()
                    if (b <= 0) break
                    buf.write(b)
                    if (buf.size() > 4096) break
                }
                return String(buf.toByteArray(), Charsets.UTF_8)
            }

            fun typeName(typeIdx: Int): String? {
                if (typeIdx < 0 || typeIdx >= typeIdsSize) return null
                return stringAt(le32((typeIdsOff + typeIdx * 4).toLong()))
            }

            val classes = ArrayList<String>()
            var i = 0
            while (i < classSize && classes.size < 5000) {
                val classIdx = le32((classOff + i * 32).toLong())
                val n = typeName(classIdx)
                if (n != null) classes.add(pretty(n))
                i++
            }

            val fields = listOf(
                Field("格式", "DEX（Dalvik 字节码，安卓应用编译产物）"),
                Field("版本", "dex $version"),
                Field("文件大小", "$fileSize 字节"),
                Field("字符串数量", "$stringIdsSize"),
                Field("类型数量", "$typeIdsSize"),
                Field("方法原型数量", "$protoSize"),
                Field("字段数量", "$fieldSize"),
                Field("方法数量", "$methodSize"),
                Field("类数量", "$classSize")
            )
            return Report(
                "dex", "DEX 字节码", fields, classes,
                "类列表（${classes.size}/${classSize}）",
                "dex 只有结构不含源码，想看反编译代码可以用「其它应用」交给 MT 管理器 / JADX。"
            )
        }
    }

    // ---------------- class ----------------
    private fun jclass(f: File): Report {
        RandomAccessFile(f, "r").use { raf ->
            fun u1(): Int = raf.readUnsignedByte()
            fun u2(): Int = raf.readUnsignedShort()
            fun u4(): Long = raf.readInt().toLong() and 0xFFFFFFFFL

            raf.seek(4)
            val minor = u2()
            val major = u2()
            val cpCount = u2()
            val utf8 = HashMap<Int, String>()
            val classRef = HashMap<Int, Int>()
            var idx = 1
            while (idx < cpCount) {
                when (val tag = u1()) {
                    1 -> {
                        val len = u2()
                        val b = ByteArray(len)
                        raf.readFully(b)
                        utf8[idx] = String(b, Charsets.UTF_8).replace('/', '.')
                    }
                    7 -> classRef[idx] = u2()
                    8, 16, 19, 20 -> u2()
                    15 -> { u1(); u2() }
                    3, 4 -> { u4() }
                    // tag 9/10/11/12/17/18 都是两个 u2（共 4 字节），不是两个 u4
                    9, 10, 11, 12, 17, 18 -> { u2(); u2() }
                    5, 6 -> { u4(); u4(); idx++ }
                    else -> return Report("class", "Java 字节码", listOf(Field("格式", "class"), Field("说明", "常量池标签 $tag 不认识，可能不是标准 class 文件")), emptyList(), "")
                }
                idx++
            }
            fun nameOfClassRef(i: Int): String? = classRef[i]?.let { utf8[it] }
            u2() // access_flags
            val thisClass = u2()
            val superClass = u2()
            val ifCount = u2()
            val ifaces = (0 until ifCount).mapNotNull { nameOfClassRef(u2()) }

            fun skipMembers(): List<String> {
                val count = u2()
                val out = ArrayList<String>()
                repeat(count) {
                    u2()
                    val nameIdx = u2()
                    val descIdx = u2()
                    val attrs = u2()
                    out.add("${utf8[nameIdx] ?: "?"}${utf8[descIdx] ?: ""}")
                    repeat(attrs) {
                        u2()
                        val len = u4()
                        if (len > 0) raf.seek(raf.filePointer + len)
                    }
                }
                return out
            }

            val fieldsList = skipMembers()
            val methods = skipMembers()

            val javaVer = when (major) {
                45 -> "1.1"; 46 -> "1.2"; 47 -> "1.3"; 48 -> "1.4"; 49 -> "5"; 50 -> "6"; 51 -> "7"
                52 -> "8"; 53 -> "9"; 54 -> "10"; 55 -> "11"; 56 -> "12"; 57 -> "13"; 58 -> "14"
                59 -> "15"; 60 -> "16"; 61 -> "17"; 62 -> "18"; 63 -> "19"; 64 -> "20"; 65 -> "21"
                66 -> "22"; 67 -> "23"; 68 -> "24"; 69 -> "25"
                else -> null
            }
            val f2 = listOf(
                Field("格式", "Java class（JVM 字节码）"),
                Field("字节码版本", "$major.$minor" + (javaVer?.let { "（对应 Java $it）" } ?: "")),
                Field("常量池条目", "${cpCount - 1}"),
                Field("类名", nameOfClassRef(thisClass) ?: "?"),
                Field("父类", nameOfClassRef(superClass) ?: "?"),
                Field("实现接口", if (ifaces.isEmpty()) "无" else ifaces.joinToString(", ")),
                Field("字段数", "${fieldsList.size}"),
                Field("方法数", "${methods.size}")
            )
            return Report("class", "Java / Kotlin 编译出的 class", f2, methods, "方法列表（${methods.size}）",
                "这是 JVM 字节码，不是源码；安卓里的 class 通常已经被打包成 dex。")
        }
    }

    // ---------------- elf ----------------
    private fun elf(f: File): Report {
        RandomAccessFile(f, "r").use { raf ->
            val h = ByteArray(64)
            val n = raf.read(h)
            fun a(i: Int) = if (i < n) h[i].toInt() and 0xFF else 0
            val is64 = a(4) == 2
            val le = a(5) == 1
            fun u16(o: Int): Int = if (le) a(o) or (a(o + 1) shl 8) else (a(o) shl 8) or a(o + 1)
            fun u32(o: Int): Long = if (le) {
                (a(o).toLong()) or (a(o + 1).toLong() shl 8) or (a(o + 2).toLong() shl 16) or (a(o + 3).toLong() shl 24)
            } else {
                (a(o + 3).toLong()) or (a(o + 2).toLong() shl 8) or (a(o + 1).toLong() shl 16) or (a(o).toLong() shl 24)
            }
            val type = when (u16(16)) {
                1L.toInt() -> "可重定位目标文件 (.o)"; 2 -> "可执行文件"; 3 -> "共享库 (.so)"; 4 -> "核心转储"
                else -> "类型 ${u16(16)}"
            }
            val machine = when (u16(18)) {
                3 -> "x86"; 62 -> "x86-64"; 40 -> "ARM (32 位)"; 183 -> "ARM64 (aarch64)"
                8 -> "MIPS"; 243 -> "RISC-V"; 21 -> "PowerPC"; 22 -> "PowerPC64"; else -> "机器码 ${u16(18)}"
            }
            val entry = if (is64) u32(24) or (u32(28) shl 32) else u32(24)
            val shOff = if (is64) u32(40) else u32(32)
            val shNum = u16(if (is64) 60 else 48)
            val shStrNdx = u16(if (is64) 62 else 50)

            // 读节区名字：先拿节区头表里的 shstrtab，再逐个读名字
            val names = ArrayList<String>()
            try {
                val shEntSize = if (is64) 64 else 40
                // 简化：只读 name 字段(0) 与 type(4)，通过 shstrtab 解析字符串
                val strTabOff: Long
                val strTabSize: Long
                run {
                    val base = shOff + shStrNdx.toLong() * shEntSize
                    raf.seek(base + if (is64) 24 else 16)
                    strTabOff = u32At(raf, le) or (if (is64) (u32At(raf, le) shl 32) else 0)
                    raf.seek(base + if (is64) 32 else 20)
                    strTabSize = u32At(raf, le)
                }
                val strTab = ByteArray(strTabSize.coerceAtMost(4L * 1024 * 1024).toInt())
                raf.seek(strTabOff)
                raf.readFully(strTab)
                for (i in 0 until shNum.coerceAtMost(3000)) {
                    val base = shOff + i.toLong() * shEntSize
                    raf.seek(base)
                    val nameOff = u32At(raf, le).toInt()
                    if (nameOff >= 0 && nameOff < strTab.size) {
                        var end = nameOff
                        while (end < strTab.size && strTab[end] != 0.toByte()) end++
                        val nm = String(strTab, nameOff, end - nameOff, Charsets.UTF_8)
                        if (nm.isNotEmpty()) names.add(nm)
                    }
                }
            } catch (_: Throwable) {
            }

            val fields = listOf(
                Field("格式", "ELF（Linux / Android 可执行与链接格式）"),
                Field("位数", if (is64) "64 位" else "32 位"),
                Field("字节序", if (le) "小端 (LE)" else "大端 (BE)"),
                Field("目标架构", machine),
                Field("文件类型", type),
                Field("入口地址", "0x" + entry.toString(16)),
                Field("节区数量", "$shNum")
            )
            return Report("elf", "ELF 可执行 / 共享库", fields, names, "节区名称（${names.size}）",
                "so/ko 是编译好的机器码，看不到源码；这里给出架构与节区结构。")
        }
    }

    private fun u32At(raf: RandomAccessFile, le: Boolean): Long {
        val b = ByteArray(4)
        raf.readFully(b)
        return if (le) {
            (b[0].toLong() and 0xFF) or ((b[1].toLong() and 0xFF) shl 8) or ((b[2].toLong() and 0xFF) shl 16) or ((b[3].toLong() and 0xFF) shl 24)
        } else {
            (b[3].toLong() and 0xFF) or ((b[2].toLong() and 0xFF) shl 8) or ((b[1].toLong() and 0xFF) shl 16) or ((b[0].toLong() and 0xFF) shl 24)
        }
    }

    // ---------------- ar (.a 静态库) ----------------
    private fun ar(f: File): Report {
        val members = ArrayList<String>()
        var pos = 8L
        RandomAccessFile(f, "r").use { raf ->
            while (members.size < 2000) {
                if (pos + 60 > raf.length()) break
                raf.seek(pos)
                val h = ByteArray(60)
                raf.readFully(h)
                val name = String(h, 0, 16, Charsets.UTF_8).trim()
                val size = String(h, 48, 10, Charsets.UTF_8).trim().toLongOrNull() ?: break
                if (name.isNotEmpty()) members.add(name.removeSuffix("/"))
                pos += 60 + size + (size % 2)
            }
        }
        return Report(
            "ar", "静态链接库 (.a)", listOf(
                Field("格式", "ar 归档（Unix 静态库）"),
                Field("成员数量", "${members.size}"),
                Field("文件大小", "${f.length()} 字节")
            ), members, "成员列表（${members.size}）", "里面是若干 .o 目标文件，属于编译中间产物。"
        )
    }

    // ---------------- vdex / oat ----------------
    private fun androidArt(f: File, kind: String): Report {
        RandomAccessFile(f, "r").use { raf ->
            val h = ByteArray(64)
            val n = raf.read(h)
            val ver = String(h, 4, (n - 4).coerceIn(0, 12)).trim { it.code < 32 || it.code > 126 }.ifBlank { "未知" }
            val extra = ArrayList<String>()
            if (kind == "oat") {
                try {
                    // OatHeader: magic[4] + version[4] + adler32[4]，instruction_set 在偏移 12，是 int32 枚举
                    raf.seek(12)
                    val meta = ByteArray(4)
                    raf.readFully(meta)
                    val iset = (meta[0].toInt() and 0xFF) or ((meta[1].toInt() and 0xFF) shl 8) or
                        ((meta[2].toInt() and 0xFF) shl 16) or ((meta[3].toInt() and 0xFF) shl 24)
                    extra.add("架构: " + when (iset) {
                        1 -> "ARM"; 2 -> "ARM64"; 3 -> "Thumb-2"; 4 -> "x86"; 5 -> "x86-64"; 6 -> "MIPS"; 7 -> "MIPS64"; 8 -> "RISC-V 64"
                        else -> "未知（$iset）"
                    })
                } catch (_: Throwable) {
                }
            }
            val fields = ArrayList<Field>()
            fields.add(Field("格式", if (kind == "oat") "OAT（安卓 AOT 预编译产物）" else "VDEX（安卓 dex 校验/快速加载容器）"))
            fields.add(Field("版本", ver))
            fields.add(Field("文件大小", "${f.length()} 字节"))
            extra.forEach { fields.add(Field("附加", it)) }
            return Report(kind, if (kind == "oat") "OAT 预编译文件" else "VDEX 文件", fields, emptyList(), "",
                "这是系统优化产物，等于 dex 的预处理版本；要读代码请找原始 dex/apk。")
        }
    }

    private fun pretty(internal: String): String =
        internal.removePrefix("L").removeSuffix(";").replace('/', '.')
}
