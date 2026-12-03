package com.luogen.filehub.data

import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import kotlin.math.sqrt

/**
 * 3D 模型读入：OBJ（文本）、STL（文本/二进制）、PLY（文本/二进制）、glTF / GLB。
 * 只负责把顶点喂给 GL 查看器，本身不做渲染。
 */
object Mesh3D {

    val EXT = setOf("obj", "stl", "glb", "gltf", "ply")

    fun supports(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in EXT

    class Mesh(
        val positions: FloatArray,
        val normals: FloatArray,
        val indices: IntArray,
        val note: String
    ) {
        val triangleCount: Int get() = indices.size / 3
    }

    fun load(f: File): Mesh? {
        if (!f.exists() || f.length() == 0L) return null
        val ext = f.name.substringAfterLast('.', "").lowercase()
        return try {
            when (ext) {
                "obj" -> loadObj(f)
                "stl" -> loadStl(f)
                "ply" -> loadPly(f)
                "glb" -> loadGlb(f)
                "gltf" -> loadGltf(f)
                else -> null
            }
        } catch (_: Throwable) {
            null
        }
    }

    // ---------------- 通用组装 ----------------
    private fun build(verts: List<Float>, tris: List<Int>, note: String): Mesh? {
        if (tris.size < 3) return null
        val pos = verts.toFloatArray()
        val n = pos.size / 3
        val idx = tris.toIntArray()
        // 面法线累加，保证没有法线数据时也有正确光照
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
    private fun loadObj(f: File): Mesh? {
        val verts = ArrayList<Float>()
        val normalsRaw = ArrayList<Float>()
        val tris = ArrayList<Int>()
        var hasNormals = false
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
                    line.startsWith("vn ") -> {
                        val p = line.split(Regex("\\s+"))
                        if (p.size >= 4) {
                            normalsRaw.add(p[1].toFloatOrNull() ?: 0f)
                            normalsRaw.add(p[2].toFloatOrNull() ?: 0f)
                            normalsRaw.add(p[3].toFloatOrNull() ?: 0f)
                            hasNormals = true
                        }
                    }
                    line.startsWith("f ") -> {
                        val parts = line.split(Regex("\\s+")).drop(1)
                        val vIdx = ArrayList<Int>()
                        for (p in parts) {
                            val first = p.split("/")[0].toIntOrNull() ?: continue
                            val vi = if (first > 0) first - 1 else verts.size / 3 + first
                            if (vi in 0 until verts.size / 3) vIdx.add(vi)
                        }
                        // 扇形三角化
                        for (k in 1 until vIdx.size - 1) {
                            tris.add(vIdx[0]); tris.add(vIdx[k]); tris.add(vIdx[k + 1])
                        }
                    }
                }
            }
        }
        val m = build(verts, tris, "OBJ 文本模型") ?: return null
        return if (hasNormals && normalsRaw.size >= m.positions.size) {
            Mesh(m.positions, normalsRaw.toFloatArray().copyOf(m.positions.size), m.indices, m.note)
        } else m
    }

    // ---------------- STL ----------------
    private fun loadStl(f: File): Mesh? {
        val bytes = f.readBytes()
        if (bytes.size < 84) return null
        val count = leInt(bytes, 80)
        val binarySize = 84L + count.toLong() * 50L
        if (count > 0 && binarySize <= bytes.size) {
            // 二进制：每个三角形 50 字节（法线 12 + 3 顶点 36 + 属性 2）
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
            val tris = IntArray(count * 3) { it }
            val pos = verts.copyOf(o)
            return normalizeMesh(pos, tris, "STL 二进制模型 · $count 个三角面")
        }
        // 文本
        val text = f.readText()
        if (!text.contains("facet", true)) return null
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
        if (tri < 3) return null
        val tris = IntArray(tri) { it }
        return build(verts, tris.toList(), "STL 文本模型 · ${tri / 3} 个三角面")
    }

    private fun normalizeMesh(pos: FloatArray, idx: IntArray, note: String): Mesh? {
        if (pos.size < 9) return null
        val verts = pos.toList()
        val m = build(verts, idx.toList(), note) ?: return null
        return m
    }

    // ---------------- PLY ----------------
    private fun loadPly(f: File): Mesh? {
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
                if (headerSb.length > 65536) return null
            }
            val header = headerSb.toString()
            val format = Regex("format\\s+(\\S+)").find(header)?.groupValues?.get(1) ?: return null
            val vertexCount = Regex("element\\s+vertex\\s+(\\d+)").find(header)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val faceCount = Regex("element\\s+face\\s+(\\d+)").find(header)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            if (vertexCount <= 0) return null
            val verts = ArrayList<Float>(vertexCount * 3)
            val tris = ArrayList<Int>()
            if (format.contains("ascii")) {
                raf.seek(bodyStart)
                repeat(vertexCount) {
                    val l = raf.readLine() ?: return null
                    val p = l.trim().split(Regex("\\s+"))
                    if (p.size >= 3) {
                        verts.add(p[0].toFloatOrNull() ?: 0f)
                        verts.add(p[1].toFloatOrNull() ?: 0f)
                        verts.add(p[2].toFloatOrNull() ?: 0f)
                    }
                }
                repeat(faceCount) {
                    val l = raf.readLine() ?: return null
                    val p = l.trim().split(Regex("\\s+"))
                    val n = p.getOrNull(0)?.toIntOrNull() ?: 0
                    val ids = ArrayList<Int>()
                    for (k in 1..n) p.getOrNull(k)?.toIntOrNull()?.let { ids.add(it) }
                    for (k in 1 until ids.size - 1) {
                        tris.add(ids[0]); tris.add(ids[k]); tris.add(ids[k + 1])
                    }
                }
            } else {
                // binary_little_endian：只按常见 x,y,z(,nx,ny,nz) 布局读
                val bytes = ByteArray((f.length() - bodyStart).toInt().coerceAtLeast(0))
                raf.seek(bodyStart)
                raf.readFully(bytes)
                val vp = (bytes.size - faceCount * 13) / vertexCount
                if (vp < 12) return null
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

    // ---------------- GLB ----------------
    private fun loadGlb(f: File): Mesh? {
        val bytes = f.readBytes()
        if (bytes.size < 20) return null
        if (leInt(bytes, 0) != 0x46546C67) return null // 'glTF'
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
                0x4E4F534A -> json = String(body, Charsets.UTF_8)  // JSON
                0x004E4942 -> bin = body                            // BIN
            }
            p += 8 + clen
        }
        val j = json ?: return null
        return parseGltf(JSONObject(j), bin, f, "GLB 模型")
    }

    // ---------------- glTF ----------------
    private fun loadGltf(f: File): Mesh? {
        val text = f.readText()
        val root = JSONObject(text)
        return parseGltf(root, null, f, "glTF 模型")
    }

    private fun parseGltf(root: JSONObject, glbBin: ByteArray?, baseFile: File, note: String): Mesh? {
        val buffers = root.optJSONArray("buffers")
        val binData = ArrayList<ByteArray>()
        if (buffers != null) {
            for (i in 0 until buffers.length()) {
                val b = buffers.optJSONObject(i) ?: continue
                val uri = b.optString("uri", "")
                val data = when {
                    glbBin != null && (uri.isEmpty() || uri.startsWith("data:").not() && i == 0) -> glbBin
                    uri.startsWith("data:") -> try {
                        Base64.getDecoder().decode(uri.substringAfter("base64,"))
                    } catch (_: Throwable) { null }
                    uri.isNotEmpty() -> {
                        val p = File(baseFile.parentFile, uri)
                        if (p.exists()) p.readBytes() else null
                    }
                    else -> null
                }
                binData.add(data ?: ByteArray(0))
            }
        }
        val accessors = root.optJSONArray("accessors") ?: return null
        val views = root.optJSONArray("bufferViews") ?: return null

        fun accessorFloats(idx: Int): FloatArray? {
            val a = accessors.optJSONObject(idx) ?: return null
            val bv = views.optJSONObject(a.optInt("bufferView", -1)) ?: return null
            val buf = binData.getOrNull(bv.optInt("buffer", 0)) ?: return null
            val compType = a.optInt("componentType")
            val count = a.optInt("count")
            val type = a.optString("type")
            val comps = when (type) {
                "SCALAR" -> 1; "VEC2" -> 2; "VEC3" -> 3; "VEC4" -> 4; "MAT4" -> 16; else -> return null
            }
            val accOff = a.optInt("byteOffset", 0)
            val viewOff = bv.optInt("byteOffset", 0)
            val stride = bv.optInt("byteStride", 0).let { if (it <= 0) comps * 4 else it }
            val base = viewOff + accOff
            val need = base + stride * (count - 1) + comps * 4
            if (count <= 0 || need > buf.size) return null
            val out = FloatArray(count * comps)
            var o = 0
            for (i in 0 until count) {
                val at = base + i * stride
                for (c in 0 until comps) {
                    out[o++] = when (compType) {
                        5126 -> leFloat(buf, at + c * 4)
                        5123 -> ((buf[at + c * 2].toInt() and 0xFF) or ((buf[at + c * 2 + 1].toInt() and 0xFF) shl 8)).toFloat()
                        5121 -> (buf[at + c].toInt() and 0xFF).toFloat()
                        else -> 0f
                    }
                }
            }
            return out
        }

        fun accessorInts(idx: Int): IntArray? {
            val a = accessors.optJSONObject(idx) ?: return null
            val bv = views.optJSONObject(a.optInt("bufferView", -1)) ?: return null
            val buf = binData.getOrNull(bv.optInt("buffer", 0)) ?: return null
            val count = a.optInt("count")
            val compType = a.optInt("componentType")
            val base = bv.optInt("byteOffset", 0) + a.optInt("byteOffset", 0)
            val size = when (compType) { 5121 -> 1; 5123 -> 2; 5125 -> 4; else -> return null }
            if (count <= 0 || base + count * size > buf.size) return null
            val out = IntArray(count)
            for (i in 0 until count) {
                val at = base + i * size
                out[i] = when (compType) {
                    5121 -> buf[at].toInt() and 0xFF
                    5123 -> (buf[at].toInt() and 0xFF) or ((buf[at + 1].toInt() and 0xFF) shl 8)
                    else -> leInt(buf, at)
                }
            }
            return out
        }

        val positions = ArrayList<Float>()
        val indices = ArrayList<Int>()
        var hasNormalsAll = true

        fun nodeMatrix(node: JSONObject): FloatArray {
            val arr = FloatArray(16)
            android.opengl.Matrix.setIdentityM(arr, 0)
            node.optJSONArray("matrix")?.let { ma ->
                if (ma.length() == 16) {
                    // glTF 列主序
                    for (c in 0 until 4) for (r in 0 until 4) arr[c * 4 + r] = ma.optDouble(c * 4 + r, 0.0).toFloat()
                    return arr
                }
            }
            val t = node.optJSONArray("translation")
            val r = node.optJSONArray("rotation")
            val s = node.optJSONArray("scale")
            val tmp = FloatArray(16)
            if (s != null && s.length() == 3) {
                android.opengl.Matrix.setIdentityM(tmp, 0)
                tmp[0] = s.optDouble(0, 1.0).toFloat()
                tmp[5] = s.optDouble(1, 1.0).toFloat()
                tmp[10] = s.optDouble(2, 1.0).toFloat()
                android.opengl.Matrix.multiplyMM(arr.clone(), 0, arr, 0, tmp, 0)
            }
            if (r != null && r.length() == 4) {
                val q = FloatArray(4)
                for (i in 0 until 4) q[i] = r.optDouble(i, 0.0).toFloat()
                val rot = FloatArray(16)
                android.opengl.Matrix.setIdentityM(rot, 0)
                val x = q[0]; val y = q[1]; val z = q[2]; val w = q[3]
                rot[0] = 1 - 2 * (y * y + z * z)
                rot[1] = 2 * (x * y + z * w)
                rot[2] = 2 * (x * z - y * w)
                rot[4] = 2 * (x * y - z * w)
                rot[5] = 1 - 2 * (x * x + z * z)
                rot[6] = 2 * (y * z + x * w)
                rot[8] = 2 * (x * z + y * w)
                rot[9] = 2 * (y * z - x * w)
                rot[10] = 1 - 2 * (x * x + y * y)
                val tmp2 = FloatArray(16)
                android.opengl.Matrix.multiplyMM(tmp2, 0, arr, 0, rot, 0)
                System.arraycopy(tmp2, 0, arr, 0, 16)
            }
            if (t != null && t.length() == 3) {
                val tmp3 = FloatArray(16)
                android.opengl.Matrix.setIdentityM(tmp3, 0)
                tmp3[12] = t.optDouble(0, 0.0).toFloat()
                tmp3[13] = t.optDouble(1, 0.0).toFloat()
                tmp3[14] = t.optDouble(2, 0.0).toFloat()
                val tmp4 = FloatArray(16)
                android.opengl.Matrix.multiplyMM(tmp4, 0, arr, 0, tmp3, 0)
                System.arraycopy(tmp4, 0, arr, 0, 16)
            }
            return arr
        }

        fun walk(nodeIdx: Int, parent: FloatArray) {
            val nodes = root.optJSONArray("nodes") ?: return
            val node = nodes.optJSONObject(nodeIdx) ?: return
            val local = nodeMatrix(node)
            val world = FloatArray(16)
            android.opengl.Matrix.multiplyMM(world, 0, parent, 0, local, 0)
            if (node.has("mesh")) run {
                val meshes = root.optJSONArray("meshes")
                val mesh = meshes?.optJSONObject(node.optInt("mesh", -1)) ?: return@run
                val prims = mesh.optJSONArray("primitives") ?: return@run
                for (pi in 0 until prims.length()) {
                    val prim = prims.optJSONObject(pi) ?: continue
                    if (prim.optInt("mode", 4) != 4) continue
                    val attrs = prim.optJSONObject("attributes") ?: continue
                    val posIdx = attrs.optInt("POSITION", -1)
                    if (posIdx < 0) continue
                    val pos = accessorFloats(posIdx) ?: continue
                    val nrm = if (attrs.has("NORMAL")) accessorFloats(attrs.optInt("NORMAL")) else null
                    if (nrm == null) hasNormalsAll = false
                    val base = positions.size / 3
                    var i = 0
                    while (i + 2 < pos.size) {
                        val x = pos[i]; val y = pos[i + 1]; val z = pos[i + 2]
                        val tx = world[0] * x + world[4] * y + world[8] * z + world[12]
                        val ty = world[1] * x + world[5] * y + world[9] * z + world[13]
                        val tz = world[2] * x + world[6] * y + world[10] * z + world[14]
                        positions.add(tx); positions.add(ty); positions.add(tz)
                        i += 3
                    }
                    val idx = if (prim.has("indices")) accessorInts(prim.optInt("indices")) else null
                    if (idx != null) {
                        for (v in idx) indices.add(base + v)
                    } else {
                        for (v in 0 until pos.size / 3) indices.add(base + v)
                    }
                }
            }
            val children = node.optJSONArray("children")
            if (children != null) for (c in 0 until children.length()) walk(children.optInt(c), world)
        }

        val scene = root.optJSONObject("scenes")?.let { sc ->
            val scenes = root.optJSONArray("scenes")
            scenes?.optJSONObject(root.optInt("scene", 0))
        }
        val identity = FloatArray(16).also { android.opengl.Matrix.setIdentityM(it, 0) }
        val roots = scene?.optJSONArray("nodes")
        if (roots != null) {
            for (i in 0 until roots.length()) walk(roots.optInt(i), identity)
        } else {
            val nodes = root.optJSONArray("nodes")
            if (nodes != null) for (i in 0 until nodes.length()) walk(i, identity)
        }
        if (positions.isEmpty()) return null
        val mesh = build(positions, indices, "$note · ${indices.size / 3} 个三角面")
        return mesh
    }

    // ---------------- 小工具 ----------------
    private fun leInt(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) or
            ((b[o + 2].toInt() and 0xFF) shl 16) or ((b[o + 3].toInt() and 0xFF) shl 24)

    private fun leFloat(b: ByteArray, o: Int): Float = Float.fromBits(leInt(b, o))
}
