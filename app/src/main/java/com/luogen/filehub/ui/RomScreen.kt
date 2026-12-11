package com.luogen.filehub.ui

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.luogen.filehub.data.DiscProbe
import com.luogen.filehub.data.EmuLog
import com.luogen.filehub.data.GameRom
import com.luogen.filehub.data.RetroCores
import com.luogen.filehub.data.RetroPlayer
import java.io.File

private val RomBg = Color(0xFF12141A)
private val RomCard = Color(0xFF1C1F27)
private val RomText = Color(0xFFE6E8EE)
private val RomDim = Color(0xFF9AA0AE)
@Composable
fun RomScreen(nav: NavStack, path: String) {
    val ctx = LocalContext.current
    val f = remember(path) { File(path) }
    // 光盘镜像按真实内容定机型：PSP 盘就是 PSP，系统盘不装成游戏机
    val disc = remember(path) { DiscProbe.probe(f) }
    val ext0 = remember(path) { f.name.substringAfterLast('.', "").lowercase() }
    // CHD 读不出光盘结构：不按“PSP 光盘”之类猜，机型留空，避免显示一个错机型
    val chdNoProbe = remember(path) { ext0 == "chd" && !disc.isDisc }
    val sys = remember(path) {
        if (chdNoProbe) null else when (disc.kind) {
            DiscProbe.Kind.PSP -> GameRom.Sys("PSP 游戏光盘（PPSSPP）", "PSP", false)
            DiscProbe.Kind.PS1 -> GameRom.Sys("PS1 游戏光盘（PCSX）", "DISC", true)
            DiscProbe.Kind.PS2 -> GameRom.Sys("PS2 游戏光盘（PCSX2）", "PS2", true)
            DiscProbe.Kind.GC -> GameRom.Sys("GameCube 光盘（Dolphin）", "GC/Wii", false)
            DiscProbe.Kind.WII -> GameRom.Sys("Wii 光盘（Dolphin）", "GC/Wii", false)
            DiscProbe.Kind.DC -> GameRom.Sys("Dreamcast 光盘（flycast）", "DISC", false)
            DiscProbe.Kind.RAW -> GameRom.Sys("裸光盘镜像", "DISC", true)
            DiscProbe.Kind.DATA -> null
            else -> GameRom.sysOfSmart(f)
        }
    }
    val status = remember(path) { if (disc.isDisc) disc.detail else GameRom.inspect(f, sys) }
    val related = remember(path) { GameRom.related(f) }
    // CHD 是压缩光盘镜像，内置内核没有 CHD 解码器：不猜平台、也不给启动按钮，直接说明原因
    val chdBlocked = chdNoProbe
    val core = remember(path) {
        when {
            chdBlocked -> null
            ext0 in setOf("zip", "7z", "fba", "mame") -> RetroCores.coreForZip(f)
            else -> RetroCores.coreForDisc(f) ?: sys?.let { RetroCores.coreForSystem(it.short, ext0) }
        }
    }
    val emus = remember(path) { GameRom.installedEmulators(ctx, sys) }
    var note by remember { mutableStateOf<String?>(null) }
    var coreLogTail by remember { mutableStateOf(readCoreLog(ctx)) }
    var renameTo by remember { mutableStateOf<String?>(null) }

    fun toast(m: String) = Toast.makeText(ctx, m, Toast.LENGTH_LONG).show()

    BackHandler { nav.pop() }

    Column(Modifier.fillMaxSize().background(RomBg)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, top = 10.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(onClick = { nav.pop() }) { Text("返回", color = RomText) }
            Spacer(Modifier.width(10.dp))
            Text(
                when {
                    disc.kind == DiscProbe.Kind.DATA -> "光盘镜像（数据盘）"
                    sys != null -> sys.name
                    else -> "游戏文件"
                },
                color = RomText, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(end = 12.dp)
            )
        }

        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp)
        ) {
            Card2 {
                Text(f.name, color = RomText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text("大小：" + fmt(f.length()), color = RomDim, fontSize = 13.sp)
                if (sys != null) Text("机型：" + sys.name + "（" + sys.short + "）", color = RomText, fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                Text("文件检查：" + status, color = if (status.contains("正常") || status.contains("标准")) Color(0xFF7BD88F) else Color(0xFFF0B96B), fontSize = 13.sp)
                if (chdBlocked) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "CHD 是压缩光盘镜像，内置内核不带 CHD 解码；先在电脑上转成 ISO / CUE（或解出 bin+cue）再放进来玩。",
                        color = Color(0xFFF0B96B), fontSize = 12.sp
                    )
                }
                if (sys?.bios == true) {
                    Spacer(Modifier.height(6.dp))
                    Text(GameRom.biosHint, color = RomDim, fontSize = 12.sp)
                }
            }

            // 上次内核崩了的话，把现场摊出来（信号 + 回溯），方便定位
            var crashLog by remember { mutableStateOf<String?>(null) }
            val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
            DisposableEffect(lifecycleOwner) {
                fun refresh() {
                    val f = File(ctx.filesDir, "crash_last.txt")
                    crashLog = if (f.exists() && f.length() > 0) runCatching { f.readText().take(600) }.getOrNull() else null
                    if (crashLog?.isNotEmpty() == true) android.widget.Toast.makeText(ctx, "上次内核崩了，下面有现场记录", android.widget.Toast.LENGTH_SHORT).show()
                }
                refresh()
                val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
                    if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) refresh()
                }
                lifecycleOwner.lifecycle.addObserver(obs)
                onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
            }
            val cl = crashLog
            if (cl != null) {
                Spacer(Modifier.height(10.dp))
                Card2 {
                    Text("上次运行时内核崩了（下面是现场记录）", color = Color(0xFFF0B96B), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(cl, color = RomDim, fontSize = 10.sp)
                }
            }

            // 内容指纹：包名被改过也能认出官方 setname，启动时自动按标准名喂给内核
            val guess = remember(path) {
                if (ext0 in setOf("zip", "7z", "fba", "mame"))
                    runCatching { com.luogen.filehub.data.ArcadeId.suggest(ctx, f) }.getOrNull()
                else null
            }
            if (guess != null) {
                Spacer(Modifier.height(10.dp))
                Card2 {
                    Text("内核认得出这个包", color = Color(0xFF7BD88F), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "内容对得上官方 setname「$guess.zip」。这版会自动按这个名字启动，不用你自己改名，直接开玩。",
                        color = RomDim, fontSize = 11.sp
                    )
                }
            }

            // 内核说“认得出这个游戏，但缺父包/BIOS”时，直接把要补的包名列出来
            val ct = coreLogTail
            val needParents = remember(ct, f.name) { parseParentSets(ct, f) }
            if (needParents.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Card2 {
                    Text("还缺父 romset / BIOS", color = Color(0xFFF0B96B), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "这个包本身没问题，内核也认了，但它要借这几个包里的文件：" + needParents.joinToString("、") { "$it.zip" },
                        color = RomDim, fontSize = 12.sp
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "把上面这些 zip 放到和 ${f.name} 同一个文件夹里（或者导入到 BIOS / 父包），再点开玩就行了。",
                        color = RomDim, fontSize = 11.sp
                    )
                }
            }

            // 内核自己的输出（FBNeo 会明说它认不出哪个 romset、缺哪个文件）
            if (ct != null) {
                Spacer(Modifier.height(10.dp))
                Card2 {
                    Text("内核原始输出（FBNeo / 内核自己打的字）", color = RomDim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(ct, color = RomDim, fontSize = 10.sp)
                    if (ext0 in setOf("zip", "7z", "fba", "mame") && guess == null && (looksLikeNameError(ct) || hasNonAscii(f.name))) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "FBNeo 只认“英文/数字的标准 setname”：中文名（三国杀.zip）、数字名（3000528.zip）它一律不认。" +
                                "要改成 wof.zip / kovsh.zip / mshvsf.zip 这种名字才能进。",
                            color = Color(0xFFF0B96B), fontSize = 11.sp
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "按标准名重命名…",
                            color = Color(0xFF8AB4F8), fontSize = 12.sp,
                            modifier = Modifier.clickable { renameTo = f.name }
                        )
                    }
                }
            }

            // 上一次的运行日志（加载到哪一步、出没出帧），黑屏时最有用
            var runLog by remember { mutableStateOf(com.luogen.filehub.data.EmuLog.tail(ctx, 10)) }
            val lcOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
            DisposableEffect(lcOwner) {
                val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
                    if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                        runLog = com.luogen.filehub.data.EmuLog.tail(ctx, 16)
                        coreLogTail = readCoreLog(ctx)
                    }
                }
                lcOwner.lifecycle.addObserver(obs)
                onDispose { lcOwner.lifecycle.removeObserver(obs) }
            }
            val lg = runLog
            if (lg != null) {
                Spacer(Modifier.height(10.dp))
                Card2 {
                    Text("上次运行日志", color = RomDim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(lg, color = RomDim, fontSize = 10.sp)
                }
            }

            // 街机：只有“这个游戏上一局真的没出画面”才提示缺父 romset / BIOS，正常能玩的不会被误伤
            val arcadeRun = remember(path) { EmuLog.lastRun(ctx, f.name) }
            if (core?.id == "fbneo" && arcadeRun.failed) {
                val sysDir = remember { File(ctx.filesDir, "system").apply { mkdirs() } }
                val onlyRoms: (File?) -> List<String> = { dir ->
                    dir?.listFiles()?.filter { it.isFile && it.name.substringAfterLast('.', "").lowercase() in setOf("zip", "bin", "rom") }
                        ?.map { it.name }?.sorted() ?: emptyList()
                }
                var list by remember { mutableStateOf<List<String>>(onlyRoms(sysDir)) }
                val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                    if (uri != null) {
                        val name = runCatching {
                            ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
                                val i = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                                if (i >= 0 && c.moveToFirst()) c.getString(i) else null
                            }
                        }.getOrNull() ?: "arcade_bios.zip"
                        val okCopy = runCatching {
                            ctx.contentResolver.openInputStream(uri)?.use { ins ->
                                File(sysDir, name).outputStream().use { os -> ins.copyTo(os) }
                            }
                            true
                        }.getOrDefault(false)
                        list = onlyRoms(sysDir)
                        android.widget.Toast.makeText(
                            ctx, if (okCopy) "已放入 $name" else "导入失败", android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                Spacer(Modifier.height(10.dp))
                Card2 {
                    Text("这个街机游戏上次没进画面", color = Color(0xFFF0B96B), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "FBNeo 画面上出现的 Romset is unknown / missing files 是它在报缺文件：" +
                            "① 这个游戏要的父 romset（如 pgm.zip、neogeo.zip）② BIOS。导进下面就能进游戏。" +
                            "别的游戏能玩，就不用看这一块。",
                        color = RomDim, fontSize = 11.sp
                    )
                    if (list.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text("system 目录里已有：" + list.joinToString("、"), color = RomDim, fontSize = 10.sp)
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "导入父 romset / BIOS（.zip）",
                        color = Color(0xFF8AB4F8), fontSize = 12.sp,
                        modifier = Modifier.clickable { picker.launch(arrayOf("*/*")) }
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // —— 内置内核：直接把 ROM 交给内置 libretro 前端 ——

            // PS1 必须有 BIOS（scph1001.bin）。没放就明说，并给一个"选文件"的入口
            if (core?.id == "ppsspp") {
                Spacer(Modifier.height(10.dp))
                Card2 {
                    Text("PSP 不需要 BIOS", color = RomDim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "PPSSPP 直接读 ISO/CSO，不用放 BIOS。它唯一的要求是 GPU（OpenGL ES）：" +
                            "这台机器要是建不起 GL 上下文，会直接告诉你原因，不会闷着返回。" +
                            "另外 1GB 以上的 ISO 载入要十几秒，别以为卡住了。",
                        color = RomDim, fontSize = 11.sp
                    )
                }
            }

            if (core?.id == "pcsx") {
                val biosFile = remember { File(ctx.filesDir, "system/scph1001.bin") }
                var biosOk by remember { mutableStateOf(biosFile.exists() && biosFile.length() > 0) }
                val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                    if (uri != null) {
                        val okCopy = runCatching {
                            biosFile.parentFile?.mkdirs()
                            ctx.contentResolver.openInputStream(uri)?.use { ins ->
                                biosFile.outputStream().use { os -> ins.copyTo(os) }
                            }
                            true
                        }.getOrDefault(false)
                        biosOk = okCopy && biosFile.exists() && biosFile.length() > 0
                        android.widget.Toast.makeText(
                            ctx,
                            if (biosOk) "BIOS 已导入" else "BIOS 导入失败",
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                Spacer(Modifier.height(10.dp))
                Card2 {
                    if (biosOk) {
                        Text("PS1 BIOS 已就绪", color = RomDim, fontSize = 12.sp)
                    } else {
                        Text("PS1 要先放 BIOS", color = Color(0xFFF0B96B), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(4.dp))
                        Text("没 BIOS 就是黑屏/不进画面。选一个 scph1001.bin（或任意 PS1 BIOS .bin）导进来即可。", color = RomDim, fontSize = 11.sp)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "选择 BIOS 文件",
                            color = Color(0xFF8AB4F8), fontSize = 12.sp,
                            modifier = Modifier.clickable { picker.launch(arrayOf("*/*")) }
                        )
                    }
                }
            }

            if (core != null && RetroPlayer.isArm64) {
                Button(
                    onClick = {
                        ctx.startActivity(
                            android.content.Intent(ctx, EmuActivity::class.java).putExtra("rom", path)
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("内置内核直接玩（" + core.engine + (if (core.gpu) " · GPU" else "") + "）") }
                Spacer(Modifier.height(4.dp))
                Text("不用装任何模拟器：画面、按键、存档都在本应用里。", color = RomDim, fontSize = 11.sp)
            } else if (core != null) {
                Text("这台设备是 32 位，内置内核只提供 arm64 版本。", color = Color(0xFFF0B96B), fontSize = 12.sp)
            } else {
                Text("这个机型还没有内置内核（3DS/WiiU/Switch/Vita 这类仍需外部模拟器）。", color = Color(0xFFF0B96B), fontSize = 12.sp)
            }

            Spacer(Modifier.height(14.dp))

            Text(if (core != null) "在本应用里直接玩" else "这台机型需要外部模拟器", color = RomText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text(
                if (core != null)
                    "这个机型有内置内核（" + core.engine + "），点上面的「内置内核直接玩」就直接进游戏，不用装任何模拟器；" +
                        "存档（SRAM）自动存在本应用里，槽位即时存档也在本应用里。下面的外部模拟器是备用，想用也可以。"
                else
                    "这台机型没有内置内核（3DS / Wii / PS2 / Switch / Vita 这类），只能用本机已装的模拟器打开。",
                color = RomDim, fontSize = 12.sp
            )
            Spacer(Modifier.height(10.dp))

            if (emus.isEmpty()) {
                Text("本机还没装能开这类 ROM 的模拟器。", color = Color(0xFFF0B96B), fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                Button(onClick = {
                    try { ctx.startActivity(GameRom.storeIntent(sys?.store)!!) } catch (t: Throwable) { toast("打不开应用商店") }
                }) { Text("去装一个模拟器（推荐 RetroArch）") }
            } else {
                emus.forEach { (pkg, label) ->
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = {
                        val err = GameRom.launch(ctx, f, pkg)
                        if (err != null) toast(err) else note = "已交给 $label 打开"
                    }, modifier = Modifier.fillMaxWidth()) { Text("用 $label 打开") }
                }
            }

            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = {
                val uri = try {
                    androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", f)
                } catch (t: Throwable) { null }
                if (uri == null) { toast("无法共享这个文件"); return@OutlinedButton }
                val i = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "*/*")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                try { ctx.startActivity(Intent.createChooser(i, "选择应用打开")) } catch (t: Throwable) { toast("没有可用的应用") }
            }, modifier = Modifier.fillMaxWidth()) { Text("用其他应用打开", color = RomText) }

            if (related.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                Text("同目录的相关文件（存档 / 金手指 / 补丁）", color = RomText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                related.forEach { r ->
                    Text("· " + r.name + "    " + fmt(r.length()), color = RomDim, fontSize = 12.sp)
                }
                Spacer(Modifier.height(6.dp))
                Text("这些由模拟器读写：.sav/.srm 是存档，.cht 是金手指，.ips/.bps 是 ROM 补丁。", color = RomDim, fontSize = 11.sp)
            }

            val rn = renameTo
            if (rn != null) {
                var input by remember(rn) { mutableStateOf(guessSetName(ctx, f)) }
                AlertDialog(
                    onDismissRequest = { renameTo = null },
                    title = { Text("改成 FBNeo 认的标准名") },
                    text = {
                        Column {
                            Text("只改文件名，内容不动。改完回来重新点这个游戏。", color = RomDim, fontSize = 12.sp)
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(value = input, onValueChange = { input = it }, singleLine = true)
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            val target = input.trim()
                            if (target.any { it.code > 127 }) {
                                toast("FBNeo 只认英文/数字名，中文名它不认")
                                return@TextButton
                            }
                            val dst = File(f.parentFile, if (target.endsWith(".zip", true)) target else "$target.zip")
                            if (dst.absolutePath == f.absolutePath) {
                                toast("已经是这个标准名了")
                                return@TextButton
                            }
                            // 绝不能先删同名目标：默认目标很可能就是原 ROM 自己，删了就永久丢游戏
                            if (dst.exists()) {
                                val same = runCatching {
                                    android.system.Os.stat(f.absolutePath).let { a ->
                                        android.system.Os.stat(dst.absolutePath).let { b ->
                                            a.st_dev == b.st_dev && a.st_ino == b.st_ino
                                        }
                                    }
                                }.getOrDefault(false)
                                if (!same) {
                                    toast("同名文件已存在：${dst.name}，请换一个名字")
                                    return@TextButton
                                }
                                val tmp = File(f.parentFile, ".rom-rename-" + System.nanoTime())
                                if (!f.renameTo(tmp) || !tmp.renameTo(dst)) {
                                    runCatching { tmp.renameTo(f) }
                                    toast("改名失败（可能被占用）")
                                    return@TextButton
                                }
                            } else if (!f.renameTo(dst)) {
                                toast("改名失败（可能没有写权限）")
                                return@TextButton
                            }
                            renameTo = null
                            toast("已改名为 " + dst.name + "，重新点这个游戏")
                            nav.pop()
                        }) { Text("改") }
                    },
                    dismissButton = { TextButton(onClick = { renameTo = null }) { Text("取消") } }
                )
            }

            Spacer(Modifier.height(14.dp))
            Text("路径：$path", color = RomDim, fontSize = 11.sp)
            Spacer(Modifier.height(28.dp))
        }
    }
}

private fun readCoreLog(ctx: android.content.Context): String? = try {
    val lf = File(ctx.filesDir, "core_last.log")
    if (!lf.exists()) null else lf.readLines().takeLast(8).joinToString("\n").ifEmpty { null }
} catch (_: Throwable) { null }

private fun parseParentSets(log: String?, self: File): List<String> {
    if (log == null) return emptyList()
    val me = self.name.substringBeforeLast('.').lowercase()
    val line = log.lineSequence().firstOrNull { it.contains("Verify the following romsets") } ?: return emptyList()
    val tail = line.substringAfter("romsets").trim().trimStart(':', '：').trim()
    return tail.split(Regex("[ ,]+")).map { it.trim().lowercase() }
        .filter { it.isNotEmpty() && it.matches(Regex("[a-z0-9_]+")) && it != me }
        .distinct()
}

private fun hasNonAscii(n: String): Boolean = n.any { it.code > 127 }

private fun looksLikeNameError(t: String): Boolean {
    val low = t.lowercase()
    return low.contains("romset") || low.contains("not found") || low.contains("unknown") ||
        low.contains("missing") || low.contains("no driver")
}

/** 猜一个候选名：包里第一个文件名里带字母的，取它的前缀当提示（猜不中也能手改） */
private fun guessSetName(ctx: android.content.Context, f: File): String {
    val base = f.name.substringBeforeLast('.', f.name)
    return base
}

@Composable
private fun Card2(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(RomCard).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) { content() }
}

private fun fmt(n: Long): String {
    if (n < 1024) return "$n B"
    val kb = n / 1024.0
    if (kb < 1024) return String.format("%.2f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format("%.2f MB", mb)
    return String.format("%.2f GB", mb / 1024.0)
}
