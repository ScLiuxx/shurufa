package com.scliuxx.shurufa

import android.content.Context
import android.content.res.Configuration

internal enum class ThemeChoice(val title: String) {
    SYSTEM("跟随系统"), LIGHT("浅色"), DARK("深色");

    fun isDark(configuration: Configuration): Boolean = when (this) {
        LIGHT -> false
        DARK -> true
        SYSTEM -> configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
    }
}

internal class Preferences(context: Context) {
    val store = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    val theme: ThemeChoice
        get() = ThemeChoice.entries.find { it.name == store.getString("theme", null) }
            ?: ThemeChoice.SYSTEM

    val learning: Boolean get() = store.getBoolean("learning", true)
    val learningRevision: Int get() = store.getInt(LEARNING_REVISION, 0)

    fun setLearningRevision(value: Int) { store.edit().putInt(LEARNING_REVISION, value).apply() }
    val glassKeyboard: Boolean get() = store.getBoolean("glass_keyboard", true)

    fun height(dark: Boolean): Float =
        store.getFloat(if (dark) "height_dark" else "height_light", 1f).coerceIn(0.85f, 1.15f)

    fun saveAppearance(theme: ThemeChoice, light: Float, dark: Float, glass: Boolean) {
        store.edit().putString("theme", theme.name)
            .putFloat("height_light", light).putFloat("height_dark", dark)
            .putBoolean("glass_keyboard", glass).apply()
    }

    fun setLearning(enabled: Boolean) {
        store.edit().putBoolean(LEARNING, enabled).apply()
    }

    companion object {
        const val LEARNING = "learning"
        const val LEARNING_REVISION = "learning_revision"
    }
}
