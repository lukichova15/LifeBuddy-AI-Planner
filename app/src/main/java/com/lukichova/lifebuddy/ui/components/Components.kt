package com.lukichova.lifebuddy.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Canvas
import com.lukichova.lifebuddy.model.Category
import com.lukichova.lifebuddy.model.EnergyPoint
import com.lukichova.lifebuddy.model.Load
import com.lukichova.lifebuddy.model.PlanTask
import com.lukichova.lifebuddy.model.PlanWarning
import com.lukichova.lifebuddy.model.TaskType
import com.lukichova.lifebuddy.model.WarningLevel

fun loadColor(load: Load): Color = when (load) {
    Load.LOW -> Color(0xFF66BB6A)
    Load.MEDIUM -> Color(0xFFFFA726)
    Load.HIGH -> Color(0xFFEF5350)
}

fun loadLabel(load: Load): String = when (load) {
    Load.LOW -> "Легке"
    Load.MEDIUM -> "Середнє"
    Load.HIGH -> "Високе"
}

fun categoryEmoji(task: PlanTask): String {
    if (task.category == Category.FREE) return "☕"
    if (task.type == TaskType.REST) return "🌿"
    return when (task.category) {
        Category.FOOD -> "🍽"
        Category.SLEEP -> "😴"
        Category.REST -> "🌿"
        Category.WORK -> "💼"
        Category.STUDY -> "📚"
        Category.CHORES -> "🧺"
        Category.COMMUTE -> "🚶"
        Category.HYGIENE -> "🚿"
        Category.LEISURE -> "🎨"
        Category.FREE -> "☕"
        Category.OTHER -> "📌"
    }
}

@Composable
fun TaskCard(task: PlanTask, onClick: () -> Unit) {
    val container = when {
        task.overflow -> MaterialTheme.colorScheme.errorContainer
        task.type == TaskType.REST -> MaterialTheme.colorScheme.secondaryContainer
        task.type == TaskType.FIXED -> MaterialTheme.colorScheme.surfaceVariant
        else -> MaterialTheme.colorScheme.surface
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = container),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    ) {
        Row(Modifier.height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(6.dp).fillMaxHeight().background(loadColor(task.load)))
            Column(Modifier.padding(12.dp).width(52.dp)) {
                Text(task.start, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(task.end, style = MaterialTheme.typography.bodySmall)
            }
            Text(categoryEmoji(task), style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.padding(vertical = 12.dp).padding(end = 12.dp).weight(1f)) {
                Text(task.title, style = MaterialTheme.typography.bodyLarge)
                val details = if (task.category == Category.FREE) {
                    listOf("${task.durationMin} хв", "відпочинь або зроби щось наперед")
                } else buildList {
                    add(if (task.type == TaskType.FIXED) "Фіксована" else "${task.durationMin} хв")
                    if (task.type != TaskType.REST) add(loadLabel(task.load).lowercase() + " навантаження")
                    if (task.compressed && task.originalDuration != null) add("скорочено з ${task.originalDuration} хв")
                    if (task.overflow) add("після часу сну")
                    if (task.edited) add("✏️ змінено")
                }
                Text(
                    details.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun WarningCard(warning: PlanWarning) {
    val (emoji, container) = when (warning.level) {
        WarningLevel.CRITICAL -> "⛔" to MaterialTheme.colorScheme.errorContainer
        WarningLevel.WARNING -> "⚠️" to Color(0x33FFA726)
        WarningLevel.INFO -> "💡" to MaterialTheme.colorScheme.surfaceVariant
    }
    Card(colors = CardDefaults.cardColors(containerColor = container), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp)) {
            Text(emoji)
            Spacer(Modifier.width(10.dp))
            Text(warning.text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** Графік прогнозу енергії. Червона зона — нижче 30%. */
@Composable
fun EnergyChart(points: List<EnergyPoint>, modifier: Modifier = Modifier) {
    val lineColor = MaterialTheme.colorScheme.primary
    val fillColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val lowZone = Color(0x26EF5350)
    Column(modifier) {
        Canvas(Modifier.fillMaxWidth().height(180.dp)) {
            if (points.size < 2) return@Canvas
            val w = size.width
            val h = size.height
            drawRect(lowZone, topLeft = Offset(0f, h * 0.7f), size = Size(w, h * 0.3f))
            listOf(0.25f, 0.5f, 0.75f).forEach { y ->
                drawLine(gridColor, Offset(0f, h * y), Offset(w, h * y), strokeWidth = 1f)
            }
            val line = Path()
            val area = Path()
            points.forEachIndexed { i, p ->
                val x = w * i / (points.size - 1)
                val y = h * (1f - p.level.coerceIn(0, 100) / 100f)
                if (i == 0) {
                    line.moveTo(x, y)
                    area.moveTo(x, h)
                    area.lineTo(x, y)
                } else {
                    line.lineTo(x, y)
                    area.lineTo(x, y)
                }
            }
            area.lineTo(w, h)
            area.close()
            drawPath(area, fillColor)
            drawPath(line, lineColor, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round))
        }
        if (points.size >= 2) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                listOf(points.first(), points[points.size / 2], points.last()).forEach {
                    Text(it.time, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}
