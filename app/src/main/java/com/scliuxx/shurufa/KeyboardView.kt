package com.scliuxx.shurufa

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.PopupWindow
import android.app.AlertDialog
import android.util.TypedValue.applyDimension
import kotlin.math.roundToInt

internal class KeyboardView(
    context: Context,
    private val keyPressed: (String) -> Unit,
    private val candidatePicked: (String) -> Unit,
    private val candidatesToggled: () -> Unit,
    private val retry: () -> Unit,
    private val pickInputMethod: () -> Unit,
    private val openSettings: () -> Unit,
    private val clipboardAction: (ClipboardAction) -> Unit,
    private val preview: Boolean = false,
) : LinearLayout(context) {
    private val composing = label("", 13f)
    private val settingsButton = label("设置", 12f).apply {
        contentDescription = "打开键盘设置"
        setPadding(dp(13), 0, dp(13), 0)
        setOnClickListener { openSettings() }
    }
    private val modeLabel = label("", 12f).apply { setPadding(dp(8), 0, dp(10), 0) }
    private val candidatesBar = row()
    private val candidatesLine = row()
    private val candidatesScroller = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        addView(candidatesLine, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
    }
    private val body = LinearLayout(context).apply { orientation = VERTICAL }
    private val footer = row().apply { setPadding(dp(12), 0, dp(12), 0) }
    private val pickerButton = footerButton(FooterIcon.KEYBOARDS, "切换键盘", pickInputMethod)
    private val clipboardButton = footerButton(FooterIcon.CLIPBOARD, "剪贴板历史") {
        clipboardAction(ClipboardAction.Toggle)
    }
    private var rowPixels = 0
    private var previous: KeyboardState? = null
    private val candidateViews = mutableListOf<TextView>()
    private var previewPopup: PopupWindow? = null
    private var previewLabel: TextView? = null

    fun finishGesture() { previewPopup?.dismiss() }

    override fun onDetachedFromWindow() {
        finishGesture()
        super.onDetachedFromWindow()
    }

    private fun showPreview(anchor: View, text: String) {
        if (preview || previous?.privateField != false || !anchor.isAttachedToWindow) return
        val palette = KeyboardPalette.forMode(previous?.dark == true)
        val label = previewLabel ?: label("", 28f).also { previewLabel = it }
        label.text = text
        label.setTextColor(palette.text)
        label.background = GradientDrawable().apply {
            setColor(palette.keycap)
            cornerRadius = dp(10).toFloat()
        }
        val popup = previewPopup ?: PopupWindow(label, dp(48), dp(60), false).apply {
            isTouchable = false
            isClippingEnabled = false
            elevation = dp(4).toFloat()
            inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
        }.also { previewPopup = it }
        popup.dismiss()
        try {
            popup.showAsDropDown(anchor, (anchor.width - dp(48)) / 2, -anchor.height - dp(60))
        } catch (_: android.view.WindowManager.BadTokenException) {
            popup.dismiss()
        }
    }

    init {
        orientation = VERTICAL
        isMotionEventSplittingEnabled = true
        if (preview) {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        }
        composing.gravity = Gravity.CENTER_VERTICAL
        composing.setSingleLine()
        composing.ellipsize = TextUtils.TruncateAt.START
        composing.setPadding(dp(8), 0, dp(7), 0)
        composing.maxWidth = dp(84)
        candidatesBar.addView(settingsButton, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT).apply {
            gravity = Gravity.CENTER_VERTICAL
            marginStart = dp(5)
        })
        candidatesBar.addView(composing, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        candidatesBar.addView(candidatesScroller, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        candidatesBar.addView(modeLabel, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        addView(candidatesBar, LayoutParams(LayoutParams.MATCH_PARENT, dp(48)))
        addView(body, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        footer.addView(pickerButton, LayoutParams(dp(48), LayoutParams.MATCH_PARENT))
        footer.addView(View(context), LayoutParams(0, 1, 1f))
        footer.addView(clipboardButton, LayoutParams(dp(48), LayoutParams.MATCH_PARENT))
        addView(footer, LayoutParams(LayoutParams.MATCH_PARENT, dp(48)))
        setPadding(dp(5), dp(3), dp(5), dp(6))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        requestApplyInsets()
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        if (!preview) {
            val systemBars = WindowInsets.Type.navigationBars() or WindowInsets.Type.mandatorySystemGestures()
            // Window-relative insets stay stable when Android translates the IME surface.
            val bottom = dp(6) + (rootWindowInsets ?: insets).getInsetsIgnoringVisibility(systemBars).bottom
            if (paddingBottom != bottom) setPadding(paddingLeft, paddingTop, paddingRight, bottom)
        }
        return super.onApplyWindowInsets(insets)
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean =
        preview || super.onInterceptTouchEvent(event)

    fun update(state: KeyboardState) {
        val old = previous
        val rowSize = rowHeight(state)
        if (state == old && rowSize == rowPixels) return
        val geometryChanged = rowSize != rowPixels
        rowPixels = rowSize
        previous = state
        val palette = KeyboardPalette.forMode(state.dark)
        val materialChanged = old?.dark != state.dark || old.material != state.material
        val keyStyleChanged = old?.dark != state.dark ||
            (old.material == KeyboardMaterial.SOLID) != (state.material == KeyboardMaterial.SOLID)
        if (materialChanged) {
            background = if (state.material == KeyboardMaterial.SOLID) {
                GradientDrawable().apply {
                    cornerRadii = keyboardTrayRadii(resources.displayMetrics.density)
                    setColor(palette.panel)
                }
            } else {
                KeyboardTrayDrawable(state.dark, state.material, resources.displayMetrics.density)
            }
        }
        if (old?.dark != state.dark) {
            candidateViews.clear()
            settingsButton.background = pressBackground(palette.utility, dp(15), edge = palette.edge)
            pickerButton.background = pressBackground(palette.hover, dp(15))
            pickerButton.invalidate()
            clipboardButton.invalidate()
        }
        val clipboardOpen = state.clipboard != null
        val clipboardWasOpen = old?.clipboard != null
        footer.visibility = if (state.allowsChinese || state.clipboardAllowed) View.VISIBLE else View.GONE
        clipboardButton.visibility = if (state.clipboardAllowed) View.VISIBLE else View.INVISIBLE
        if (old?.dark != state.dark || clipboardWasOpen != clipboardOpen) {
            clipboardButton.contentDescription = if (clipboardOpen) "返回键盘" else "剪贴板历史"
            clipboardButton.background = pressBackground(if (clipboardOpen) palette.selected else palette.hover, dp(15))
        }
        if (state.clipboard != null) {
            candidatesBar.visibility = View.GONE
            if (geometryChanged || keyStyleChanged || old.clipboard != state.clipboard) {
                drawClipboard(state.clipboard, palette, rowSize * 4 + if (state.allowsChinese) dp(48) else 0)
            }
            return
        }
        updateCandidates(state, palette, old.takeUnless { clipboardWasOpen })
        val keysChanged = geometryChanged || keyStyleChanged || old.mode != state.mode || old.shift != state.shift ||
            old.height != state.height || old.action != state.action ||
            old.expanded != state.expanded || clipboardWasOpen || old.allowsChinese != state.allowsChinese ||
            old.privateField != state.privateField || old.chineseSymbols != state.chineseSymbols ||
            old.moreSymbols != state.moreSymbols || old.decimal != state.decimal || old.signed != state.signed ||
            old.phone != state.phone
        if (state.expanded) {
            if (keysChanged || old?.candidates != state.candidates) drawExpanded(state, palette)
            body.alpha = if (state.candidatesPending) 0.48f else 1f
        } else if (keysChanged) {
            body.alpha = 1f
            val reuse = old != null && !geometryChanged && !keyStyleChanged && !clipboardWasOpen &&
                !old.expanded && old.mode == state.mode && old.privateField == state.privateField &&
                old.allowsChinese == state.allowsChinese && body.childCount == 4 &&
                state.mode in listOf(KeyboardMode.PINYIN, KeyboardMode.LATIN)
            if (reuse) updateKeyLabels(state) else drawKeys(state, palette)
        }
    }

    private fun updateCandidates(state: KeyboardState, palette: KeyboardPalette, old: KeyboardState?) {
        val composingChinese = state.mode == KeyboardMode.PINYIN && !state.privateField
        candidatesBar.visibility = if (state.allowsChinese) View.VISIBLE else View.GONE
        val idle = !composingChinese || state.pinyin.isEmpty() && !state.engineError && !state.engineStarting
        settingsButton.visibility = if (idle) View.VISIBLE else View.GONE
        settingsButton.setTextColor(palette.secondary)
        modeLabel.visibility = if (idle) View.VISIBLE else View.GONE
        modeLabel.setTextColor(palette.secondary)
        if (old?.mode != state.mode) {
            modeLabel.text = when (state.mode) {
                KeyboardMode.PINYIN -> "简体全拼"
                KeyboardMode.LATIN -> "英文"
                KeyboardMode.NUMERIC -> "数字"
                KeyboardMode.SYMBOLS -> "符号"
            }
        }
        composing.visibility = if (composingChinese && state.pinyin.isNotEmpty()) View.VISIBLE else View.GONE
        if (old?.pinyin != state.pinyin || old.mode != state.mode || old.privateField != state.privateField) {
            composing.text = if (composingChinese) state.pinyin else ""
        }
        composing.setTextColor(palette.secondary)
        candidatesScroller.alpha = if (state.candidatesPending && state.candidates.isNotEmpty()) 0.48f else 1f
        if (old?.candidates == state.candidates && old.dark == state.dark && old.material == state.material &&
            old.engineError == state.engineError && old.engineStarting == state.engineStarting &&
            old.expanded == state.expanded && old.mode == state.mode
        ) return

        candidatesLine.removeAllViews()
        while (candidatesBar.childCount > 4) candidatesBar.removeViewAt(4)
        if (!composingChinese) return
        when {
            state.engineStarting -> {
                val indicator = label("正在准备离线词库…", 14f)
                indicator.setTextColor(palette.secondary)
                indicator.setPadding(dp(10), 0, dp(10), 0)
                candidatesLine.addView(indicator, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
            }
            state.engineError -> {
                val retryButton = candidate("中文词库加载失败 · 重试", palette, true, retry)
                candidatesLine.addView(retryButton, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
            }
            else -> state.candidates.take(12).forEachIndexed { i, word ->
                val view = candidateViews.getOrNull(i) ?: candidate("", palette, i == 0) {}.also { item ->
                    item.setOnClickListener { candidatePicked(item.text.toString()) }
                    candidateViews.add(item)
                }
                view.text = word
                view.setTextColor(palette.text)
                if (i == 0 && (old?.dark != state.dark || view.background == null)) {
                    view.background = pressBackground(palette.selected, dp(15))
                }
                candidatesLine.addView(view,
                    LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT).apply {
                        marginEnd = dp(5)
                    })
            }
        }
        candidatesScroller.scrollTo(0, 0)
        if (state.candidates.isEmpty() && state.pinyin.isNotEmpty() && !state.engineError && !state.engineStarting) {
            candidatesLine.addView(candidate("空格上屏字母", palette, false) { keyPressed("space") })
        }
        if (state.candidates.isNotEmpty()) {
            val expand = key(if (state.expanded) "⌃" else "⌄", palette, utility = true,
                description = if (state.expanded) "收起候选" else "展开候选", click = candidatesToggled)
            candidatesBar.addView(expand, LayoutParams(dp(48), LayoutParams.MATCH_PARENT).apply {
                marginStart = dp(4)
            })
        }
    }

    private fun drawExpanded(state: KeyboardState, palette: KeyboardPalette) {
        body.removeAllViews()
        val list = LinearLayout(context).apply { orientation = VERTICAL }
        state.candidates.chunked(if (resources.configuration.screenWidthDp < 400) 4 else 5)
            .forEachIndexed { index, words ->
                val line = row()
                words.forEachIndexed { column, word ->
                    line.addView(candidate(word, palette, index == 0 && column == 0) {
                        candidatePicked(word)
                    }, LayoutParams(0, dp(42), 1f))
                }
                list.addView(line, LayoutParams(LayoutParams.MATCH_PARENT, dp(42)))
            }
        val scroll = ScrollView(context).apply {
            isFillViewport = true
            addView(list)
        }
        body.addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, (rowHeight(state) * 4 - dp(48)).coerceAtLeast(dp(48))))
        keys(listOf(Key("收起", "collapse", 1f, true), Key("⌫", "delete", 1f, true),
            Key("空格", "space", 2f)), dp(48), palette)
    }

    private fun drawClipboard(panel: ClipboardPanel, palette: KeyboardPalette, height: Int) {
        body.removeAllViews()
        body.alpha = 1f
        val content = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(10), 0, dp(10), 0)
        }
        val header = row()
        header.addView(label("剪贴板历史", 16f).apply {
            gravity = Gravity.CENTER_VERTICAL
            setTextColor(palette.text)
            typeface = Typeface.DEFAULT_BOLD
        }, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        if (panel.history.isNotEmpty() || panel.message == "本机历史暂不可用") {
            header.addView(key("清空", palette, utility = true, description = "清空本机剪贴板历史") {
                AlertDialog.Builder(context).setTitle("清空剪贴板历史？")
                    .setPositiveButton("清空") { _, _ -> clipboardAction(ClipboardAction.Clear) }
                    .setNegativeButton("取消", null).create().also {
                        it.window?.setType(android.view.WindowManager.LayoutParams.TYPE_APPLICATION_ATTACHED_DIALOG)
                        it.window?.attributes = it.window?.attributes?.apply { token = windowToken }
                        it.show()
                    }
            }, LayoutParams(dp(56), LayoutParams.MATCH_PARENT))
        }
        content.addView(header, LayoutParams(LayoutParams.MATCH_PARENT, dp(48)))

        val list = LinearLayout(context).apply { orientation = VERTICAL }
        list.addView(clipboardLabel("当前复制", palette), LayoutParams(LayoutParams.MATCH_PARENT, dp(23)))
        if (panel.current != null) {
            val current = row()
            current.addView(clipboardEntry(panel.current, palette), LayoutParams(0, dp(48), 1f))
            if (panel.canRemember && panel.current !in panel.history) {
                current.addView(key("保存", palette, utility = true) { clipboardAction(ClipboardAction.SaveCurrent) },
                    LayoutParams(dp(56), dp(48)).apply { marginStart = dp(6) })
            }
            list.addView(current, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        } else if (panel.message != null) {
            list.addView(clipboardLabel(panel.message, palette), LayoutParams(LayoutParams.MATCH_PARENT, dp(27)))
        }
        list.addView(clipboardLabel("本机历史", palette), LayoutParams(LayoutParams.MATCH_PARENT, dp(26)))
        if (panel.history.isEmpty()) {
            val message = if (panel.canRemember) "粘贴或保存文本后会出现在这里" else "本机暂无历史"
            list.addView(clipboardLabel(message, palette),
                LayoutParams(LayoutParams.MATCH_PARENT, dp(29)))
        } else {
            for (item in panel.history) {
                val line = row()
                line.addView(clipboardEntry(item, palette), LayoutParams(0, dp(48), 1f))
                line.addView(key("删除", palette, utility = true) { clipboardAction(ClipboardAction.Remove(item)) },
                    LayoutParams(dp(48), dp(48)))
                list.addView(line, LayoutParams(LayoutParams.MATCH_PARENT, dp(48)).apply {
                    bottomMargin = dp(6)
                })
            }
        }
        content.addView(ScrollView(context).apply { addView(list) }, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        body.addView(content, LayoutParams(LayoutParams.MATCH_PARENT, height))
    }

    private fun clipboardLabel(text: String, palette: KeyboardPalette): TextView = label(text, 12f).apply {
        gravity = Gravity.CENTER_VERTICAL
        setTextColor(palette.secondary)
    }

    private fun clipboardEntry(text: String, palette: KeyboardPalette): TextView = label(text, 14f).apply {
        setSingleLine(false)
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER_VERTICAL
        setTextColor(palette.text)
        setPadding(dp(9), 0, dp(9), 0)
        background = pressBackground(palette.glassKeycap, dp(8))
        setOnClickListener { clipboardAction(ClipboardAction.Paste(text)) }
    }

    private fun drawKeys(state: KeyboardState, palette: KeyboardPalette) {
        body.removeAllViews()
        val height = rowHeight(state)
        when (state.mode) {
            KeyboardMode.PINYIN, KeyboardMode.LATIN -> {
                val chinese = state.mode == KeyboardMode.PINYIN
                keys(alphaRow("qwertyuiop", "1234567890", state), height, palette)
                keys(alphaRow("asdfghjkl", "@#&-+()=:", state), height, palette, inset = middleRowInset())
                val shiftLabel = when (state.shift) {
                    Shift.LOWER -> "⇧"
                    Shift.UPPER -> "⬆"
                    Shift.LOCKED -> "⇪"
                }
                val shiftDescription = when (state.shift) {
                    Shift.LOWER -> "切换大写"
                    Shift.UPPER -> "单次大写"
                    Shift.LOCKED -> "大写锁定"
                }
                keys(listOf(Key(shiftLabel, "shift", 1.4f, true, shiftDescription)) +
                    alphaRow("zxcvbnm", "%*/_;!?", state) +
                    Key("⌫", "delete", 1.4f, true, "退格"), height, palette)
                val bottom = mutableListOf(Key("123", "symbols", 1.12f, true, "数字和符号"))
                bottom += Key(if (chinese) "，" else ",", alternate = if (chinese) "、" else ";")
                bottom += Key(if (chinese) "空格" else "space", "space", 3.2f, description = "空格")
                bottom += Key("'", if (chinese) "pinyin-apostrophe" else "'", description = if (chinese) "拼音分隔符" else "撇号")
                bottom += Key(if (chinese) "。" else ".", alternate = if (chinese) "？" else "?")
                if (state.allowsChinese) {
                    bottom += Key(if (chinese) "中" else "EN", "lang", 1.35f, true, "切换中英文")
                }
                bottom += Key(state.action, "enter", 1.6f, true, state.action)
                keys(bottom, height, palette)
            }
            KeyboardMode.SYMBOLS -> {
                keys("1234567890".map { Key(it.toString()) }, height, palette)
                val top = if (state.moreSymbols) {
                    listOf("~", "`", "^", "_", "=", "{", "}", "[", "]", "\\")
                } else {
                    listOf("@", "#", "$", "%", "&", "-", "+", "(", ")", "/")
                }
                val middle = when {
                    state.moreSymbols -> listOf("<", ">", "|", "*", "·", "¥", "€")
                    state.chineseSymbols -> listOf("！", "？", "：", "；", "「", "」", "、")
                    else -> listOf("!", "?", ":", ";", "\"", "'", "*")
                }
                keys(top.map(::Key), height, palette)
                keys(listOf(Key(if (state.moreSymbols) "符号" else "更多", "more-symbols", 1.4f, true)) +
                    middle.map(::Key) + Key("⌫", "delete", 1.25f, true, "退格"), height, palette)
                keys(listOf(Key("ABC", "symbols", 1.45f, true, "返回字母"),
                    Key(if (state.chineseSymbols) "，" else ","),
                    Key("空格", "space", 4.1f, description = "空格"),
                    Key(if (state.chineseSymbols) "。" else "."),
                    Key(state.action, "enter", 1.7f, true, state.action)), height, palette)
            }
            KeyboardMode.NUMERIC -> {
                listOf("123", "456", "789").forEach { digits ->
                    keys(digits.map { Key(it.toString()) }, height, palette)
                }
                keys(listOf(Key("⌫", "delete", utility = true, description = "退格"),
                    Key("0"), Key(state.action, "enter", utility = true)), height, palette)
                if (!state.privateField) {
                    val extra = mutableListOf<Key>()
                    if (state.decimal) extra += Key(".")
                    if (state.signed) extra += listOf(Key("-"), Key("+"))
                    if (state.phone) extra += listOf(Key("+"), Key("*"), Key("#"))
                    if (extra.isNotEmpty()) keys(extra, height, palette)
                }
            }
        }
    }

    private fun updateKeyLabels(state: KeyboardState) {
        val uppercase = state.mode == KeyboardMode.PINYIN || state.shift != Shift.LOWER
        for ((rowIndex, letters) in listOf("qwertyuiop", "asdfghjkl", "zxcvbnm").withIndex()) {
            val row = body.getChildAt(rowIndex) as LinearLayout
            for ((index, letter) in letters.withIndex()) {
                (row.getChildAt(index + if (rowIndex == 2) 1 else 0) as TextView).text =
                    if (uppercase) letter.uppercase() else letter.toString()
            }
        }
        val shiftKey = (body.getChildAt(2) as LinearLayout).getChildAt(0) as TextView
        shiftKey.text = when (state.shift) { Shift.LOWER -> "⇧"; Shift.UPPER -> "⬆"; Shift.LOCKED -> "⇪" }
        shiftKey.contentDescription = when (state.shift) {
            Shift.LOWER -> "切换大写"; Shift.UPPER -> "单次大写"; Shift.LOCKED -> "大写锁定"
        }
        val bottom = body.getChildAt(3) as LinearLayout
        (bottom.getChildAt(bottom.childCount - 1) as TextView).apply { text = state.action; contentDescription = state.action }
    }

    private fun alphaRow(letters: String, alternates: String, state: KeyboardState): List<Key> =
        letters.mapIndexed { index, letter ->
            val title = if (state.mode == KeyboardMode.PINYIN || state.shift != Shift.LOWER) {
                letter.uppercase()
            } else {
                letter.toString()
            }
            Key(title, letter.toString(), alternate = alternates[index].toString().takeUnless { state.privateField })
        }

    private fun keys(keys: List<Key>, height: Int, palette: KeyboardPalette, inset: Int = 0) {
        val line = row()
        line.setPadding(dp(inset), 0, dp(inset), 0)
        keys.forEach { spec ->
            val item = key(spec.title, palette, spec.utility, spec.description,
                primary = spec.input == "enter",
                hint = spec.alternate,
                keycap = true,
            ) { if (spec.input == "collapse") candidatesToggled() else keyPressed(spec.input) }
            spec.alternate?.let { alternate ->
                item.setOnLongClickListener {
                    showPreview(item, alternate)
                    keyPressed(alternate)
                    true
                }
            }
            if (spec.input == "space") {
                item.setOnLongClickListener { pickInputMethod(); true }
            }
            keyTouchFeedback(item, repeatDelete = spec.input == "delete")
            line.addView(item, LayoutParams(0, LayoutParams.MATCH_PARENT, spec.weight))
        }
        body.addView(line, LayoutParams(LayoutParams.MATCH_PARENT, height))
    }

    private fun keyTouchFeedback(item: View, repeatDelete: Boolean) {
        var repeated = false
        val repeat = if (repeatDelete) object : Runnable {
            override fun run() {
                if (!item.isPressed || !item.isAttachedToWindow) return
                repeated = true
                keyPressed("delete")
                if (item.isAttachedToWindow) item.postDelayed(this, 65)
            }
        } else null
        item.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    item.isPressed = true
                    item.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    val title = (item as? TextView)?.text?.toString().orEmpty()
                    if (title.length == 1 && title[0].isLetter()) showPreview(item, title)
                    repeated = false
                    repeat?.let { item.postDelayed(it, 420) }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    finishGesture()
                    repeat?.let(item::removeCallbacks)
                    if (repeated) {
                        item.isPressed = false
                        return@setOnTouchListener true
                    }
                }
            }
            false
        }
        if (repeat != null) {
            item.addOnAttachStateChangeListener(object : OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = Unit
                override fun onViewDetachedFromWindow(v: View) { v.removeCallbacks(repeat) }
            })
        }
    }

    private fun candidate(word: String, palette: KeyboardPalette, first: Boolean, click: () -> Unit): TextView =
        label(word, if (first) 19f else 18f).apply {
            setTextColor(palette.text)
            if (first) typeface = Typeface.DEFAULT_BOLD
            maxWidth = dp(275)
            setPadding(dp(9), 0, dp(9), 0)
            background = pressBackground(if (first) palette.selected else 0, dp(15))
            setOnClickListener { click() }
        }

    private fun key(title: String, palette: KeyboardPalette, utility: Boolean, description: String? = null,
        primary: Boolean = false, hint: String? = null, keycap: Boolean = false, click: () -> Unit): TextView =
        label(title, when {
            primary -> 14f
            title.length > 1 -> 13f
            utility -> 17f
            else -> 20f
        }, hint, palette.secondary).apply {
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            if (title.length > 1) {
                setAutoSizeTextTypeUniformWithConfiguration(10, if (primary) 14 else 13, 1, TypedValue.COMPLEX_UNIT_SP)
            }
            contentDescription = when {
                hint != null -> "${description ?: title}，长按输入 ${hint}"
                else -> description
            }
            setTextColor(when {
                primary -> palette.primaryText
                utility -> palette.secondary
                else -> palette.text
            })
            val color = when {
                primary -> palette.primary
                utility -> palette.utility
                else -> palette.keycap
            }
            val glass = previous?.material != KeyboardMaterial.SOLID
            val surface = if (glass && !primary) {
                pressBackground(if (utility) palette.glassUtility else palette.glassKeycap, dp(8))
            } else {
                pressBackground(color, dp(if (primary) 10 else 6))
            }
            background = if (keycap) InsetDrawable(surface, dp(2), dp(4), dp(2), dp(4)) else surface
            if (keycap) setPadding(dp(2), if (hint == null) 0 else dp(7), dp(2), 0)
            setOnClickListener {
                if (!keycap) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                click()
            }
        }

    private fun label(text: String, size: Float, hint: String? = null, hintColor: Int = 0): TextView =
        (object : TextView(context) {
            private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = hintColor
                textSize = applyDimension(TypedValue.COMPLEX_UNIT_SP, 9f, resources.displayMetrics)
                textAlign = Paint.Align.CENTER
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }

            override fun onDraw(canvas: Canvas) {
                val title = text.toString()
                if (title in listOf("⇧", "⬆", "⇪", "⌫", "⌃", "⌄", "↵")) drawGlyph(canvas, title)
                else super.onDraw(canvas)
                // A centered single-line TextView scrolls its text layout into view.
                if (hint != null) canvas.drawText(hint, scrollX + width / 2f, (scrollY + dp(4) + dp(11)).toFloat(), hintPaint)
            }

            private val glyph = Path()
            private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                strokeWidth = 1.6f
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }

            private fun drawGlyph(canvas: Canvas, title: String) {
                val scale = resources.displayMetrics.density
                canvas.save()
                canvas.translate(scrollX + width / 2f - 12f * scale, scrollY + height / 2f - 12f * scale)
                canvas.scale(scale, scale)
                glyphPaint.color = currentTextColor
                glyphPaint.style = Paint.Style.STROKE
                glyph.reset()
                when (title) {
                    "⇧", "⬆", "⇪" -> {
                        glyph.moveTo(3f, 11f); glyph.lineTo(12f, 3f); glyph.lineTo(21f, 11f)
                        glyph.lineTo(16f, 11f); glyph.lineTo(16f, 20f); glyph.lineTo(8f, 20f)
                        glyph.lineTo(8f, 11f); glyph.close()
                        if (title != "⇧") glyphPaint.style = Paint.Style.FILL
                        canvas.drawPath(glyph, glyphPaint)
                        if (title == "⇪") canvas.drawRect(8f, 22f, 16f, 23f, glyphPaint)
                    }
                    "⌫" -> {
                        glyph.moveTo(3f, 12f); glyph.lineTo(9f, 5f); glyph.lineTo(22f, 5f)
                        glyph.lineTo(22f, 19f); glyph.lineTo(9f, 19f); glyph.close()
                        canvas.drawPath(glyph, glyphPaint)
                        canvas.drawLine(12f, 9f, 18f, 15f, glyphPaint)
                        canvas.drawLine(18f, 9f, 12f, 15f, glyphPaint)
                    }
                    "⌃", "⌄" -> {
                        val top = if (title == "⌃") 15f else 9f
                        glyph.moveTo(6f, top); glyph.lineTo(12f, 24f - top); glyph.lineTo(18f, top)
                        canvas.drawPath(glyph, glyphPaint)
                    }
                    "↵" -> {
                        glyph.moveTo(20f, 5f); glyph.lineTo(20f, 14f); glyph.lineTo(5f, 14f)
                        glyph.moveTo(10f, 9f); glyph.lineTo(5f, 14f); glyph.lineTo(10f, 19f)
                        canvas.drawPath(glyph, glyphPaint)
                    }
                }
                canvas.restore()
            }
        }).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
            this.text = text
            gravity = Gravity.CENTER
            setSingleLine()
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            if (hint != null) setPadding(0, dp(7), 0, 0)
        }

    private fun row() = LinearLayout(context).apply {
        orientation = HORIZONTAL
        isMotionEventSplittingEnabled = true
    }

    private fun rowHeight(state: KeyboardState): Int {
        val configuration = resources.configuration
        val landscape = configuration.screenWidthDp > configuration.screenHeightDp
        return dp(KeyboardGeometry.rowHeight(configuration.screenWidthDp, landscape, state.height))
    }

    private fun middleRowInset(): Int =
        KeyboardGeometry.middleRowInset(resources.configuration.screenWidthDp)

    private fun footerButton(icon: FooterIcon, description: String, action: () -> Unit): View =
        object : View(context) {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                strokeWidth = 1.55f
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                val scale = resources.displayMetrics.density
                canvas.save()
                canvas.translate(width / 2f - 12f * scale, height / 2f - 12f * scale)
                canvas.scale(scale, scale)
                paint.color = KeyboardPalette.forMode(previous?.dark == true).secondary
                paint.style = Paint.Style.STROKE
                if (icon == FooterIcon.KEYBOARDS) {
                    canvas.drawRoundRect(3f, 5f, 21f, 19f, 3f, 3f, paint)
                    canvas.drawLine(8f, 15.5f, 16f, 15.5f, paint)
                    paint.style = Paint.Style.FILL
                    repeat(3) { index ->
                        canvas.drawCircle(7.5f + index * 4.5f, 9.5f, 0.85f, paint)
                    }
                } else {
                    canvas.drawRoundRect(5f, 5f, 19f, 21f, 2.5f, 2.5f, paint)
                    canvas.drawRoundRect(9f, 3f, 15f, 7f, 1.2f, 1.2f, paint)
                    canvas.drawLine(9f, 11f, 15f, 11f, paint)
                    canvas.drawLine(9f, 15f, 15f, 15f, paint)
                }
                canvas.restore()
            }
        }.apply {
            contentDescription = description
            isFocusable = true
            setOnClickListener { action() }
        }

    private enum class FooterIcon { KEYBOARDS, CLIPBOARD }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    private fun pressBackground(color: Int, radius: Int, edge: Int? = null): Drawable {
        fun shape(fill: Int, stroke: Int? = null) = GradientDrawable().apply {
            setColor(fill)
            cornerRadius = radius.toFloat()
            if (stroke != null) setStroke(1, stroke)
        }
        val dark = previous?.dark == true
        val highlight = StateListDrawable().apply {
            setExitFadeDuration(75)
            addState(intArrayOf(android.R.attr.state_pressed),
                shape(if (dark) 0x26FFFFFF else 0x29000000,
                    if (dark) 0x9AFFFFFF.toInt() else 0x60000000))
            addState(intArrayOf(), shape(0))
        }
        return LayerDrawable(arrayOf(shape(color, edge), highlight))
    }

    private data class Key(
        val title: String,
        val input: String = title,
        val weight: Float = 1f,
        val utility: Boolean = false,
        val description: String? = null,
        val alternate: String? = null,
    )

}

internal object KeyboardGeometry {
    fun rowHeight(widthDp: Int, landscape: Boolean, scale: Float): Int {
        if (landscape) return (38f * scale).roundToInt()
        val keyWidth = ((widthDp - 10f) / 10f - 4f).coerceIn(26f, 43f)
        return (8f + keyWidth * 1.40f * scale).roundToInt()
    }

    fun middleRowInset(widthDp: Int): Int = ((widthDp - 10f) / 20f).roundToInt()
}

internal data class KeyboardPalette(
    val panel: Int,
    val keycap: Int,
    val utility: Int,
    val text: Int,
    val secondary: Int,
    val selected: Int,
    val primary: Int,
    val primaryText: Int,
    val hover: Int,
    val glassKeycap: Int,
    val glassUtility: Int,
    val edge: Int,
) {
    companion object {
        private val darkColors = KeyboardPalette(
            panel = 0xFF1C1C1C.toInt(), keycap = 0xFF3C3C3C.toInt(), utility = 0xFF343434.toInt(),
            text = 0xFFFAFAFA.toInt(), secondary = 0xFFF0F0F0.toInt(),
            selected = 0x36FFFFFF, primary = 0x8FFFFFFF.toInt(), primaryText = 0xFF111111.toInt(),
            hover = 0x226F6F6F, glassKeycap = 0x2BEDEDED, glassUtility = 0x30DBDBDB, edge = 0x33FFFFFF,
        )
        private val lightColors = KeyboardPalette(
            panel = 0xFFDBDBDB.toInt(), keycap = 0xFFF9F9F9.toInt(), utility = 0xFFE2E2E2.toInt(),
            text = 0xFF212121.toInt(), secondary = 0xFF363636.toInt(),
            selected = 0x26717171, primary = 0xAB171717.toInt(), primaryText = 0xFFFCFCFC.toInt(),
            hover = 0x24686868, glassKeycap = 0xABFFFFFF.toInt(), glassUtility = 0xB3EFEFEF.toInt(),
            edge = 0x9DFFFFFF.toInt(),
        )

        fun forMode(dark: Boolean): KeyboardPalette = if (dark) darkColors else lightColors
    }
}
