package com.lukichova.lifebuddy.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lukichova.lifebuddy.ui.theme.Ink
import com.lukichova.lifebuddy.ui.theme.Lilac
import com.lukichova.lifebuddy.ui.theme.Rose

/*
 * ЛР6: мова дизайну «Бадді» — товстий контур, зсунута тверда тінь, пастельні блоки.
 * Контур і тінь беруть колір з colorScheme.outline, тож працюють і в темній темі.
 */

val BuddyShape = RoundedCornerShape(18.dp)
val BuddySmallShape = RoundedCornerShape(12.dp)

/** Контур + тверда тінь, зсунута вправо-вниз. Тінь малюється до вмісту, тож картку не треба обгортати. */
fun Modifier.buddyFrame(
    outline: Color,
    background: Color,
    shape: Shape = BuddyShape,
    shadow: Dp = 4.dp,
    stroke: Dp = 2.dp,
): Modifier = this
    .drawBehind {
        if (shadow > 0.dp) {
            val o = shadow.toPx()
            val outlineShape = shape.createOutline(size, layoutDirection, this)
            translate(o, o) { drawOutline(outlineShape, outline) }
        }
    }
    .clip(shape)
    .background(background)
    .border(stroke, outline, shape)

/** Картка «Бадді». */
@Composable
fun BuddyCard(
    modifier: Modifier = Modifier,
    background: Color = MaterialTheme.colorScheme.surface,
    shadow: Dp = 4.dp,
    contentPadding: PaddingValues = PaddingValues(14.dp),
    content: @Composable () -> Unit,
) {
    // колір тексту за замовчуванням: темний на пастелі, звичайний на картці теми
    val contentColor = if (background.luminance() > 0.4f) Ink else MaterialTheme.colorScheme.onSurface
    Box(
        modifier
            .buddyFrame(MaterialTheme.colorScheme.outline, background, shadow = shadow)
            .padding(contentPadding),
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) { content() }
    }
}

/** Головна кнопка: заливка, контур, тверда тінь. */
@Composable
fun BuddyButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    container: Color = MaterialTheme.colorScheme.primaryContainer,
    content: @Composable RowScope.() -> Unit,
) {
    val outline = MaterialTheme.colorScheme.outline
    // на пастелі текст темний; на темній картці (container = surface у темній темі) — світлий
    val textColor = if (container.luminance() > 0.4f) Ink else MaterialTheme.colorScheme.onSurface
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = BuddySmallShape,
        border = BorderStroke(2.dp, if (enabled) outline else outline.copy(alpha = 0.3f)),
        colors = ButtonDefaults.buttonColors(
            containerColor = container,
            contentColor = textColor,
            disabledContainerColor = container.copy(alpha = 0.35f),
            disabledContentColor = textColor.copy(alpha = 0.45f),
        ),
        elevation = null,
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
        modifier = modifier.drawBehind {
            if (enabled) {
                val o = 3.dp.toPx()
                drawRoundRect(outline, topLeft = Offset(o, o), size = size, cornerRadius = CornerRadius(12.dp.toPx()))
            }
        },
        content = content,
    )
}

/** Другорядна кнопка: лише контур. */
@Composable
fun BuddyOutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = BuddySmallShape,
        border = BorderStroke(2.dp, MaterialTheme.colorScheme.outline.copy(alpha = if (enabled) 1f else 0.3f)),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
        modifier = modifier,
        content = content,
    )
}

/** Маленька пастельна мітка з контуром. Текст на пастелі завжди темний. */
@Composable
fun BuddyTag(text: String, color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(color)
            .border(2.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(text, style = MaterialTheme.typography.labelSmall, color = Ink)
    }
}

/** Блок з великим числом (зведення дня). */
@Composable
fun StatBlock(value: String, label: String, color: Color, modifier: Modifier = Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(color)
            .border(2.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(16.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(value, style = MaterialTheme.typography.titleLarge, color = Ink)
        Text(label, style = MaterialTheme.typography.labelMedium, color = Ink)
    }
}

/** Маскот Бадді — робот з концепту ЛР1. happy = false — стурбований (день перевантажений). */
@Composable
fun BuddyMascot(modifier: Modifier = Modifier, size: Dp = 64.dp, happy: Boolean = true, eyes: Color = Lilac) {
    val outline = MaterialTheme.colorScheme.outline
    val body = MaterialTheme.colorScheme.surface
    Canvas(modifier.size(size).semantics { contentDescription = "Бадді" }) {
        val w = this.size.width
        val s = w / 64f
        val stroke = Stroke(width = 2.5f * s)
        // антена
        drawLine(outline, Offset(32 * s, 10 * s), Offset(32 * s, 3 * s), strokeWidth = 2.5f * s)
        drawCircle(Rose, radius = 3.2f * s, center = Offset(32 * s, 3.5f * s))
        drawCircle(outline, radius = 3.2f * s, center = Offset(32 * s, 3.5f * s), style = Stroke(2f * s))
        // голова
        drawRoundRect(body, Offset(6 * s, 10 * s), Size(52 * s, 40 * s), CornerRadius(16 * s))
        drawRoundRect(outline, Offset(6 * s, 10 * s), Size(52 * s, 40 * s), CornerRadius(16 * s), style = stroke)
        // екран-обличчя
        drawRoundRect(Ink, Offset(13 * s, 17 * s), Size(38 * s, 25 * s), CornerRadius(10 * s))
        drawCircle(eyes, radius = 4 * s, center = Offset(24 * s, 27 * s))
        drawCircle(eyes, radius = 4 * s, center = Offset(40 * s, 27 * s))
        if (happy) {
            drawArc(eyes, 20f, 140f, false, Offset(26 * s, 30 * s), Size(12 * s, 7 * s),
                style = Stroke(2.2f * s, cap = StrokeCap.Round))
        } else {
            drawLine(eyes, Offset(27 * s, 36 * s), Offset(37 * s, 36 * s), strokeWidth = 2.2f * s, cap = StrokeCap.Round)
        }
        // тіло
        drawRoundRect(body, Offset(18 * s, 52 * s), Size(28 * s, 11 * s), CornerRadius(6 * s))
        drawRoundRect(outline, Offset(18 * s, 52 * s), Size(28 * s, 11 * s), CornerRadius(6 * s), style = stroke)
    }
}

/** Репліка Бадді: маскот + «бульбашка» з текстом. */
@Composable
fun BuddySays(text: String, modifier: Modifier = Modifier, happy: Boolean = true, footer: String? = null) {
    Row(modifier, verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        BuddyMascot(size = 60.dp, happy = happy)
        Column(
            Modifier
                .weight(1f)
                .buddyFrame(
                    MaterialTheme.colorScheme.outline,
                    MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomEnd = 18.dp, bottomStart = 4.dp),
                    shadow = 3.dp,
                )
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            if (footer != null) {
                Text(footer, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}


/** Кольори полів вводу «Бадді»: контур теми, сіра підказка (щоб не плутати з уже введеним текстом). */
@Composable
fun buddyFieldColors(): TextFieldColors {
    val c = MaterialTheme.colorScheme
    val hint = c.onSurface.copy(alpha = 0.42f)
    return OutlinedTextFieldDefaults.colors(
        focusedBorderColor = c.outline,
        unfocusedBorderColor = c.outline.copy(alpha = 0.6f),
        focusedLabelColor = c.onSurface,
        unfocusedLabelColor = c.onSurface.copy(alpha = 0.7f),
        focusedPlaceholderColor = hint,
        unfocusedPlaceholderColor = hint,
        disabledPlaceholderColor = hint.copy(alpha = 0.25f),
        cursorColor = c.onSurface,
        focusedTextColor = c.onSurface,
        unfocusedTextColor = c.onSurface,
    )
}
