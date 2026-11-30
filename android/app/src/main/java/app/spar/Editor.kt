package app.spar

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.PopupProperties
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale

private const val DayMillis = 86_400_000L

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RecordEditor(store: LedgerStore, initial: LedgerRecord, revision: Int?, close: () -> Unit, saved: (String) -> Unit) {
    val c = Ledger.colors
    var draft by remember(initial.id) { mutableStateOf(initial) }
    var manualBrand by remember(initial.id) { mutableStateOf(revision != null) }
    var brandOptions by remember { mutableStateOf(false) }
    var showAllBrands by remember { mutableStateOf(false) }
    var picker by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    fun save() {
        runCatching {
            if (store.save(draft, revision)) saved(draft.id) else error = "至少写下一项再保存"
        }.onFailure { error = it.message ?: "暂时无法保存" }
    }
    Column(Modifier.fillMaxWidth().fillMaxHeight(.91f).imePadding().verticalScroll(rememberScrollState())) {
        SheetHeader(if (revision == null) "新记录" else "编辑记录", close, action = "保存", submit = ::save)
        Column(Modifier.fillMaxWidth().padding(horizontal = Space.page)) {
            val day = LocalDate.parse(draft.day)
            LedgerChip("${dayTitle(day)} · 周${weekDay(day)}${if (day.year != LocalDate.now().year) " · ${day.year}" else ""}",
                "calendar", true, { picker = "date"; brandOptions = false })
            WritingField(draft.product, "写下产品…", {
                val product = it.take(160)
                draft = draft.copy(product = product,
                    brand = if (manualBrand) draft.brand else store.state.brand(product).orEmpty())
                brandOptions = false
            }, Modifier.fillMaxWidth().padding(top = Space.l), LedgerType.title, single = true, label = "产品")
            HorizontalDivider(Modifier.padding(top = Space.s), LedgerStroke.hairline, c.rule)
            Box(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                    SectionLabel("品牌", Modifier.width(52.dp))
                    WritingField(draft.brand, "可选", {
                        draft = draft.copy(brand = it.take(160)); manualBrand = true
                        showAllBrands = false; brandOptions = true
                    }, Modifier.weight(1f), LedgerType.body, single = true, label = "品牌")
                    LedgerIcon("历史品牌", { showAllBrands = true; brandOptions = !brandOptions }) {
                        Icon(Icons.Outlined.KeyboardArrowDown, null, tint = c.muted, modifier = Modifier.size(20.dp))
                    }
                }
                val candidates = store.state.brands(if (showAllBrands) "" else draft.brand).take(7)
                DropdownMenu(
                    expanded = brandOptions && candidates.isNotEmpty(), onDismissRequest = { brandOptions = false },
                    properties = PopupProperties(focusable = false), shape = Radius.Card, containerColor = c.card,
                    shadowElevation = 10.dp, tonalElevation = 0.dp,
                    modifier = Modifier.border(LedgerStroke.card, c.rule, Radius.Card),
                ) {
                    candidates.forEach { brand ->
                        DropdownMenuItem(text = { Text(brand, style = LedgerType.body, color = c.ink) }, onClick = {
                            draft = draft.copy(brand = brand); manualBrand = true; brandOptions = false
                        })
                    }
                }
            }
            HorizontalDivider(thickness = LedgerStroke.hairline, color = c.rule)
            Box(Modifier.padding(top = Space.l).fillMaxWidth().clip(Radius.Card).background(c.field).padding(Space.m)) {
                WritingField(draft.review, "写下感受…", { draft = draft.copy(review = it.take(8000)); brandOptions = false },
                    Modifier.fillMaxWidth().heightIn(min = 96.dp), LedgerType.body, label = "评价")
            }
            Row(Modifier.fillMaxWidth().padding(top = Space.m), verticalAlignment = Alignment.CenterVertically) {
                SectionLabel("评分", Modifier.width(52.dp))
                Row(Modifier.offset(x = -10.dp)) { for (score in 1..5) {
                    val on = (draft.score ?: 0) >= score
                    Box(
                        Modifier.size(44.dp).clip(CircleShape).clickable {
                            draft = draft.copy(score = if (draft.score == score) null else score)
                        }.semantics { contentDescription = if (draft.score == score) "清除评分" else "$score 分" },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Star, null, tint = if (on) c.seal else c.seal.copy(alpha = .2f), modifier = Modifier.size(24.dp)) }
                } }
            }
            FlowRow(
                Modifier.fillMaxWidth().padding(top = Space.m),
                horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s),
            ) {
                val place = if (draft.place.isNotBlank()) draft.place else if (draft.point != null) "已落点" else null
                LedgerChip(place ?: "地点", "pin", place != null, { picker = "place" })
                val category = store.state.category(draft.categoryID)?.name
                LedgerChip(category ?: "品类", "tag", category != null, { picker = "category" })
                LedgerChip(draft.time.ifBlank { "时间" }, "time", draft.time.isNotBlank(), { picker = "time" })
            }
            error?.let { ErrorText(it, Modifier.padding(top = Space.m)) }
            Box(Modifier.height(Space.xl))
        }
    }
    when (picker) {
        "date" -> LedgerDatePicker(LocalDate.parse(draft.day), close = { picker = null }) {
            draft = draft.copy(day = it.toString()); picker = null
        }
        "time" -> LedgerTimePicker(draft.time, close = { picker = null }) { draft = draft.copy(time = it); picker = null }
        "category" -> LedgerSheet({ picker = null }) {
            SheetHeader("品类", { picker = null }, cancel = "返回")
            CategoryChoices(store, draft.categoryID) { draft = draft.copy(categoryID = it); picker = null }
        }
        "place" -> LedgerSheet({ picker = null }) {
            PlacePicker(draft, close = { picker = null }) { name, point ->
                draft = draft.copy(place = name, point = point); picker = null
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LedgerDatePicker(initial: LocalDate, close: () -> Unit, pick: (LocalDate) -> Unit) {
    val c = Ledger.colors
    val state = rememberDatePickerState(initialSelectedDateMillis = initial.toEpochDay() * DayMillis)
    val colors = DatePickerDefaults.colors(
        containerColor = c.card, titleContentColor = c.muted, headlineContentColor = c.ink,
        weekdayContentColor = c.muted, subheadContentColor = c.muted, navigationContentColor = c.ink,
        yearContentColor = c.ink, currentYearContentColor = c.accent, selectedYearContentColor = c.onInk,
        selectedYearContainerColor = c.accent, dayContentColor = c.ink, selectedDayContentColor = c.onInk,
        selectedDayContainerColor = c.accent, todayContentColor = c.accent, todayDateBorderColor = c.accent,
        dividerColor = c.rule,
    )
    DatePickerDialog(
        onDismissRequest = close, colors = colors, shape = Radius.Large, tonalElevation = 0.dp,
        confirmButton = {
            Box(Modifier.height(44.dp), contentAlignment = Alignment.Center) {
                InkPill("确定", {
                    state.selectedDateMillis?.let { pick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) } ?: close()
                })
            }
        },
        dismissButton = { QuietButton("取消", close) },
    ) {
        DatePicker(
            state, colors = colors, showModeToggle = false,
            title = { Text("日期", Modifier.padding(start = Space.xl, top = Space.l, bottom = Space.s), style = LedgerType.label, color = c.faint) },
            headline = {
                val chosen = state.selectedDateMillis?.let { Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() }
                Text(chosen?.let { "${it.year}年${dayTitle(it)} 周${weekDay(it)}" } ?: "选择日期",
                    Modifier.padding(start = Space.xl, bottom = Space.m), style = LedgerType.title, color = c.ink)
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LedgerTimePicker(current: String, close: () -> Unit, pick: (String) -> Unit) {
    val c = Ledger.colors
    val state = rememberTimePickerState(
        initialHour = current.substringBefore(":").toIntOrNull() ?: 12,
        initialMinute = current.substringAfter(":").toIntOrNull() ?: 0, is24Hour = true,
    )
    LedgerSheet(close) {
        SheetHeader("时间", close, action = "完成", submit = {
            pick(String.format(Locale.ROOT, "%02d:%02d", state.hour, state.minute))
        })
        Column(Modifier.fillMaxWidth().padding(horizontal = Space.page, vertical = Space.m), horizontalAlignment = Alignment.CenterHorizontally) {
            TimePicker(state, colors = TimePickerDefaults.colors(
                clockDialColor = c.field, clockDialSelectedContentColor = c.onInk, clockDialUnselectedContentColor = c.ink,
                selectorColor = c.accent, containerColor = c.card,
                timeSelectorSelectedContainerColor = c.accent, timeSelectorUnselectedContainerColor = c.field,
                timeSelectorSelectedContentColor = c.onInk, timeSelectorUnselectedContentColor = c.ink,
                periodSelectorBorderColor = c.rule, periodSelectorSelectedContainerColor = c.sealSoft,
                periodSelectorSelectedContentColor = c.seal, periodSelectorUnselectedContentColor = c.muted,
            ))
            if (current.isNotBlank()) QuietButton("清除时间", { pick("") }, color = c.seal)
            Box(Modifier.height(Space.l))
        }
    }
}

@Composable
private fun WritingField(
    value: String, placeholder: String, change: (String) -> Unit, modifier: Modifier, style: TextStyle,
    single: Boolean = false, label: String = placeholder,
) {
    val c = Ledger.colors
    BasicTextField(
        value, change, modifier.semantics { contentDescription = label }, singleLine = single,
        textStyle = style.copy(color = c.ink), cursorBrush = SolidColor(c.accent),
    ) { text ->
        Box { if (value.isEmpty()) Text(placeholder, style = style, color = c.faint, maxLines = 1, overflow = TextOverflow.Ellipsis); text() }
    }
}

@Composable
private fun PlacePicker(draft: LedgerRecord, close: () -> Unit, save: (String, LedgerPoint?) -> Unit) {
    val context = LocalContext.current
    val c = Ledger.colors
    var point by remember { mutableStateOf(draft.point) }
    var focus by remember { mutableStateOf(draft.point) }
    var place by remember { mutableStateOf(draft.place) }
    var suggestedPoint by remember { mutableStateOf<LedgerPoint?>(null) }
    var warning by remember { mutableStateOf<String?>(null) }
    var changeCount by remember { mutableIntStateOf(0) }
    fun mark(picked: LedgerPoint) {
        point = picked
        suggestedPoint = picked
        warning = null
    }
    val locate = rememberLocator({ focus = it; mark(it) }, { warning = it })
    LaunchedEffect(suggestedPoint) {
        val at = suggestedPoint ?: return@LaunchedEffect
        val edit = changeCount
        val name = namePoint(context, at)
        if (point == at && changeCount == edit && name.isNotBlank()) place = name
    }
    Column(Modifier.fillMaxHeight(.86f).fillMaxWidth().imePadding()) {
        SheetHeader("地点", close, action = "完成", submit = { save(place.trim(), point) })
        Column(Modifier.weight(1f).padding(horizontal = Space.page)) {
            LedgerField(place, { place = it.take(200); changeCount += 1 }, "地点名称", Modifier.fillMaxWidth())
            Box(Modifier.padding(top = Space.m).fillMaxWidth().weight(1f).clip(Radius.Card).border(LedgerStroke.card, c.rule, Radius.Card)) {
                LedgerMapSurface(listOfNotNull(point?.let { MapDot("chosen", it, "") }), focus, pick = ::mark, selectedId = if (point != null) "chosen" else null)
                Box(Modifier.align(Alignment.BottomEnd).padding(end = Space.s, bottom = Space.xl)) {
                    LedgerIconButton("获取当前位置", locate, map = true) { LedgerGlyph("locate", c.ink, 20.dp) }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = Space.s), verticalAlignment = Alignment.CenterVertically) {
                Text(warning ?: if (point != null) "已落点，地点名称可修改" else "轻点地图落点，或直接输入名称",
                    Modifier.weight(1f), style = LedgerType.caption, color = if (warning != null) c.seal else c.muted)
                QuietButton("清除地点", { point = null; suggestedPoint = null; place = ""; warning = null }, color = c.seal)
            }
        }
    }
}

@Composable
private fun CategoryChoices(store: LedgerStore, current: String?, select: (String?) -> Unit) {
    val c = Ledger.colors
    var add by remember { mutableStateOf(false) }
    Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()).padding(bottom = Space.xl)) {
        ChoiceGroup {
            ChoiceRow("未分类", current == null, false, { select(null) })
            store.state.categories.forEach { item ->
                ChoiceRow(item.name, store.state.category(current)?.key == item.key, true, { select(item.id) })
            }
            ChoiceRow("＋ 新增品类", false, true, { add = true }, color = c.accent)
        }
    }
    if (add) NewCategoryDialog(store, close = { add = false }) { select(it.id); add = false }
}

@Composable
internal fun FilterChoices(
    store: LedgerStore, records: List<LedgerVersion>, current: String?, location: Boolean,
    change: (String?) -> Unit, clearPlace: () -> Unit, devices: () -> Unit,
) {
    val c = Ledger.colors
    var add by remember { mutableStateOf(false) }
    val counts = records.groupingBy { store.state.category(it.item.record?.categoryID)?.key.orEmpty() }.eachCount()
    Column(Modifier.heightIn(max = 600.dp).verticalScroll(rememberScrollState()).padding(bottom = Space.xl),
        verticalArrangement = Arrangement.spacedBy(Space.l)) {
        if (location) ChoiceGroup { ChoiceRow("清除地点筛选", false, false, clearPlace, color = c.seal) }
        Column {
            SectionLabel("品类", Modifier.padding(start = Space.page + Space.l, bottom = Space.s))
            ChoiceGroup {
                ChoiceRow("全部品类", current == null, false, { change(null) }, "${records.size}")
                ChoiceRow("未分类", current == "", true, { change("") }, "${counts[""] ?: 0}")
                store.state.categories.forEach { category ->
                    ChoiceRow(category.name, current == category.key, true, { change(category.key) }, "${counts[category.key] ?: 0}")
                }
                ChoiceRow("＋ 新增品类", false, true, { add = true }, color = c.accent)
            }
        }
        ChoiceGroup { ChoiceRow("设备与同步", false, false, devices, store.status) }
    }
    if (add) NewCategoryDialog(store, close = { add = false }) { add = false }
}

@Composable
private fun NewCategoryDialog(store: LedgerStore, close: () -> Unit, saved: (LedgerCategory) -> Unit) {
    val c = Ledger.colors
    var name by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = close, containerColor = c.card, shape = Radius.Large,
        title = { Text("新增品类", style = LedgerType.heading, color = c.ink) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
                LedgerField(name, { name = it.take(40) }, "品类名称", Modifier.fillMaxWidth())
                error?.let { ErrorText(it) }
            }
        }, confirmButton = {
            InkPill("保存", {
                runCatching { store.addCategory(name)?.let(saved) }.onFailure { error = it.message ?: "暂时无法保存" }
            }, enabled = name.isNotBlank())
        }, dismissButton = { QuietButton("取消", close) })
}

@Composable
internal fun RecordDetails(
    record: LedgerRecord, category: String?, close: () -> Unit, edit: () -> Unit, map: () -> Unit, delete: () -> Unit,
) {
    val c = Ledger.colors
    var confirm by remember { mutableStateOf(false) }
    val brandText = record.brand.takeIf { it.isNotBlank() && it != record.title }.orEmpty()
    val placeText = record.place.takeIf { it.isNotBlank() && it != record.title }.orEmpty()
    val hasReview = record.review.isNotBlank() && record.review != record.title
    Column(Modifier.fillMaxWidth().heightIn(max = 680.dp).verticalScroll(rememberScrollState())) {
        SheetHeader("", close, cancel = "关闭", action = "编辑", submit = edit)
        Column(Modifier.padding(horizontal = Space.page).padding(bottom = Space.xl)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val day = LocalDate.parse(record.day)
                val dayText = (if (day.year != LocalDate.now().year) "${day.year}年" else "") + "${dayTitle(day)} 周${weekDay(day)}"
                Text(listOf(dayText, record.time).filter(String::isNotBlank).joinToString(" · "),
                    style = LedgerType.mono, color = c.muted)
                category?.let { SealTag(it, Modifier.padding(start = Space.s)) }
            }
            Text(record.title, Modifier.padding(top = Space.s), style = LedgerType.display, color = c.ink)
            if (brandText.isNotEmpty() || placeText.isNotEmpty() || record.point != null) {
                Row(
                    Modifier.padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (brandText.isNotEmpty()) {
                        Text(brandText, style = LedgerType.callout.copy(fontSize = 13.5.sp), color = c.muted)
                    }
                    if (brandText.isNotEmpty() && (placeText.isNotEmpty() || record.point != null)) {
                        Text(" · ", style = LedgerType.callout.copy(fontSize = 13.5.sp), color = c.faint)
                    }
                    if (record.point != null) {
                        Row(
                            Modifier.heightIn(min = 32.dp).clip(Radius.Small).clickable(onClick = map),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            LedgerGlyph("paw", c.paw, 13.dp)
                            Text(
                                placeText.ifEmpty { "查看地图" },
                                Modifier.padding(start = 5.dp),
                                style = LedgerType.callout.copy(fontSize = 13.5.sp),
                                color = c.muted,
                            )
                            Text(" ›", style = LedgerType.callout.copy(fontSize = 13.5.sp), color = c.faint)
                        }
                    } else if (placeText.isNotEmpty()) {
                        Text(placeText, style = LedgerType.callout.copy(fontSize = 13.5.sp), color = c.muted)
                    }
                }
            }
            record.score?.let { Stars(it, 13.dp, Modifier.padding(top = 10.dp)) }
            if (hasReview) {
                HorizontalDivider(Modifier.padding(vertical = 20.dp), LedgerStroke.hairline, c.rule)
                val barColor = c.rule
                Box(
                    Modifier.fillMaxWidth().drawBehind {
                        drawLine(barColor, Offset(1.dp.toPx(), 2.dp.toPx()), Offset(1.dp.toPx(), size.height - 2.dp.toPx()), 2.dp.toPx())
                    }.padding(start = 14.dp),
                ) {
                    Text(record.review, style = LedgerType.body.copy(fontSize = 16.5.sp, lineHeight = 27.sp), color = c.ink)
                }
            }
            HorizontalDivider(Modifier.padding(top = Space.xl, bottom = 6.dp), LedgerStroke.hairline, c.rule)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f))
                Row(
                    Modifier.heightIn(min = 44.dp).clip(Radius.Small).clickable { confirm = true }.padding(horizontal = Space.s),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.Delete, null, tint = c.seal, modifier = Modifier.size(15.dp))
                    Text("删除", Modifier.padding(start = Space.xs), style = LedgerType.callout.copy(fontSize = 13.sp), color = c.seal)
                }
            }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false }, containerColor = c.card, shape = Radius.Large,
        title = { Text("删除这条记录？", style = LedgerType.heading, color = c.ink) },
        text = { Text("「${record.title}」将从账本中移除，同步后另一台设备也会删除。", style = LedgerType.body, color = c.muted) },
        confirmButton = { QuietButton("删除", { confirm = false; delete() }, color = c.seal) },
        dismissButton = { QuietButton("取消", { confirm = false }) },
    )
}

@Composable
internal fun ConflictSheet(conflict: LedgerConflict, close: () -> Unit, choose: (Boolean) -> Unit) {
    val c = Ledger.colors
    val left = conflict.local.record
    val right = conflict.remote.item.record
    val fields = listOf(
        Triple("日期", left?.day, right?.day), Triple("时间", left?.time, right?.time),
        Triple("产品", left?.product, right?.product), Triple("品牌", left?.brand, right?.brand),
        Triple("地点", left?.place, right?.place), Triple("评价", left?.review, right?.review),
        Triple("评分", left?.score?.toString(), right?.score?.toString()),
    ).filter { it.second != it.third }
    Column(Modifier.heightIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState())) {
        SheetHeader("确认版本", close, cancel = "稍后")
        Column(Modifier.padding(horizontal = Space.page).padding(bottom = Space.xl), verticalArrangement = Arrangement.spacedBy(Space.m)) {
            if (conflict.remote.item.deleted) Text("另一台设备已删除这条记录", Modifier.fillMaxWidth().clip(Radius.Card).background(c.sealSoft)
                .padding(Space.m), style = LedgerType.callout, color = c.seal)
            Row(horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                SectionLabel("本机", Modifier.weight(1f))
                SectionLabel("另一台", Modifier.weight(1f))
            }
            fields.forEach { (label, local, remote) ->
                Text(label, style = LedgerType.headline, color = c.ink)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                    LedgerCard(Modifier.weight(1f)) { Text(local.orEmpty().ifBlank { "—" }, style = LedgerType.callout, color = c.ink) }
                    LedgerCard(Modifier.weight(1f)) { Text(remote.orEmpty().ifBlank { "—" }, style = LedgerType.callout, color = c.ink) }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                InkPill(if (conflict.remote.item.deleted) "另存我的草稿" else "使用本机", { choose(true) }, Modifier.weight(1f))
                FieldPill(if (conflict.remote.item.deleted) "保留删除" else "使用另一台", { choose(false) }, Modifier.weight(1f))
            }
        }
    }
}
