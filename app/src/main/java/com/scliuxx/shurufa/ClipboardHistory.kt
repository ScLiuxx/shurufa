package com.scliuxx.shurufa

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import org.json.JSONArray

internal data class ClipboardPanel(
    val current: String?,
    val history: List<String>,
    val message: String?,
    val canRemember: Boolean,
)

internal sealed interface ClipboardAction {
    data object Toggle : ClipboardAction
    data object SaveCurrent : ClipboardAction
    data object Clear : ClipboardAction
    data class Paste(val text: String) : ClipboardAction
}

internal class ClipboardHistory(private val context: Context) {
    private val store = context.getSharedPreferences("clipboard_history", Context.MODE_PRIVATE)
    private val entries: List<String>
        get() = runCatching {
            val data = JSONArray(store.getString("entries", "[]"))
            List(minOf(data.length(), LIMIT)) { data.getString(it) }
        }.getOrDefault(emptyList())

    fun open(canRemember: Boolean): ClipboardPanel {
        val history = entries
        val clip = runCatching { context.getSystemService(ClipboardManager::class.java).primaryClip }.getOrNull()
        if (clip?.description?.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true) {
            return ClipboardPanel(null, history, "当前剪贴板已标记为敏感", canRemember)
        }
        val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text
        return when {
            text.isNullOrEmpty() -> ClipboardPanel(null, history, "当前剪贴板没有文本", canRemember)
            text.length > MAX_LENGTH -> ClipboardPanel(null, history, "当前文本过长，请在应用里粘贴", canRemember)
            else -> ClipboardPanel(text.toString(), history, null, canRemember)
        }
    }

    fun remember(text: String): List<String> {
        val history = entries
        val updated = recent(history, text)
        if (updated != history) store.edit().putString("entries", JSONArray(updated).toString()).apply()
        return updated
    }

    fun clear() {
        store.edit().remove("entries").apply()
    }

    companion object {
        private const val LIMIT = 20
        private const val MAX_LENGTH = 8_192

        internal fun recent(history: List<String>, text: String): List<String> =
            if (text.isEmpty() || text.length > MAX_LENGTH) history
            else (listOf(text) + history.filterNot { it == text }).take(LIMIT)
    }
}
