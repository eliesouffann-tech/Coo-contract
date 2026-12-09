package com.nova.ai.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** App language. Hebrew is primary; English secondary. */
enum class AppLanguage(val tag: String, val speechTag: String) { HEBREW("he", "he-IL"), ENGLISH("en", "en-US") }

/** Process-wide current language for non-UI code (agent replies, notifications, TTS). */
object Lang {
    private val _current = MutableStateFlow(AppLanguage.HEBREW)
    val current: StateFlow<AppLanguage> = _current
    fun set(lang: AppLanguage) { _current.value = lang }
    val isHebrew get() = _current.value == AppLanguage.HEBREW
}

/** Inline bilingual string: tr("שלום", "Hello"). */
fun tr(he: String, en: String): String = if (Lang.isHebrew) he else en

fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val units = listOf("KB", "MB", "GB", "TB")
    var v = bytes.toDouble() / 1024
    var i = 0
    while (v >= 1024 && i < units.lastIndex) { v /= 1024; i++ }
    return String.format(java.util.Locale.US, if (v >= 100) "%.0f %s" else "%.1f %s", v, units[i])
}
