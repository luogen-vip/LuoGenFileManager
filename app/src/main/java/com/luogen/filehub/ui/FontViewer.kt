package com.luogen.filehub.ui

import android.graphics.Typeface
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.luogen.filehub.data.FontConvert
import com.luogen.filehub.data.TypeDetect
import java.io.File

/**
 * 字体文件预览：直接用系统字体引擎把 TTF / OTF / TTC / OTC 渲染出来，
 * 看得见字形、字号、中英文和数字，不用再丢给别的应用。
 */
@Composable
fun FontViewerScreen(nav: NavStack, path: String) {
    val ctx = LocalContext.current
    val f = remember(path) { File(path) }
    var typeface by remember(path) { mutableStateOf<Typeface?>(null) }
    var failed by remember(path) { mutableStateOf(false) }
    var note by remember(path) { mutableStateOf("") }

    LaunchedEffect(path) {
        var target: File? = if (f.exists() && f.isFile) f else null
        if (target != null && FontConvert.supports(target.name)) {
            val prep = FontConvert.prepare(ctx, target)
            note = prep.note
            target = prep.path?.let { File(it) }
            if (target == null) {
                failed = true
                return@LaunchedEffect
            }
        }
        typeface = try {
            target?.let { Typeface.createFromFile(it) }
        } catch (_: Throwable) {
            null
        }
        failed = typeface == null
    }

    BackHandler { nav.pop() }

    Column(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF12141A))
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { nav.pop() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = Color(0xFFE6E8EE))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    f.name,
                    color = Color(0xFFE6E8EE),
                    fontSize = 15.sp,
                    maxLines = 1
                )
                Text(
                    "${TypeDetect.labelOf(f.name)} · ${sizeText(f.length())}",
                    color = Color(0xFF8C93A8),
                    fontSize = 12.sp
                )
                if (note.isNotBlank()) {
                    Text(note, color = Color(0xFF7FB2FF), fontSize = 11.sp, maxLines = 2)
                }
            }
        }

        if (failed) {
            Column(Modifier.padding(20.dp)) {
                Text("这个字体打不开", color = Color(0xFFFF8A80), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                Text(
                    if (note.isNotBlank()) note
                    else "可能是字体文件不完整或用了私有加密，也可能是 .fon 这类 Windows 点阵字体（Android 字体引擎不认）。\n" +
                        "TTF、OTF、TTC、OTC、WOFF、未压缩 EOT 一般都能直接预览。",
                    color = Color(0xFFB8BECC),
                    fontSize = 13.sp
                )
            }
            return
        }

        val tf = typeface ?: return
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Block(tf, "正文示例", "罗根文件管家 · 字体预览", 20.sp)
            Block(tf, "小字号", "这是一段 14 号字，用来看小字是否清晰、字重是否合适。", 14.sp)
            Block(tf, "大标题", "永和九年 岁在癸丑", 34.sp)
            Block(tf, "中英文混排", "FileHub 2.8 · 文件管理 · 1234567890", 18.sp)
            Block(tf, "完整字符集", "ABCDEFGHIJKLMNOPQRSTUVWXYZ\nabcdefghijklmnopqrstuvwxyz\n0123456789 !@#\$%^&*()[]{}<>/?", 16.sp)
            Block(tf, "汉字样例", "的一是在不了有和人这中大为上个国我以要他时来用们生到作地于出就分对成会可主发年动同工也能下过子说产种面而方后多定行学法所民得经十三之进着等部度家电力里如水化高自二理起小物现实加量都两体制机当使点从业本去把性好应开它合还因由其些然前外天政四日那社义事平形相全表间样与关各重新线内数正心反你明看原又么利比或但质气第向道命此变条只没结解问意建月公无系军很情者最立代想已通并提直题党程展五果料象员革位入常文总次品式活设及管特件长求老头基资边流路级少图山统接知较将组见计别她手角期根论运农指几九区强放决西被干做必战先回则任取据处理世车重件式", 15.sp)
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun Block(tf: Typeface, title: String, sample: String, size: androidx.compose.ui.unit.TextUnit) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF191D26))
            .padding(14.dp)
    ) {
        Text(title, color = Color(0xFF8C93A8), fontSize = 11.sp)
        Spacer(Modifier.height(6.dp))
        Text(
            sample,
            color = Color(0xFFE9ECF3),
            fontSize = size,
            fontFamily = FontFamily(tf),
            lineHeight = (size.value * 1.45f).sp
        )
    }
}

private fun sizeText(n: Long): String = when {
    n >= 1024L * 1024 * 1024 -> String.format("%.2f GB", n / 1024.0 / 1024 / 1024)
    n >= 1024L * 1024 -> String.format("%.1f MB", n / 1024.0 / 1024)
    n >= 1024 -> String.format("%.1f KB", n / 1024.0)
    else -> "$n B"
}
