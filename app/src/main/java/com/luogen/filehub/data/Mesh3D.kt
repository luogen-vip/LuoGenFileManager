package com.luogen.filehub.data

import android.opengl.Matrix
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.util.Base64
import java.util.zip.ZipFile
import kotlin.math.sqrt

/**
 * 3D 模型读入：OBJ / STL（文本+二进制）/ PLY / glTF / GLB / OFF / 3MF。
 * 只负责解析成顶点，渲染交给软件光栅（见 ui/Model3DViewer.kt）。
 * 解析失败一律抛出带中文原因的 ModelError，方便界面上说清楚到底哪一步过不去。
 */
object Mesh3D {

    val EXT = setOf("obj", "stl", "glb", "gltf", "ply", "off", "3mf")

    fun supports(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in EXT

    class ModelError(message: String) : Exception(message)

    class Mesh(
        val positions: FloatArray,
        val normals: FloatArray,
        val indices: IntArray,
        val note: String
    ) {
        val triangleCount: Int get() = indices.size / 3
    }

    fun load(f: File): Mesh {
        if (!f.exists()) throw ModelError("文件不存在或已被移走。")
        if (f.length() == 0L) throw ModelError("文件是空的（0 字节）。")
        val ext = f.name.substringAfterLast('.', "").lowercase()
        val m = try {
            when (ext) {
                "obj" -> loadObj(f)
                "stl" -> loadStl(f)
                "ply" -> loadPly(f)
                "glb" -> loadGlb(f)
                "gltf" -> loadGltf(f)
                "off" -> loadOff(f)
                "3mf" -> load3mf(f)
                else -> throw ModelError("不认识扩展名 .$ext。")
            }
        } catch (e: ModelError) {
            throw e
        } catch (e: OutOfMemoryError) {
            throw ModelError("模型太大，内存不够解析（文件 ${f.length() / 1024 / 1024} MB）。")
        } catch (e: Throwable) {
            throw ModelError("解析时出错：${e.javaClass.simpleName} ${e.message ?: ""}".trim())
        }
        if (m.triangleCount <= 0) throw ModelError("解析出来 0 个三角面，可能文件内容不是模型，或者顶点数据不完整。")
        return m
    }

    /** 预览用的源码：文本格式原样给，二进制/压缩包给可读的结构。 */
    fun sourceText(f: File): String {
        val ext = f.name.substringAfterLast('.', "").lowercase()
        val head = ByteArray(minOf(f.length(), 4096L).toInt())
        try { java.io.FileInputStream(f).use { it.read(head) } } catch (_: Throwable) {}
        val looksText = head.none { (it.toInt() and 0xFF) == 0 } &&
            head.count { (it.toInt() and 0xFF) in 9..13 || (it.toInt() and 0xFF) in 32..126 } > head.size * 0.85
        return when {
            ext == "obj" || ext == "off" || (ext == "gltf") ||
                (ext == "stl" && looksText) || (ext == "ply" && String(head, Charsets.ISO_8859_1).contains("ascii")) -> {
                val txt = try { f.readText() } catch (_: Throwable) { "" }
                if (txt.length > 600_000) txt.take(600_000) + "\n\n…（后面还有 ${txt.length - 600_000} 个字符，太长没显示）" else txt
            }
            ext == "3mf" -> describe3mf(f)
            else -> BinaryInfo.hexPreview(f, 4096)
        }
    }

    private fun describe3mf(f: File): String {
        val sb = StringBuilder()
        sb.append("3MF 是 ZIP 包，下面是里面的文件清单：\n\n")
        try {
            ZipFile(f).use { zip ->
                val names = zip.entries().toList().map { it.name }
                names.take(200).forEach { sb.append("  ").append(it).append('\n') }
                if (names.size > 200) sb.append("  …共 ${names.size} 个文件\n")
                val model = zip.getEntry("3D/3dmodel.model")
                if (model != null) {
                    val xml = zip.getInputStream(model).use { it.readBytes().toString(Charsets.UTF_8) }
                    sb.append("\n---- 3D/3dmodel.model 开头 ----\n")
                    sb.append(xml.take(4000))
                }
            }
        } catch (e: Throwable) {
            sb.append("打不开这个 ZIP：${e.message}")
        }
        return sb.toString()
    }

    // ---------------- 通用组装 ----------------
    private fun build(verts: List<Float>, tris: List<Int>, note: String): Mesh {
        if (tris.size < 3) throw ModelError("没有读到三角面（面数据为空）。")
        val pos = verts.toFloatArray()
        if (pos.size < 9) throw ModelError("顶点太少，不构成模型。")
        val n = pos.size / 3
        val idx = tris.toIntArray()
        val nrm = FloatArray(pos.size)
        var i = 0
        while (i + 2 < idx.size) {
            val a = idx[i] * 3
            val b = idx[i + 1] * 3
            val c = idx[i + 2] * 3
            if (a + 2 < pos.size && b + 2 < pos.size && c + 2 < pos.size) {
                val ux = pos[b] - pos[a]; val uy = pos[b + 1] - pos[a + 1]; val uz = pos[b + 2] - pos[a + 2]
                val vx = pos[c] - pos[a]; val vy = pos[c + 1] - pos[a + 1]; val vz = pos[c + 2] - pos[a + 2]
                val nx = uy * vz - uz * vy
                val ny = uz * vx - ux * vz
                val nz = ux * vy - uy * vx
                for (k in intArrayOf(a, b, c)) {
                    nrm[k] += nx; nrm[k + 1] += ny; nrm[k + 2] += nz
                }
            }
            i += 3
        }
        for (k in 0 until n) {
            val x = nrm[k * 3]; val y = nrm[k * 3 + 1]; val z = nrm[k * 3 + 2]
            val len = sqrt(x * x + y * y + z * z)
            if (len > 1e-6f) {
                nrm[k * 3] = x / len; nrm[k * 3 + 1] = y / len; nrm[k * 3 + 2] = z / len
            } else {
                nrm[k * 3 + 1] = 1f
            }
        }
        return Mesh(pos, nrm, idx, note)
    }

    // ---------------- OBJ ----------------
    private fun loadObj(f: File): Mesh {
        val verts = ArrayList<Float>()
        val tris = ArrayList<Int>()
        var faces = 0
        f.bufferedReader().useLines { lines ->
            for (raw in lines) {
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                when {
                    line.startsWith("v ") -> {
                        val p = line.split(Regex("\\s+"))
                        if (p.size >= 4) {
                            verts.add(p[1].toFloatOrNull() ?: 0f)
                            verts.add(p[2].toFloatOrNull() ?: 0f)
                            verts.add(p[3].toFloatOrNull() ?: 0f)
                        }
                    }
                    line.startsWith("f ") -> {
                        val parts = line.split(Regex("\\s+")).drop(1)
                        val vIdx = ArrayList<Int>()
                        for (p in parts) {
                            val first = p.split("/")[0].toIntOrNull() ?: continue
                            val total = verts.size / 3
                            val vi = if (first > 0) first - 1 else total + first
                            if (vi in 0 until total) vIdx.add(vi)
                        }
                        for (k in 1 until vIdx.size - 1) {
                            tris.add(vIdx[0]); tris.add(vIdx[k]); tris.add(vIdx[k + 1])
                        }
                        faces++
                    }
                }
            }
        }
        if (verts.isEmpty()) throw ModelError("OBJ 里没有 v 顶点行。")
        if (faces == 0) throw ModelError("OBJ 里有 ${verts.size / 3} 个顶点，但一行 f 面都没有（可能只有点云或线）。")
        return build(verts, tris, "OBJ 文本模型")
    }

    // ---------------- STL ----------------
    private fun loadStl(f: File): Mesh {
        val bytes = f.readBytes()
        val count = if (bytes.size >= 84) leInt(bytes, 80) else -1
        val binarySize = 84L + count.toLong() * 50L
        if (count > 0 && binarySize <= bytes.size) {
            val verts = FloatArray(count * 9)
            var p = 84
            var o = 0
            for (i in 0 until count) {
                if (p + 50 > bytes.size) break
                p += 12
                for (v in 0 until 9) {
                    verts[o++] = leFloat(bytes, p); p += 4
                }
                p += 2
            }
            if (o < 9) throw ModelError("STL 头部写着 ${count} 个面，但文件内容不够。")
            val tris = IntArray(o / 3) { it }
            return build(verts.copyOf(o).toList(), tris.toList(), "STL 二进制模型 · ${o / 9} 个三角面")
        }
        val text = try { f.readText() } catch (_: Throwable) { "" }
        if (!text.contains("facet", true)) {
            throw ModelError("不是二进制 STL，也没有 facet 文本；文件可能被截断或不是 STL。")
        }
        val verts = ArrayList<Float>()
        var tri = 0
        for (line in text.lineSequence()) {
            val t = line.trim()
            if (t.startsWith("vertex", true)) {
                val p = t.split(Regex("\\s+"))
                if (p.size >= 4) {
                    verts.add(p[1].toFloatOrNull() ?: 0f)
                    verts.add(p[2].toFloatOrNull() ?: 0f)
                    verts.add(p[3].toFloatOrNull() ?: 0f)
                    tri++
                }
            }
        }
        if (tri < 3) throw ModelError("STL 文本里 vertex 行太少（$tri 个）。")
        return build(verts, IntArray(tri) { it }.toList(), "STL 文本模型 · ${tri / 3} 个三角面")
    }

    // ---------------- PLY ----------------
    private fun loadPly(f: File): Mesh {
        val raf = RandomAccessFile(f, "r")
        try {
            val headerSb = StringBuilder()
            var bodyStart = 0L
            while (true) {
                val line = raf.readLine() ?: break
                headerSb.append(line).append('\n')
                if (line.trim() == "end_header") {
                    bodyStart = raf.filePointer
                    break
                }
                if (headerSb.length > 65536) throw ModelError("PLY 头部太长，不像正常 PLY。")
            }
            val header = headerSb.toString()
            if (!header.startsWith("ply")) throw ModelError("文件开头不是 ply。")
            val format = Regex("format\\s+(\\S+)").find(header)?.groupValues?.get(1)
                ?: throw ModelError("PLY 头部里没有 format 行。")
            val vertexCount = Regex("element\\s+vertex\\s+(\\d+)").find(header)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val faceCount = Regex("element\\s+face\\s+(\\d+)").find(header)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            if (vertexCount <= 0) throw ModelError("PLY 里没有顶点元素。")
            val verts = ArrayList<Float>(vertexCount * 3)
            val tris = ArrayList<Int>()
            if (format.contains("ascii")) {
                raf.seek(bodyStart)
                repeat(vertexCount) {
                    val l = raf.readLine() ?: throw ModelError("PLY 文本读到一半就没了。")
                    val p = l.trim().split(Regex("\\s+"))
                    if (p.size >= 3) {
                        verts.add(p[0].toFloatOrNull() ?: 0f)
                        verts.add(p[1].toFloatOrNull() ?: 0f)
                        verts.add(p[2].toFloatOrNull() ?: 0f)
                    }
                }
                repeat(faceCount) {
                    val l = raf.readLine() ?: return@repeat
                    val p = l.trim().split(Regex("\\s+"))
                    val n = p.getOrNull(0)?.toIntOrNull() ?: 0
                    val ids = ArrayList<Int>()
                    for (k in 1..n) p.getOrNull(k)?.toIntOrNull()?.let { ids.add(it) }
                    for (k in 1 until ids.size - 1) {
                        tris.add(ids[0]); tris.add(ids[k]); tris.add(ids[k + 1])
                    }
                }
            } else {
                if (!format.contains("little_endian")) throw ModelError("PLY 是大端二进制（$format），暂不支持。")
                val bytes = ByteArray((f.length() - bodyStart).toInt().coerceAtLeast(0))
                raf.seek(bodyStart)
                raf.readFully(bytes)
                val vp = (bytes.size - faceCount * 13) / vertexCount
                if (vp < 12) throw ModelError("PLY 二进制顶点步长算不出来（$vp 字节）。")
                var p = 0
                repeat(vertexCount) {
                    verts.add(leFloat(bytes, p))
                    verts.add(leFloat(bytes, p + 4))
                    verts.add(leFloat(bytes, p + 8))
                    p += vp
                }
                var q = vertexCount * vp
                repeat(faceCount) {
                    if (q + 13 > bytes.size) return@repeat
                    val n = bytes[q].toInt() and 0xFF
                    q += 1
                    val ids = ArrayList<Int>()
                    for (k in 0 until n) {
                        if (q + 4 > bytes.size) break
                        ids.add(leInt(bytes, q)); q += 4
                    }
                    for (k in 1 until ids.size - 1) {
                        tris.add(ids[0]); tris.add(ids[k]); tris.add(ids[k + 1])
                    }
                }
            }
            return build(verts, tris, "PLY 模型 · $vertexCount 顶点")
        } finally {
            try { raf.close() } catch (_: Throwable) {}
        }
    }

    // ---------------- OFF ----------------
    private fun loadOff(f: File): Mesh {
        val text = f.readText()
        val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.toList()
        if (lines.isEmpty()) throw ModelError("OFF 文件是空的。")
        var i = 0
        if (lines[0].startsWith("OFF", true)) {
            i = if (lines[0].length > 3) 1 else 1
        }
        if (i >= lines.size) throw ModelError("OFF 里没有数据。")
        val counts = if (lines[i].endsWith("OFF", true) && lines[i].length > 3) lines[i].dropLast(3).trim().split(Regex("\\s+")) else lines[i].split(Regex("\\s+"))
        i++
        val vc = counts.getOrNull(0)?.toIntOrNull() ?: throw ModelError("OFF 顶点数读不出来。")
        val fc = counts.getOrNull(1)?.toIntOrNull() ?: 0
        if (vc <= 0) throw ModelError("OFF 顶点数是 0。")
        val verts = ArrayList<Float>(vc * 3)
        for (k in 0 until vc) {
            val l = lines.getOrNull(i++) ?: throw ModelError("OFF 顶点行不够（应有 $vc 行）。")
            val p = l.split(Regex("\\s+"))
            verts.add(p.getOrNull(0)?.toFloatOrNull() ?: 0f)
            verts.add(p.getOrNull(1)?.toFloatOrNull() ?: 0f)
            verts.add(p.getOrNull(2)?.toFloatOrNull() ?: 0f)
        }
        val tris = ArrayList<Int>()
        for (k in 0 until fc) {
            val l = lines.getOrNull(i++) ?: break
            val p = l.split(Regex("\\s+"))
            val n = p.getOrNull(0)?.toIntOrNull() ?: 0
            val ids = ArrayList<Int>()
            for (m in 1..n) p.getOrNull(m)?.toIntOrNull()?.let { ids.add(it) }
            for (m in 1 until ids.size - 1) {
                tris.add(ids[0]); tris.add(ids[m]); tris.add(ids[m + 1])
            }
        }
        return build(verts, tris, "OFF 模型 · $vc 顶点")
    }

    // ---------------- 3MF ----------------
    private fun load3mf(f: File): Mesh {
        val zip = try { ZipFile(f) } catch (e: Throwable) {
            throw ModelError("3MF 应该是 ZIP 包，但打不开：${e.message}")
        }
        try {
            val modelName = zip.entries().toList()
                .map { it.name }
                .firstOrNull { it.equals("3D/3dmodel.model", true) }
                ?: zip.entries().toList().map { it.name }.firstOrNull { it.lowercase().endsWith(".model") }
                ?: throw ModelError("ZIP 里找不到 3D/3dmodel.model。")
            val xml = zip.getInputStream(zip.getEntry(modelName)).use { it.readBytes().toString(Charsets.UTF_8) }
            val verts = ArrayList<Float>()
            val tris = ArrayList<Int>()
            val vRe = Regex("<vertex\\s+x=\"([-0-9.eE+]+)\"\\s+y=\"([-0-9.eE+]+)\"\\s+z=\"([-0-9.eE+]+)\"")
            for (m in vRe.findAll(xml)) {
                verts.add(m.groupValues[1].toFloatOrNull() ?: 0f)
                verts.add(m.groupValues[2].toFloatOrNull() ?: 0f)
                verts.add(m.groupValues[3].toFloatOrNull() ?: 0f)
            }
            val tRe = Regex("<triangle\\s+v1=\"(\\d+)\"\\s+v2=\"(\\d+)\"\\s+v3=\"(\\d+)\"")
            for (m in tRe.findAll(xml)) {
                tris.add(m.groupValues[1].toInt())
                tris.add(m.groupValues[2].toInt())
                tris.add(m.groupValues[3].toInt())
            }
            if (verts.isEmpty()) throw ModelError("3MF 的 model 里没读到 <vertex>（可能属性顺序不同）。")
            return build(verts, tris, "3MF 打印工程 · ${tris.size / 3} 个三角面")
        } finally {
            try { zip.close() } catch (_: Throwable) {}
        }
    }

    // ---------------- GLB / glTF ----------------
    private fun loadGlb(f: File): Mesh {
        val bytes = f.readBytes()
        if (bytes.size < 20) throw ModelError("GLB 文件太小（${bytes.size} 字节）。")
        if (leInt(bytes, 0) != 0x46546C67) throw ModelError("不是 GLB：开头不是 glTF 魔术字。")
        val len = leInt(bytes, 8).coerceAtMost(bytes.size)
        var p = 12
        var json: String? = null
        var bin: ByteArray? = null
        while (p + 8 <= len) {
            val clen = leInt(bytes, p)
            val ctype = leInt(bytes, p + 4)
            if (clen < 0 || p + 8 + clen > len) break
            val body = bytes.copyOfRange(p + 8, p + 8 + clen)
            when (ctype) {
                0x4E4F534A -> json = String(body, Charsets.UTF_8)
                0x004E4942 -> bin = body
            }
            p += 8 + clen
        }
        val j = json ?: throw ModelError("GLB 里找不到 JSON 段。")
        val root = try { JSONObject(j) } catch (e: Throwable) { throw ModelError("GLB 的 JSON 段解析失败：${e.message}") }
        return parseGltf(root, bin, f, "GLB 模型")
    }

    private fun loadGltf(f: File): Mesh {
        val text = try { f.readText() } catch (e: Throwable) { throw ModelError("读不了这个 glTF：${e.message}") }
        val root = try { JSONObject(text) } catch (e: Throwable) {
            throw ModelError("这不是合法的 JSON（glTF 必须是 JSON）：${e.message}")
        }
        return parseGltf(root, null, f, "glTF 模型")
    }

    private fun parseGltf(root: JSONObject, glbBin: ByteArray?, baseFile: File, note: String): Mesh {
        root.optJSONObject("extensionsRequired")?.let { }
        val required = root.optJSONArray("extensionsRequired")
        if (required != null) {
            val names = (0 until required.length()).map { required.optString(it) }
            if (names.any { it.contains("draco", true) }) {
                throw ModelError("这个模型用了 Draco 压缩（KHR_draco_mesh_compression），需要额外解码器，当前版本还解不开。")
            }
            if (names.any { it.contains("meshopt", true) }) {
                throw ModelError("这个模型用了 meshopt 压缩扩展，当前版本还解不开。")
            }
        }

        // 收集 buffer 数据
        val missingFiles = ArrayList<String>()
        val emptyBuffers = ArrayList<Int>()
        val binData = ArrayList<ByteArray>()
        val buffers = root.optJSONArray("buffers")
        if (buffers != null) {
            for (i in 0 until buffers.length()) {
                val b = buffers.optJSONObject(i)
                val uri = b?.optString("uri", "") ?: ""
                val data: ByteArray? = when {
                    uri.startsWith("data:") -> try {
                        Base64.getDecoder().decode(uri.substringAfter("base64,", ""))
                    } catch (_: Throwable) { null }
                    uri.isNotEmpty() -> {
                        val rel = android.net.Uri.decode(uri)
                        val cand = File(baseFile.parentFile, rel)
                        if (cand.exists()) try { cand.readBytes() } catch (_: Throwable) { null } else {
                            // 同目录里换大小写再找一次（Windows 拷过来的模型常见）
                            val alt = baseFile.parentFile?.listFiles()?.firstOrNull { it.name.equals(File(rel).name, true) }
                            if (alt != null) try { alt.readBytes() } catch (_: Throwable) { null } else {
                                missingFiles.add(rel)
                                null
                            }
                        }
                    }
                    glbBin != null && i == 0 -> glbBin
                    else -> null
                }
                if (data == null || data.isEmpty()) emptyBuffers.add(i)
                binData.add(data ?: ByteArray(0))
            }
        }
        if (binData.isEmpty() && glbBin != null) binData.add(glbBin)

        val accessors = root.optJSONArray("accessors") ?: throw ModelError("glTF 里没有 accessors。")
        val views = root.optJSONArray("bufferViews") ?: throw ModelError("glTF 里没有 bufferViews。")

        fun accObject(idx: Int) = accessors.optJSONObject(idx)

        /** 读 accessor 成 float 分量数组（自动按 componentType 处理整数归一化） */
        fun readFloats(idx: Int): FloatArray? {
            val a = accObject(idx) ?: return null
            val compType = a.optInt("componentType", 5126)
            val count = a.optInt("count", 0)
            val comps = when (a.optString("type", "")) {
                "SCALAR" -> 1; "VEC2" -> 2; "VEC3" -> 3; "VEC4" -> 4; "MAT4" -> 16; else -> 0
            }
            if (comps == 0 || count <= 0) return null
            val compSize = when (compType) { 5120, 5121 -> 1; 5122, 5123 -> 2; 5125, 5126 -> 4; else -> 0 }
            if (compSize == 0) return null
            val bvIdx = a.optInt("bufferView", -1)
            val sparse = a.optJSONObject("sparse")
            val out = FloatArray(count * comps)
            if (bvIdx >= 0) {
                val bv = views.optJSONObject(bvIdx) ?: return null
                val buf = binData.getOrNull(bv.optInt("buffer", 0)) ?: return null
                val viewOff = bv.optInt("byteOffset", 0)
                val stride = bv.optInt("byteStride", 0).let { if (it <= 0) comps * compSize else it }
                val base = viewOff + a.optInt("byteOffset", 0)
                val need = base + stride * (count - 1) + comps * compSize
                if (base < 0 || need > buf.size) return null
                var o = 0
                for (i in 0 until count) {
                    val at = base + i * stride
                    for (c in 0 until comps) {
                        val p = at + c * compSize
                        out[o++] = when (compType) {
                            5126 -> leFloat(buf, p)
                            5125 -> leInt(buf, p).toFloat()
                            5123 -> ((buf[p].toInt() and 0xFF) or ((buf[p + 1].toInt() and 0xFF) shl 8)).toFloat()
                            5122 -> (((buf[p].toInt() and 0xFF) or (buf[p + 1].toInt() shl 8))).toShort().toFloat()
                            5121 -> (buf[p].toInt() and 0xFF).toFloat()
                            5120 -> (buf[p].toByte()).toFloat()
                            else -> 0f
                        }
                    }
                }
            }
            // sparse 覆盖值（部分导出器会用到，但这里只是可选支持）
            if (sparse != null) {
                try {
                    val sc = sparse.optInt("count", 0)
                    val si = sparse.optJSONObject("indices")
                    val sv = sparse.optJSONObject("values")
                    val ibv = views.optJSONObject(si.optInt("bufferView", -1))
                    val ibuf = binData.getOrNull(ibv?.optInt("buffer", 0) ?: -1)
                    val ics = when (si.optInt("componentType", 5125)) { 5121 -> 1; 5123 -> 2; else -> 4 }
                    val vbv = views.optJSONObject(sv.optInt("bufferView", -1))
                    val vbuf = binData.getOrNull(vbv?.optInt("buffer", 0) ?: -1)
                    if (ibuf != null && vbuf != null) {
                        var ib = (ibv.optInt("byteOffset", 0)) + si.optInt("byteOffset", 0)
                        var vb = (vbv.optInt("byteOffset", 0)) + sv.optInt("byteOffset", 0)
                        for (k in 0 until sc) {
                            val target = when (ics) {
                                1 -> ibuf[ib].toInt() and 0xFF
                                2 -> (ibuf[ib].toInt() and 0xFF) or ((ibuf[ib + 1].toInt() and 0xFF) shl 8)
                                else -> leInt(ibuf, ib)
                            }
                            ib += ics
                            for (c in 0 until comps) {
                                val v = leFloat(vbuf, vb)
                                vb += 4
                                if (target * comps + c < out.size) out[target * comps + c] = v
                            }
                        }
                    }
                } catch (_: Throwable) {}
            }
            return out
        }

        fun readInts(idx: Int): IntArray? {
            val a = accObject(idx) ?: return null
            val compType = a.optInt("componentType", 5125)
            val count = a.optInt("count", 0)
            val compSize = when (compType) { 5121 -> 1; 5123 -> 2; 5125 -> 4; else -> return null }
            val bv = views.optJSONObject(a.optInt("bufferView", -1)) ?: return null
            val buf = binData.getOrNull(bv.optInt("buffer", 0)) ?: return null
            val stride = bv.optInt("byteStride", 0).let { if (it <= 0) compSize else it }
            val base = bv.optInt("byteOffset", 0) + a.optInt("byteOffset", 0)
            if (count <= 0 || base + stride * (count - 1) + compSize > buf.size) return null
            val out = IntArray(count)
            for (i in 0 until count) {
                val at = base + i * stride
                out[i] = when (compType) {
                    5121 -> buf[at].toInt() and 0xFF
                    5123 -> (buf[at].toInt() and 0xFF) or ((buf[at + 1].toInt() and 0xFF) shl 8)
                    else -> leInt(buf, at)
                }
            }
            return out
        }

        val positions = ArrayList<Float>()
        val tris = ArrayList<Int>()
        var meshPrimCount = 0
        var missingPosition = 0

        fun nodeMatrix(node: JSONObject): FloatArray {
            val arr = FloatArray(16)
            Matrix.setIdentityM(arr, 0)
            val ma = node.optJSONArray("matrix")
            if (ma != null && ma.length() == 16) {
                for (c in 0 until 4) for (r in 0 until 4) arr[c * 4 + r] = ma.optDouble(c * 4 + r, 0.0).toFloat()
                return arr
            }
            val s = node.optJSONArray("scale")
            if (s != null && s.length() == 3) {
                val t = FloatArray(16); Matrix.setIdentityM(t, 0)
                t[0] = s.optDouble(0, 1.0).toFloat()
                t[5] = s.optDouble(1, 1.0).toFloat()
                t[10] = s.optDouble(2, 1.0).toFloat()
                val o = FloatArray(16); Matrix.multiplyMM(o, 0, arr, 0, t, 0)
                System.arraycopy(o, 0, arr, 0, 16)
            }
            val rq = node.optJSONArray("rotation")
            if (rq != null && rq.length() == 4) {
                val x = rq.optDouble(0, 0.0).toFloat()
                val y = rq.optDouble(1, 0.0).toFloat()
                val z = rq.optDouble(2, 0.0).toFloat()
                val w = rq.optDouble(3, 1.0).toFloat()
                val rot = FloatArray(16); Matrix.setIdentityM(rot, 0)
                rot[0] = 1 - 2 * (y * y + z * z)
                rot[1] = 2 * (x * y + z * w)
                rot[2] = 2 * (x * z - y * w)
                rot[4] = 2 * (x * y - z * w)
                rot[5] = 1 - 2 * (x * x + z * z)
                rot[6] = 2 * (y * z + x * w)
                rot[8] = 2 * (x * z + y * w)
                rot[9] = 2 * (y * z - x * w)
                rot[10] = 1 - 2 * (x * x + y * y)
                val o = FloatArray(16); Matrix.multiplyMM(o, 0, arr, 0, rot, 0)
                System.arraycopy(o, 0, arr, 0, 16)
            }
            val tr = node.optJSONArray("translation")
            if (tr != null && tr.length() == 3) {
                val t = FloatArray(16); Matrix.setIdentityM(t, 0)
                t[12] = tr.optDouble(0, 0.0).toFloat()
                t[13] = tr.optDouble(1, 0.0).toFloat()
                t[14] = tr.optDouble(2, 0.0).toFloat()
                val o = FloatArray(16); Matrix.multiplyMM(o, 0, arr, 0, t, 0)
                System.arraycopy(o, 0, arr, 0, 16)
            }
            return arr
        }

        fun emitMesh(meshIdx: Int, world: FloatArray) {
            val meshObj = root.optJSONArray("meshes")?.optJSONObject(meshIdx) ?: return
            val prims = meshObj.optJSONArray("primitives") ?: return
            for (pi in 0 until prims.length()) {
                val prim = prims.optJSONObject(pi) ?: continue
                val attrs = prim.optJSONObject("attributes") ?: continue
                val posIdx = attrs.optInt("POSITION", -1)
                if (posIdx < 0) { missingPosition++; continue }
                val pos = readFloats(posIdx) ?: continue
                if (pos.size < 9) continue
                val base = positions.size / 3
                var i = 0
                while (i + 2 < pos.size) {
                    val x = pos[i]; val y = pos[i + 1]; val z = pos[i + 2]
                    positions.add(world[0] * x + world[4] * y + world[8] * z + world[12])
                    positions.add(world[1] * x + world[5] * y + world[9] * z + world[13])
                    positions.add(world[2] * x + world[6] * y + world[10] * z + world[14])
                    i += 3
                }
                val vcount = pos.size / 3
                val mode = prim.optInt("mode", 4)
                val idx = if (prim.has("indices")) readInts(prim.optInt("indices", -1)) else null
                val seq = idx ?: IntArray(vcount) { it }
                when (mode) {
                    4 -> for (k in 0 until seq.size - 2) {
                        tris.add(base + seq[k]); tris.add(base + seq[k + 1]); tris.add(base + seq[k + 2])
                    }
                    5 -> for (k in 0 until seq.size - 2) {
                        if (k % 2 == 0) {
                            tris.add(base + seq[k]); tris.add(base + seq[k + 1]); tris.add(base + seq[k + 2])
                        } else {
                            tris.add(base + seq[k + 1]); tris.add(base + seq[k]); tris.add(base + seq[k + 2])
                        }
                    }
                    6 -> for (k in 1 until seq.size - 1) {
                        tris.add(base + seq[0]); tris.add(base + seq[k]); tris.add(base + seq[k + 1])
                    }
                    else -> { /* 点/线，忽略 */ }
                }
                meshPrimCount++
            }
        }

        fun walk(nodeIdx: Int, parent: FloatArray) {
            val node = root.optJSONArray("nodes")?.optJSONObject(nodeIdx) ?: return
            val world = FloatArray(16)
            val local = nodeMatrix(node)
            Matrix.multiplyMM(world, 0, parent, 0, local, 0)
            if (node.has("mesh")) emitMesh(node.optInt("mesh", -1), world)
            val children = node.optJSONArray("children")
            if (children != null) for (c in 0 until children.length()) walk(children.optInt(c), world)
        }

        val identity = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
        val nodes = root.optJSONArray("nodes")
        val sceneRoots = root.optJSONArray("scenes")?.optJSONObject(root.optInt("scene", 0))?.optJSONArray("nodes")
        if (sceneRoots != null) {
            for (i in 0 until sceneRoots.length()) walk(sceneRoots.optInt(i), identity)
        } else if (nodes != null) {
            val childSet = HashSet<Int>()
            for (i in 0 until nodes.length()) {
                val ch = nodes.optJSONObject(i)?.optJSONArray("children")
                if (ch != null) for (k in 0 until ch.length()) childSet.add(ch.optInt(k))
            }
            for (i in 0 until nodes.length()) if (i !in childSet) walk(i, identity)
        } else {
            // 没有任何 nodes：直接把所有 mesh 平铺出来（有些不规范的导出器这样）
            val meshes = root.optJSONArray("meshes")
            if (meshes != null) for (i in 0 until meshes.length()) emitMesh(i, identity)
        }

        if (positions.isEmpty() && accessors.length() > 0) {
            // 兜底：有些导出器不写 nodes/meshes，只留 accessors。
            // 找出最大的 VEC3 浮点 accessor 当顶点，顶点顺序直接当三角形。
            for (i in 0 until accessors.length()) {
                val a = accessors.optJSONObject(i) ?: continue
                if (a.optString("type") != "VEC3") continue
                if (a.optInt("componentType", 5126) != 5126) continue
                val v = try { readFloats(i) } catch (_: Throwable) { null } ?: continue
                if (v.size < 9) continue
                positions.clear()
                for (x in v) positions.add(x)
                break
            }
            if (positions.isNotEmpty()) {
                val n = positions.size / 3
                for (k in 0 until n) tris.add(k)
            }
        }
        if (positions.isEmpty()) {
            val why = StringBuilder()
            if (missingFiles.isNotEmpty()) {
                why.append("缺少外部数据文件：").append(missingFiles.joinToString("、"))
                    .append("。glTF 把顶点存在旁边的 .bin 里，要把那个文件一起拷到同一目录。")
            } else if (emptyBuffers.isNotEmpty()) {
                why.append("buffer #").append(emptyBuffers.joinToString(",")).append(" 里没有数据（读不到或长度为 0）。")
            } else if (meshPrimCount == 0) {
                why.append("文件里没有可用的网格节点（nodes/meshes 为空，或 primitive 缺 POSITION）。")
            } else {
                why.append("网格读到了但顶点为空。")
            }
            why.append("　（accessors=").append(accessors.length())
                .append("，primitive=").append(meshPrimCount)
                .append("，缺 POSITION=").append(missingPosition).append("）")
            throw ModelError(why.toString())
        }
        if (tris.isEmpty()) throw ModelError("顶点有 ${positions.size / 3} 个，但三角面为 0（可能只有点或线）。")
        return build(positions, tris, "$note · ${tris.size / 3} 个三角面")
    }

    // ---------------- 小工具 ----------------
    private fun leInt(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) or
            ((b[o + 2].toInt() and 0xFF) shl 16) or ((b[o + 3].toInt() and 0xFF) shl 24)

    private fun leFloat(b: ByteArray, o: Int): Float = Float.fromBits(leInt(b, o))
}
