package io.github.kkwans.nasfilebrowser.ui

import io.github.kkwans.nasfilebrowser.R

internal enum class SettingsCategory(val key: String, val title: String, val icon: Int, val group: String) {
    ACCOUNT("account", "账号与连接", R.drawable.ic_server, "连接"),
    APPEARANCE("appearance", "外观与布局", R.drawable.ic_theme_system, "使用体验"),
    FILES("files", "文件与安全", R.drawable.ic_folder, "使用体验"),
    PLAYBACK("playback", "播放与字幕", R.drawable.ic_video, "使用体验"),
    CACHE("cache", "缓存与存储", R.drawable.ic_storage, "使用体验"),
    ADMIN("admin", "服务器管理", R.drawable.ic_config, "管理与应用"),
    ABOUT("about", "关于栖卷", R.drawable.ic_info, "管理与应用"),
}

/** One permission decision for both the directory and the content, including restored routes. */
internal class SettingsCatalog(
    private val connected: Boolean,
    admin: Boolean,
    execute: Boolean,
    private val dualPane: Boolean,
) {
    private val canManage = connected && (admin || execute)
    val managementInAccount = canManage && (dualPane || !admin)
    val categories = SettingsCategory.entries.filter {
        it != SettingsCategory.ADMIN || (canManage && !managementInAccount)
    }

    fun resolve(key: String?): SettingsCategory? = when (key) {
        // Predictive back is the only standalone motion preference.
        "motion" -> SettingsCategory.APPEARANCE
        "admin" -> if (managementInAccount) SettingsCategory.ACCOUNT else categories.find { it.key == key }
        else -> categories.find { it.key == key }
    }

    fun active(key: String?): SettingsCategory? = resolve(key)
        ?: if (!dualPane) null else if (connected) SettingsCategory.ACCOUNT else SettingsCategory.APPEARANCE
}
