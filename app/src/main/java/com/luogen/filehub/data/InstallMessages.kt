package com.luogen.filehub.data

/** 把系统安装器的英文失败码翻成用户能直接看懂的中文，避免 Toast 里突然冒出 INSTALL_FAILED_xxx。 */
object InstallMessages {
    fun zh(raw: String?): String {
        val m = raw?.trim().orEmpty()
        if (m.isBlank()) return "系统安装器没有返回具体原因"
        val u = m.uppercase()
        return when {
            u.contains("INSTALL_FAILED_MISSING_SPLIT") ->
                "缺少分包：这个包不能只装基础包，需要把 ABI / 密度 / 语言分包一起装。请选择完整的 APKS / XAPK / APKM"
            u.contains("INSTALL_FAILED_NO_MATCHING_ABIS") ->
                "没有匹配本机 CPU 架构的分包"
            u.contains("INSTALL_FAILED_OLDER_SDK") ->
                "这个应用要求更高的 Android 版本，本机版本太低"
            u.contains("INSTALL_FAILED_NEWER_SDK") ->
                "这个应用只支持较低版本的 Android，本机版本太高"
            u.contains("INSTALL_FAILED_VERSION_DOWNGRADE") ->
                "当前已安装的版本更高，不能降级覆盖"
            u.contains("INSTALL_FAILED_UPDATE_INCOMPATIBLE") ->
                "和已安装版本签名不一致，不能覆盖；需要先卸载旧版"
            u.contains("INSTALL_FAILED_DUPLICATE_PACKAGE") ->
                "系统里已经有同名应用，不能重复安装"
            u.contains("INSTALL_FAILED_INVALID_APK") ->
                "安装包无效或已损坏"
            u.contains("INSTALL_FAILED_INSUFFICIENT_STORAGE") ->
                "存储空间不足"
            u.contains("INSTALL_FAILED_USER_RESTRICTED") ->
                "系统或厂商策略禁止安装这个应用"
            u.contains("INSTALL_FAILED_ABORTED") ->
                "安装被取消"
            else -> "系统安装器拒绝了安装（$m）"
        }
    }
}
