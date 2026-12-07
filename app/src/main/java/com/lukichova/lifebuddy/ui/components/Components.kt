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
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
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
import com.lukichova.lifebuddy.ui.theme.CreamDeep
import com.lukichova.lifebuddy.ui.theme.Ink
import com.lukichova.lifebuddy.ui.theme.Lemon
import com.lukichova.lifebuddy.ui.theme.Lilac
import com.lukichova.lifebuddy.ui.theme.Mint
import com.lukichova.lifebuddy.ui.theme.Paper
import com.lukichova.lifebuddy.ui.theme.Peach
import com.lukichova.lifebuddy.ui.theme.Rose
import com.lukichova.lifebuddy.ui.theme.Sky

fun loadColor(load: Load): Color = when (load) {
    Load.LOW -> Color(0xFF4CAF7A)
    Load.MEDIUM -> Color(0xFFF2A33A)
    Load.HIGH -> Color(0xFFE5533D)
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

/** ЛР6: пастельний колір категорії для мітки справи. */
fun categoryColor(task: PlanTask): Color = when {
    task.overflow -> Rose
    task.category == Category.FREE -> Paper
    task.type == TaskType.REST || task.category == Category.REST -> Mint
    else -> when (task.category) {
        Category.FOOD, Category.HYGIENE, Category.SLEEP -> Mint
        Category.WORK, Category.STUDY -> Lilac
        Category.CHORES -> Peach
        Category.COMMUTE -> Sky
        Category.LEISURE -> Lemon
        else -> CreamDeep
    }
}

fun categoryLabel(task: PlanTask): String = when {
    task.category == Category.FREE -> "вільно"
    task.type == TaskType.REST -> "відпочинок"
    else -> when (task.category) {
        Category.FOOD -> "їжа"
        Category.SLEEP -> "сон"
        Category.REST -> "відпочинок"
        Category.WORK -> "робота"
        Category.STUDY -> "навчання"
        Category.CHORES -> "побут"
        Category.COMMUTE -> "дорога"
        Category.HYGIENE -> "догляд"
        Category.LEISURE -> "дозвілля"
        Category.FREE -> "вільно"
        Category.OTHER -> "справа"
    }
}

@Composable
fun TaskCard(task: PlanTask, address: String? = null, travel: String? = null, onClick: () -> Unit) {
    val outline = MaterialTheme.colorScheme.outline
    val isFree = task.category == Category.FREE
    val isCommute = task.category == Category.COMMUTE
    val background = when {
        task.overflow -> Rose
        isFree || isCommute -> MaterialTheme.colorScheme.background
        else -> MaterialTheme.colorScheme.surface
    }
    val onBackground = if (task.overflow) Ink else MaterialTheme.colorScheme.onSurface
    // вільний час і дорога — «легші» картки без тіні, щоб справи виділялися
    val frame = if (isFree || isCommute) {
        Modifier.clip(BuddyShape).background(background).border(2.dp, outline.copy(alpha = 0.45f), BuddyShape)
    } else {
        Modifier.buddyFrame(outline, background, shadow = if (task.type == TaskType.FIXED) 4.dp else 3.dp)
    }
    Row(
        Modifier.fillMaxWidth().then(frame).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.width(48.dp)) {
            Text(task.start, style = MaterialTheme.typography.titleSmall, color = onBackground)
            Text(task.end, style = MaterialTheme.typography.bodySmall, color = onBackground.copy(alpha = 0.7f))
        }
        Box(
            Modifier.size(width = 6.dp, height = 36.dp).clip(RoundedCornerShape(3.dp)).background(loadColor(task.load)),
        )
        Column(Modifier.weight(1f)) {
            Text(
                (if (task.type == TaskType.FIXED) "📌 " else "") + task.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (isFree || isCommute) FontWeight.Medium else FontWeight.Bold,
                color = onBackground,
            )
            val details = if (isFree) {
                listOf("${task.durationMin} хв", "відпочинь або зроби щось наперед")
            } else buildList {
                add("${task.durationMin} хв")
                if (task.type == TaskType.FIXED) add("фіксована")
                if (task.type != TaskType.REST && !isCommute) add(loadLabel(task.load).lowercase() + " навантаження")
                if (task.compressed && task.originalDuration != null) add("скорочено з ${task.originalDuration} хв")
                if (task.overflow) add("після часу сну")
                if (task.edited) add("✏️ змінено")
            }
            Text(details.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                color = onBackground.copy(alpha = 0.75f))
            if (!travel.isNullOrBlank()) {
                Text(travel, style = MaterialTheme.typography.bodySmall, color = onBackground, maxLines = 1)
            }
            if (!address.isNullOrBlank()) {
                Text("📍 $address", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium,
                    color = onBackground, maxLines = 2)
            }
        }
        BuddyTag(categoryEmoji(task) + " " + categoryLabel(task), categoryColor(task))
    }
}

@Composable
fun WarningCard(warning: PlanWarning) {
    val (emoji, container) = when (warning.level) {
        WarningLevel.CRITICAL -> "⛔" to Rose
        WarningLevel.WARNING -> "⚠️" to Lemon
        WarningLevel.INFO -> "💡" to Sky
    }
    Row(
        Modifier.fillMaxWidth()
            .clip(BuddyShape)
            .background(container)
            .border(2.dp, MaterialTheme.colorScheme.outline, BuddyShape)
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(emoji)
        Text(warning.text, style = MaterialTheme.typography.bodyMedium, color = Ink)
    }
}

/** Графік прогнозу енергії. Червона зона — нижче 30%. */
@Composable
fun EnergyChart(points: List<EnergyPoint>, modifier: Modifier = Modifier) {
    val lineColor = MaterialTheme.colorScheme.outline
    val fillColor = Lilac.copy(alpha = 0.55f)
    val gridColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.15f)
    val lowZone = Rose.copy(alpha = 0.45f)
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
