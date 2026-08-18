package org.shuttlelab.secretary.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context

/**
 * 复制一段文本到系统剪贴板。
 *
 * 用平台的 ClipboardManager,而不是 Compose 的 `LocalClipboardManager`(在 Compose UI 1.8 里已
 * 废弃)或它的替代者 `LocalClipboard`(改成了 suspend,每个调用点都得多要一个协程作用域,
 * 而复制这件事本身没有任何异步成分)。三处调用点原先各写一遍,现在收在一起。
 *
 * EN: copy text to the system clipboard. Uses the platform ClipboardManager rather than
 * Compose's LocalClipboardManager (deprecated in Compose UI 1.8) or its replacement
 * LocalClipboard (now suspending, which would make every call site carry a coroutine scope for
 * an operation with nothing asynchronous about it). Three call sites each had their own copy;
 * they share this one.
 */
fun copyToClipboard(ctx: Context, text: String, label: String = "Secretary") {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}
