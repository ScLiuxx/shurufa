package com.scliuxx.shurufa

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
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
import android.view.WindowManager
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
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
        candidatesBar.addView(settingsButton, LayoutParams(LayoutParams.WRAP_CONTENT, dp(29)).apply {
            gravity = Gravity.CENTER_VERTICAL
            marginStart = dp(5)
        })
        candidatesBar.addView(composing, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        candidatesBar.addView(candidatesScroller, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        candidatesBar.addView(modeLabel, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        addView(candidatesBar, LayoutParams(LayoutParams.MATCH_PARENT, dp(41)))
        addView(body, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        footer.addView(pickerButton, LayoutParams(dp(48), LayoutParams.MATCH_PARENT))
        footer.addView(View(context), LayoutParams(0, 1, 1f))
        footer.addView(clipboardButton, LayoutParams(dp(48), LayoutParams.MATCH_PARENT))
        addView(footer, LayoutParams(LayoutParams.MATCH_PARENT, dp(36)))
        setPadding(dp(5), dp(3), dp(5), dp(6))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        requestApplyInsets()
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        post { updateBottomPadding() }
        return super.onApplyWindowInsets(insets)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (changed) updateBottomPadding()
    }

    private fun updateBottomPadding() {
        if (preview || !isAttachedToWindow || height == 0) return
        val insets = rootWindowInsets ?: return
        val systemBottom = maxOf(
            insets.getInsets(WindowInsets.Type.navigationBars()).bottom,
            insets.getInsets(WindowInsets.Type.mandatorySystemGestures()).bottom,
        )
        val displayBottom = context.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds.bottom
        val position = IntArray(2)
        getLocationOnScreen(position)
        val clearance = (displayBottom - position[1] - height).coerceAtLeast(0)
        val bottom = dp(6) + (systemBottom - clearance).coerceAtLeast(0)
        if (paddingBottom != bottom) setPadding(paddingLeft, paddingTop, paddingRight, bottom)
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
        if (materialChanged) {
            background = if (state.material == KeyboardMaterial.SOLID) {
                GradientDrawable().apply {
                    cornerRadii = keyboardTrayRadii(resources.displayMetrics.density)
                    setColor(palette.panel)
                }
            } else {
                KeyboardTrayDrawable(state.dark, state.material, resources.displayMetrics.density)
            }
            settingsButton.background = pressBackground(palette.utility, dp(15), edge = palette.edge)
            pickerButton.background = pressBackground(palette.hover, dp(15))
            pickerButton.invalidate()
            clipboardButton.invalidate()
        }
        val clipboardOpen = state.clipboard != null
        val clipboardWasOpen = old?.clipboard != null
        footer.visibility = if (state.allowsChinese || state.clipboardAllowed) View.VISIBLE else View.GONE
        clipboardButton.visibility = if (state.clipboardAllowed) View.VISIBLE else View.INVISIBLE
        if (materialChanged || clipboardWasOpen != clipboardOpen) {
            clipboardButton.contentDescription = if (clipboardOpen) "返回键盘" else "剪贴板历史"
            clipboardButton.background = pressBackground(if (clipboardOpen) palette.selected else palette.hover, dp(15))
        }
        if (state.clipboard != null) {
            candidatesBar.visibility = View.GONE
            if (geometryChanged || materialChanged || old.clipboard != state.clipboard) {
                drawClipboard(state.clipboard, palette, rowSize * 4 + if (state.allowsChinese) dp(41) else 0)
            }
            return
        }
        updateCandidates(state, palette, old.takeUnless { clipboardWasOpen })
        val keysChanged = geometryChanged || materialChanged || old.mode != state.mode || old.shift != state.shift ||
            old.height != state.height || old.action != state.action || old.dark != state.dark ||
            old.expanded != state.expanded || clipboardWasOpen || old.allowsChinese != state.allowsChinese ||
            old.chineseSymbols != state.chineseSymbols || old.moreSymbols != state.moreSymbols
        if (state.expanded) {
            if (keysChanged || old?.candidates != state.candidates) drawExpanded(state, palette)
            body.alpha = if (state.candidatesPending) 0.48f else 1f
        } else if (keysChanged) {
            body.alpha = 1f
            drawKeys(state, palette)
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
            state.engineError -> {
                val retryButton = candidate("中文词库加载失败 · 重试", palette, true, retry)
                candidatesLine.addView(retryButton, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
            }
            state.engineStarting -> {
                val indicator = label("正在准备离线词库…", 14f)
                indicator.setTextColor(palette.secondary)
                indicator.setPadding(dp(10), 0, dp(10), 0)
                candidatesLine.addView(indicator, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
            }
            else -> state.candidates.take(12).forEachIndexed { i, word ->
                candidatesLine.addView(candidate(word, palette, i == 0) { candidatePicked(word) },
                    LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT).apply {
                        marginEnd = dp(5)
                    })
            }
        }
        candidatesScroller.scrollTo(0, 0)
        if (state.candidates.isNotEmpty()) {
            val expand = key(if (state.expanded) "⌃" else "⌄", palette, utility = true,
                description = if (state.expanded) "收起候选" else "展开候选", click = candidatesToggled)
            candidatesBar.addView(expand, LayoutParams(dp(42), LayoutParams.MATCH_PARENT).apply {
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
        body.addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, rowHeight(state) * 4))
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
        if (panel.history.isNotEmpty()) {
            header.addView(key("清空", palette, utility = true, description = "清空本机剪贴板历史") {
                clipboardAction(ClipboardAction.Clear)
            }, LayoutParams(dp(56), LayoutParams.MATCH_PARENT).apply { setMargins(0, dp(4), 0, dp(4)) })
        }
        content.addView(header, LayoutParams(LayoutParams.MATCH_PARENT, dp(42)))

        val list = LinearLayout(context).apply { orientation = VERTICAL }
        list.addView(clipboardLabel("当前复制", palette), LayoutParams(LayoutParams.MATCH_PARENT, dp(23)))
        if (panel.current != null) {
            val current = row()
            current.addView(clipboardEntry(panel.current, palette), LayoutParams(0, dp(48), 1f))
            if (panel.current !in panel.history) {
                current.addView(key("保存", palette, utility = true) { clipboardAction(ClipboardAction.SaveCurrent) },
                    LayoutParams(dp(56), dp(48)).apply { marginStart = dp(6) })
            }
            list.addView(current, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        } else if (panel.message != null) {
            list.addView(clipboardLabel(panel.message, palette), LayoutParams(LayoutParams.MATCH_PARENT, dp(27)))
        }
        list.addView(clipboardLabel("本机历史", palette), LayoutParams(LayoutParams.MATCH_PARENT, dp(26)))
        if (panel.history.isEmpty()) {
            list.addView(clipboardLabel("粘贴或保存文本后会出现在这里", palette),
                LayoutParams(LayoutParams.MATCH_PARENT, dp(29)))
        } else {
            for (item in panel.history) {
                list.addView(clipboardEntry(item, palette), LayoutParams(LayoutParams.MATCH_PARENT, dp(48)).apply {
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
                if (chinese) bottom += Key("'", "pinyin-apostrophe", description = "拼音分隔符")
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
                keys(listOf(Key(if (state.privateField) "⌫" else ".", if (state.privateField) "delete" else "."),
                    Key("0"), if (state.privateField) Key(state.action, "enter", utility = true)
                    else Key("⌫", "delete", utility = true, description = "退格")), height, palette)
                if (!state.privateField) {
                    keys(listOf(Key("-"), Key("+"), Key(state.action, "enter", utility = true)), height, palette)
                }
            }
        }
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
                hint = spec.alternate?.takeIf { height >= dp(42) },
                keycap = true,
            ) { keyPressed(spec.input) }
            spec.alternate?.let { alternate ->
                item.setOnLongClickListener {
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
                    repeated = false
                    repeat?.let { item.postDelayed(it, 420) }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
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
            setTextColor(if (first) palette.accentText else palette.text)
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
        (if (hint == null) TextView(context) else object : TextView(context) {
            private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = hintColor
                textSize = dp(9).toFloat()
                textAlign = Paint.Align.CENTER
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }

            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                canvas.drawText(hint, width / 2f, (dp(4) + dp(11)).toFloat(), hintPaint)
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
                shape(if (dark) 0x55EEE0FF else 0x34784AAD,
                    if (dark) 0x9AF5EBFF.toInt() else 0x60784AAD))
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
    val accentText: Int,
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
            panel = 0xFF1B1D28.toInt(), keycap = 0xFF3B3D4B.toInt(), utility = 0xFF343643.toInt(),
            text = 0xFFFAF8FD.toInt(), secondary = 0xFFDAD7E5.toInt(), accentText = 0xFFF1E5FF.toInt(),
            selected = 0xC5685083.toInt(), primary = 0xFFCFB5F6.toInt(), primaryText = 0xFF25163B.toInt(),
            hover = 0x228A86AE, glassKeycap = 0x2BEDEDED, glassUtility = 0x35DBD7EA, edge = 0x33EEE9FA,
        )
        private val lightColors = KeyboardPalette(
            panel = 0xFFDBDCE7.toInt(), keycap = 0xFFF9F8FC.toInt(), utility = 0xFFE2E1EA.toInt(),
            text = 0xFF21202B.toInt(), secondary = 0xFF4B475A.toInt(), accentText = 0xFF4C316F.toInt(),
            selected = 0xD7EDE0FF.toInt(), primary = 0xFF67458B.toInt(), primaryText = 0xFFFCF8FF.toInt(),
            hover = 0x267D7593, glassKeycap = 0xABFFFFFF.toInt(), glassUtility = 0xB3EFEDF7.toInt(),
            edge = 0x9DFFFFFF.toInt(),
        )

        fun forMode(dark: Boolean): KeyboardPalette = if (dark) darkColors else lightColors
    }
}
