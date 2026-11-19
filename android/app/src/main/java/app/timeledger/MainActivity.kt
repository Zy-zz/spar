package app.timeledger

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        MapLibre.getInstance(this)
        setContent {
            val dark = isSystemInDarkTheme()
            MaterialTheme(colorScheme = if (dark) darkColorScheme(
                surface = Color(0xFF202124), onSurface = Color(0xFFF4F4F6), surfaceVariant = Color(0xFF2C2C2E),
                onSurfaceVariant = Color(0xFFB8B9BE), primary = Color(0xFFB8C9FF), outlineVariant = Color(0xFF414249),
            ) else lightColorScheme(
                surface = Color(0xFFF9F7F2), onSurface = Color(0xFF24252A), surfaceVariant = Color(0xFFF0EEE9),
                onSurfaceVariant = Color(0xFF606169), primary = Color(0xFF214399), outlineVariant = Color(0xFFD8D7D7),
            )) {
                LedgerHome(viewModel())
            }
        }
    }
}

private data class FeedDay(val day: LocalDate, val entries: List<LedgerVersion>, val month: Boolean, val year: Boolean)
private data class EditorRequest(val draft: LedgerRecord, val revision: Int? = null)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LedgerHome(store: LedgerStore) {
    val colors = MaterialTheme.colorScheme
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
        grouped.mapIndexed { index, (day, entries) ->
            val previous = grouped.getOrNull(index - 1)?.key
            FeedDay(day, entries, previous?.month != day.month || previous?.year != day.year, previous?.year != day.year)
        }
    }
    val list = rememberLazyListState()
    val railPx = with(LocalDensity.current) { 158.dp.toPx() }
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

    BackHandler(map || railOpen || locationFilter != null) {
        when {
            railOpen -> settleRail(false)
            map -> setMap(false)
            else -> locationFilter = null
        }
    }
    Box(Modifier.fillMaxSize().background(colors.surface)) {
        if (store.storageError) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("无法打开加密账本")
                TextButton(onClick = store::open) { Text("重试") }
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
            } else {
                Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Row(
                            Modifier.height(48.dp).clickable { settleRail(!railOpen) }.semantics {
                                contentDescription = "时间定位"
                            }, verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("${records.size}", color = colors.primary, fontSize = 28.sp, fontFamily = FontFamily.Serif)
                            Text(" 条记录 ${if (railOpen) "⌄" else "›"}", fontSize = 13.sp)
                        }
                        Text(
                            if (locationFilter != null) "地点筛选" else state.categories.firstOrNull { it.key == filter }?.name ?: "",
                            modifier = Modifier.weight(1f).padding(horizontal = 6.dp), color = colors.primary,
                            fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        LedgerIcon("更多", { showFilters = true }) { LedgerGlyph("more", size = 23.dp) }
                        LedgerIcon("打开地图", { focus = null; setMap(true) }) { LedgerGlyph("map") }
                        LedgerIcon("新记录", {
                            settleRail(false)
                            editor = EditorRequest(LedgerRecord(categoryID = state.categories.firstOrNull { it.key == filter }?.id))
                        }) { Icon(Icons.Outlined.Add, null, tint = colors.primary) }
                    }
                    HorizontalDivider(color = colors.outlineVariant)
                    if (state.conflicts.isNotEmpty()) {
                        TextButton(onClick = { conflictID = state.conflicts.keys.first() }) { Text("${state.conflicts.size} 条记录需要确认版本") }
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
                            LazyColumn(state = list, modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                                if (days.isEmpty()) item {
                                    Text(
                                        if (state.records.isEmpty()) "点 ＋ 写下第一条记录" else "暂无符合条件的记录",
                                        modifier = Modifier.padding(vertical = 26.dp), color = colors.onSurfaceVariant, fontSize = 13.sp,
                                    )
                                }
                                itemsIndexed(days, key = { _, day -> day.day.toString() }) { _, group ->
                                    if (group.month) {
                                        Row(Modifier.padding(top = 13.dp, bottom = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Text("${group.day.monthValue}月", fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                                            if (group.year) Text("${group.day.year}", Modifier.padding(start = 8.dp), fontSize = 11.sp, color = colors.onSurfaceVariant)
                                        }
                                    }
                                    HorizontalDivider(color = colors.outlineVariant)
                                    Row {
                                        Column(Modifier.width(53.dp).padding(top = 8.dp)) {
                                            Text("%02d".format(group.day.dayOfMonth), color = colors.primary, fontSize = 28.sp, fontFamily = FontFamily.Serif)
                                            Text("周${weekDay(group.day)}", fontSize = 10.sp, color = colors.onSurfaceVariant)
                                        }
                                        Column(Modifier.weight(1f)) {
                                            group.entries.forEachIndexed { index, version ->
                                                val entry = version.item.record!!
                                                if (index > 0) HorizontalDivider(color = colors.outlineVariant)
                                                RecordRow(
                                                    entry, state.category(entry.categoryID)?.name, revealed == entry.id, railOpen,
                                                    pullRail = ::pullRail, reveal = { revealed = entry.id.takeIf { it != revealed } },
                                                    open = { if (revealed != null) revealed = null else detailID = entry.id },
                                                    locate = { focus = entry.point; setMap(true) }, delete = { remove(entry.id) },
                                                )
                                            }
                                        }
                                    }
                                }
                                item { Box(Modifier.height(220.dp)) }
                            }
                        }
                        if (railProgress > 0.001f) {
                            if (railOpen) Box(Modifier.fillMaxSize().clickable(indication = null, interactionSource = null) { settleRail(false) })
                            Column(
                                Modifier.width(174.dp).fillMaxHeight()
                                    .graphicsLayer { translationX = (railProgress - 1f) * railPx; alpha = railProgress }
                                    .background(Brush.horizontalGradient(listOf(colors.surface, colors.surface.copy(alpha = .96f),
                                        colors.surface.copy(alpha = .62f), colors.surface.copy(alpha = 0f))))
                                    .padding(start = 15.dp, top = 14.dp),
                            ) {
                                TimeRail(selectedDay, days.map(FeedDay::day), ::seek)
                            }
                        }
                    }
                    val undo = store.undoVersion
                    LaunchedEffect(undo) { if (undo != null) { delay(5_000); store.clearUndo() } }
                    if (undo != null) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("已删除记录", Modifier.weight(1f), color = colors.onSurfaceVariant, fontSize = 13.sp)
                            TextButton(onClick = { runCatching(store::undoDelete).onFailure { error = "撤销失败" } }) { Text("撤销") }
                        }
                    }
                }
            }
        }
    }
    if (showFilters) LedgerSheet({ showFilters = false }) {
        SheetTitle("筛选", { showFilters = false })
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
        LedgerSheet({ editor = null }, half = true) {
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
    error?.let {
        androidx.compose.material3.AlertDialog(onDismissRequest = { error = null }, text = { Text(it) },
            confirmButton = { TextButton(onClick = { error = null }) { Text("完成") } })
    }
}

@Composable
internal fun LedgerIcon(label: String, action: () -> Unit, icon: @Composable () -> Unit) {
    Box(Modifier.size(44.dp).clickable(onClick = action).semantics { contentDescription = label }, contentAlignment = Alignment.Center) { icon() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LedgerSheet(close: () -> Unit, half: Boolean = false, content: @Composable () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = !half),
        containerColor = MaterialTheme.colorScheme.surface,
    ) { content() }
}

@Composable
internal fun SheetTitle(title: String, close: () -> Unit, submit: (() -> Unit)? = null, action: String = "完成") {
    Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        LedgerIcon("返回", close) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, null) }
        Text(title, Modifier.weight(1f), fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        if (submit != null) TextButton(onClick = submit) { Text(action) }
    }
}

@Composable
private fun RecordRow(
    record: LedgerRecord, category: String?, revealed: Boolean, rail: Boolean,
    pullRail: (Float, Boolean) -> Unit, reveal: () -> Unit, open: () -> Unit, locate: () -> Unit, delete: () -> Unit,
) {
    val c = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val revealPx = with(density) { 72.dp.toPx() }
    val scope = rememberCoroutineScope()
    var offset by remember(record.id) { mutableFloatStateOf(0f) }
    var settle by remember(record.id) { mutableStateOf<Job?>(null) }
    LaunchedEffect(revealed) {
        settle?.cancel()
        settle = scope.launch { animate(offset, if (revealed) -revealPx else 0f, animationSpec = spring(stiffness = 710f)) { value, _ -> offset = value } }
    }
    Box(Modifier.fillMaxWidth().clipToBounds()) {
        if (offset < -1f) Box(
            Modifier.align(Alignment.CenterEnd).width(72.dp).height(66.dp).background(c.error).clickable(onClick = delete),
            contentAlignment = Alignment.Center,
        ) { Text("删除", color = c.onError, fontSize = 13.sp) }
        Row(
            Modifier.fillMaxWidth().graphicsLayer { translationX = offset }.background(c.surface)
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
                },
            verticalAlignment = Alignment.Top,
        ) {
            Column(Modifier.weight(1f).height(66.dp).clickable(onClick = open).padding(top = 5.dp, end = 6.dp)) {
                Text(record.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (record.detail.isNotBlank()) Text(record.detail, fontSize = 12.sp, color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Column(Modifier.width(88.dp), horizontalAlignment = Alignment.End) {
                Text(
                    listOf(record.time, category.orEmpty()).filter(String::isNotBlank).joinToString(" · "),
                    modifier = Modifier.fillMaxWidth().height(22.dp).padding(top = 5.dp), color = c.onSurfaceVariant,
                    textAlign = TextAlign.End, maxLines = 1, fontSize = 11.sp, overflow = TextOverflow.Ellipsis,
                )
                if (record.point != null) LedgerIcon("在地图定位 ${record.title}", locate) { LedgerGlyph("pin", c.primary, 17.dp) }
                else Box(Modifier.height(44.dp))
            }
        }
    }
}
