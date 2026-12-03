package io.github.kkwans.nasfilebrowser.player

data class SubtitleReadProgress(val bytes: Long = 0, val total: Long? = null, val phase: String = "正在读取字幕")
