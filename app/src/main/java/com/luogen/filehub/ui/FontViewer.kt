package com.luogen.filehub.ui

import android.graphics.Typeface
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.luogen.filehub.data.FontMeta
import com.luogen.filehub.data.FontPack
import com.luogen.filehub.data.TypeDetect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 字体预览：
 * - 普通字体、字体集合、字体包（HWT/MTZ/ITZ）都走同一页；
 * - 多字体逐张切换，不是只看系统选的第一张；
 * - 名称、版本、版权、厂商、字重、字符覆盖、字形数、可变轴、彩色字体都从 sfnt 表里读；
 * - 输入文字直接用当前字体渲染，可变字体可以拖轴实时变化。
 */
@Composable
fun FontViewerScreen(nav: NavStack, path: String) {
    val ctx = LocalContext.current
    val f = remember(path) { File(path) }
    var pack by remember(path) { mutableStateOf<FontPack.Pack?>(null) }
    var loading by remember(path) { mutableStateOf(true) }
    var selected by remember(path) { mutableStateOf(0) }
    var typeface by remember(path) { mutableStateOf<Typeface?>(null) }
    var testText by remember(path) { mutableStateOf("") }
    var axes by remember(path) { mutableStateOf<Map<String, Float>>(emptyMap()) }
    var showNames by remember(path) { mutableStateOf(false) }

    LaunchedEffect(path) {
        loading = true
        pack = null
        typeface = null
        selected = 0
        pack = withContext(Dispatchers.IO) {
            try { FontPack.prepare(ctx, f) } catch (t: Throwable) {
                FontPack.Pack(f, emptyList(), "读取失败：${t.message ?: t.javaClass.simpleName}", failed = true)
            }
        }
        selected = 0
        val firstMeta = pack?.faces?.getOrNull(0)?.meta
        axes = firstMeta?.axes?.associate { it.tag to it.default }.orEmpty()
        testText = sampleTextFor(firstMeta)
        loading = false
    }

    val face = pack?.faces?.getOrNull(selected)
    LaunchedEffect(face?.file?.absolutePath, axes) {
        val target = face?.file
        if (target == null) { typeface = null; return@LaunchedEffect }
        delay(60)
        typeface = withContext(Dispatchers.IO) { buildTypeface(target, axes) }
    }

    // 切换字体时把轴值恢复到这张字体自己的默认值
    LaunchedEffect(selected, pack) {
        val m = pack?.faces?.getOrNull(selected)?.meta ?: return@LaunchedEffect
        axes = m.axes.associate { it.tag to it.default }
        // 换一张字体时用这张字体自己的样例文字，而不是永远拿“罗根文件管家”当样张
        testText = sampleTextFor(m)
    }

    BackHandler { nav.pop() }

    Column(Modifier.fillMaxSize().background(Color(0xFF12141A))) {
        Row(
            Modifier.fillMaxWidth().padding(start = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { nav.pop() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = Color(0xFFE6E8EE))
            }
            Column(Modifier.weight(1f)) {
                Text(f.name, color = Color(0xFFE6E8EE), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${TypeDetect.labelOf(f.name, "", f)} · ${sizeText(f.length())}" +
                        if (pack?.isPackage == true) " · ${pack?.faces?.size ?: 0} 张字体" else "",
                    color = Color(0xFF8C93A8), fontSize = 12.sp, maxLines = 2
                )
            }
        }

        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(10.dp))
                    Text("正在读取字体表和包内字体…", color = Color(0xFF8C93A8), fontSize = 12.sp)
                }
            }
            pack == null || pack!!.faces.isEmpty() -> {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp)) {
                    Text("这个字体打不开", color = Color(0xFFFF8A80), fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        pack?.note?.ifBlank { "没有读到可用的字体数据。" }
                            ?: "读取失败：文件可能被删除、没有权限，或不是字体。",
                        color = Color(0xFFB8BECC), fontSize = 13.sp, lineHeight = 20.sp
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "支持 TTF、OTF、TTC、OTC、WOFF、WOFF2、EOT，以及华为 HWT、小米 MTZ、vivo ITZ 这类主题/字体包。\n" +
                            "包内的字体如果被加密、改坏，或只有壁纸/图标，就不会假装能预览。",
                        color = Color(0xFF6F7890), fontSize = 11.5.sp, lineHeight = 18.sp
                    )
                }
            }
            else -> {
                val p = pack!!
                val m = face?.meta
                Column(Modifier.fillMaxSize()) {
                    if (p.faces.size > 1) {
                        LazyRow(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(p.faces.indices.toList(), key = { it }) { i ->
                                FilterChip(
                                    selected = i == selected,
                                    onClick = { selected = i },
                                    label = { Text(p.faces[i].displayName, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                )
                            }
                        }
                    }

                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        if (p.note.isNotBlank()) {
                            Text(p.note, color = Color(0xFF7FB2FF), fontSize = 11.sp, lineHeight = 18.sp)
                            Spacer(Modifier.height(6.dp))
                        }
                        face?.note?.takeIf { it.isNotBlank() }?.let {
                            Text(it, color = Color(0xFFFFB74D), fontSize = 11.sp, lineHeight = 18.sp)
                            Spacer(Modifier.height(6.dp))
                        }

                        if (m != null && face != null) {
                            val fm = m
                            val ff = face
                            MetaCard(fm, p, ff)
                        } else {
                            Card(
                                Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(
                                    containerColor = Color(0xFF191D26),
                                    contentColor = Color(0xFFE9ECF3)
                                )
                            ) {
                                Text("字体能读出来，但名称/度量表不完整；下面仍然可以直接预览。", Modifier.padding(12.dp),
                                    color = Color(0xFF8C93A8), fontSize = 12.sp)
                            }
                            Spacer(Modifier.height(8.dp))
                        }

                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = testText,
                            onValueChange = { if (it.length <= 512) testText = it },
                            label = { Text("输入要测试的文字（最多 512 字）") },
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 2,
                            maxLines = 4,
                            textStyle = androidx.compose.ui.text.TextStyle(
                                fontSize = 13.sp,
                                color = Color(0xFFE9ECF3)
                            ),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = Color(0xFFE9ECF3),
                                unfocusedTextColor = Color(0xFFE9ECF3),
                                cursorColor = Color(0xFF7FB2FF),
                                focusedBorderColor = Color(0xFF6E9BFF),
                                unfocusedBorderColor = Color(0xFF3A4054),
                                focusedLabelColor = Color(0xFF8FB4FF),
                                unfocusedLabelColor = Color(0xFF8C93A8),
                                focusedContainerColor = Color(0xFF191D26),
                                unfocusedContainerColor = Color(0xFF191D26)
                            )
                        )
                        Spacer(Modifier.height(8.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { testText = sampleTextFor(face?.meta) }) {
                                    Text("字体样例")
                                }
                                OutlinedButton(onClick = {
                                    testText = "Aa Bb Cc 123 456\nABCDEFGHIJKLMNOPQRSTUVWXYZ\nabcdefghijklmnopqrstuvwxyz\n0123456789 · .,:;!?@#%&*()[]{}<>/\\|-_=+"
                                }) {
                                    Text("拉丁/符号")
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = {
                                    testText = "你好，世界\n中文常用字：的一是不了人我在有他这为之大来以个中上们\n标点：，。！？、；：“”‘’（）《》〈〉【】…—"
                                }) {
                                    Text("中文")
                                }
                                OutlinedButton(onClick = { testText = "" }) { Text("清空") }
                            }
                        }

                        val tf = typeface
                        if (tf != null) {
                            Spacer(Modifier.height(8.dp))
                            PreviewBox(tf, testText.ifBlank { "输入的文字会显示在这里" }, 30f)
                            PreviewBox(tf, testText.ifBlank { "小字号" }, 15f)
                            ColorGlyphCard(m)
                        } else {
                            Spacer(Modifier.height(8.dp))
                            Text("系统字体引擎没有渲染出这张字体。", color = Color(0xFFFFB74D), fontSize = 12.sp)
                        }

                        val axesNow = m?.axes.orEmpty()
                        if (axesNow.isNotEmpty()) {
                            Spacer(Modifier.height(10.dp))
                            Text("可变字体轴", color = Color(0xFF8C93A8), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            axesNow.forEach { a ->
                                val v = axes[a.tag] ?: a.default
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(a.name, color = Color(0xFFE9ECF3), fontSize = 12.sp, modifier = Modifier.weight(1f))
                                    Text(v.toInt().toString(), color = Color(0xFF7FB2FF), fontSize = 12.sp)
                                }
                                Slider(
                                    value = v.coerceIn(a.min, a.max),
                                    onValueChange = { axes = axes + (a.tag to it) },
                                    valueRange = a.min..a.max
                                )
                            }
                        }

                        if (m != null && m.names.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            TextButton(onClick = { showNames = !showNames }) {
                                Text(if (showNames) "收起全部语言名称" else "展开全部语言名称（${m.names.size} 条）")
                            }
                            if (showNames) {
                                Card(
                                    Modifier.fillMaxWidth(),
                                    colors = CardDefaults.cardColors(
                                        containerColor = Color(0xFF191D26),
                                        contentColor = Color(0xFFE9ECF3)
                                    )
                                ) {
                                    Column(Modifier.padding(10.dp)) {
                                        m.names.forEach { n ->
                                            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                                                Text(nameIdLabel(n.id), color = Color(0xFF8C93A8), fontSize = 10.sp,
                                                    modifier = Modifier.width(88.dp))
                                                Text(n.language, color = Color(0xFF6F7890), fontSize = 10.sp,
                                                    modifier = Modifier.width(82.dp))
                                                SelectionContainer(Modifier.weight(1f)) {
                                                    Text(n.value, color = Color(0xFFE9ECF3), fontSize = 11.sp)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(24.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun ColorGlyphCard(m: FontMeta.Data?) {
    if (m == null || m.colorTables.isEmpty()) return
    val tables = m.colorTables.joinToString("、")
    val supported = when {
        m.color -> "是"
        "SVG " in m.colorTables -> "否（Android 内置字体引擎不读取 SVG 彩色字形）"
        "CPAL" in m.colorTables && "COLR" !in m.colorTables -> "否（只有 CPAL 调色板，没有 COLR 彩色字形层）"
        else -> "否（彩色表不完整）"
    }
    Spacer(Modifier.height(6.dp))
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF191D26)).padding(12.dp)
    ) {
        Text("彩色字形检测", color = Color(0xFFE9ECF3), fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Text("检测到的表：$tables", color = Color(0xFFB8BECC), fontSize = 11.sp)
        Text("Android 可渲染：$supported", color = Color(0xFF7FB2FF), fontSize = 11.sp)
        Spacer(Modifier.height(4.dp))
        Text(
            "彩色层只作用于字体自己的字形。系统表情（如 🌈 😀 👍）会由系统 Emoji 字体接管，" +
                "不是这张字体的彩色效果；这里不再拿表情符号冒充彩色测试。",
            color = Color(0xFF8C93A8), fontSize = 11.sp, lineHeight = 17.sp
        )
    }
}

private fun sampleTextFor(m: FontMeta.Data?): String {
    val own = m?.sampleText?.trim().orEmpty()
    if (own.isNotBlank()) return own.take(512)
    val family = m?.typographicFamily?.ifBlank { m.family }?.trim().orEmpty()
    val title = family.ifBlank { "字体样例" }
    return "$title\nAa Bb Cc 123 · 你好，世界"
}

private fun buildTypeface(file: File, axes: Map<String, Float>): Typeface? {
    return try {
        if (axes.isEmpty() || Build.VERSION.SDK_INT < 26) {
            Typeface.createFromFile(file)
        } else {
            val settings = axes.entries.joinToString(",") { (tag, value) -> "'${tag}' ${value}" }
            Typeface.Builder(file).setFontVariationSettings(settings).build()
        }
    } catch (_: Throwable) {
        try { Typeface.createFromFile(file) } catch (_: Throwable) { null }
    }
}

@Composable
private fun MetaCard(m: FontMeta.Data, pack: FontPack.Pack, face: FontPack.Face) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFF191D26)).padding(13.dp)
    ) {
        Text(
            m.typographicFamily.ifBlank { m.family }.ifBlank { face.displayName },
            color = Color(0xFFE9ECF3), fontSize = 18.sp, fontWeight = FontWeight.SemiBold
        )
        Text(
            listOfNotNull(
                m.subfamily.takeIf { it.isNotBlank() },
                m.variable.takeIf { it }?.let { "可变" },
                m.color.takeIf { it }?.let { "彩色" },
                m.format
            ).joinToString(" · "),
            color = Color(0xFF7FB2FF), fontSize = 11.sp
        )
        Spacer(Modifier.height(8.dp))
        InfoRow("完整名称", m.fullName)
        InfoRow("PostScript 名", m.postScript, mono = true)
        InfoRow("字体家族", m.family)
        InfoRow("子家族", m.subfamily)
        InfoRow("排版家族", m.typographicFamily)
        InfoRow("排版子家族", m.typographicSubfamily)
        InfoRow("WWS 家族", m.wwsFamily)
        InfoRow("WWS 子家族", m.wwsSubfamily)
        InfoRow("版本", m.version)
        InfoRow("字重", "${m.weight} · ${m.weightName}")
        InfoRow("字宽", "${m.width} · ${m.widthName}")
        InfoRow("字符覆盖", if (m.chars > 0) "${m.chars} 个 Unicode 码位" else "未读到 cmap")
        InfoRow("字形数", if (m.glyphs > 0) "${m.glyphs} 个" else "未读到 maxp")
        InfoRow("每 em 单位", if (m.unitsPerEm > 0) m.unitsPerEm.toString() else "")
        InfoRow("颜色字体", when {
            m.color -> "是（Android 可渲染：${m.colorTables.joinToString(" + ")}）"
            m.colorTables.isNotEmpty() -> "检测到 ${m.colorTables.joinToString("、")}，但 Android 内置引擎不能直接渲染"
            else -> "否"
        })
        InfoRow("可变字体", if (m.variable) "是" else "否")
        if (m.variable) InfoRow("可变轴", m.axesText)
        InfoRow("字表", m.tables.joinToString("、"))
        InfoRow("版权", m.copyright)
        InfoRow("设计师", m.designer)
        InfoRow("字体厂商 / 铸造厂", m.manufacturer)
        InfoRow("商标", m.trademark)
        InfoRow("描述", m.description)
        InfoRow("供应商 URL", m.vendorUrl)
        InfoRow("设计师 URL", m.designerUrl)
        InfoRow("许可证", m.license)
        InfoRow("许可证 URL", m.licenseUrl)
        InfoRow("唯一标识", m.uniqueId, mono = true)
        InfoRow("样例文字", m.sampleText)
        InfoRow("来源包", pack.source.name)
        InfoRow("内部文件", face.file.name)
        if (m.faceCount > 1) InfoRow("集合序号", "${m.faceIndex + 1} / ${m.faceCount}")
    }
}

@Composable
private fun PreviewBox(tf: Typeface, text: String, size: Float) {
    Box(
        Modifier.fillMaxWidth().padding(top = 6.dp)
            .clip(RoundedCornerShape(12.dp)).background(Color(0xFF191D26)).padding(13.dp)
    ) {
        Text(
            text,
            color = Color(0xFFE9ECF3),
            fontSize = size.sp,
            fontFamily = FontFamily(tf),
            lineHeight = (size * 1.45f).sp
        )
    }
}

@Composable
private fun InfoRow(label: String, value: String, mono: Boolean = false) {
    if (value.isBlank()) return
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.Top) {
        Text(label, color = Color(0xFF8C93A8), fontSize = 11.sp, modifier = Modifier.width(100.dp))
        SelectionContainer(Modifier.weight(1f)) {
            Text(
                value,
                color = Color(0xFFE9ECF3),
                fontSize = 11.5.sp,
                lineHeight = 17.sp,
                fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default
            )
        }
    }
}

private fun nameIdLabel(id: Int): String = when (id) {
    0 -> "版权"
    1 -> "家族"
    2 -> "子家族"
    3 -> "唯一标识"
    4 -> "完整名称"
    5 -> "版本"
    6 -> "PostScript"
    7 -> "商标"
    8 -> "厂商"
    9 -> "设计师"
    10 -> "描述"
    11 -> "供应商 URL"
    12 -> "设计师 URL"
    13 -> "许可证"
    14 -> "许可证 URL"
    16 -> "排版家族"
    17 -> "排版子家族"
    18 -> "兼容完整名"
    19 -> "样例文字"
    21 -> "WWS 家族"
    22 -> "WWS 子家族"
    else -> "名称 $id"
}

private fun sizeText(n: Long): String = when {
    n >= 1024L * 1024 * 1024 -> String.format("%.2f GB", n / 1024.0 / 1024 / 1024)
    n >= 1024L * 1024 -> String.format("%.1f MB", n / 1024.0 / 1024)
    n >= 1024 -> String.format("%.1f KB", n / 1024.0)
    else -> "$n B"
}
