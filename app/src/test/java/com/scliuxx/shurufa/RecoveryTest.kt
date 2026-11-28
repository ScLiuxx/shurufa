package com.scliuxx.shurufa

import android.content.Context
import android.os.Looper
import android.text.InputType
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], manifest = Config.NONE)
class RecoveryTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private fun service(): OfflineIme = OfflineIme().also {
        ReflectionHelpers.callInstanceMethod<Void>(it, "attachBaseContext", ClassParameter.from(Context::class.java, context))
        ReflectionHelpers.setField(it, "settings", Preferences(context))
        ReflectionHelpers.setField(it, "engine", PinyinEngine.get(context))
        ReflectionHelpers.setField(it, "active", true)
        ReflectionHelpers.setField(it, "policy", EditorPolicy.from(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING))
    }
    private fun press(service: OfflineIme, key: String) {
        ReflectionHelpers.callInstanceMethod<Void>(service, "press", ClassParameter.from(String::class.java, key))
    }
    private fun collect(service: OfflineIme): MutableList<String> = mutableListOf<String>().also { output ->
        ReflectionHelpers.setField(service, "mStartedInputConnection", object : BaseInputConnection(View(context), false) {
            override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
                output.add(text.toString())
                return true
            }
        })
    }

    @After fun reset() { ReflectionHelpers.setStaticField(PinyinEngine::class.java, "instance", null) }

    @Test fun timeoutReleasesQueuedPunctuationAndModeSwitch() {
        val engine = PinyinEngine.get(context)
        ReflectionHelpers.setField(engine, "ready", true)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val worker = ReflectionHelpers.getField<ExecutorService>(engine, "worker")
        worker.execute { started.countDown(); release.await(10, TimeUnit.SECONDS) }
        assertTrue(started.await(2, TimeUnit.SECONDS))
        try {
            val service = service()
            val output = collect(service)
            ReflectionHelpers.setField(service, "pinyin", "ni")
            ReflectionHelpers.callInstanceMethod<Void>(service, "requestCandidates")
            press(service, "space")
            press(service, ".")
            press(service, "symbols")
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
            assertEquals(listOf("ni", "."), output)
            assertEquals(KeyboardMode.SYMBOLS, ReflectionHelpers.getField(service, "mode"))
            assertFalse(ReflectionHelpers.getField(service, "pendingFirst"))
            var failedReply = false
            engine.lookup("hao", false) { failedReply = it == null }
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(failedReply)
        } finally { release.countDown() }
    }

    @Test fun fullQueueFlushesRawInputInsteadOfDroppingKeys() {
        val service = service()
        val output = collect(service)
        ReflectionHelpers.setField(service, "pinyin", "ni")
        ReflectionHelpers.setField(service, "pendingFirst", true)
        repeat(80) { press(service, ".") }
        assertEquals("ni" + ".".repeat(80), output.joinToString(""))
    }

    @Test fun fullQueuePreservesLettersDuringEngineFailure() {
        val service = service()
        val output = collect(service)
        ReflectionHelpers.setField(service, "pinyin", "ni")
        ReflectionHelpers.setField(service, "pendingFirst", true)
        repeat(80) { press(service, "a") }
        assertEquals("ni" + "a".repeat(80), output.joinToString(""))
    }

    @Test fun safeRestartPreservesPinyinAndPrivacyChangeClearsIt() {
        val service = service()
        val info = EditorInfo().apply {
            packageName = "sample.editor"
            fieldId = 7
            inputType = InputType.TYPE_CLASS_TEXT
            initialSelStart = 0
            initialSelEnd = 0
        }
        service.onStartInput(info, false)
        ReflectionHelpers.setField(service, "pinyin", "hao")
        service.onStartInput(info, true)
        assertEquals("hao", ReflectionHelpers.getField(service, "pinyin"))
        info.imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        service.onStartInput(info, true)
        assertEquals("", ReflectionHelpers.getField(service, "pinyin"))
    }

    @Test fun rawEditorReceivesKeyEvents() {
        val service = service()
        ReflectionHelpers.setField(service, "policy", EditorPolicy.from(0, 0))
        ReflectionHelpers.setField(service, "mode", KeyboardMode.LATIN)
        var keys = 0
        ReflectionHelpers.setField(service, "mStartedInputConnection", object : BaseInputConnection(View(context), false) {
            override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean = error("Raw field should receive keys")
            override fun sendKeyEvent(event: android.view.KeyEvent): Boolean { keys++; return true }
        })
        press(service, "a")
        assertTrue(keys >= 2)
    }

    @Test fun rejectedPendingCommitRetainsQueuedInputUntilEditorAcceptsIt() {
        val service = service()
        var accepts = false
        val output = mutableListOf<String>()
        ReflectionHelpers.setField(service, "mStartedInputConnection", object : BaseInputConnection(View(context), false) {
            override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
                if (accepts) output.add(text.toString())
                return accepts
            }
        })
        ReflectionHelpers.setField(service, "pinyin", "ni")
        ReflectionHelpers.setField(service, "pendingFirst", true)
        press(service, ".")
        ReflectionHelpers.callInstanceMethod<Void>(service, "receiveCandidates",
            ClassParameter.from(Int::class.javaPrimitiveType!!, 0),
            ClassParameter.from(List::class.java, listOf(PinyinCandidate("你", 2))))
        assertTrue(output.isEmpty())
        accepts = true
        press(service, "!")
        assertEquals(listOf("你", ".", "!"), output)
    }
}
