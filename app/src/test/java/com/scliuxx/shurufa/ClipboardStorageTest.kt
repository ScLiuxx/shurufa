package com.scliuxx.shurufa

import android.content.Context
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import javax.crypto.spec.SecretKeySpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], manifest = Config.NONE)
class ClipboardStorageTest {
    @Test fun migratesLegacyHistoryEncryptsAndExpiresIt() {
        val context: Context = RuntimeEnvironment.getApplication()
        val store = context.getSharedPreferences("clipboard_history", Context.MODE_PRIVATE)
        store.edit().putString("entries", "[\"旧条目\"]").commit()
        var now = 1_000_000L
        val key = SecretKeySpec(ByteArray(32), "AES")
        val history = ClipboardHistory(context, { key }, { now })
        assertEquals(listOf("旧条目"), history.open(true).history)
        assertFalse(store.contains("entries"))
        assertFalse(store.getString("encrypted", "")!!.contains("旧条目"))
        history.remember("新条目")
        assertEquals(listOf("新条目", "旧条目"), history.open(true).history)
        now += 86_400_000
        assertTrue(history.open(true).history.isEmpty())
        assertFalse(store.contains("encrypted"))
    }

    @Test fun removingOneEntryPreservesTheOtherAndCorruptionIsContained() {
        val context: Context = RuntimeEnvironment.getApplication()
        val key = SecretKeySpec(ByteArray(32), "AES")
        val history = ClipboardHistory(context, { key })
        history.remember("甲")
        history.remember("乙")
        assertEquals(listOf("乙"), history.remove("甲"))
        val store = context.getSharedPreferences("clipboard_history", Context.MODE_PRIVATE)
        store.edit().putString("encrypted", "corrupt").commit()
        val panel = history.open(true)
        assertTrue(panel.history.isEmpty())
        assertFalse(panel.canRemember)
        history.clear()
        assertTrue(history.open(true).canRemember)
    }
}
