package com.luogen.filehub.data

import android.media.ExifInterface
import java.io.File

/**
 * 图片 EXIF：相机、镜头、光圈、快门、ISO、焦距、拍摄时间、GPS、方向、分辨率。
 * 不是所有图片都有 EXIF（PNG 截图基本没有），读不到就返回空列表，界面照常显示基本信息。
 */
object ExifInfo {

    fun rows(path: String): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        val f = File(path)
        if (!f.exists() || !f.isFile) return out
        val e = try {
            ExifInterface(path)
        } catch (_: Throwable) {
            return out
        }
        fun add(label: String, v: String?) {
            if (!v.isNullOrBlank() && v != "0" && v != "0/1") out.add(label to v)
        }

        try {
            add("相机品牌", e.getAttribute(ExifInterface.TAG_MAKE))
            add("相机型号", e.getAttribute(ExifInterface.TAG_MODEL))
            add("镜头", e.getAttribute("LensModel"))
            add("光圈", e.getAttribute(ExifInterface.TAG_F_NUMBER)?.let { "f/$it" })
            add("快门", e.getAttribute(ExifInterface.TAG_EXPOSURE_TIME)?.let { fmtShutter(it) })
            add("ISO", e.getAttribute("PhotographicSensitivity") ?: e.getAttribute(ExifInterface.TAG_ISO_SPEED_RATINGS))
            add("焦距", e.getAttribute(ExifInterface.TAG_FOCAL_LENGTH)?.let { fmtFocal(it) })
            add("等效焦距", e.getAttribute(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM)?.let { "$it mm" })
            add("曝光补偿", e.getAttribute(ExifInterface.TAG_EXPOSURE_BIAS_VALUE))
            add("测光方式", meterName(e.getAttributeInt(ExifInterface.TAG_METERING_MODE, -1)))
            val flash = e.getAttributeInt(ExifInterface.TAG_FLASH, -1)
            add("闪光灯", if (flash >= 0 && (flash and 1) == 1) "已闪光" else if (flash >= 0) "未闪光" else null)
            add("白平衡", when (e.getAttributeInt(ExifInterface.TAG_WHITE_BALANCE, -1)) {
                0 -> "自动"
                1 -> "手动"
                else -> null
            })
            add("拍摄时间", e.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) ?: e.getAttribute(ExifInterface.TAG_DATETIME))
            add("软件", e.getAttribute(ExifInterface.TAG_SOFTWARE))
            add("方向", orientationName(e.getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)))
            add("色彩空间", when (e.getAttributeInt(ExifInterface.TAG_COLOR_SPACE, -1)) {
                1 -> "sRGB"
                2 -> "Adobe RGB"
                else -> null
            })
            val ll = FloatArray(2)
            if (runCatching { e.getLatLong(ll) }.getOrDefault(false)) {
                out.add("拍摄地点" to String.format("%.6f, %.6f", ll[0], ll[1]))
            } else {
                val latRef = e.getAttribute(ExifInterface.TAG_GPS_LATITUDE)
                if (!latRef.isNullOrBlank()) out.add("GPS 纬度" to latRef)
                val lonRef = e.getAttribute(ExifInterface.TAG_GPS_LONGITUDE)
                if (!lonRef.isNullOrBlank()) out.add("GPS 经度" to lonRef)
                val alt = e.getAttribute(ExifInterface.TAG_GPS_ALTITUDE)
                if (!alt.isNullOrBlank()) out.add("海拔" to alt)
            }
        } catch (_: Throwable) {
        }
        return out
    }

    private fun fmtShutter(v: String): String {
        // EXIF 里是 "1/500" 或 "0.008"
        return if (v.contains("/")) "${v} 秒" else runCatching {
            val d = v.toDouble()
            if (d > 0 && d < 1) "1/${Math.round(1 / d)} 秒" else "$v 秒"
        }.getOrDefault("$v 秒")
    }

    private fun fmtFocal(v: String): String = when {
        v.contains("/") -> {
            val p = v.split("/")
            val a = p.getOrNull(0)?.toDoubleOrNull() ?: 0.0
            val b = p.getOrNull(1)?.toDoubleOrNull() ?: 1.0
            if (b != 0.0) String.format("%.1f mm", a / b) else "$v mm"
        }
        else -> "$v mm"
    }

    private fun orientationName(v: Int): String? = when (v) {
        1 -> "正常"
        3 -> "旋转 180°"
        6 -> "顺时针旋转 90°"
        8 -> "逆时针旋转 90°"
        else -> null
    }

    private fun meterName(v: Int): String? = when (v) {
        0 -> "未知"
        1 -> "平均测光"
        2 -> "中央重点"
        3 -> "点测光"
        4 -> "多点测光"
        5 -> "评价测光"
        6 -> "局部测光"
        else -> null
    }
}
