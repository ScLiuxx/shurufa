package com.scliuxx.shurufa

import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.KeyCharacterMap
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import java.util.function.Consumer
import kotlin.math.roundToInt

internal enum class KeyboardMode { PINYIN, LATIN, NUMERIC, SYMBOLS }
internal enum class Shift { LOWER, UPPER, LOCKED }

internal data class KeyboardState(
    val mode: KeyboardMode,
    val shift: Shift,
    val privateField: Boolean,
    val allowsChinese: Boolean,
    val pinyin: String,
    val candidates: List<String>,
    val expanded: Boolean,
    val engineError: Boolean,
    val engineStarting: Boolean,
    val action: String,
    val chineseSymbols: Boolean,
    val moreSymbols: Boolean,
    val dark: Boolean,
    val height: Float,
    val material: KeyboardMaterial,
    val candidatesPending: Boolean = false,
    val clipboardAllowed: Boolean,
    val clipboard: ClipboardPanel? = null,
    val decimal: Boolean = false,
    val signed: Boolean = false,
    val phone: Boolean = false,
)

class OfflineIme : InputMethodService() {
    companion object {
        internal const val TRIAL_PRIVATE_OPTION = "com.scliuxx.shurufa.noLearning"
    }
    private lateinit var settings: Preferences
    private lateinit var engine: PinyinEngine
    private lateinit var windowManager: WindowManager
    private val clipboardHistory by lazy { ClipboardHistory(applicationContext) }
    private var previousEditor: EditorInfo? = null
    private var clipboard: ClipboardPanel? = null
    private var blurAvailable = false
    private var blurRadius = 0
    private var inputViewActive = false
    private val main = Handler(Looper.getMainLooper())
    private val idleWarmUp = Runnable {
        if (inputViewActive && mode == KeyboardMode.PINYIN && pinyin.isEmpty() && !engineError) warmUp()
    }
    private val blurListener = Consumer<Boolean> { enabled ->
        blurAvailable = enabled
        render()
    }
    private var keyboard: KeyboardView? = null
    private var policy = EditorPolicy.from(0, 0)
    private var mode = KeyboardMode.PINYIN
    private var preferredMode = KeyboardMode.PINYIN
    private var fromSymbols = KeyboardMode.PINYIN
    private var moreSymbols = false
    private var shift = Shift.LOWER
    private var returnToPinyinAfterShift = false
    private var shiftTime = 0L
    private var pinyin = ""
    private var candidates = emptyList<PinyinCandidate>()
    private var candidateLabels = emptyList<String>()
    private var expanded = false
    private var compositionRevision = 0
    private var resultsRevision = -1
    private var pendingFirst = false
    private var deferredInput = ArrayDeque<() -> Unit>()
    private var selectionStart = -1
    private var selectionEnd = -1
    private val ownSelectionChanges = ArrayDeque<Int>()
    private var engineStarting = false
    private var engineReady = false
    private var engineError = false
    private var active = false
    private var settingsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if ((key == Preferences.LEARNING || key == Preferences.LEARNING_REVISION) && pinyin.isNotEmpty() && active) requestCandidates() else render()
    }

    override fun onCreate() {
        setTheme(R.style.Theme_Shurufa_IME)
        super.onCreate()
        settings = Preferences(applicationContext)
        engine = PinyinEngine.get(this)
        windowManager = getSystemService(WindowManager::class.java)
        val density = resources.displayMetrics.density
        window?.window?.setBackgroundDrawable(GradientDrawable().apply {
            // Android's cross-window blur reads a single rounded-rectangle radius.
            cornerRadius = WINDOW_TRAY_RADIUS_DP * density
            setColor(Color.TRANSPARENT)
        })
        blurAvailable = windowManager.isCrossWindowBlurEnabled
        windowManager.addCrossWindowBlurEnabledListener(mainExecutor, blurListener)
        settings.store.registerOnSharedPreferenceChangeListener(settingsListener)
    }

    override fun onCreateInputView(): View =
        KeyboardView(
            this, ::press, ::select, ::toggleCandidates, ::retryEngine, ::showImePicker,
            openSettings = {
                startActivity(Intent(this, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            },
            clipboardAction = ::handleClipboard,
        ).also {
            keyboard = it
            if (inputViewActive) render()
        }

    override fun onStartInput(info: EditorInfo?, restarting: Boolean) {
        super.onStartInput(info, restarting)
        val prior = previousEditor
        val keepComposition = restarting && prior != null && info != null &&
            prior.packageName == info.packageName && prior.fieldId == info.fieldId &&
            prior.inputType == info.inputType && prior.imeOptions == info.imeOptions &&
            prior.privateImeOptions == info.privateImeOptions &&
            info.initialSelStart == selectionStart && info.initialSelEnd == selectionEnd
        previousEditor = info?.let { EditorInfo().apply {
            packageName = it.packageName
            fieldId = it.fieldId
            inputType = it.inputType
            imeOptions = it.imeOptions
            privateImeOptions = it.privateImeOptions
        } }
        active = true
        selectionStart = info?.initialSelStart ?: -1
        selectionEnd = info?.initialSelEnd ?: -1
        ownSelectionChanges.clear()
        clipboard = null
        if (!keepComposition) clearComposition()
        policy = EditorPolicy.from(
            info?.inputType ?: 0,
            (info?.imeOptions ?: 0) or if (info?.packageName == packageName &&
                info.privateImeOptions == TRIAL_PRIVATE_OPTION) EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING else 0,
            info?.actionId ?: 0, info?.actionLabel?.toString(),
        )
        if (keepComposition) return
        mode = when {
            policy.numeric -> KeyboardMode.NUMERIC
            policy.chinese -> preferredMode
            else -> KeyboardMode.LATIN
        }
        shift = Shift.LOWER
        returnToPinyinAfterShift = false
        moreSymbols = false
        shiftTime = 0
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        inputViewActive = true
        active = true
        render()
        main.removeCallbacks(idleWarmUp)
        // A keypress can request candidates immediately. Only idle prewarming waits for the transition.
        if (mode == KeyboardMode.PINYIN && !engineReady && !engineStarting && !engineError) {
            main.postDelayed(idleWarmUp, 250)
        }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        stopInputView()
        super.onFinishInputView(finishingInput)
    }

    override fun onFinishInput() {
        if (active || inputViewActive) stopInputView()
        super.onFinishInput()
    }

    private fun stopInputView() {
        keyboard?.finishGesture()
        inputViewActive = false
        active = false
        main.removeCallbacks(idleWarmUp)
        clipboard = null
        clearComposition()
        // Keep the last frame and its blur intact while Android animates the window out.
    }

    override fun onUpdateSelection(oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int,
        candidatesStart: Int, candidatesEnd: Int) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        if (newSelStart == newSelEnd && newSelStart in ownSelectionChanges) {
            while (ownSelectionChanges.removeFirst() != newSelStart) Unit
            if (ownSelectionChanges.isEmpty()) {
                selectionStart = newSelStart
                selectionEnd = newSelEnd
            }
        } else if (oldSelStart != newSelStart || oldSelEnd != newSelEnd) {
            selectionStart = newSelStart
            selectionEnd = newSelEnd
            ownSelectionChanges.clear()
            if (pinyin.isNotEmpty() && oldSelStart >= 0) {
                clearComposition()
                render()
            }
        }
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        render()
    }

    override fun onDestroy() {
        active = false
        inputViewActive = false
        main.removeCallbacks(idleWarmUp)
        windowManager.removeCrossWindowBlurEnabledListener(blurListener)
        applyWindowBlur(KeyboardMaterial.SOLID)
        settings.store.unregisterOnSharedPreferenceChangeListener(settingsListener)
        super.onDestroy()
    }

    private fun render() {
        if (!inputViewActive) return
        val view = keyboard ?: return
        val dark = settings.theme.isDark(resources.configuration)
        val material = KeyboardMaterial.choose(settings.glassKeyboard, policy.privateField, blurAvailable)
        applyWindowBlur(material)
        val showEngineStarting = (pinyin.isNotEmpty() || engineError) &&
            (engineStarting || !engineReady && !engineError)
        view.update(KeyboardState(mode, shift, policy.privateField, policy.chinese, pinyin, candidateLabels,
            expanded, engineError, showEngineStarting, if (pinyin.isNotEmpty()) "确定" else actionLabel(), fromSymbols == KeyboardMode.PINYIN,
            moreSymbols, dark, settings.height(dark), material,
            candidatesPending = pinyin.isNotEmpty() && resultsRevision != compositionRevision,
            clipboardAllowed = policy.clipboardAllowed,
            clipboard = clipboard, decimal = policy.decimal, signed = policy.signed, phone = policy.phone))
    }

    private fun applyWindowBlur(material: KeyboardMaterial) {
        val wanted = if (material == KeyboardMaterial.WINDOW_BLUR) {
            (resources.displayMetrics.density * 20f).roundToInt().coerceIn(44, 84)
        } else {
            0
        }
        if (wanted == blurRadius) return
        window?.window?.setBackgroundBlurRadius(wanted)
        blurRadius = wanted
    }

    private fun actionLabel(): String = policy.actionLabel ?: when {
        policy.action == EditorInfo.IME_ACTION_SEARCH -> "搜索"
        policy.action == EditorInfo.IME_ACTION_SEND -> "发送"
        policy.action == EditorInfo.IME_ACTION_DONE -> "完成"
        policy.action == EditorInfo.IME_ACTION_GO -> "前往"
        policy.action == EditorInfo.IME_ACTION_NEXT -> "下一项"
        policy.action == EditorInfo.IME_ACTION_PREVIOUS -> "上一项"
        else -> "↵"
    }

    private fun press(key: String) {
        if (!active) return
        if (pendingFirst) {
            deferInput { press(key) }
            if (pendingFirst && resultsRevision == compositionRevision) {
                receiveCandidates(compositionRevision, if (engineError) null else candidates)
            }
            return
        }
        when (key) {
            "lang" -> {
                clearComposition()
                mode = if (mode == KeyboardMode.PINYIN) KeyboardMode.LATIN else KeyboardMode.PINYIN
                preferredMode = mode
                shift = Shift.LOWER
                returnToPinyinAfterShift = false
                if (mode == KeyboardMode.PINYIN) warmUp()
            }
            "symbols" -> {
                clearComposition()
                if (mode == KeyboardMode.SYMBOLS) {
                    mode = fromSymbols
                } else {
                    fromSymbols = mode
                    moreSymbols = false
                    mode = KeyboardMode.SYMBOLS
                }
            }
            "more-symbols" -> moreSymbols = !moreSymbols
            "shift" -> switchShift()
            "delete" -> delete()
            "space" -> if (pinyin.isNotEmpty()) commitFirst() else commit(" ")
            "enter" -> if (pinyin.isNotEmpty()) commitFirst() else enter()
            "pinyin-apostrophe" -> when {
                pinyin.isEmpty() -> commit("'")
                pinyin.length < 64 && pinyin.last() != '\'' -> {
                    pinyin += "'"
                    requestCandidates()
                }
            }
            else -> {
                if (mode == KeyboardMode.PINYIN && key.length == 1 && key[0] in 'a'..'z') {
                    if (engineError) {
                        if (pinyin.isEmpty() || commitFirst()) commit(key)
                    } else if (pinyin.length < 64) {
                        pinyin += key
                        requestCandidates()
                    }
                } else {
                    val output = if (mode == KeyboardMode.LATIN && shift != Shift.LOWER) key.uppercase() else key
                    if (pinyin.isNotEmpty()) {
                        if (commitFirst()) press(key)
                    } else {
                        commit(output)
                        if (shift == Shift.UPPER) resetShift()
                    }
                }
            }
        }
        render()
    }

    private fun switchShift() {
        if (mode == KeyboardMode.PINYIN) {
            clearComposition()
            mode = KeyboardMode.LATIN
            shift = Shift.UPPER
            returnToPinyinAfterShift = true
            shiftTime = SystemClock.uptimeMillis()
            return
        }
        val now = SystemClock.uptimeMillis()
        shift = when (shift) {
            Shift.LOWER -> Shift.UPPER
            Shift.UPPER -> if (now - shiftTime < 380) Shift.LOCKED else Shift.LOWER
            Shift.LOCKED -> Shift.LOWER
        }
        shiftTime = now
        if (shift == Shift.LOWER) resetShift()
    }

    private fun resetShift() {
        shift = Shift.LOWER
        if (returnToPinyinAfterShift) {
            returnToPinyinAfterShift = false
            mode = KeyboardMode.PINYIN
        }
    }

    private fun delete() {
        if (pinyin.isNotEmpty()) {
            pinyin = pinyin.dropLast(1)
            if (pinyin.isEmpty()) clearComposition() else requestCandidates()
            return
        }
        val connection = currentInputConnection ?: return
        // Let the editor implement its own backspace semantics, including password fields and selections.
        val time = SystemClock.uptimeMillis()
        connection.sendKeyEvent(KeyEvent(time, time, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL, 0))
        connection.sendKeyEvent(KeyEvent(time, time, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL, 0))
    }

    private fun enter() {
        val connection = currentInputConnection ?: return
        when {
            policy.customAction || policy.action in EditorInfo.IME_ACTION_GO..EditorInfo.IME_ACTION_PREVIOUS ->
                connection.performEditorAction(policy.action)
            (currentInputEditorInfo?.inputType ?: 0) and android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0 ->
                connection.commitText("\n", 1)
            else -> sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
        }
    }

    private fun requestCandidates() {
        val revision = ++compositionRevision
        val raw = pinyin
        resultsRevision = -1
        engine.lookup(raw, policy.learningAllowed) { result -> receiveCandidates(revision, result) }
    }

    private fun receiveCandidates(revision: Int, result: List<PinyinCandidate>?) {
        if (!active || revision != compositionRevision) return
        resultsRevision = revision
        candidates = result.orEmpty()
        candidateLabels = candidates.map { it.text }
        if (candidates.isEmpty()) expanded = false
        engineError = result == null
        engineReady = result != null
        engineStarting = false
        if (pendingFirst) {
            val queued = deferredInput
            deferredInput = ArrayDeque()
            pendingFirst = false
            if (commitFirst()) {
                while (queued.isNotEmpty()) queued.removeFirst().invoke()
            } else {
                deferredInput = queued
                pendingFirst = true
            }
        }
        render()
    }

    private fun commitFirst(): Boolean {
        if (resultsRevision != compositionRevision) {
            pendingFirst = true
            return true
        }
        val first = candidates.firstOrNull()
        if (first != null) return commitCandidate(first)
        if (pinyin.isNotEmpty() && !commit(pinyin)) return false
        clearComposition()
        return true
    }

    private fun select(word: String) {
        if (!active || resultsRevision != compositionRevision) return
        val candidate = candidates.firstOrNull { it.text == word } ?: return
        if (commitCandidate(candidate)) render()
    }

    private fun commitCandidate(candidate: PinyinCandidate): Boolean {
        val raw = pinyin
        val remaining = raw.drop(candidate.span).trimStart('\'')
        if (!commit(candidate.text)) return false
        clearComposition()
        if (policy.learningAllowed && settings.learning) {
            engine.recordSelection(candidate.reading(raw), candidate.text)
        }
        if (remaining.isNotEmpty()) {
            pinyin = remaining
            requestCandidates()
        }
        return true
    }

    private fun commit(text: String): Boolean {
        val connection = currentInputConnection ?: return false
        val committed = if (policy.rawInput) {
            val events = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD).getEvents(text.toCharArray())
            if (events == null) {
                connection.sendKeyEvent(KeyEvent(SystemClock.uptimeMillis(), text, KeyCharacterMap.VIRTUAL_KEYBOARD, 0))
            } else {
                var accepted = true
                for (event in events) accepted = connection.sendKeyEvent(event) && accepted
                accepted
            }
        } else connection.commitText(text, 1)
        if (!committed) return false
        if (selectionStart >= 0 && selectionEnd >= 0) {
            val cursor = minOf(selectionStart, selectionEnd) + text.length
            selectionStart = cursor
            selectionEnd = cursor
            if (ownSelectionChanges.size == 16) ownSelectionChanges.removeFirst()
            ownSelectionChanges.addLast(cursor)
        }
        return true
    }

    private fun clearComposition() {
        compositionRevision++
        engine.cancelLookup()
        pinyin = ""
        candidates = emptyList()
        candidateLabels = emptyList()
        resultsRevision = -1
        expanded = false
        pendingFirst = false
        deferredInput.clear()
    }

    private fun deferInput(action: () -> Unit) {
        if (deferredInput.size >= 64) {
            engine.cancelLookup()
            receiveCandidates(compositionRevision, null)
            if (pendingFirst) {
                android.widget.Toast.makeText(this, "当前输入框暂不能接收文字，请重试", android.widget.Toast.LENGTH_SHORT).show()
                return
            }
        }
        if (pendingFirst) deferredInput.addLast(action) else action()
    }

    private fun toggleCandidates() {
        expanded = !expanded && candidates.isNotEmpty() && resultsRevision == compositionRevision
        render()
    }

    private fun handleClipboard(action: ClipboardAction) {
        if (!active || !inputViewActive || !policy.clipboardAllowed) return
        val panel = clipboard
        when (action) {
            ClipboardAction.Toggle -> clipboard = if (panel == null) {
                clipboardHistory.open(policy.clipboardHistoryAllowed)
            } else null
            ClipboardAction.SaveCurrent -> {
                if (!policy.clipboardHistoryAllowed) return
                val text = panel?.current ?: return
                clipboard = panel.copy(history = clipboardHistory.remember(text))
            }
            ClipboardAction.Clear -> {
                if (panel == null) return
                clipboardHistory.clear()
                clipboard = panel.copy(history = emptyList())
            }
            is ClipboardAction.Remove -> {
                if (panel == null) return
                clipboard = panel.copy(history = clipboardHistory.remove(action.text))
            }
            is ClipboardAction.Paste -> {
                if (panel == null || action.text != panel.current && action.text !in panel.history) return
                if (pendingFirst) {
                    deferInput { handleClipboard(action) }
                    return
                }
                if (pinyin.isNotEmpty()) {
                    if (commitFirst()) handleClipboard(action)
                    return
                }
                if (!commit(action.text)) return
                if (policy.clipboardHistoryAllowed) clipboardHistory.remember(action.text)
                clipboard = null
            }
        }
        render()
    }

    private fun retryEngine() {
        if (!engine.retry()) {
            android.widget.Toast.makeText(this, "词库仍在处理，可继续输入字母", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        engineError = false
        if (pinyin.isEmpty()) warmUp() else requestCandidates()
    }

    private fun warmUp() {
        if (engineReady || engineStarting) return
        engineStarting = true
        engine.warmUp { available ->
            engineStarting = false
            engineReady = available
            engineError = !available
            render()
        }
        render()
    }

    private fun showImePicker() {
        getSystemService(InputMethodManager::class.java).showInputMethodPicker()
    }
}
