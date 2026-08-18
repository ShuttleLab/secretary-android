package org.shuttlelab.secretary.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 轻量 i18n:与服务端后台 i18n.go 同思路 —— t(en, zh) 按当前语言返回其一。
 * 默认英文;设置页可切中文。语言作为 Compose 状态,切换后全界面立即重绘。
 *
 * EN: minimal i18n — same idea as the server console's i18n.go: t(en, zh)
 * returns one side based on the current language. English by default, Chinese
 * switchable in Settings. The language is Compose state, so flipping it
 * recomposes the whole UI immediately.
 */
object Lang {
    const val KEY_LANG = "lang" // "en" | "zh"

    var current: String by mutableStateOf("en")
        private set

    /**
     * 初始化语言:用户设置过就用他的选择,**没设置过就跟随系统语言** —— 与主题的
     * "跟随系统"默认一致。之前无条件默认英文,中文用户装完打开是一整屏英文,而语言
     * 开关又藏在设置里,连引导文案都看不懂。
     * EN: use the user's choice if they made one, otherwise FOLLOW THE SYSTEM
     * LANGUAGE — matching how the theme defaults to "system". It used to
     * unconditionally default to English, so a Chinese user's first screen was
     * entirely in English with the language switch buried in Settings and even the
     * onboarding copy unreadable.
     */
    fun init(ctx: Context) {
        val saved = Prefs.get(ctx, KEY_LANG)
        current = when {
            saved == "zh" || saved == "en" -> saved
            systemIsChinese() -> "zh"
            else -> "en"
        }
    }

    /** 设备语言是否为中文(含简繁及各地区变体)。 */
    private fun systemIsChinese(): Boolean =
        java.util.Locale.getDefault().language.equals("zh", ignoreCase = true)

    fun set(ctx: Context, lang: String) {
        current = if (lang == "zh") "zh" else "en"
        Prefs.put(ctx, KEY_LANG, current)
    }

    /** 按当前语言返回:英文在前,中文在后。 */
    fun t(en: String, zh: String): String = if (current == "zh") zh else en
}
