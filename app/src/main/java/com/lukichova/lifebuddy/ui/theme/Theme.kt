package com.lukichova.lifebuddy.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

// ЛР6: власна палітра замість динамічних кольорів Android — застосунок має свій характер.
// outline = колір контурів і «тіні» карток (чорнило у світлій темі, кремовий у темній).
private val LightColors = lightColorScheme(
    // primary Material використовує і для ТЕКСТУ (TextButton, курсор, перемикачі) — тому чорнило, а не ліловий.
    // Ліловий лишається заливкою: primaryContainer, кнопки «Бадді», вибрана вкладка.
    primary = Ink,
    onPrimary = Cream,
    primaryContainer = Lilac,
    onPrimaryContainer = Ink,
    secondary = Mint,
    onSecondary = Ink,
    secondaryContainer = Mint,
    onSecondaryContainer = Ink,
    tertiary = Peach,
    onTertiary = Ink,
    tertiaryContainer = Peach,
    onTertiaryContainer = Ink,
    background = Cream,
    onBackground = Ink,
    surface = Paper,
    onSurface = Ink,
    surfaceVariant = CreamDeep,
    onSurfaceVariant = InkSoft,
    surfaceContainer = Paper,
    surfaceContainerHigh = Paper,
    surfaceContainerHighest = CreamDeep,
    surfaceContainerLow = Cream,
    outline = Ink,
    outlineVariant = CreamDeep,
    error = Alert,
    onError = Paper,
    errorContainer = Rose,
    onErrorContainer = Ink,
)

private val DarkColors = darkColorScheme(
    primary = Lilac,
    onPrimary = Ink,
    primaryContainer = Lilac,
    onPrimaryContainer = Ink,
    secondary = Mint,
    onSecondary = Ink,
    secondaryContainer = Mint,
    onSecondaryContainer = Ink,
    tertiary = Peach,
    onTertiary = Ink,
    tertiaryContainer = Peach,
    onTertiaryContainer = Ink,
    background = NightPaper,
    onBackground = NightLine,
    surface = NightCard,
    onSurface = NightLine,
    surfaceVariant = NightCard,
    onSurfaceVariant = NightLine.copy(alpha = 0.75f),
    surfaceContainer = NightCard,
    surfaceContainerHigh = NightCard,
    surfaceContainerHighest = NightCard,
    surfaceContainerLow = NightPaper,
    outline = NightLine,
    outlineVariant = NightCard,
    error = Rose,
    onError = Ink,
    errorContainer = Rose,
    onErrorContainer = Ink,
)

val BuddyShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun LifeBuddyTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = Typography,
        shapes = BuddyShapes,
        content = content,
    )
}
