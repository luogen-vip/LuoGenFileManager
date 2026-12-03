package com.luogen.filehub.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AColor
import android.graphics.Paint
import android.graphics.Path
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.luogen.filehub.data.Mesh3D
import com.luogen.filehub.data.SvgPreview
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 3D 模型查看器。
 *
 * 渲染用自己写的软件光栅：把三角形按深度排序后直接画到 Bitmap 上。
 * 之前用 GLSurfaceView 在部分机器上整片是黑的（拿不到可用的 GL 表面），
 * 软件渲染没有这个依赖，任何机器都能出图。
 *
 * 交互：单指拖动旋转、双指捏合缩放、双击复位。
 * 标签：预览 / 源码（文本格式给原文，二进制给十六进制或包结构）。
 */
@Composable
fun Model3DViewerScreen(nav: NavStack, path: String) {
    val ctx = LocalContext.current
    val f = remember(path) { File(path) }
    var mesh by remember(path) { mutableStateOf<Mesh3D.Mesh?>(null) }
    var error by remember(path) { mutableStateOf("") }
    var note by remember(path) { mutableStateOf("") }
    var loading by remember(path) { mutableStateOf(true) }
    var tab by remember(path) { mutableStateOf(0) }

    LaunchedEffect(path) {
        try {
            val m = Mesh3D.load(f)
            mesh = m
            note = m.note
        } catch (e: Mesh3D.ModelError) {
            error = e.message ?: "未知错误"
        } catch (e: Throwable) {
            error = "${e.javaClass.simpleName}: ${e.message}"
        }
        loading = false
    }

    BackHandler { nav.pop() }

    Column(Modifier.fillMaxSize().background(Color(0xFF0F1116))) {
        Row(
            Modifier.fillMaxWidth().padding(start = 4.dp, top = 6.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { nav.pop() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = Color(0xFFE6E8EE))
            }
            Column(Modifier.weight(1f)) {
                Text(f.name, color = Color(0xFFE6E8EE), fontSize = 15.sp, maxLines = 1)
                Text(
                    (mesh?.let { "3D 模型 · ${it.triangleCount} 面 · " } ?: "3D 模型 · ") +
                        SvgPreview.sizeText(f.length()),
                    color = Color(0xFF8C93A8), fontSize = 11.sp, maxLines = 1
                )
            }
        }

        Row(Modifier.padding(start = 14.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TabChip("预览", tab == 0) { tab = 0 }
            TabChip("源码", tab == 1) { tab = 1 }
        }

        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("正在解析模型…", color = Color(0xFF6D7A8C), fontSize = 13.sp)
            }
            tab == 1 -> SourcePane(f)
            error.isNotBlank() -> Column(Modifier.padding(20.dp).verticalScroll(rememberScrollState())) {
                Text("打不开这个模型", color = Color(0xFFFF8A80), fontSize = 16.sp)
                Spacer(Modifier.height(8.dp))
                Text(error, color = Color(0xFFB8BECC), fontSize = 13.sp, lineHeight = 20.sp)
                Spacer(Modifier.height(10.dp))
                Text(
                    "能直接出图：OBJ、STL（文本/二进制）、PLY（文本/二进制）、GLB、glTF、OFF、3MF。\n" +
                        "如果上面写了“Draco/meshopt 压缩”“外部 .bin 找不到”，那是因为文件本身的依赖缺失，不是识别失败。",
                    color = Color(0xFF6D7A8C), fontSize = 12.sp, lineHeight = 18.sp
                )
                Spacer(Modifier.height(10.dp))
                Text("可以点上面的“源码”看文件到底长什么样，截图发我也行。", color = Color(0xFF6D7A8C), fontSize = 12.sp)
            }
            else -> {
                val m = mesh
                if (m == null) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("没有可显示的内容", color = Color(0xFF8C93A8), fontSize = 13.sp)
                    }
                } else {
                    ModelCanvas(m, ctx)
                }
            }
        }
    }
}

@Composable
private fun TabChip(label: String, active: Boolean, onClick: () -> Unit) {
    Text(
        label,
        color = if (active) Color(0xFF0F1116) else Color(0xFFB8BECC),
        fontSize = 12.sp,
        modifier = Modifier
            .background(
                if (active) Color(0xFF8FC3FF) else Color(0xFF1C2130),
                androidx.compose.foundation.shape.RoundedCornerShape(14.dp)
            )
            .pointerInput(Unit) { detectTapGestures { onClick() } }
            .padding(horizontal = 14.dp, vertical = 5.dp)
    )
}

@Composable
private fun SourcePane(f: File) {
    var text by remember(f.path) { mutableStateOf("正在读取…") }
    LaunchedEffect(f.path) {
        text = withContext(Dispatchers.IO) {
            try { Mesh3D.sourceText(f) } catch (e: Throwable) { "读不出来：${e.message}" }
        }
    }
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
        Text(
            text,
            color = Color(0xFFCBD2E0),
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            lineHeight = 16.sp
        )
    }
}

@Composable
private fun ModelCanvas(mesh: Mesh3D.Mesh, ctx: android.content.Context) {
    var rotX by remember(mesh) { mutableStateOf(-22f) }
    var rotY by remember(mesh) { mutableStateOf(28f) }
    var zoom by remember(mesh) { mutableStateOf(1f) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var bitmap by remember(mesh) { mutableStateOf<Bitmap?>(null) }
    var rendering by remember(mesh) { mutableStateOf(true) }
    var rough by remember(mesh) { mutableStateOf(false) }
    // 手指还在动：先用低清出图跟手，停下来 180ms 后再补一张全清
    var interacting by remember(mesh) { mutableStateOf(false) }

    // 顶点归一化只做一次：居中到原点、最大半径缩到 1
    val norm = remember(mesh) { normalize(mesh) }

    LaunchedEffect(rotX, rotY, zoom, size) {
        if (size.width <= 0 || size.height <= 0) return@LaunchedEffect
        // 出手之后停一下，再补全清图
        if (interacting) {
            kotlinx.coroutines.delay(180)
            interacting = false
        }
    }

    LaunchedEffect(rotX, rotY, zoom, size, interacting) {
        if (size.width <= 0 || size.height <= 0) return@LaunchedEffect
        rendering = true
        val ctx = kotlin.coroutines.coroutineContext
        val low = interacting
        val bmp = withContext(Dispatchers.Default) {
            // 中途被新的手势打断就放弃，别让几张旧图排队挤占 CPU
            renderMesh(norm, mesh.indices, rotX, rotY, zoom, size.width, size.height, low) { !ctx.isActive }
        }
        if (bmp != null) bitmap = bmp
        rendering = false
    }

    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { size = it }
            .pointerInput(mesh) {
                detectTapGestures(onDoubleTap = {
                    rotX = -22f; rotY = 28f; zoom = 1f
                })
            }
            .pointerInput(mesh) {
                detectTransformGestures { _, pan, gestureZoom, _ ->
                    interacting = true
                    if (gestureZoom != 1f) zoom = (zoom * gestureZoom).coerceIn(0.3f, 8f)
                    if (pan.x != 0f || pan.y != 0f) {
                        rotY += pan.x * 0.25f
                        rotX = (rotX - pan.y * 0.25f).coerceIn(-89f, 89f)
                    }
                }
            }
    ) {
        val bmp = bitmap
        if (bmp != null) {
            androidx.compose.foundation.Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "3D 模型预览",
                modifier = Modifier.fillMaxSize()
            )
        }
        // 顶点太多时先给粗模，避免第一次打开等太久
        if (mesh.triangleCount > 220_000 && !rough) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "这个模型有 ${mesh.triangleCount} 个面，先按粗模显示",
                    color = Color(0xFFB8BECC), fontSize = 12.sp
                )
            }
        }
        Text(
            "单指旋转 · 双指缩放 · 双击复位",
            color = Color(0xAAFFFFFF),
            fontSize = 11.sp,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 18.dp)
                .background(Color(0x66000000), androidx.compose.foundation.shape.RoundedCornerShape(20.dp))
                .padding(horizontal = 12.dp, vertical = 6.dp)
        )
        if (mesh.note.isNotBlank()) {
            Text(
                mesh.note,
                color = Color(0xFF9AA3B5),
                fontSize = 10.sp,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 6.dp)
            )
        }
    }
}

/** 居中 + 缩放到半径 1 的顶点数组 */
private class NormMesh(val pos: FloatArray, val colors: FloatArray? = null)

private fun normalize(mesh: Mesh3D.Mesh): NormMesh {
    val p = mesh.positions
    var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var minZ = Float.MAX_VALUE
    var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
    var i = 0
    while (i + 2 < p.size) {
        if (p[i] < minX) minX = p[i]; if (p[i] > maxX) maxX = p[i]
        if (p[i + 1] < minY) minY = p[i + 1]; if (p[i + 1] > maxY) maxY = p[i + 1]
        if (p[i + 2] < minZ) minZ = p[i + 2]; if (p[i + 2] > maxZ) maxZ = p[i + 2]
        i += 3
    }
    val cx = (minX + maxX) / 2f
    val cy = (minY + maxY) / 2f
    val cz = (minZ + maxZ) / 2f
    val ext = maxOf(maxX - minX, maxY - minY, maxZ - minZ)
    val s = if (ext > 0f) 1f / (ext / 2f) else 1f
    val out = FloatArray(p.size)
    i = 0
    while (i + 2 < p.size) {
        out[i] = (p[i] - cx) * s
        out[i + 1] = (p[i + 1] - cy) * s
        out[i + 2] = (p[i + 2] - cz) * s
        i += 3
    }
    return NormMesh(out, mesh.colors)
}

/**
 * 软件渲染：旋转 → 透视投影 → 按深度排序 → 逐三角形填色（带简单三光源着色）。
 * 完全在主线程之外跑，不依赖 OpenGL。
 */
private fun renderMesh(
    mesh: NormMesh,
    indices: IntArray,
    rotXdeg: Float,
    rotYdeg: Float,
    zoom: Float,
    viewW: Int,
    viewH: Int,
    rough: Boolean,
    cancel: () -> Boolean = { false }
): Bitmap? {
    // 拖动时：分辨率砍到 420 宽、三角形抽稀到 1.8 万以内，先把手指跟住
    // 松手后：900 宽、全量三角形，补一张清晰的
    val outW = if (rough) viewW.coerceIn(320, 460) else viewW.coerceIn(480, 900)
    val outH = (outW.toFloat() * viewH / viewW.coerceAtLeast(1)).toInt().coerceIn(240, 1400)
    val bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    // 背景：上方微亮的深色渐变
    val bg = Paint(Paint.ANTI_ALIAS_FLAG)
    bg.shader = android.graphics.LinearGradient(
        0f, 0f, 0f, outH.toFloat(),
        intArrayOf(AColor.rgb(22, 26, 36), AColor.rgb(10, 12, 16)),
        floatArrayOf(0f, 1f), android.graphics.Shader.TileMode.CLAMP
    )
    canvas.drawRect(0f, 0f, outW.toFloat(), outH.toFloat(), bg)

    val cosY = cos(Math.toRadians(rotYdeg.toDouble())).toFloat()
    val sinY = sin(Math.toRadians(rotYdeg.toDouble())).toFloat()
    val cosX = cos(Math.toRadians(rotXdeg.toDouble())).toFloat()
    val sinX = sin(Math.toRadians(rotXdeg.toDouble())).toFloat()

    val p = mesh.pos
    val n = p.size / 3
    val xs = FloatArray(n)
    val ys = FloatArray(n)
    val zs = FloatArray(n)
    var maxAbs = 0f
    var i = 0
    while (i + 2 < p.size) {
        val x0 = p[i]; val y0 = p[i + 1]; val z0 = p[i + 2]
        val x1 = x0 * cosY + z0 * sinY
        val z1 = -x0 * sinY + z0 * cosY
        val y1 = y0 * cosX - z1 * sinX
        val z2 = y0 * sinX + z1 * cosX
        val k = i / 3
        if (k % 16384 == 0 && cancel()) return null
        xs[k] = x1; ys[k] = y1; zs[k] = z2
        val a = kotlin.math.abs(x1); if (a > maxAbs) maxAbs = a
        val b = kotlin.math.abs(y1); if (b > maxAbs) maxAbs = b
        i += 3
    }

    val camZ = 3.4f / zoom.coerceIn(0.3f, 8f)
    val base = minOf(outW, outH).toFloat() * 0.45f
    val cx = outW / 2f
    val cy = outH / 2f

    val sx = FloatArray(n)
    val sy = FloatArray(n)
    val sz = FloatArray(n)
    for (k in 0 until n) {
        val depth = camZ - zs[k]
        if (depth < camZ * 0.25f) {
            sx[k] = Float.NaN
            continue
        }
        val persp = base * (camZ / depth)
        sx[k] = cx + xs[k] * persp
        sy[k] = cy - ys[k] * persp
        sz[k] = depth
    }

    val triCount = indices.size / 3
    val budget = if (rough) 12_000 else 160_000
    val step = if (triCount > budget) (triCount / budget).coerceAtLeast(1) else 1
    data class Tri(val a: Int, val b: Int, val c: Int, val depth: Float)
    val list = ArrayList<Tri>(if (step == 1) triCount else triCount / step + 8)
    var t = 0
    var guard = 0
    while (t + 2 < indices.size) {
        if (++guard % 8192 == 0 && cancel()) return null
        val a = indices[t]; val b = indices[t + 1]; val c = indices[t + 2]
        if (a < n && b < n && c < n) {
            if (!sx[a].isNaN() && !sx[b].isNaN() && !sx[c].isNaN()) {
                list.add(Tri(a, b, c, (sz[a] + sz[b] + sz[c]) / 3f))
            }
        }
        t += 3 * step
    }
    list.sortByDescending { it.depth }

    val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    fill.style = Paint.Style.FILL
    val edge = Paint(Paint.ANTI_ALIAS_FLAG)
    edge.style = Paint.Style.STROKE
    edge.strokeWidth = 0.7f
    edge.color = AColor.argb(70, 10, 14, 20)
    val drawEdges = !rough && list.size < 5000
    val path = Path()

    // 光源（视图空间，指向光源）
    val l1x = 0.45f; val l1y = 0.72f; val l1z = 0.52f
    val l2x = -0.70f; val l2y = -0.28f; val l2z = 0.36f

    for (tri in list) {
        path.reset()
        path.moveTo(sx[tri.a], sy[tri.a])
        path.lineTo(sx[tri.b], sy[tri.b])
        path.lineTo(sx[tri.c], sy[tri.c])
        path.close()

        val ax = xs[tri.a]; val ay = ys[tri.a]; val az = zs[tri.a]
        val ux = xs[tri.b] - ax; val uy = ys[tri.b] - ay; val uz = zs[tri.b] - az
        val vx = xs[tri.c] - ax; val vy = ys[tri.c] - ay; val vz = zs[tri.c] - az
        var nx = uy * vz - uz * vy
        var ny = uz * vx - ux * vz
        var nz = ux * vy - uy * vx
        val len = sqrt(nx * nx + ny * ny + nz * nz)
        var shade = 0.35f
        if (len > 1e-6f) {
            nx /= len; ny /= len; nz /= len
            if (nz < 0) { nx = -nx; ny = -ny; nz = -nz }
            val d1 = kotlin.math.max(0f, nx * l1x + ny * l1y + nz * l1z)
            val d2 = kotlin.math.max(0f, nx * l2x + ny * l2y + nz * l2z)
            shade = (0.30f + 0.62f * d1 + 0.26f * d2).coerceIn(0f, 1.15f)
        }
        var cr = 0.58f; var cg = 0.70f; var cb = 0.94f
        val cols = mesh.colors
        if (cols != null && cols.size >= n * 3) {
            cr = (cols[tri.a * 3] + cols[tri.b * 3] + cols[tri.c * 3]) / 3f
            cg = (cols[tri.a * 3 + 1] + cols[tri.b * 3 + 1] + cols[tri.c * 3 + 1]) / 3f
            cb = (cols[tri.a * 3 + 2] + cols[tri.b * 3 + 2] + cols[tri.c * 3 + 2]) / 3f
        }
        val r = (cr * 255 * shade).toInt().coerceIn(0, 255)
        val g = (cg * 255 * shade).toInt().coerceIn(0, 255)
        val b = (cb * 255 * shade).toInt().coerceIn(0, 255)
        fill.color = AColor.rgb(r, g, b)
        canvas.drawPath(path, fill)
        if (drawEdges) canvas.drawPath(path, edge)
    }
    return bmp
}
