package com.scliuxx.shurufa

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable

internal enum class KeyboardMaterial {
    SOLID, FROSTED, WINDOW_BLUR;

    companion object {
        fun choose(enabled: Boolean, privateField: Boolean, blurAvailable: Boolean): KeyboardMaterial =
            when {
                !enabled || privateField -> SOLID
                blurAvailable -> WINDOW_BLUR
                else -> FROSTED
            }
    }
}

internal const val WINDOW_TRAY_RADIUS_DP = 28f

internal fun keyboardTrayRadii(density: Float): FloatArray {
    val top = 25f * density
    val bottom = 33f * density
    return floatArrayOf(top, top, top, top, bottom, bottom, bottom, bottom)
}

/** Draws the tray tint and highlights. Android composites any cross-window blur. */
internal class KeyboardTrayDrawable(
    private val dark: Boolean,
    private val material: KeyboardMaterial,
    density: Float,
) : Drawable() {
    private val radii = if (material == KeyboardMaterial.WINDOW_BLUR) {
        FloatArray(8) { WINDOW_TRAY_RADIUS_DP * density }
    } else {
        keyboardTrayRadii(density)
    }
    private val stroke = density * 0.8f
    private val edgeRadii = FloatArray(radii.size) { radii[it] - stroke / 2f }
    private val outline = Path()
    private val edgeOutline = Path()
    private val tray = RectF()
    private val edge = RectF()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = stroke
    }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        if (bounds.isEmpty) return
        tray.set(bounds)
        edge.set(tray)
        edge.inset(stroke / 2f, stroke / 2f)
        outline.reset()
        outline.addRoundRect(tray, radii, Path.Direction.CW)
        edgeOutline.reset()
        edgeOutline.addRoundRect(edge, edgeRadii, Path.Direction.CW)

        val top = tray.top
        val bottom = tray.bottom
        val width = tray.width()
        val height = tray.height()
        val left = tray.left
        val blurred = material == KeyboardMaterial.WINDOW_BLUR
        val tone = when {
            dark && blurred -> intArrayOf(0xC51F2030.toInt(), 0xDA141622.toInt())
            dark -> intArrayOf(0xFF292B3B.toInt(), 0xFF171923.toInt())
            blurred -> intArrayOf(0xADF0EFF7.toInt(), 0xCBDADCE8.toInt())
            else -> intArrayOf(0xFFE9E8F1.toInt(), 0xFFCFD1DF.toInt())
        }
        fill.shader = LinearGradient(left, top, left + width * 0.18f, bottom, tone, null, Shader.TileMode.CLAMP)
        val reflection = if (dark) 0x18BBA4F3 else 0x6AFFFFFF
        sheen.shader = RadialGradient(
            left + width * 0.21f, top - height * 0.60f, height * 1.18f,
            reflection, reflection and 0xFFFFFF, Shader.TileMode.CLAMP,
        )
        val rimColors = if (dark) intArrayOf(0x88E8DEFF.toInt(), 0x2BC8CDF5, 0x12989FCD, 0x417D85BF)
        else intArrayOf(0xFFFFFFFF.toInt(), 0x9DFFFFFF.toInt(), 0x65FFFFFF, 0xA4F5F4FF.toInt())
        rim.shader = LinearGradient(left, top, left + width * 0.40f, bottom, rimColors,
            floatArrayOf(0f, 0.19f, 0.74f, 1f), Shader.TileMode.CLAMP)
    }

    override fun draw(canvas: Canvas) {
        if (tray.isEmpty) return
        canvas.drawPath(outline, fill)
        canvas.drawPath(outline, sheen)
        canvas.drawPath(edgeOutline, rim)
    }

    override fun setAlpha(alpha: Int) {
        fill.alpha = alpha
        sheen.alpha = alpha
        rim.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        fill.colorFilter = colorFilter
        sheen.colorFilter = colorFilter
        rim.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated by Android")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
