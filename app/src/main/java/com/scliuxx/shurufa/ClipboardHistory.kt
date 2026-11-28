package com.scliuxx.shurufa

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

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
    data class Remove(val text: String) : ClipboardAction
    data class Paste(val text: String) : ClipboardAction
}

internal class ClipboardHistory(
    private val context: Context,
    private val keyProvider: (() -> SecretKey)? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val store = context.getSharedPreferences("clipboard_history", Context.MODE_PRIVATE)
    private data class Entry(val text: String, val savedAt: Long)
    private var storageError = false

    private fun key(): SecretKey {
        keyProvider?.let { return it() }
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keys.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    private fun load(): List<Entry> = runCatching {
        storageError = false
        val now = clock()
        val encoded = store.getString("encrypted", null)
        val legacy = store.getString("entries", null)
        val data = if (encoded != null) {
            val bytes = Base64.decode(encoded, Base64.NO_WRAP)
            require(bytes.size > 28)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            JSONArray(String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8))
        } else JSONArray(legacy ?: "[]")
        val entries = List(minOf(data.length(), LIMIT)) { index ->
            if (encoded != null) data.getJSONObject(index).let { Entry(it.getString("text"), it.getLong("savedAt")) }
            else Entry(data.getString(index), now)
        }
        val valid = entries.filter { isCurrent(it.savedAt, now) && it.text.length in 1..MAX_LENGTH }
        if (legacy != null || valid != entries) {
            if (!save(valid)) store.edit().remove("entries").apply()
        }
        valid
    }.getOrElse {
        storageError = true
        store.edit().remove("entries").apply()
        Log.w("ShurufaClipboard", "History unavailable (${it.javaClass.simpleName})")
        emptyList()
    }

    private fun save(entries: List<Entry>): Boolean = runCatching {
        if (entries.isEmpty()) {
            clear()
        } else {
            val data = JSONArray()
            entries.forEach { data.put(JSONObject().put("text", it.text).put("savedAt", it.savedAt)) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val bytes = cipher.doFinal(data.toString().toByteArray(Charsets.UTF_8))
            store.edit().putString("encrypted", Base64.encodeToString(cipher.iv + bytes, Base64.NO_WRAP))
                .remove("entries").apply()
        }
        true
    }.getOrElse {
        storageError = true
        Log.w("ShurufaClipboard", "History save failed (${it.javaClass.simpleName})")
        false
    }

    fun open(canRemember: Boolean): ClipboardPanel {
        val history = load().map { it.text }
        val mayRemember = canRemember && !storageError
        val clip = runCatching { context.getSystemService(ClipboardManager::class.java).primaryClip }.getOrNull()
        if (clip?.description?.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true) {
            return ClipboardPanel(null, history, "当前剪贴板已标记为敏感", mayRemember)
        }
        val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text
        return when {
            text.isNullOrEmpty() -> ClipboardPanel(null, history, if (storageError) "本机历史暂不可用" else "当前剪贴板没有文本", mayRemember)
            text.length > MAX_LENGTH -> ClipboardPanel(null, history, "当前文本过长，请在应用里粘贴", mayRemember)
            else -> ClipboardPanel(text.toString(), history, if (storageError) "本机历史暂不可用" else null, mayRemember)
        }
    }

    fun remember(text: String): List<String> {
        val entries = load()
        if (storageError || text.length !in 1..MAX_LENGTH) return entries.map { it.text }
        val updated = (listOf(Entry(text, clock())) + entries.filterNot { it.text == text }).take(LIMIT)
        return if (save(updated)) updated.map { it.text } else entries.map { it.text }
    }

    fun remove(text: String): List<String> {
        val entries = load()
        val remaining = entries.filterNot { it.text == text }
        return if (save(remaining)) remaining.map { it.text } else entries.map { it.text }
    }

    fun clear() {
        store.edit().remove("entries").remove("encrypted").apply()
    }

    companion object {
        private const val LIMIT = 20
        private const val MAX_LENGTH = 8_192
        private const val KEY_ALIAS = "shurufa_clipboard_v1"
        internal fun isCurrent(savedAt: Long, now: Long): Boolean = savedAt <= now && now - savedAt < 86_400_000L

        internal fun recent(history: List<String>, text: String): List<String> =
            if (text.isEmpty() || text.length > MAX_LENGTH) history
            else (listOf(text) + history.filterNot { it == text }).take(LIMIT)
    }
}
