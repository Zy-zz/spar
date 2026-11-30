package app.spar

import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import java.util.Locale
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.maplibre.android.MapLibre
import java.time.LocalDate
import kotlin.math.abs

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        // 界面固定为简体中文，系统日期/时间选择器也随之显示中文月份与星期。
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        val config = Configuration(newBase.resources.configuration).apply { setLocale(Locale.SIMPLIFIED_CHINESE) }
        super.attachBaseContext(newBase.createConfigurationContext(config))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        MapLibre.getInstance(this)
        setContent {
            LedgerTheme { LedgerHome(viewModel()) }
        }
    }
}

private data class FeedDay(val day: LocalDate, val entries: List<LedgerVersion>, val month: Boolean, val year: Boolean, val monthCount: Int = 0)
private data class EditorRequest(val draft: LedgerRecord, val revision: Int? = null)

private val DayColumn = 46.dp
private val PlaqueWidth = 156.dp
private val MonthAbbr = listOf("JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LedgerHome(store: LedgerStore) {
    val c = Ledger.colors
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(store, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) { store.sync(); delay(8_000) }
        }
    }
    var map by remember { mutableStateOf(false) }
    var railOpen by remember { mutableStateOf(false) }
    var railProgress by remember { mutableFloatStateOf(0f) }
    var railJob by remember { mutableStateOf<Job?>(null) }
    var selectedDay by remember { mutableStateOf(LocalDate.now()) }
    var filter by remember { mutableStateOf<String?>(null) }
    var locationFilter by remember { mutableStateOf<Set<String>?>(null) }
    var focus by remember { mutableStateOf<LedgerPoint?>(null) }
    var mapCamera by remember { mutableStateOf<MapCamera?>(null) }
    var revealed by remember { mutableStateOf<String?>(null) }
    var showFilters by remember { mutableStateOf(false) }
    var showDevices by remember { mutableStateOf(false) }
    var conflictID by remember { mutableStateOf<String?>(null) }
    var detailID by remember { mutableStateOf<String?>(null) }
    var editor by remember { mutableStateOf<EditorRequest?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    val state = store.state
    val records = remember(state, filter, locationFilter) {
        state.records.filter { version ->
            val entry = requireNotNull(version.item.record)
            (filter == null || filter == (state.category(entry.categoryID)?.key ?: "")) &&
                (locationFilter == null || entry.id in locationFilter!!)
        }
    }
    val days = remember(records) {
        val grouped = records.groupBy { LocalDate.parse(it.item.record!!.day) }.entries.toList()
        val byMonth = grouped.groupBy { it.key.year to it.key.monthValue }.mapValues { (_, list) -> list.sumOf { it.value.size } }
        grouped.mapIndexed { index, (day, entries) ->
            val previous = grouped.getOrNull(index - 1)?.key
            FeedDay(
                day, entries,
                previous?.month != day.month || previous?.year != day.year,
                previous?.year != day.year,
                byMonth[day.year to day.monthValue] ?: entries.size,
            )
        }
    }
    val list = rememberLazyListState()
    val railPx = with(LocalDensity.current) { 158.dp.toPx() }
    val panelPx = with(LocalDensity.current) { (PlaqueWidth + Space.l).toPx() }
    fun settleRail(open: Boolean) {
        railJob?.cancel()
        railOpen = open
        railJob = scope.launch {
            animate(railProgress, if (open) 1f else 0f, animationSpec = spring(dampingRatio = 0.91f, stiffness = 520f)) { value, _ ->
                railProgress = value.coerceIn(0f, 1f)
            }
        }
    }
    fun pullRail(distance: Float, release: Boolean) {
        if (railOpen) return
        if (release) settleRail(distance >= railPx * 0.24f)
        else {
            railJob?.cancel()
            railProgress = (distance / railPx).coerceIn(0f, 1f)
        }
    }
    fun seek(day: LocalDate) {
        selectedDay = day
        val index = if (day == LocalDate.now()) 0 else days.indexOfFirst { it.day <= day }.let { if (it < 0) days.lastIndex else it }
        if (index >= 0 && days.isNotEmpty()) scope.launch { list.animateScrollToItem(index) }
    }
    fun remove(id: String) {
        runCatching {
            store.delete(id)
            revealed = null
            if (detailID == id) detailID = null
        }.onFailure { error = it.message ?: "删除失败" }
    }
    fun setMap(open: Boolean) {
        settleRail(false)
        revealed = null
        if (open) locationFilter = null
        map = open
    }
    fun newRecord() {
        settleRail(false)
        editor = EditorRequest(LedgerRecord(categoryID = state.categories.firstOrNull { it.key == filter }?.id))
    }

    BackHandler(map || railOpen || locationFilter != null) {
        when {
            railOpen -> settleRail(false)
            map -> setMap(false)
            else -> locationFilter = null
        }
    }
    Box(Modifier.fillMaxSize().background(c.paper)) {
        if (store.storageError) {
            Column(Modifier.align(Alignment.Center).padding(Space.xl), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Space.m)) {
                Text("无法打开加密账本", style = LedgerType.title, color = c.ink)
                Text("账本仍保存在设备上，可以稍后重试。", style = LedgerType.caption, color = c.muted)
                InkPill("重试", store::open)
            }
            return@Box
        }
        AnimatedContent(
            targetState = map, label = "记录与地图",
            transitionSpec = { fadeIn(tween(215)) togetherWith fadeOut(tween(155)) },
        ) { showingMap ->
            if (showingMap) {
                LedgerMap(
                    records = records.mapNotNull { it.item.record }, focus = focus, camera = mapCamera,
                    onCamera = { mapCamera = it }, back = { setMap(false) }, filters = { showFilters = true },
                    openGroup = { pins ->
                        if (pins.size == 1) detailID = pins.single()
                        else { locationFilter = pins.toSet(); setMap(false) }
                    },
                )
            } else Box(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                    HomeHeader(
                        count = records.size, railOpen = railOpen, sync = syncTone(store),
                        status = store.syncError ?: store.status,
                        rail = { settleRail(!railOpen) }, filters = { showFilters = true },
                        map = { focus = null; setMap(true) }, devices = { showDevices = true },
                    )
                    val active = if (locationFilter != null) "地点筛选 · ${locationFilter!!.size} 条"
                        else filter?.let { key -> if (key == "") "未分类" else state.categories.firstOrNull { it.key == key }?.name }
                    if (active != null) {
                        Row(Modifier.padding(start = Space.page, bottom = Space.s)) {
                            SealTag(active, clear = { if (locationFilter != null) locationFilter = null else filter = null })
                        }
                    }
                    HorizontalDivider(thickness = LedgerStroke.hairline, color = c.rule)
                    if (state.conflicts.isNotEmpty()) {
                        Row(
                            Modifier.padding(start = Space.page, end = Space.page, top = Space.m).fillMaxWidth().clip(Radius.Card)
                                .background(c.sealSoft).clickable { conflictID = state.conflicts.keys.first() }
                                .padding(horizontal = Space.l, vertical = Space.m),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("${state.conflicts.size} 条记录在两台设备上被同时修改", Modifier.weight(1f), style = LedgerType.callout, color = c.seal)
                            Text("确认版本", style = LedgerType.label, color = c.seal)
                        }
                    }
                    Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                        PullToRefreshBox(
                            isRefreshing = refreshing,
                            onRefresh = {
                                if (!railOpen) scope.launch {
                                    refreshing = true
                                    try { store.sync() } finally { refreshing = false }
                                }
                            },
                            modifier = Modifier.fillMaxSize().pointerInput(railOpen) {
                                if (railOpen) return@pointerInput
                                var movement = 0f
                                detectHorizontalDragGestures(
                                    onDragStart = { movement = 0f },
                                    onDragCancel = { pullRail(0f, true) },
                                    onDragEnd = { if (movement > 0) pullRail(movement, true) },
                                ) { change, delta ->
                                    movement += delta
                                    if (movement > 0) { change.consume(); pullRail(movement, false) }
                                }
                            },
                        ) {
                            LazyColumn(state = list, modifier = Modifier.fillMaxSize().padding(horizontal = Space.page)) {
                                if (days.isEmpty()) item {
                                    EmptyState(
                                        fresh = state.records.isEmpty(), modifier = Modifier.fillParentMaxHeight(.82f),
                                        add = ::newRecord, clear = { filter = null; locationFilter = null },
                                    )
                                }
                                itemsIndexed(days, key = { _, day -> day.day.toString() }) { _, group ->
                                    if (group.month) MonthHeading(group.day, group.year, group.monthCount)
                                    DayGroup(group.day) {
                                        group.entries.forEachIndexed { idx, version ->
                                            val entry = version.item.record!!
                                            if (idx > 0) HorizontalDivider(Modifier.padding(start = Space.m), LedgerStroke.hairline, c.rule)
                                            RecordCard(
                                                entry, state.category(entry.categoryID)?.name, revealed == entry.id, railOpen,
                                                pullRail = ::pullRail, reveal = { revealed = entry.id.takeIf { it != revealed } },
                                                open = { if (revealed != null) revealed = null else detailID = entry.id },
                                                locate = { focus = entry.point; setMap(true) }, delete = { remove(entry.id) },
                                            )
                                        }
                                    }
                                    HorizontalDivider(thickness = LedgerStroke.hairline, color = c.rule)
                                }
                                item { Box(Modifier.height(140.dp)) }
                            }
                        }
                        if (railProgress > 0.001f) {
                            Box(
                                Modifier.fillMaxSize().graphicsLayer { alpha = railProgress }.background(c.paper.copy(alpha = .48f))
                                    .then(if (railOpen) Modifier.clickable(indication = null, interactionSource = null) { settleRail(false) } else Modifier),
                            )
                            Column(
                                Modifier.padding(start = Space.m, top = Space.m).width(PlaqueWidth)
                                    .graphicsLayer { translationX = (railProgress - 1f) * panelPx }
                                    .floatingShadow(c.shadow, Radius.sm)
                                    .clip(Radius.Plaque).background(c.card)
                                    .border(LedgerStroke.card, c.rule, Radius.Plaque)
                                    .padding(Space.m),
                            ) {
                                TimeRail(selectedDay, days.map(FeedDay::day), ::seek)
                            }
                        }
                    }
                }
                Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                    LedgerFab("新记录", ::newRecord, Modifier.align(Alignment.BottomEnd).padding(end = Space.page, bottom = Space.l))
                    val undo = store.undoVersion
                    LaunchedEffect(undo) { if (undo != null) { delay(5_000); store.clearUndo() } }
                    AnimatedVisibility(
                        undo != null, Modifier.align(Alignment.BottomStart)
                            .padding(start = Space.page, end = Space.page + 56.dp + Space.m, bottom = Space.l + Space.xs),
                        enter = fadeIn() + slideInVertically { it / 2 }, exit = fadeOut() + slideOutVertically { it / 2 },
                    ) {
                        LedgerToast("已删除记录", "撤销", { runCatching(store::undoDelete).onFailure { error = "撤销失败" } })
                    }
                }
            }
        }
    }
    if (showFilters) LedgerSheet({ showFilters = false }) {
        SheetHeader("筛选", { showFilters = false }, cancel = "关闭")
        FilterChoices(store, records = state.records, current = filter, location = locationFilter != null,
            change = { filter = it; showFilters = false }, clearPlace = { locationFilter = null; showFilters = false },
            devices = { showFilters = false; showDevices = true })
    }
    if (showDevices) LedgerSheet({ showDevices = false }) {
        DeviceSheet(store) { showDevices = false }
    }
    detailID?.let { id ->
        state.items[id]?.takeUnless { it.item.deleted }?.let { version ->
            LedgerSheet({ detailID = null }) {
                RecordDetails(version.item.record!!, state.category(version.item.record.categoryID)?.name,
                    close = { detailID = null }, edit = {
                        editor = EditorRequest(version.item.record, version.revision)
                        detailID = null
                    }, map = { focus = version.item.record.point; detailID = null; setMap(true) }, delete = { remove(id) })
            }
        }
    }
    editor?.let { request ->
        LedgerSheet({ editor = null }) {
            RecordEditor(store, request.draft, request.revision, close = { editor = null }, saved = {
                editor = null
                detailID = it
            })
        }
    }
    conflictID?.let { id ->
        state.conflicts[id]?.let { conflict ->
            LedgerSheet({ conflictID = null }) {
                ConflictSheet(conflict, close = { conflictID = null }) { keepMine ->
                    runCatching { store.resolve(conflict, keepMine); conflictID = null }
                        .onFailure { error = it.message ?: "暂时无法保存" }
                }
            }
        }
    }
    error?.let { LedgerAlert(it) { error = null } }
}

private enum class SyncTone { Synced, Error, Idle }

private fun syncTone(store: LedgerStore) = when {
    store.syncError != null -> SyncTone.Error
    store.status == "两端已同步" -> SyncTone.Synced
    else -> SyncTone.Idle
}

@Composable
private fun HomeHeader(
    count: Int, railOpen: Boolean, sync: SyncTone, status: String,
    rail: () -> Unit, filters: () -> Unit, map: () -> Unit, devices: () -> Unit,
) {
    val c = Ledger.colors
    val turn by animateFloatAsState(if (railOpen) 180f else 0f, label = "时间轴箭头")
    Row(Modifier.fillMaxWidth().height(52.dp).padding(start = Space.page, end = Space.xs), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.clip(Radius.Small).clickable(onClick = rail).semantics { contentDescription = "Spår，共 $count 条记录，时间定位" }
                .padding(vertical = Space.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SparWordmark(23.sp)
            Text("$count", Modifier.padding(start = Space.s, top = 4.dp),
                style = LedgerType.numeral.copy(fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium), color = c.accent)
            Text("条", Modifier.padding(start = 2.dp, top = 5.dp), style = LedgerType.caption.copy(fontSize = 11.sp), color = c.muted)
            Icon(Icons.Outlined.KeyboardArrowDown, null, tint = c.faint,
                modifier = Modifier.padding(top = 5.dp).size(15.dp).rotate(turn))
        }
        Box(
            Modifier.padding(start = Space.xs).size(26.dp).clip(CircleShape).clickable(onClick = devices)
                .semantics { contentDescription = "同步状态：$status" },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(when (sync) {
                SyncTone.Synced -> c.accent
                SyncTone.Error -> c.seal
                SyncTone.Idle -> c.faint
            }))
        }
        Box(Modifier.weight(1f))
        LedgerIcon("筛选", filters) { LedgerGlyph("filter", c.ink, 18.dp) }
        LedgerIcon("打开地图", map) { LedgerGlyph("map", c.ink, 18.dp) }
        LedgerIcon("设置与设备", devices) { Icon(Icons.Outlined.Settings, null, tint = c.ink, modifier = Modifier.size(19.dp)) }
    }
}

@Composable
private fun MonthHeading(day: LocalDate, showYear: Boolean, count: Int) {
    val c = Ledger.colors
    Column(Modifier.fillMaxWidth().padding(top = Space.l)) {
        HorizontalDivider(thickness = LedgerStroke.card, color = c.ink.copy(alpha = .8f))
        Row(Modifier.fillMaxWidth().padding(top = Space.s, bottom = Space.s), verticalAlignment = Alignment.Bottom) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.Bottom) {
                Text("${day.monthValue}", style = LedgerType.display.copy(fontSize = 28.sp, lineHeight = 32.sp), color = c.ink)
                Text("月", Modifier.padding(start = 1.dp, bottom = 3.dp),
                    style = LedgerType.callout.copy(fontFamily = FontFamily.Serif, fontSize = 13.sp), color = c.muted)
                Text(
                    " · ${MonthAbbr[day.monthValue - 1]}${if (showYear) " ${day.year}" else ""}",
                    Modifier.padding(start = Space.xs, bottom = 4.dp),
                    style = LedgerType.mono.copy(fontSize = 10.sp, letterSpacing = 1.sp), color = c.faint,
                )
            }
            Text("$count 条", Modifier.padding(bottom = 4.dp), style = LedgerType.mono.copy(fontSize = 11.sp), color = c.faint)
        }
        HorizontalDivider(thickness = LedgerStroke.hairline, color = c.rule)
    }
}

@Composable
private fun DayGroup(day: LocalDate, content: @Composable () -> Unit) {
    val c = Ledger.colors
    val density = LocalDensity.current
    val isToday = day == LocalDate.now()
    Row(
        Modifier.fillMaxWidth().drawBehind {
            val x = with(density) { DayColumn.toPx() }
            drawLine(c.rule, Offset(x, 0f), Offset(x, size.height), with(density) { LedgerStroke.hairline.toPx() })
        },
    ) {
        Column(Modifier.width(DayColumn).padding(top = 9.dp, bottom = 9.dp), horizontalAlignment = Alignment.Start) {
            Text("%02d".format(day.dayOfMonth), style = LedgerType.numeral.copy(fontSize = 22.sp, lineHeight = 25.sp),
                color = if (isToday) c.accent else c.ink)
            if (isToday) Text("今天", Modifier.padding(top = 1.dp), style = LedgerType.label.copy(fontSize = 10.sp, letterSpacing = .5.sp), color = c.seal)
            else Text("周${weekDay(day)}", Modifier.padding(top = 1.dp), style = LedgerType.caption.copy(fontSize = 10.sp), color = c.faint)
        }
        Column(Modifier.weight(1f)) { content() }
    }
}

@Composable
private fun EmptyState(fresh: Boolean, modifier: Modifier, add: () -> Unit, clear: () -> Unit) {
    val c = Ledger.colors
    Column(modifier.fillMaxWidth().padding(horizontal = Space.xl), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        Text(if (fresh) "从今天开始记一笔" else "这里还没有符合条件的记录", style = LedgerType.title, color = c.ink, textAlign = TextAlign.Center)
        Text(
            if (fresh) "写下吃过的、用过的、去过的，\n日子就有了刻度。" else "换一个品类，或清除筛选看看全部记录。",
            Modifier.padding(top = Space.s), style = LedgerType.caption, color = c.muted, textAlign = TextAlign.Center,
        )
        Box(Modifier.height(Space.xl))
        if (fresh) InkPill("记一笔", add) else FieldPill("清除筛选", clear)
    }
}

@Composable
internal fun LedgerAlert(message: String, title: String? = null, dismiss: () -> Unit) {
    val c = Ledger.colors
    AlertDialog(
        onDismissRequest = dismiss, containerColor = c.card, shape = Radius.Large,
        title = title?.let { { Text(it, style = LedgerType.heading, color = c.ink) } },
        text = { Text(message, style = LedgerType.body, color = c.ink) },
        confirmButton = { QuietButton("好", dismiss, color = c.accent) },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LedgerSheet(close: () -> Unit, half: Boolean = false, content: @Composable () -> Unit) {
    val c = Ledger.colors
    ModalBottomSheet(
        onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = !half),
        containerColor = c.paper, contentColor = c.ink, shape = Radius.Sheet, tonalElevation = 0.dp,
        dragHandle = {
            Box(Modifier.padding(top = Space.s + Space.xs, bottom = Space.xs).size(width = 36.dp, height = 4.dp).clip(Radius.Pill).background(c.rule))
        },
    ) { content() }
}

@Composable
private fun RecordCard(
    record: LedgerRecord, category: String?, revealed: Boolean, rail: Boolean,
    pullRail: (Float, Boolean) -> Unit, reveal: () -> Unit, open: () -> Unit, locate: () -> Unit, delete: () -> Unit,
) {
    val c = Ledger.colors
    val density = LocalDensity.current
    val revealPx = with(density) { 76.dp.toPx() }
    val scope = rememberCoroutineScope()
    var offset by remember(record.id) { mutableFloatStateOf(0f) }
    var settle by remember(record.id) { mutableStateOf<Job?>(null) }
    LaunchedEffect(revealed) {
        settle?.cancel()
        settle = scope.launch { animate(offset, if (revealed) -revealPx else 0f, animationSpec = spring(stiffness = 710f)) { value, _ -> offset = value } }
    }
    Box(Modifier.fillMaxWidth().clipToBounds()) {
        if (offset < -1f) Box(
            Modifier.matchParentSize().clip(Radius.Chop).background(c.seal).clickable(onClick = delete)
                .semantics { contentDescription = "删除 ${record.title}" },
            contentAlignment = Alignment.CenterEnd,
        ) {
            Box(Modifier.width(76.dp), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.Delete, null, tint = c.onInk, modifier = Modifier.size(20.dp))
            }
        }
        Column(
            Modifier.fillMaxWidth().graphicsLayer { translationX = offset }
                .pointerInput(record.id, rail, revealed, revealPx) {
                    if (rail) return@pointerInput
                    var travel = 0f
                    var direction = 0
                    detectHorizontalDragGestures(
                        onDragStart = { settle?.cancel(); travel = 0f; direction = 0 },
                        onDragCancel = { if (direction > 0) pullRail(0f, true); offset = if (revealed) -revealPx else 0f },
                        onDragEnd = {
                            when {
                                direction > 0 -> pullRail(travel, true)
                                travel < -revealPx * 1.85f -> delete()
                                abs(travel) > revealPx * 0.40f -> reveal()
                                else -> scope.launch { animate(offset, if (revealed) -revealPx else 0f) { value, _ -> offset = value } }
                            }
                        },
                    ) { change, delta ->
                        change.consume()
                        if (direction == 0) direction = if (delta > 0 && !revealed) 1 else -1
                        travel += delta
                        if (direction > 0) pullRail(travel, false)
                        else offset = (travel - if (revealed) revealPx else 0f).coerceIn(-revealPx * 2.1f, 0f)
                    }
                }
                .background(c.paper)
                .clickable(onClick = open).padding(start = Space.m, end = Space.xs, top = 9.dp, bottom = 9.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(record.title, Modifier.weight(1f), style = LedgerType.catalogueTitle, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (record.time.isNotBlank()) Text(record.time, Modifier.padding(start = Space.s), style = LedgerType.mono.copy(fontSize = 11.sp), color = c.faint)
                if (record.point != null) Box(
                    Modifier.padding(start = 2.dp).size(26.dp).clip(CircleShape).clickable(onClick = locate)
                        .semantics { contentDescription = "在地图定位 ${record.title}" },
                    contentAlignment = Alignment.Center,
                ) { LedgerGlyph("paw", c.paw, 13.dp) }
            }
            if (record.detail.isNotBlank() || category != null || record.score != null) {
                Row(Modifier.fillMaxWidth().padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(record.detail, Modifier.weight(1f).padding(end = Space.s), style = LedgerType.caption,
                        color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    category?.let { SealTag(it, Modifier.padding(end = if (record.score != null) 6.dp else 0.dp)) }
                    record.score?.let { Stars(it, 10.dp) }
                }
            }
            if (record.review.isNotBlank() && record.review.take(28) != record.title && record.review != record.title) {
                Text(record.review, Modifier.fillMaxWidth().padding(top = 3.dp),
                    style = LedgerType.caption.copy(fontSize = 12.5.sp, lineHeight = 17.sp),
                    color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
