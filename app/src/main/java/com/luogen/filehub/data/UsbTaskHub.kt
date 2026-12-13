package com.luogen.filehub.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class UsbTaskState(
    val running: Boolean = false,
    val kind: String = "",
    val title: String = "",
    val fileName: String = "",
    val stage: String = "",
    val progress: Long = 0L,
    val total: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val done: Boolean = false,
    val ok: Boolean = false,
    val message: String = "",
    val error: String = ""
) {
    val percent: Int get() = if (total <= 0) 0 else ((progress * 100L) / total).toInt().coerceIn(0, 100)
    val remainingSec: Long get() {
        if (speedBytesPerSec <= 0 || total <= 0) return -1
        return ((total - progress).coerceAtLeast(0) / speedBytesPerSec)
    }
}

object UsbTaskHub {
    private val _state = MutableStateFlow(UsbTaskState())
    val state: StateFlow<UsbTaskState> = _state.asStateFlow()

    fun snapshot(): UsbTaskState = _state.value
    fun update(s: UsbTaskState) { _state.value = s }
    fun reset() { _state.value = UsbTaskState() }

    fun startWrite(
        ctx: Context,
        deviceId: Int,
        uri: Uri,
        name: String,
        size: Long,
        verify: Boolean
    ) {
        val intent = Intent(ctx, UsbTaskService::class.java).apply {
            action = UsbTaskService.ACTION_WRITE
            putExtra(UsbTaskService.EXTRA_DEVICE_ID, deviceId)
            putExtra(UsbTaskService.EXTRA_URI, uri.toString())
            putExtra(UsbTaskService.EXTRA_NAME, name)
            putExtra(UsbTaskService.EXTRA_SIZE, size)
            putExtra(UsbTaskService.EXTRA_VERIFY, verify)
        }
        _state.value = UsbTaskState(
            running = true, kind = "写盘", title = "准备写入 U 盘", fileName = name,
            stage = "准备", total = size, message = "正在准备 USB 原始写入"
        )
        try { ContextCompat.startForegroundService(ctx, intent) } catch (e: Throwable) {
            _state.value = UsbTaskState(
                running = false, done = true, ok = false, kind = "写盘",
                fileName = name, stage = "失败",
                message = "无法启动写盘服务：${e.message ?: "系统限制"}",
                error = "无法启动写盘服务：${e.message ?: "系统限制"}"
            )
        }
    }

    fun startFormat(
        ctx: Context,
        deviceId: Int,
        fs: UsbFs,
        table: UsbPartTable,
        label: String,
        clusterSectors: Int
    ) {
        val display = "${fs.title} · ${table.title} · ${label.ifBlank { "LUOGEN" }}"
        val intent = Intent(ctx, UsbTaskService::class.java).apply {
            action = UsbTaskService.ACTION_FORMAT
            putExtra(UsbTaskService.EXTRA_DEVICE_ID, deviceId)
            putExtra(UsbTaskService.EXTRA_FS, fs.name)
            putExtra(UsbTaskService.EXTRA_TABLE, table.name)
            putExtra(UsbTaskService.EXTRA_LABEL, label)
            putExtra(UsbTaskService.EXTRA_CLUSTER, clusterSectors)
        }
        _state.value = UsbTaskState(
            running = true, kind = "格式化", title = "准备格式化 U 盘",
            fileName = display, stage = "准备",
            message = "正在准备 ${fs.title} 格式化（${table.title} 分区表）"
        )
        try { ContextCompat.startForegroundService(ctx, intent) } catch (e: Throwable) {
            _state.value = UsbTaskState(
                running = false, done = true, ok = false, kind = "格式化",
                fileName = display, stage = "失败",
                message = "无法启动格式化服务：${e.message ?: "系统限制"}",
                error = "无法启动格式化服务：${e.message ?: "系统限制"}"
            )
        }
    }

    fun cancel(ctx: Context) {
        try {
            val intent = Intent(ctx, UsbTaskService::class.java).apply {
                action = UsbTaskService.ACTION_CANCEL
            }
            ctx.startService(intent)
        } catch (_: Throwable) {}
    }
}
