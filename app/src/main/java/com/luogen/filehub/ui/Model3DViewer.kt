package com.luogen.filehub.ui

import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.luogen.filehub.data.Mesh3D
import com.luogen.filehub.data.SvgPreview
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.IntBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.sqrt

/**
 * 3D 模型查看器：单指拖动旋转、双指捏合缩放、双击复位。
 * OBJ / STL（文本+二进制）/ PLY / GLB / glTF 都能开。
 */
@Composable
fun Model3DViewerScreen(nav: NavStack, path: String) {
    val f = remember(path) { File(path) }
    var mesh by remember(path) { mutableStateOf<Mesh3D.Mesh?>(null) }
    var loading by remember(path) { mutableStateOf(true) }
    var note by remember(path) { mutableStateOf("") }

    LaunchedEffect(path) {
        val m = try { Mesh3D.load(f) } catch (e: Throwable) { null }
        mesh = m
        note = m?.note ?: "这个模型解不开：可能是格式变种、文件被截断，或用了不支持的压缩/加密。"
        loading = false
    }

    BackHandler { nav.pop() }

    Column(Modifier.fillMaxSize().background(Color(0xFF0F1116))) {
        Row(
            Modifier.fillMaxWidth().padding(start = 4.dp, top = 6.dp, bottom = 4.dp),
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
                    color = Color(0xFF8C93A8),
                    fontSize = 11.sp
                )
            }
            Text(
                "双击复位",
                color = Color(0xFF8C93A8),
                fontSize = 11.sp,
                modifier = Modifier.padding(end = 12.dp)
            )
        }

        if (loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("正在解析模型…", color = Color(0xFF6D7A8C), fontSize = 13.sp)
            }
            return@Column
        }

        val m = mesh
        if (m == null) {
            Column(Modifier.padding(20.dp)) {
                Text("打不开这个模型", color = Color(0xFFFF8A80), fontSize = 16.sp)
                Spacer(Modifier.height(8.dp))
                Text(note, color = Color(0xFFB8BECC), fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                Text(
                    "支持：OBJ（文本）、STL（文本/二进制）、PLY（文本/二进制）、GLB、glTF（内嵌或同目录 .bin）。",
                    color = Color(0xFF6D7A8C), fontSize = 12.sp
                )
            }
            return@Column
        }

        Box(Modifier.fillMaxSize()) {
            key(path) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { c -> ModelView(c, m) }
                )
            }
            Text(
                "单指旋转 · 双指缩放 · 双击复位",
                color = Color(0x88FFFFFF),
                fontSize = 11.sp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 18.dp)
                    .background(Color(0x66000000), androidx.compose.foundation.shape.RoundedCornerShape(20.dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            )
            if (note.isNotBlank()) {
                Text(
                    note,
                    color = Color(0xFF9AA3B5),
                    fontSize = 10.sp,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 6.dp)
                )
            }
        }
    }
}

/** 极简 GL 表面：给定网格，绕原点转、按需缩放 */
private class ModelView(ctx: android.content.Context, mesh: Mesh3D.Mesh) : GLSurfaceView(ctx) {
    private val renderer: ModelRenderer

    init {
        setEGLContextClientVersion(2)
        renderer = ModelRenderer(mesh)
        setRenderer(renderer)
        renderMode = RENDERMODE_WHEN_DIRTY
        setBackgroundColor(android.graphics.Color.rgb(15, 17, 22))
    }

    private var lastX = 0f
    private var lastY = 0f
    private var lastDist = 0f
    private var lastUpAt = 0L
    private var downX = 0f
    private var downY = 0f

    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                lastX = e.x; lastY = e.y
                downX = e.x; downY = e.y
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                if (e.pointerCount >= 2) {
                    val dx = e.getX(0) - e.getX(1)
                    val dy = e.getY(0) - e.getY(1)
                    val d = sqrt(dx * dx + dy * dy)
                    if (lastDist > 0f) renderer.zoom(d / lastDist)
                    lastDist = d
                } else {
                    val dx = e.x - lastX
                    val dy = e.y - lastY
                    renderer.rotate(dx * 0.4f, dy * 0.4f)
                    lastX = e.x; lastY = e.y
                }
                requestRender()
            }
            android.view.MotionEvent.ACTION_POINTER_UP -> lastDist = 0f
            android.view.MotionEvent.ACTION_UP -> {
                val moved = kotlin.math.abs(e.x - downX) + kotlin.math.abs(e.y - downY)
                val now = android.os.SystemClock.uptimeMillis()
                // 双击复位：两次抬起间隔 300ms 内、且基本没拖动
                if (moved < 20 && now - lastUpAt < 300) {
                    renderer.reset()
                    requestRender()
                    lastUpAt = 0
                } else {
                    lastUpAt = now
                }
            }
        }
        return true
    }

    override fun onDetachedFromWindow() {
        try { queueEvent { renderer.release() } } catch (_: Throwable) {}
        super.onDetachedFromWindow()
    }
}

private class ModelRenderer(private val mesh: Mesh3D.Mesh) : GLSurfaceView.Renderer {
    private var program = 0
    private var aPos = 0
    private var aNrm = 0
    private var uMvp = 0
    private var uModel = 0
    private var posBuf: FloatBuffer? = null
    private var nrmBuf: FloatBuffer? = null
    private var idxBuf: IntBuffer? = null

    private val proj = FloatArray(16)
    private val view = FloatArray(16)
    private val model = FloatArray(16)
    private val mvp = FloatArray(16)
    private val tmp = FloatArray(16)

    private var rotX = -25f
    private var rotY = 30f
    private var scale = 1f
    private var zoomK = 1f
    private var center = FloatArray(3)
    private var radius = 1f

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0.06f, 0.07f, 0.09f, 1f)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        program = build()
        aPos = GLES20.glGetAttribLocation(program, "aPos")
        aNrm = GLES20.glGetAttribLocation(program, "aNrm")
        uMvp = GLES20.glGetUniformLocation(program, "uMvp")
        uModel = GLES20.glGetUniformLocation(program, "uModel")

        val p = mesh.positions
        // 居中 + 归一化尺寸
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var minZ = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
        var i = 0
        while (i + 2 < p.size) {
            minX = minOf(minX, p[i]); maxX = maxOf(maxX, p[i])
            minY = minOf(minY, p[i + 1]); maxY = maxOf(maxY, p[i + 1])
            minZ = minOf(minZ, p[i + 2]); maxZ = maxOf(maxZ, p[i + 2])
            i += 3
        }
        center = floatArrayOf((minX + maxX) / 2f, (minY + maxY) / 2f, (minZ + maxZ) / 2f)
        val ext = maxOf(maxX - minX, maxY - minY, maxZ - minZ)
        radius = if (ext > 0f) ext / 2f else 1f
        scale = 1f / radius

        val norm = FloatArray(p.size)
        i = 0
        while (i < p.size) {
            norm[i] = (p[i] - center[0]) * scale
            norm[i + 1] = (p[i + 1] - center[1]) * scale
            norm[i + 2] = (p[i + 2] - center[2]) * scale
            i += 3
        }
        posBuf = ByteBuffer.allocateDirect(norm.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(norm); position(0)
        }
        nrmBuf = ByteBuffer.allocateDirect(mesh.normals.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(mesh.normals); position(0)
        }
        idxBuf = ByteBuffer.allocateDirect(mesh.indices.size * 4).order(ByteOrder.nativeOrder()).asIntBuffer().apply {
            put(mesh.indices); position(0)
        }
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        val ratio = width.toFloat() / height.coerceAtLeast(1)
        Matrix.perspectiveM(proj, 0, 45f, ratio, 0.1f, 100f)
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        Matrix.setLookAtM(view, 0, 0f, 0f, 3.2f / zoomK, 0f, 0f, 0f, 0f, 1f, 0f)
        Matrix.setIdentityM(model, 0)
        Matrix.rotateM(model, 0, rotX, 1f, 0f, 0f)
        Matrix.rotateM(model, 0, rotY, 0f, 1f, 0f)
        Matrix.multiplyMM(tmp, 0, view, 0, model, 0)
        Matrix.multiplyMM(mvp, 0, proj, 0, tmp, 0)

        GLES20.glUseProgram(program)
        GLES20.glUniformMatrix4fv(uMvp, 1, false, mvp, 0)
        GLES20.glUniformMatrix4fv(uModel, 1, false, model, 0)

        posBuf?.position(0)
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 0, posBuf)
        nrmBuf?.position(0)
        GLES20.glEnableVertexAttribArray(aNrm)
        GLES20.glVertexAttribPointer(aNrm, 3, GLES20.GL_FLOAT, false, 0, nrmBuf)
        idxBuf?.position(0)
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, mesh.indices.size, GLES20.GL_UNSIGNED_INT, idxBuf)
        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aNrm)
    }

    fun rotate(dx: Float, dy: Float) {
        rotY += dx
        rotX += dy
        rotX = rotX.coerceIn(-89f, 89f)
    }

    fun zoom(k: Float) {
        zoomK = (zoomK * k).coerceIn(0.3f, 8f)
    }

    fun reset() {
        rotX = -25f; rotY = 30f; zoomK = 1f
    }

    fun release() {
        if (program != 0) {
            try { GLES20.glDeleteProgram(program) } catch (_: Throwable) {}
            program = 0
        }
    }

    private fun build(): Int {
        val vs = """
            uniform mat4 uMvp;
            uniform mat4 uModel;
            attribute vec3 aPos;
            attribute vec3 aNrm;
            varying vec3 vN;
            void main() {
                vN = mat3(uModel) * aNrm;
                gl_Position = uMvp * vec4(aPos, 1.0);
            }
        """.trimIndent()
        val fs = """
            precision mediump float;
            varying vec3 vN;
            void main() {
                vec3 n = normalize(vN);
                vec3 l1 = normalize(vec3(0.6, 0.8, 1.0));
                vec3 l2 = normalize(vec3(-0.7, -0.3, 0.5));
                float d = max(dot(n, l1), 0.0) * 0.85 + max(dot(n, l2), 0.0) * 0.35 + 0.18;
                vec3 base = vec3(0.62, 0.74, 0.92);
                gl_FragColor = vec4(base * d, 1.0);
            }
        """.trimIndent()
        val v = compile(GLES20.GL_VERTEX_SHADER, vs)
        val f = compile(GLES20.GL_FRAGMENT_SHADER, fs)
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, v)
        GLES20.glAttachShader(p, f)
        GLES20.glLinkProgram(p)
        return p
    }

    private fun compile(type: Int, src: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src)
        GLES20.glCompileShader(s)
        return s
    }
}
