package app.timeledger

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.PopupProperties
import java.time.LocalDate
import java.util.Locale

@Composable
internal fun RecordEditor(store: LedgerStore, initial: LedgerRecord, revision: Int?, close: () -> Unit, saved: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    var draft by remember(initial.id) { mutableStateOf(initial) }
    var manualBrand by remember(initial.id) { mutableStateOf(revision != null) }
    var brandOptions by remember { mutableStateOf(false) }
    var showAllBrands by remember { mutableStateOf(false) }
    var rating by remember { mutableStateOf(false) }
    var picker by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    fun save() {
        runCatching {
            if (store.save(draft, revision)) saved(draft.id) else error = "至少写下一项再保存"
        }.onFailure { error = it.message ?: "暂时无法保存" }
    }
    Column(Modifier.fillMaxWidth().fillMaxHeight(.91f).imePadding().verticalScroll(rememberScrollState())) {
        SheetTitle(if (revision == null) "新记录" else "编辑记录", close, ::save, "保存")
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(RoundedCornerShape(14.dp))
            .background(colors.surfaceVariant.copy(alpha = .62f)).padding(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { picker = "date"; brandOptions = false }) { Text(dayTitle(LocalDate.parse(draft.day))) }
                Box(Modifier.weight(1f))
                Box(Modifier.width(146.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        WritingField(draft.brand, "品牌", {
                            draft = draft.copy(brand = it.take(160)); manualBrand = true
                            showAllBrands = false; brandOptions = true
                        }, Modifier.weight(1f), 14, single = true)
                        LedgerIcon("历史品牌", {
                            showAllBrands = true; brandOptions = !brandOptions
                        }) { Text("⌄", fontSize = 17.sp, color = colors.onSurfaceVariant) }
                    }
                    val candidates = store.state.brands(if (showAllBrands) "" else draft.brand).take(7)
                    DropdownMenu(
                        expanded = brandOptions && candidates.isNotEmpty(), onDismissRequest = { brandOptions = false },
                        properties = PopupProperties(focusable = false),
                    ) {
                        candidates.forEach { brand ->
                            DropdownMenuItem(text = { Text(brand) }, onClick = {
                                draft = draft.copy(brand = brand); manualBrand = true; brandOptions = false
                            })
                        }
                    }
                }
            }
            WritingField(draft.product, "写下产品…", {
                val product = it.take(160)
                draft = draft.copy(product = product,
                    brand = if (manualBrand) draft.brand else store.state.brand(product).orEmpty())
                brandOptions = false
            }, Modifier.fillMaxWidth().padding(top = 7.dp), 25, single = true, label = "产品")
            WritingField(draft.review, "写下感受…", { draft = draft.copy(review = it.take(8000)); brandOptions = false },
                Modifier.fillMaxWidth().heightIn(min = 62.dp).padding(top = 14.dp), 15, label = "评价")
            if (rating) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    for (score in 1..5) LedgerIcon("$score 分", { draft = draft.copy(score = score); rating = false }) {
                        Text(if ((draft.score ?: 0) >= score) "★" else "☆", color = colors.primary, fontSize = 21.sp)
                    }
                    if (draft.score != null) TextButton(onClick = { draft = draft.copy(score = null); rating = false }) { Text("清除") }
                }
            } else TextButton(onClick = { rating = true }) {
                Text(draft.score?.let { "★  $it / 5" } ?: "☆  评分", color = colors.onSurfaceVariant, fontSize = 13.sp)
            }
            HorizontalDivider(color = colors.outlineVariant)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                MetaButton(if (draft.place.isNotBlank()) draft.place else if (draft.point != null) "已落点" else "地点", "pin") { picker = "place" }
                MetaButton(store.state.category(draft.categoryID)?.name ?: "品类", "tag") { picker = "category" }
                MetaButton(draft.time.ifBlank { "时间" }, "time") { picker = "time" }
            }
        }
        error?.let { Text(it, Modifier.padding(16.dp), color = colors.error, fontSize = 13.sp) }
    }
    when (picker) {
        "date" -> LedgerSheet({ picker = null }) {
            var day by remember { mutableStateOf(LocalDate.parse(draft.day)) }
            val start = remember { day.minusYears(75) }
            SheetTitle("日期", { picker = null }, { draft = draft.copy(day = day.toString()); picker = null })
            Text(dayTitle(day), Modifier.padding(start = 17.dp, top = 12.dp), fontSize = 24.sp)
            WheelRuler(55_000, (day.toEpochDay() - start.toEpochDay()).toInt(),
                { start.plusDays(it.toLong()).dayOfMonth.toString() }, { day = start.plusDays(it.toLong()) })
        }
        "time" -> LedgerSheet({ picker = null }) {
            var hour by remember { mutableStateOf(draft.time.substringBefore(":").toIntOrNull() ?: 12) }
            var minute by remember { mutableStateOf(draft.time.substringAfter(":").toIntOrNull() ?: 0) }
            val time = String.format(Locale.ROOT, "%02d:%02d", hour, minute)
            SheetTitle("时间", { picker = null }, { draft = draft.copy(time = time); picker = null })
            Text(time, Modifier.padding(horizontal = 17.dp), fontSize = 36.sp, fontWeight = FontWeight.SemiBold)
            Text("小时", Modifier.padding(horizontal = 17.dp), fontSize = 12.sp, color = colors.onSurfaceVariant)
            WheelRuler(24, hour, { "$it 时" }, { hour = it })
            Text("分钟", Modifier.padding(horizontal = 17.dp), fontSize = 12.sp, color = colors.onSurfaceVariant)
            WheelRuler(60, minute, { "$it 分" }, { minute = it })
            TextButton(onClick = { draft = draft.copy(time = ""); picker = null }) { Text("清除时间") }
        }
        "category" -> LedgerSheet({ picker = null }) {
            SheetTitle("品类", { picker = null })
            CategoryChoices(store, draft.categoryID) { draft = draft.copy(categoryID = it); picker = null }
        }
        "place" -> LedgerSheet({ picker = null }) {
            PlacePicker(draft, close = { picker = null }) { name, point ->
                draft = draft.copy(place = name, point = point); picker = null
            }
        }
    }
}

@Composable
private fun WritingField(
    value: String, placeholder: String, change: (String) -> Unit, modifier: Modifier, size: Int,
    single: Boolean = false, label: String = placeholder,
) {
    val colors = MaterialTheme.colorScheme
    BasicTextField(
        value, change, modifier.semantics { contentDescription = label }, singleLine = single,
        textStyle = TextStyle(color = colors.onSurface, fontSize = size.sp,
            fontWeight = if (size > 20) FontWeight.SemiBold else FontWeight.Normal),
        cursorBrush = SolidColor(colors.primary),
    ) { text ->
        Box { if (value.isEmpty()) Text(placeholder, color = colors.onSurfaceVariant, fontSize = size.sp); text() }
    }
}

@Composable
private fun MetaButton(label: String, glyph: String, action: () -> Unit) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.height(44.dp).clickable(onClick = action).padding(horizontal = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        LedgerGlyph(glyph, color, 14.dp)
        Text(label.take(7), Modifier.padding(start = 4.dp), color = color, fontSize = 12.sp, maxLines = 1)
    }
}

@Composable
private fun PlacePicker(draft: LedgerRecord, close: () -> Unit, save: (String, LedgerPoint?) -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    var point by remember { mutableStateOf(draft.point) }
    var focus by remember { mutableStateOf(draft.point) }
    var place by remember { mutableStateOf(draft.place) }
    var suggestedPoint by remember { mutableStateOf<LedgerPoint?>(null) }
    var warning by remember { mutableStateOf<String?>(null) }
    var changeCount by remember { mutableStateOf(0) }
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
    Column(Modifier.fillMaxHeight(.86f).fillMaxWidth().padding(horizontal = 13.dp).imePadding()) {
        SheetTitle("地点", close, { save(place.trim(), point) })
        OutlinedTextField(place, { place = it.take(200); changeCount += 1 }, label = { Text("地点名称") },
            singleLine = true, modifier = Modifier.fillMaxWidth().padding(bottom = 9.dp))
        Box(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(12.dp))) {
            LedgerMapSurface(listOfNotNull(point?.let { MapDot("chosen", it, "·") }), focus, pick = ::mark)
            Box(Modifier.align(Alignment.BottomEnd).padding(end = 6.dp, bottom = 20.dp)) {
                LedgerIcon("获取当前位置", locate) { LedgerGlyph("locate", colors.onSurface, 23.dp) }
            }
        }
        Text(warning ?: if (point != null) "已落点，地点名称可修改" else "轻点地图落点，或直接输入名称",
            Modifier.padding(top = 7.dp, start = 3.dp), color = colors.onSurfaceVariant, fontSize = 12.sp)
        TextButton(onClick = { point = null; suggestedPoint = null; place = ""; warning = null }) { Text("清除地点") }
    }
}

@Composable
private fun CategoryChoices(store: LedgerStore, current: String?, select: (String?) -> Unit) {
    var add by remember { mutableStateOf(false) }
    Column(Modifier.heightIn(max = 470.dp).verticalScroll(rememberScrollState())) {
        ChoiceRow("未分类", current == null) { select(null) }
        store.state.categories.forEach { item ->
            ChoiceRow(item.name, store.state.category(current)?.key == item.key) { select(item.id) }
        }
        TextButton(onClick = { add = true }, modifier = Modifier.padding(start = 12.dp)) { Text("新增品类") }
    }
    if (add) NewCategoryDialog(store, close = { add = false }) { select(it.id); add = false }
}

@Composable
internal fun FilterChoices(
    store: LedgerStore, records: List<LedgerVersion>, current: String?, location: Boolean,
    change: (String?) -> Unit, clearPlace: () -> Unit, devices: () -> Unit,
) {
    var add by remember { mutableStateOf(false) }
    val counts = records.groupingBy { store.state.category(it.item.record?.categoryID)?.key.orEmpty() }.eachCount()
    Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState())) {
        if (location) ChoiceRow("清除地点筛选", false, clearPlace)
        ChoiceRow("全部品类  ${records.size}", current == null) { change(null) }
        ChoiceRow("未分类  ${counts[""] ?: 0}", current == "") { change("") }
        store.state.categories.forEach { category ->
            ChoiceRow("${category.name}  ${counts[category.key] ?: 0}", current == category.key) { change(category.key) }
        }
        ChoiceRow("新增品类", false) { add = true }
        HorizontalDivider()
        ChoiceRow("设备 · ${store.status}", false, devices)
    }
    if (add) NewCategoryDialog(store, close = { add = false }) { add = false }
}

@Composable
private fun ChoiceRow(label: String, active: Boolean, action: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = action).padding(horizontal = 17.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontSize = 15.sp)
        if (active) Text("✓", color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun NewCategoryDialog(store: LedgerStore, close: () -> Unit, saved: (LedgerCategory) -> Unit) {
    var name by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = close, title = { Text("新增品类") },
        text = {
            Column {
                OutlinedTextField(name, { name = it.take(40) }, label = { Text("品类名称") }, singleLine = true)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }, confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = {
                runCatching { store.addCategory(name)?.let(saved) }.onFailure { error = it.message ?: "暂时无法保存" }
            }) { Text("保存") }
        }, dismissButton = { TextButton(onClick = close) { Text("取消") } })
}

@Composable
internal fun RecordDetails(
    record: LedgerRecord, category: String?, close: () -> Unit, edit: () -> Unit, map: () -> Unit, delete: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().heightIn(max = 660.dp).verticalScroll(rememberScrollState())) {
        SheetTitle(record.title, close, edit, "编辑")
        Column(Modifier.padding(horizontal = 19.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(listOf(dayTitle(LocalDate.parse(record.day)), record.time, category.orEmpty()).filter(String::isNotBlank).joinToString(" · "),
                fontSize = 13.sp, color = colors.onSurfaceVariant)
            if (record.brand.isNotBlank() && record.brand != record.title) Text(record.brand)
            if (record.place.isNotBlank()) Text(record.place)
            if (record.point != null) TextButton(onClick = map) { Text("在地图中查看") }
            record.score?.let { Text("★  $it / 5", color = colors.primary) }
            if (record.review.isNotBlank()) Text(record.review)
            TextButton(onClick = delete) { Text("删除记录", color = colors.error) }
        }
    }
}

@Composable
internal fun ConflictSheet(conflict: LedgerConflict, close: () -> Unit, choose: (Boolean) -> Unit) {
    val left = conflict.local.record
    val right = conflict.remote.item.record
    val fields = listOf(
        Triple("日期", left?.day, right?.day), Triple("时间", left?.time, right?.time),
        Triple("产品", left?.product, right?.product), Triple("品牌", left?.brand, right?.brand),
        Triple("地点", left?.place, right?.place), Triple("评价", left?.review, right?.review),
        Triple("评分", left?.score?.toString(), right?.score?.toString()),
    ).filter { it.second != it.third }
    Column(Modifier.heightIn(max = 620.dp).fillMaxWidth().verticalScroll(rememberScrollState())) {
        SheetTitle("确认版本", close)
        Column(Modifier.padding(17.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (conflict.remote.item.deleted) Text("另一台设备已删除这条记录")
            fields.forEach { (label, local, remote) ->
                Text(label, fontWeight = FontWeight.SemiBold)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                    Text(local.orEmpty().ifBlank { "—" }, Modifier.weight(1f))
                    Text(remote.orEmpty().ifBlank { "—" }, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            TextButton(onClick = { choose(true) }) { Text(if (conflict.remote.item.deleted) "把我的草稿另存一条" else "使用我的改动") }
            TextButton(onClick = { choose(false) }) { Text(if (conflict.remote.item.deleted) "保留删除" else "使用另一台的版本") }
        }
    }
}
