package com.scliuxx.shurufa

import android.content.ComponentName
import android.content.Intent
import android.database.ContentObserver
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

class SettingsActivity : ComponentActivity() {
    private lateinit var settings: Preferences
    private var keyboardStatus by mutableStateOf<KeyboardStatus?>(null)
    private var statusQuery: Job? = null
    private val keyboardStatusObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) { refreshStatus() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = Preferences(this)
        enableEdgeToEdge()
        setContent {
            SettingsScreen(
                settings,
                keyboardStatus,
                onEnable = { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) },
                onPick = { getSystemService(InputMethodManager::class.java).showInputMethodPicker() },
                onLearning = { enabled -> PinyinEngine.get(this).setLearning(enabled) },
                onClear = { complete -> PinyinEngine.get(this).clearLearning(complete) },
                glassEnabled = intent?.getBooleanExtra("solid_settings", false) != true,
            )
        }
    }

    override fun onStart() {
        super.onStart()
        for (setting in listOf(Settings.Secure.DEFAULT_INPUT_METHOD, Settings.Secure.ENABLED_INPUT_METHODS)) {
            contentResolver.registerContentObserver(Settings.Secure.getUriFor(setting), false, keyboardStatusObserver)
        }
        refreshStatus()
    }

    override fun onStop() {
        contentResolver.unregisterContentObserver(keyboardStatusObserver)
        statusQuery?.cancel()
        super.onStop()
    }

    private fun refreshStatus() {
        statusQuery?.cancel()
        statusQuery = lifecycleScope.launch {
            keyboardStatus = withContext(Dispatchers.IO) {
                val component = ComponentName(this@SettingsActivity, OfflineIme::class.java)
                val selected = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
                    ?.let(ComponentName::unflattenFromString) == component
                val enabled = selected || getSystemService(InputMethodManager::class.java)
                    .enabledInputMethodList.any { it.component == component }
                KeyboardStatus(enabled, selected)
            }
        }
    }
}

private data class KeyboardStatus(val enabled: Boolean, val selected: Boolean)

private val light = lightColorScheme(
    primary = Color(0xFF2D6959),
    onPrimary = Color(0xFFF8FFFA),
    surface = Color(0xFFF7FBFB),
    onSurface = Color(0xFF24313B),
    onSurfaceVariant = Color(0xFF485F6C),
    secondaryContainer = Color(0xFFD8EBE5),
    onSecondaryContainer = Color(0xFF25493E),
    outline = Color(0xFF677F8A),
)

private val dark = darkColorScheme(
    primary = Color(0xFFA3E0CA),
    onPrimary = Color(0xFF18392F),
    surface = Color(0xFF222F3A),
    onSurface = Color(0xFFF1F6F8),
    onSurfaceVariant = Color(0xFFBFCBD4),
    secondaryContainer = Color(0xFF324C4E),
    onSecondaryContainer = Color(0xFFDBF6EE),
    outline = Color(0xFF8BA6AE),
)

@Composable
private fun SettingsScreen(
    settings: Preferences,
    status: KeyboardStatus?,
    onEnable: () -> Unit,
    onPick: () -> Unit,
    onLearning: (Boolean) -> Unit,
    onClear: ((Boolean) -> Unit) -> Unit,
    glassEnabled: Boolean,
) {
    val systemDark = isSystemInDarkTheme()
    val settingsTheme = if (systemDark) dark else light
    var choice by rememberSaveable { mutableStateOf(settings.theme) }
    var lightHeight by rememberSaveable { mutableFloatStateOf(settings.height(false)) }
    var darkHeight by rememberSaveable { mutableFloatStateOf(settings.height(true)) }
    var editingDark by rememberSaveable { mutableStateOf(choice == ThemeChoice.DARK ||
        (choice == ThemeChoice.SYSTEM && systemDark)) }
    var learning by rememberSaveable { mutableStateOf(settings.learning) }
    var keyboardGlass by rememberSaveable { mutableStateOf(settings.glassKeyboard) }
    val context = LocalContext.current
    val windowManager = remember(context) { context.getSystemService(WindowManager::class.java) }
    var systemBlur by remember(windowManager) { mutableStateOf(windowManager.isCrossWindowBlurEnabled) }
    DisposableEffect(windowManager) {
        val listener = java.util.function.Consumer<Boolean> { systemBlur = it }
        windowManager.addCrossWindowBlurEnabledListener(context.mainExecutor, listener)
        onDispose { windowManager.removeCrossWindowBlurEnabledListener(listener) }
    }
    var confirmation by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    var clearMessage by remember { mutableStateOf<String?>(null) }
    var licenseText by remember { mutableStateOf<String?>(null) }
    var showLicenses by remember { mutableStateOf(false) }
    LaunchedEffect(showLicenses) {
        if (showLicenses && licenseText == null) licenseText = withContext(Dispatchers.IO) {
            context.assets.list("licenses").orEmpty().sorted().joinToString("\n\n") { name ->
                name + "\n\n" + context.assets.open("licenses/$name").bufferedReader().use { it.readText() }
            }
        }
    }
    SideEffect {
        if (choice != settings.theme || lightHeight != settings.height(false) ||
            darkHeight != settings.height(true) || keyboardGlass != settings.glassKeyboard) {
            settings.saveAppearance(choice, lightHeight, darkHeight, keyboardGlass)
        }
    }
    // Trial text stays in memory and the editor requests no personalized learning.
    var trial by remember { mutableStateOf("") }

    val backdrop = rememberLayerBackdrop()
    val glass = glassEnabled && LocalView.current.isHardwareAccelerated
    val background = if (systemDark) listOf(Color(0xFF223B43), Color(0xFF405765), Color(0xFF17212D))
        else listOf(Color(0xFFDDECE7), Color(0xFFF7F9F7), Color(0xFFDFE9F1))
    val level = if (editingDark) darkHeight else lightHeight

    MaterialTheme(colorScheme = settingsTheme) {
        Box(Modifier.fillMaxSize()) {
            val layer = if (glass) Modifier.layerBackdrop(backdrop) else Modifier
            Box(Modifier.matchParentSize().then(layer).background(Brush.linearGradient(background)))
            Column(
                Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 10.dp)
                        .glassSurface(backdrop, glass, settingsTheme.surface, 20)
                        .padding(horizontal = 16.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("静字输入法", style = MaterialTheme.typography.titleLarge,
                        color = settingsTheme.onSurface, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.weight(1f))
                    Text("离线", style = MaterialTheme.typography.labelLarge, color = settingsTheme.primary)
                }

                LazyColumn(
                    Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    item(key = "keyboard") {
                        val stateTitle = when {
                            status == null -> "键盘"
                            status.selected -> "当前键盘"
                            status.enabled -> "键盘已启用"
                            else -> "启用键盘"
                        }
                        Section(stateTitle, backdrop, glass) {
                            if (status == null) {
                                Spacer(Modifier.height(56.dp))
                            } else if (!status.selected) {
                                Text(if (status.enabled) "从系统列表选择静字输入法。"
                                    else "在 Android 输入法设置中打开静字输入法。",
                                    color = settingsTheme.onSurfaceVariant)
                                GlassButton(
                                    if (status.enabled) "切换键盘" else "打开系统设置",
                                    backdrop, glass, if (status.enabled) onPick else onEnable,
                                )
                            } else {
                                OutlinedTextField(
                                    value = trial, onValueChange = { trial = it }, singleLine = true,
                                    label = { Text("试打") }, placeholder = { Text("试试输入 nihao") },
                                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                                        platformImeOptions = androidx.compose.ui.text.input.PlatformImeOptions(
                                            privateImeOptions = OfflineIme.TRIAL_PRIVATE_OPTION,
                                        ),
                                    ),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }

                    item(key = "appearance") {
                        Section("外观", backdrop, glass) {
                            Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                ThemeChoice.entries.forEach { entry ->
                                    FilterChip(selected = choice == entry, onClick = {
                                        choice = entry
                                    }, label = { Text(entry.title, maxLines = 1) })
                                }
                            }
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text("编辑方案", color = settingsTheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.labelMedium)
                                Row(
                                    Modifier.weight(1f).selectableGroup().glassSurface(
                                        backdrop, glass, settingsTheme.secondaryContainer, 20, tintAlpha = 0.43f,
                                    ).padding(3.dp),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    listOf(false, true).forEach { isDark ->
                                        val selected = editingDark == isDark
                                        val shape = RoundedCornerShape(17.dp)
                                        Box(
                                            Modifier.weight(1f).clip(shape)
                                                .background(if (selected) settingsTheme.secondaryContainer else Color.Transparent)
                                                .selectable(selected, role = Role.RadioButton) { editingDark = isDark }
                                                .heightIn(min = 40.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(if (isDark) "深色" else "浅色",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = if (selected) settingsTheme.onSecondaryContainer else settingsTheme.onSurface)
                                        }
                                    }
                                }
                            }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("柔雾键盘", style = MaterialTheme.typography.bodyLarge)
                                    if (keyboardGlass) {
                                        Text(if (systemBlur) "系统允许背景模糊" else "当前使用本地柔雾",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = settingsTheme.onSurfaceVariant)
                                    }
                                }
                                GlassToggle("柔雾键盘", keyboardGlass, {
                                    keyboardGlass = it
                                }, backdrop, glass)
                            }
                            KeyboardPreview(editingDark, level, keyboardGlass)
                            Text("键盘高度 ${(level * 100).roundToInt()}%",
                                style = MaterialTheme.typography.labelLarge)
                            GlassHeightSlider(level, {
                                if (editingDark) darkHeight = it else lightHeight = it
                            }, backdrop, glass)
                            Text("外观自动保存", style = MaterialTheme.typography.bodySmall,
                                color = settingsTheme.onSurfaceVariant)
                        }
                    }

                    item(key = "privacy") {
                        Section("隐私", backdrop, glass) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("常用词记忆", style = MaterialTheme.typography.bodyLarge)
                                    Text("词条只保存在这台手机", color = settingsTheme.onSurfaceVariant,
                                        style = MaterialTheme.typography.bodySmall)
                                }
                                GlassToggle("常用词记忆", learning, {
                                    learning = it
                                    onLearning(it)
                                }, backdrop, glass)
                            }
                            OutlinedButton(onClick = { confirmation = true }, enabled = !clearing) {
                                Text("清空已学习词条")
                            }
                            clearMessage?.let { Text(it, color = settingsTheme.onSurfaceVariant) }
                        }
                    }
                    item(key = "about") {
                        Section("关于", backdrop, glass) {
                            Text("静字输入法 ${BuildConfig.VERSION_NAME}")
                            Text("长按字母输入小标记，长按空格切换输入法，长按退格连续删除。",
                                style = MaterialTheme.typography.bodySmall)
                            Text("剪贴板历史加密保存在本机，24 小时后过期。", style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = { showLicenses = true }) { Text("开源许可") }
                        }
                    }
                }
            }
        }

        if (confirmation) {
            AlertDialog(
                onDismissRequest = { confirmation = false },
                title = { Text("清空已学习词条？") },
                text = { Text("个人候选排序会恢复到初始状态。") },
                confirmButton = {
                    TextButton(onClick = {
                        confirmation = false
                        clearing = true
                        clearMessage = null
                        onClear {
                            clearing = false
                            clearMessage = if (it) "已清空" else "清空失败，请重试"
                        }
                    }) { Text("清空") }
                },
                dismissButton = { TextButton(onClick = { confirmation = false }) { Text("取消") } },
            )
        }
        if (showLicenses) {
            AlertDialog(onDismissRequest = { showLicenses = false }, title = { Text("开源许可") },
                text = { Text(licenseText ?: "正在读取…", Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    style = MaterialTheme.typography.bodySmall) },
                confirmButton = { TextButton(onClick = { showLicenses = false }) { Text("关闭") } })
        }
    }
}

@Composable
private fun Section(title: String, backdrop: com.kyant.backdrop.Backdrop, glass: Boolean,
    content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxWidth().glassSurface(backdrop, glass, MaterialTheme.colorScheme.surface, 24, tintAlpha = 0.65f)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
private fun KeyboardPreview(darkMode: Boolean, height: Float, glass: Boolean) {
    val screenWidth = LocalConfiguration.current.screenWidthDp.dp
    val sample = KeyboardState(
        mode = KeyboardMode.PINYIN,
        shift = Shift.LOWER,
        privateField = false,
        allowsChinese = true,
        pinyin = "nihao",
        candidates = listOf("你好", "你好吗", "拟好", "你"),
        expanded = false,
        engineError = false,
        engineStarting = false,
        action = "发送",
        chineseSymbols = true,
        moreSymbols = false,
        dark = darkMode,
        height = height,
        material = KeyboardMaterial.choose(glass, privateField = false, blurAvailable = false),
        clipboardAllowed = true,
    )
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { context ->
                KeyboardView(
                    context, {}, {}, {}, {}, {}, {}, {},
                    preview = true,
                )
            },
            modifier = Modifier.widthIn(max = 310.dp).fillMaxWidth().layout { measurable, constraints ->
                val width = constraints.maxWidth
                val virtualWidth = maxOf(width, screenWidth.roundToPx())
                val placeable = measurable.measure(Constraints.fixedWidth(virtualWidth))
                val scale = width.toFloat() / virtualWidth
                layout(width, (placeable.height * scale).roundToInt()) {
                    placeable.placeWithLayer(0, 0) {
                        transformOrigin = TransformOrigin(0f, 0f)
                        scaleX = scale
                        scaleY = scale
                    }
                }
            },
            update = { it.update(sample) },
        )
    }
}
