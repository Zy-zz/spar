package app.spar

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun TimeRail(day: LocalDate, available: List<LocalDate>, seek: (LocalDate) -> Unit) {
    val c = Ledger.colors
    var jumps by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val rowHeight = 38.dp
    val step = with(density) { rowHeight.toPx() }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val liveDay by rememberUpdatedState(day)
    val onSeek by rememberUpdatedState(seek)
    var travel by remember { mutableFloatStateOf(0f) }
    var settling by remember { mutableStateOf<Job?>(null) }

    fun settle(days: Int) {
        settling?.cancel()
        settling = scope.launch {
            val initial = liveDay
            animate(travel, days * step, animationSpec = spring(dampingRatio = 0.88f, stiffness = 470f)) { value, _ -> travel = value }
            if (days != 0) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onSeek(initial.plusDays(days.toLong()))
            }
            travel = 0f
        }
    }
    fun jump(target: LocalDate) {
        settling?.cancel()
        travel = 0f
        jumps = false
        onSeek(target)
    }
    val rebased = (travel / step).roundToInt()
    val remainder = travel - rebased * step
    val touchedDay = day.plusDays(rebased.toLong())
    val entryDays = remember(available) { available.toSet() }

    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("${touchedDay.year} · 周${weekDay(touchedDay)}", style = LedgerType.mono.copy(fontSize = 11.sp), color = c.faint)
            Text(
                "今天",
                Modifier.clip(Radius.Small).clickable(role = Role.Button) { jump(LocalDate.now()) }
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                style = LedgerType.label.copy(fontSize = 11.sp, letterSpacing = .5.sp), color = c.accent,
            )
        }
        Box(Modifier.fillMaxWidth().padding(top = 2.dp, bottom = Space.s)) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 32.dp).clip(Radius.Small).clickable { jumps = true }
                    .semantics { contentDescription = "快捷跳转" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(dayTitle(touchedDay), style = LedgerType.heading.copy(fontSize = 18.sp, fontFamily = FontFamily.Serif),
                    color = c.ink, maxLines = 1)
                Icon(Icons.Outlined.KeyboardArrowDown, null, tint = c.muted, modifier = Modifier.padding(start = 2.dp).size(15.dp))
            }
            DropdownMenu(expanded = jumps, onDismissRequest = { jumps = false }, shape = Radius.Plaque, containerColor = c.card,
                modifier = Modifier.border(LedgerStroke.card, c.rule, Radius.Plaque)) {
                DropdownMenuItem(text = { Text("上周", style = LedgerType.callout, color = c.ink) }, onClick = { jump(preceding(day, false, available)) })
                DropdownMenuItem(text = { Text("上月", style = LedgerType.callout, color = c.ink) }, onClick = { jump(preceding(day, true, available)) })
            }
        }
        HorizontalDivider(thickness = LedgerStroke.hairline, color = c.rule)
        Box(Modifier.fillMaxWidth().height(rowHeight * 7).clipToBounds().pointerInput(step) {
            val velocity = VelocityTracker()
            detectVerticalDragGestures(
                onDragStart = { settling?.cancel(); velocity.resetTracking() },
                onDragCancel = { settle((travel / step).roundToInt()) },
                onDragEnd = {
                    val glide = (velocity.calculateVelocity().y * 0.075f).coerceIn(-step * 4f, step * 4f)
                    settle(((travel + glide) / step).roundToInt().coerceIn(-18, 18))
                },
            ) { change, delta ->
                change.consume()
                velocity.addPosition(change.uptimeMillis, change.position)
                travel = (travel + delta).coerceIn(-step * 18f, step * 18f)
            }
        }) {
            Box(Modifier.offset(y = rowHeight * 3).fillMaxWidth().height(rowHeight).clip(Radius.Chop).background(c.field.copy(alpha = .75f)))
            for (index in -5..5) {
                val tick = touchedDay.minusDays(index.toLong())
                val distance = abs(index + remainder / step)
                val length = (38f - distance * 8f).coerceAtLeast(8f)
                val selected = index == 0
                Row(
                    Modifier.offset { IntOffset(0, (step * (index + 3) + remainder).roundToInt()) }
                        .fillMaxWidth().height(rowHeight)
                        .clickable { settle(rebased - index) }
                        .semantics { contentDescription = dayTitle(tick); this.selected = selected },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Canvas(Modifier.width(46.dp).height(rowHeight)) {
                        val y = size.height / 2f
                        drawLine(
                            if (selected) c.accent else c.faint.copy(alpha = (.8f - distance * .14f).coerceAtLeast(.22f)),
                            Offset(0f, y), Offset(length.dp.toPx(), y),
                            if (selected) 2.5.dp.toPx() else 1.dp.toPx(), cap = StrokeCap.Round,
                        )
                    }
                    Text(
                        tick.dayOfMonth.toString(),
                        color = if (selected) c.accent else c.muted,
                        style = TextStyleOrSerif(selected),
                    )
                    if (tick in entryDays) Box(Modifier.padding(start = 6.dp).size(4.dp).clip(CircleShape).background(c.seal))
                }
            }
        }
        HorizontalDivider(thickness = LedgerStroke.hairline, color = c.rule)
        Text("上下滑动定位", Modifier.padding(top = 6.dp), style = LedgerType.mono.copy(fontSize = 10.sp, fontWeight = FontWeight.Normal), color = c.faint)
    }
}

private fun TextStyleOrSerif(selected: Boolean) = LedgerType.callout.copy(
    fontFamily = FontFamily.Serif,
    fontSize = if (selected) 19.sp else 13.sp,
    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
    fontFeatureSettings = "tnum",
)

@Composable
internal fun LedgerGlyph(name: String, color: Color = Ledger.colors.ink, size: Dp = 21.dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width / 24f
        fun p(x: Float, y: Float) = Offset(x * w, y * w)
        fun line(vararg points: Pair<Int, Int>) {
            val path = Path().apply {
                points.forEachIndexed { index, (x, y) -> if (index == 0) moveTo(x * w, y * w) else lineTo(x * w, y * w) }
            }
            drawPath(path, color, style = Stroke(1.9f * w, cap = StrokeCap.Round))
        }
        when (name) {
            "more" -> listOf(5f, 12f, 19f).forEach { drawCircle(color, 1.5f * w, center = p(it, 12f)) }
            "map" -> {
                line(3 to 5, 9 to 2, 15 to 5, 21 to 2, 21 to 19, 15 to 22, 9 to 19, 3 to 22, 3 to 5)
                line(9 to 2, 9 to 19); line(15 to 5, 15 to 22)
            }
            "pin" -> {
                val pin = Path().apply {
                    moveTo(12f * w, 22f * w)
                    cubicTo(9f * w, 19f * w, 4f * w, 14f * w, 4f * w, 10f * w)
                    cubicTo(4f * w, 0f, 20f * w, 0f, 20f * w, 10f * w)
                    cubicTo(20f * w, 14f * w, 15f * w, 19f * w, 12f * w, 22f * w)
                }
                drawPath(pin, color, style = Stroke(1.9f * w))
                drawCircle(color, 2.7f * w, p(12f, 10f), style = Stroke(1.7f * w))
            }
            "paw" -> {
                // Plump main pad + 4 fanned tilted toe beans
                val main = Path().apply {
                    moveTo(12f * w, 11.4f * w)
                    cubicTo(15.6f * w, 11.4f * w, 18.6f * w, 14.3f * w, 18.4f * w, 17.6f * w)
                    cubicTo(18.2f * w, 20.1f * w, 15.8f * w, 21.1f * w, 13.7f * w, 20.5f * w)
                    cubicTo(12.6f * w, 20.2f * w, 11.4f * w, 20.2f * w, 10.3f * w, 20.5f * w)
                    cubicTo(8.2f * w, 21.1f * w, 5.8f * w, 20.1f * w, 5.6f * w, 17.6f * w)
                    cubicTo(5.4f * w, 14.3f * w, 8.4f * w, 11.4f * w, 12f * w, 11.4f * w)
                    close()
                }
                drawPath(main, color)
                val toes = listOf(
                    Triple(5.2f, 10.2f, -24f),
                    Triple(9.4f, 6.8f, -9f),
                    Triple(14.6f, 6.8f, 9f),
                    Triple(18.8f, 10.2f, 24f),
                )
                toes.forEach { (cx, cy, deg) ->
                    rotate(deg, p(cx, cy)) {
                        drawOval(color, Offset((cx - 2.1f) * w, (cy - 2.8f) * w), Size(4.2f * w, 5.6f * w))
                    }
                }
            }
            "today" -> { line(5 to 3, 19 to 3); line(12 to 21, 12 to 7); line(7 to 12, 12 to 7, 17 to 12) }
            "locate" -> {
                drawCircle(color, 7f * w, center = p(12f, 12f), style = Stroke(2.0f * w))
                drawCircle(color, 2.5f * w, center = p(12f, 12f))
                line(12 to 1, 12 to 5); line(12 to 19, 12 to 23); line(1 to 12, 5 to 12); line(19 to 12, 23 to 12)
            }
            "time" -> {
                drawCircle(color, 9.5f * w, style = Stroke(1.8f * w))
                line(12 to 6, 12 to 12, 17 to 14)
            }
            "filter" -> { line(4 to 7, 20 to 7); line(7 to 12, 17 to 12); line(10 to 17, 14 to 17) }
            "calendar" -> {
                drawRoundRect(color, p(3.5f, 5f), Size(17f * w, 15.5f * w),
                    androidx.compose.ui.geometry.CornerRadius(2.5f * w), style = Stroke(1.8f * w))
                line(3 to 10, 21 to 10); line(8 to 3, 8 to 6); line(16 to 3, 16 to 6)
            }
            "tag" -> { line(3 to 3, 11 to 3, 22 to 14, 14 to 22, 3 to 11, 3 to 3); drawCircle(color, 1.3f * w, p(7.5f, 7.5f)) }
        }
    }
}
