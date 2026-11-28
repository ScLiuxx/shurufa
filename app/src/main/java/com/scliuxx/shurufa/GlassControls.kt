package com.scliuxx.shurufa

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight

// Preserves the rounded lenses and backing layers from the Apache-2.0 Backdrop Catalog examples.
// Compose's controls handle focus, touch targets, and accessibility in this implementation.
@Composable
internal fun GlassButton(text: String, backdrop: Backdrop, glass: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 1.035f else 1f,
        spring(dampingRatio = 0.8f, stiffness = 650f), label = "glass button press")
    Box(
        Modifier.graphicsLayer { scaleX = scale; scaleY = scale }
            .glassSurface(backdrop, glass, colors.secondaryContainer, 26,
                tintAlpha = if (pressed) 0.45f else 0.30f)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = colors.onSurface, style = MaterialTheme.typography.labelLarge)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GlassHeightSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    backdrop: Backdrop,
    glass: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val dragging by interaction.collectIsDraggedAsState()
    val track = rememberLayerBackdrop()
    val thumbBackdrop = rememberCombinedBackdrop(backdrop, track)
    val capsule = RoundedCornerShape(50)
    val range = 0.85f..1.15f
    val fraction = ((value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)

    Slider(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "键盘高度" },
        valueRange = range,
        steps = 5,
        interactionSource = interaction,
        thumb = {
            val width by animateDpAsState(if (dragging) 33.dp else 26.dp, label = "slider lens width")
            Box(
                Modifier.size(width, 22.dp)
                    .glassSurface(thumbBackdrop, glass, colors.primary, 12, tintAlpha = 0.40f),
            )
        },
        track = {
            Box(
                (if (glass) Modifier.layerBackdrop(track) else Modifier)
                    .fillMaxWidth().height(6.dp).clip(capsule)
                    .background(colors.outline.copy(alpha = 0.38f)),
            ) {
                Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(colors.primary))
            }
        },
    )
}

@Composable
internal fun GlassToggle(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    backdrop: Backdrop,
    glass: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    val track = rememberLayerBackdrop()
    val thumbBackdrop = rememberCombinedBackdrop(backdrop, track)
    val interaction = remember { MutableInteractionSource() }
    val dragging by interaction.collectIsDraggedAsState()
    val density = LocalDensity.current.density
    var dragPosition by remember { mutableFloatStateOf(if (checked) 30f else 2f) }
    val drag = rememberDraggableState { delta -> dragPosition = (dragPosition + delta / density).coerceIn(2f, 30f) }
    val offset by animateDpAsState(if (dragging) dragPosition.dp else if (checked) 30.dp else 2.dp, label = "learning switch")
    Box(
        Modifier.size(64.dp, 48.dp)
            .semantics { contentDescription = label }
            .toggleable(checked, interactionSource = interaction, indication = null, role = Role.Switch, onValueChange = onCheckedChange)
            .draggable(drag, Orientation.Horizontal, interactionSource = interaction,
                onDragStarted = { dragPosition = if (checked) 30f else 2f },
                onDragStopped = { onCheckedChange(dragPosition >= 16f) }),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            (if (glass) Modifier.layerBackdrop(track) else Modifier)
                .size(64.dp, 28.dp)
                .background(if (checked) colors.primary else colors.outline.copy(alpha = 0.43f),
                    RoundedCornerShape(14.dp)),
        )
        Box(
            Modifier.offset(x = offset).size(32.dp, 24.dp)
                .glassSurface(thumbBackdrop, glass, colors.surface, 14, tintAlpha = 0.48f),
        )
    }
}

internal fun Modifier.glassSurface(
    backdrop: Backdrop,
    glass: Boolean,
    tint: Color,
    radius: Int,
    tintAlpha: Float = 0.30f,
): Modifier {
    val shape = RoundedCornerShape(radius.dp)
    if (!glass) return background(tint, shape).clip(shape)
    return drawBackdrop(
        backdrop = backdrop,
        shape = { shape },
        effects = {
            vibrancy()
            blur(3.dp.toPx())
            lens(12.dp.toPx(), 24.dp.toPx())
        },
        highlight = { Highlight.Ambient },
        shadow = { null },
        onDrawSurface = { drawRect(tint.copy(alpha = tintAlpha)) },
    ).border(1.dp, Color.White.copy(alpha = 0.18f), shape).clip(shape)
}
