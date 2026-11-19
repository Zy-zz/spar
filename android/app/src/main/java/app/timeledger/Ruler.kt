package app.timeledger

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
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
    val colors = MaterialTheme.colorScheme
    var jumps by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val step = with(density) { 44.dp.toPx() }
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
    Row(Modifier.width(142.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.weight(1f)) {
            Column(
                Modifier.fillMaxWidth().height(47.dp).clickable { jumps = true }.semantics { contentDescription = "快捷跳转" },
                verticalArrangement = Arrangement.Center,
            ) {
                Text("${dayTitle(touchedDay)} ⌄", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text("${touchedDay.year} · 星期${weekDay(touchedDay)}", color = colors.onSurfaceVariant, fontSize = 10.sp)
            }
            DropdownMenu(expanded = jumps, onDismissRequest = { jumps = false }) {
                DropdownMenuItem(text = { Text("上周") }, onClick = { jump(preceding(day, false, available)) })
                DropdownMenuItem(text = { Text("上月") }, onClick = { jump(preceding(day, true, available)) })
            }
        }
        LedgerIcon("回到今天", { jump(LocalDate.now()) }) { LedgerGlyph("today", colors.onSurfaceVariant, 17.dp) }
    }
    Box(Modifier.width(111.dp).height(308.dp).clipToBounds().pointerInput(step) {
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
        for (index in -5..5) {
            val tick = touchedDay.minusDays(index.toLong())
            val distance = abs(index + remainder / step)
            val length = (52f - distance * 12f).coerceAtLeast(9f)
            val selected = index == 0
            Row(
                Modifier.offset { IntOffset(0, (step * (index + 3) + remainder).roundToInt()) }
                    .fillMaxWidth().height(44.dp)
                    .clickable { settle(rebased - index) }
                    .semantics { contentDescription = dayTitle(tick); this.selected = selected },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Canvas(Modifier.width(64.dp).height(44.dp)) {
                    val y = size.height / 2f
                    drawLine(if (selected) colors.onSurface else colors.onSurfaceVariant.copy(alpha = .58f),
                        Offset(0f, y), Offset(length.dp.toPx(), y), if (selected) 4.dp.toPx() else 2.dp.toPx())
                    drawLine(colors.onSurfaceVariant.copy(alpha = .34f), Offset(0f, size.height - .5.dp.toPx()),
                        Offset(8.dp.toPx(), size.height - .5.dp.toPx()), 1.dp.toPx())
                }
                Text(tick.dayOfMonth.toString(), color = if (selected) colors.onSurface else colors.onSurfaceVariant,
                    fontSize = if (selected) 17.sp else 14.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
                if (tick in entryDays) Text("·", Modifier.padding(start = 5.dp), color = colors.primary, fontSize = 18.sp)
            }
        }
    }
}

@Composable
internal fun WheelRuler(count: Int, value: Int, label: (Int) -> String, change: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val pager = rememberPagerState(initialPage = value.coerceIn(0, count - 1), pageCount = { count })
    val scope = rememberCoroutineScope()
    val onChange by rememberUpdatedState(change)
    LaunchedEffect(pager.settledPage) { onChange(pager.settledPage) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        HorizontalPager(
            state = pager, pageSize = PageSize.Fixed(44.dp), contentPadding = PaddingValues(horizontal = ((maxWidth - 44.dp) / 2).coerceAtLeast(0.dp)),
        ) { page ->
            val selected = pager.currentPage == page
            Column(
                Modifier.height(62.dp).width(44.dp).clickable { scope.launch { pager.animateScrollToPage(page) } }
                    .semantics { contentDescription = label(page); this.selected = selected },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Canvas(Modifier.size(16.dp, 21.dp)) {
                    val color = if (selected) colors.primary else colors.onSurfaceVariant.copy(alpha = .48f)
                    drawLine(color, Offset(size.width / 2, if (selected) 0f else 5.dp.toPx()),
                        Offset(size.width / 2, size.height), if (selected) 2.dp.toPx() else 1.dp.toPx())
                }
                Text(label(page), color = if (selected) colors.primary else colors.onSurfaceVariant, fontSize = 13.sp)
            }
        }
    }
}

@Composable
internal fun LedgerGlyph(name: String, color: Color = MaterialTheme.colorScheme.onSurface, size: Dp = 21.dp) {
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
            "tag" -> { line(3 to 3, 11 to 3, 22 to 14, 14 to 22, 3 to 11, 3 to 3); drawCircle(color, 1.3f * w, p(7.5f, 7.5f)) }
        }
    }
}
