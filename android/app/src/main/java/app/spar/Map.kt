package app.spar

import android.Manifest
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.location.Geocoder
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.view.MotionEvent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.TransitionOptions
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point
import java.util.Locale
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

private val initialPoint = LedgerPoint(31.2228, 121.4456)
private const val SOURCE = "ledger-points"
private const val DOTS = "ledger-dots"
private const val USER = "ledger-user"
private const val PAW_SINGLE = "paw-single"
private const val PAW_CLUSTER = "paw-cluster"

internal data class MapCamera(val lat: Double, val lng: Double, val zoom: Double, val bearing: Double = 0.0, val tilt: Double = 0.0) {
    fun position(): CameraPosition = CameraPosition.Builder().target(LatLng(lat, lng)).zoom(zoom).bearing(bearing).tilt(tilt).build()
}

internal data class MapDot(val id: String, val point: LedgerPoint, val label: String = "", val current: Boolean = false)
private data class Scale(val meters: Int, val width: Double)
internal class MapZoomer { var zoomBy: ((Double) -> Unit)? = null }

private fun groupKey(point: LedgerPoint): String =
    "${(point.lat * 10000).roundToInt()}|${(point.lng * 10000).roundToInt()}"

@Composable
internal fun LedgerMap(
    records: List<LedgerRecord>, focus: LedgerPoint?, camera: MapCamera?, onCamera: (MapCamera) -> Unit,
    back: () -> Unit, filters: () -> Unit, openGroup: (List<String>) -> Unit,
) {
    var user by remember { mutableStateOf<LedgerPoint?>(null) }
    var warning by remember { mutableStateOf<String?>(null) }
    val groups = remember(records) {
        records.filter { it.point != null }.groupBy { groupKey(it.point!!) }
    }
    var selected by remember(focus) { mutableStateOf(focus?.let(::groupKey)?.takeIf(groups::containsKey)) }
    val activeSelected = selected?.takeIf(groups::containsKey)
    val dots = remember(groups, user) {
        groups.map { (key, group) ->
            MapDot(
                id = key,
                point = group.first().point!!,
                label = if (group.size > 1) group.size.toString() else "",
            )
        } + listOfNotNull(user?.let { MapDot("user", it, current = true) })
    }
    val current by rememberUpdatedState(user)
    val locate = rememberLocator({ user = it; warning = null }, { warning = it })
    val zoomer = remember { MapZoomer() }
    val c = Ledger.colors
    Box(Modifier.fillMaxSize()) {
        LedgerMapSurface(
            dots, user ?: focus, camera, onCamera,
            marker = { selected = it.takeIf(groups::containsKey) },
            selectedId = activeSelected, zoomer = zoomer,
        )
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = Space.s, vertical = Space.xs), horizontalArrangement = Arrangement.SpaceBetween) {
                LedgerIconButton("返回记录", back, map = true) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, null, tint = c.ink, modifier = Modifier.size(20.dp))
                }
                LedgerIconButton("筛选", filters, map = true) { LedgerGlyph("filter", c.ink, 18.dp) }
            }
            Box(Modifier.weight(1f))
            warning?.let {
                Text(it, Modifier.padding(horizontal = Space.page, vertical = Space.s).floatingShadow(c.shadow, Radius.md)
                    .clip(Radius.Card).background(c.card).padding(horizontal = Space.m, vertical = Space.s),
                    style = LedgerType.callout, color = c.seal)
            }
            Row(
                Modifier.fillMaxWidth().padding(start = Space.page, end = Space.s, bottom = Space.xxl + Space.xs),
                verticalAlignment = Alignment.Bottom,
            ) {
                Box(Modifier.weight(1f)) {
                    groups[selected]?.let { group ->
                        val first = group.first()
                        Row(
                            Modifier.floatingShadow(c.shadow, Radius.md).clip(Radius.Card).background(c.card)
                                .border(LedgerStroke.card, c.rule, Radius.Card)
                                .clickable { openGroup(group.map(LedgerRecord::id)); selected = null }
                                .padding(horizontal = 14.dp, vertical = Space.m),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f, fill = false)) {
                                Text(if (group.size == 1) first.title else first.place.ifBlank { "地图标记" }, style = LedgerType.headline, color = c.ink)
                                Text(if (group.size == 1) first.place.ifBlank { dayTitle(java.time.LocalDate.parse(first.day)) } else "${group.size} 条记录",
                                    Modifier.padding(top = 2.dp), style = LedgerType.caption, color = c.muted)
                            }
                            Text("›", Modifier.padding(start = Space.m), style = LedgerType.heading, color = c.faint)
                        }
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Space.s)) {
                    Column(
                        Modifier.width(36.dp).floatingShadow(c.shadow, 18.dp).clip(Radius.Pill).background(c.card)
                            .border(LedgerStroke.card, c.rule, Radius.Pill),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            Modifier.fillMaxWidth().height(36.dp).clickable(role = Role.Button) { zoomer.zoomBy?.invoke(1.0) }
                                .semantics { contentDescription = "放大地图" },
                            contentAlignment = Alignment.Center,
                        ) { Text("+", style = LedgerType.heading, color = c.ink) }
                        HorizontalDivider(thickness = LedgerStroke.hairline, color = c.rule)
                        Box(
                            Modifier.fillMaxWidth().height(36.dp).clickable(role = Role.Button) { zoomer.zoomBy?.invoke(-1.0) }
                                .semantics { contentDescription = "缩小地图" },
                            contentAlignment = Alignment.Center,
                        ) { Text("−", style = LedgerType.heading, color = c.ink) }
                    }
                    LedgerIconButton("获取当前位置", locate, map = true) { LedgerGlyph("locate", if (current == null) c.ink else c.accent, 20.dp) }
                }
            }
        }
    }
}

@SuppressLint("ClickableViewAccessibility")
@Composable
internal fun LedgerMapSurface(
    dots: List<MapDot>, focus: LedgerPoint?, camera: MapCamera? = null, onCamera: (MapCamera) -> Unit = {},
    marker: (String) -> Unit = {}, pick: ((LedgerPoint) -> Unit)? = null, selectedId: String? = null, zoomer: MapZoomer? = null,
) {
    val context = LocalContext.current
    val life = LocalLifecycleOwner.current.lifecycle
    val c = Ledger.colors
    val dark = c.dark
    val density = LocalDensity.current.density
    val mapColor = c.field
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var loaded by remember { mutableStateOf<Style?>(null) }
    var scale by remember { mutableStateOf<Scale?>(null) }
    val shown = remember { LinkedHashMap<String, MapDot>() }
    val features = remember { LinkedHashMap<String, Feature>() }
    var syncedStyle by remember { mutableStateOf<Style?>(null) }
    var selectedPos by remember { mutableStateOf<android.graphics.PointF?>(null) }
    val tap by rememberUpdatedState(pick)
    val tapMarker by rememberUpdatedState(marker)
    val atCamera by rememberUpdatedState(onCamera)
    val currentDots by rememberUpdatedState(dots)
    val currentSelectedId by rememberUpdatedState(selectedId)
    val look = if (dark) "dark" else "positron"
    fun syncSelectedPos(activeMap: MapLibreMap? = map) {
        val target = currentSelectedId?.let { id -> currentDots.firstOrNull { it.id == id && !it.current } }
        selectedPos = if (activeMap != null && target != null) {
            activeMap.projection.toScreenLocation(LatLng(target.point.lat, target.point.lng))
        } else {
            null
        }
    }
    val view = remember(context) {
        val point = focus ?: dots.firstOrNull()?.point ?: initialPoint
        val start = camera ?: MapCamera(point.lat, point.lng, 12.6)
        MapView(context, MapLibreMapOptions.createFromAttributes(context).textureMode(true).compassEnabled(false)
            .logoEnabled(false).attributionEnabled(false).camera(start.position())).apply {
            onCreate(null)
            isFocusable = true
            isFocusableInTouchMode = true
            // 防止父级 Compose 容器劫持双指缩放与拖拽事件。
            setOnTouchListener { v, _ -> v.parent?.requestDisallowInterceptTouchEvent(true); false }
            setOnGenericMotionListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_SCROLL) {
                    val vScroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
                    if (vScroll != 0f) {
                        map?.moveCamera(CameraUpdateFactory.zoomBy(vScroll * 0.55, android.graphics.Point(event.x.toInt(), event.y.toInt())))
                        return@setOnGenericMotionListener true
                    }
                }
                false
            }
        }
    }
    DisposableEffect(life, view) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> view.onStart()
                Lifecycle.Event.ON_RESUME -> view.onResume()
                Lifecycle.Event.ON_PAUSE -> view.onPause()
                Lifecycle.Event.ON_STOP -> view.onStop()
                else -> Unit
            }
        }
        life.addObserver(observer)
        onDispose {
            life.removeObserver(observer)
            if (life.currentState.isAtLeast(Lifecycle.State.RESUMED)) view.onPause()
            if (life.currentState.isAtLeast(Lifecycle.State.STARTED)) view.onStop()
            view.onDestroy()
        }
    }
    DisposableEffect(view) {
        var active = true
        val onLayout = android.view.View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> syncSelectedPos() }
        view.addOnLayoutChangeListener(onLayout)
        view.getMapAsync { ready ->
            if (!active) return@getMapAsync
            map = ready
            ready.uiSettings.apply {
                isZoomGesturesEnabled = true
                isDoubleTapGesturesEnabled = true
                isQuickZoomGesturesEnabled = true
                isScrollGesturesEnabled = true
                isRotateGesturesEnabled = true
                isTiltGesturesEnabled = true
                isScaleVelocityAnimationEnabled = true
                isIncreaseScaleThresholdWhenRotating = false
            }
            zoomer?.zoomBy = { delta ->
                val update = CameraUpdateFactory.zoomBy(delta)
                if (ValueAnimator.areAnimatorsEnabled()) ready.animateCamera(update, 220) else ready.moveCamera(update)
            }
            ready.addOnMapClickListener { at ->
                if (tap != null) {
                    tap?.invoke(LedgerPoint(at.latitude, at.longitude))
                } else {
                    val screen = ready.projection.toScreenLocation(at)
                    val hit = 26f * density
                    val hitId = ready.queryRenderedFeatures(RectF(screen.x - hit, screen.y - hit, screen.x + hit, screen.y + hit), DOTS)
                        .firstOrNull()?.getStringProperty("id")
                    tapMarker(hitId.orEmpty())
                }
                true
            }
            fun updateScale() {
                val position = ready.cameraPosition
                val target = position.target ?: return
                val metersPerDp = ready.projection.getMetersPerPixelAtLatitude(target.latitude) * density
                val ideal = metersPerDp * 86.0
                if (!ideal.isFinite() || ideal <= 0) return
                val power = 10.0.pow(floor(log10(ideal)))
                val chosen = listOf(1, 2, 5).last { it * power <= ideal + 1e-9 }
                val meters = (chosen * power).coerceAtLeast(1.0)
                scale = Scale(meters.roundToInt(), meters / metersPerDp)
            }
            ready.addOnCameraMoveListener {
                updateScale()
                syncSelectedPos(ready)
            }
            ready.addOnCameraIdleListener {
                updateScale()
                syncSelectedPos(ready)
                val position = ready.cameraPosition
                position.target?.let { atCamera(MapCamera(it.latitude, it.longitude, position.zoom, position.bearing, position.tilt)) }
            }
            updateScale()
            syncSelectedPos(ready)
        }
        onDispose {
            active = false
            zoomer?.zoomBy = null
            view.removeOnLayoutChangeListener(onLayout)
        }
    }
    LaunchedEffect(map, look) {
        val active = map ?: return@LaunchedEffect
        loaded = null
        active.setStyle(Style.Builder().fromUri("https://tiles.openfreemap.org/styles/$look")) { style ->
            // 标签不做淡入淡出，避免数据更新时数字闪烁。
            style.transition = TransitionOptions(0, 0, false)
            style.addImage(PAW_SINGLE, createCatPawBitmap(density, 28f, c.paw.toArgb(), c.card.toArgb()))
            style.addImage(PAW_CLUSTER, createCatPawBitmap(density, 34f, c.paw.toArgb(), c.card.toArgb()))
            style.addSource(GeoJsonSource(SOURCE, FeatureCollection.fromFeatures(features.values.toList())))
            style.addLayer(CircleLayer(USER, SOURCE).withFilter(Expression.eq(Expression.get("current"), Expression.literal(true)))
                .withProperties(
                    PropertyFactory.circleRadius(7.5f),
                    PropertyFactory.circleColor(c.ink.toArgb()),
                    PropertyFactory.circleStrokeColor(c.card.toArgb()),
                    PropertyFactory.circleStrokeWidth(2.5f),
                ))
            style.addLayer(SymbolLayer(DOTS, SOURCE)
                .withFilter(Expression.neq(Expression.get("current"), Expression.literal(true)))
                .withProperties(
                    PropertyFactory.iconImage(Expression.switchCase(Expression.get("single"), Expression.literal(PAW_SINGLE), Expression.literal(PAW_CLUSTER))),
                    PropertyFactory.iconAllowOverlap(true),
                    PropertyFactory.iconIgnorePlacement(true),
                    PropertyFactory.textField(Expression.get("label")),
                    PropertyFactory.textSize(10.5f),
                    PropertyFactory.textFont(arrayOf("Noto Sans Regular")),
                    PropertyFactory.textOffset(arrayOf(0f, 0.25f)),
                    PropertyFactory.textColor(c.card.toArgb()),
                    PropertyFactory.textAllowOverlap(true),
                    PropertyFactory.textIgnorePlacement(true),
                ))
            loaded = style
        }
    }
    LaunchedEffect(map, dots, selectedId) {
        syncSelectedPos(map)
    }
    LaunchedEffect(loaded, dots) {
        // 按 id 比对：只新建/替换变化的标记、移除消失的标记；没有变化时不触碰数据源，避免整层重绘闪烁。
        val wanted = dots.associateBy(MapDot::id)
        var changed = false
        (shown.keys - wanted.keys).forEach { id -> shown.remove(id); features.remove(id); changed = true }
        wanted.forEach { (id, dot) ->
            if (shown[id] != dot) {
                shown[id] = dot
                features[id] = Feature.fromGeometry(Point.fromLngLat(dot.point.lng, dot.point.lat)).apply {
                    addStringProperty("id", dot.id); addStringProperty("label", dot.label)
                    addBooleanProperty("current", dot.current); addBooleanProperty("single", !dot.current && dot.label.isEmpty())
                }
                changed = true
            }
        }
        val source = loaded?.getSourceAs<GeoJsonSource>(SOURCE) ?: return@LaunchedEffect
        if (changed || syncedStyle != loaded) {
            source.setGeoJson(FeatureCollection.fromFeatures(features.values.toList()))
            syncedStyle = loaded
        }
    }
    LaunchedEffect(map, focus) {
        if (focus != null) {
            val update = CameraUpdateFactory.newLatLngZoom(LatLng(focus.lat, focus.lng), 15.0)
            if (ValueAnimator.areAnimatorsEnabled()) map?.animateCamera(update, 390) else map?.moveCamera(update)
        }
    }
    Box(Modifier.fillMaxSize().background(mapColor)) {
        AndroidView(factory = { view }, Modifier.fillMaxSize())
        val activeDot = selectedId?.let { id -> dots.firstOrNull { it.id == id && !it.current } }
        val activePos = selectedPos
        if (activeDot != null && activePos != null) {
            Box(Modifier.fillMaxSize().clipToBounds()) {
                SelectedPawOverlay(activeDot, activePos)
            }
        }
        Column(Modifier.align(Alignment.BottomStart).windowInsetsPadding(WindowInsets.safeDrawing).padding(start = Space.m, bottom = Space.xs)) {
            scale?.let { value ->
                if (pick == null) {
                    AnimatedContent(value.meters, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "比例尺") { meters ->
                        Text(if (meters < 1000) "$meters 米" else "${meters / 1000} 公里", style = LedgerType.caption, color = c.ink,
                            modifier = Modifier.clip(Radius.Small).background(c.card.copy(alpha = .85f)).padding(horizontal = Space.xs))
                    }
                    Box(Modifier.padding(top = 2.dp).width(value.width.dp.coerceIn(12.dp, 90.dp)).height(LedgerStroke.card).background(c.ink))
                }
            }
        }
        MapCredits()
    }
}

@Composable
private fun BoxScope.MapCredits() {
    val context = LocalContext.current
    val c = Ledger.colors
    Row(
        Modifier.align(Alignment.BottomEnd).windowInsetsPadding(WindowInsets.safeDrawing).padding(end = Space.xs, bottom = 2.dp)
            .clip(Radius.Small).background(c.card.copy(alpha = .85f)).padding(horizontal = Space.xs),
        horizontalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        listOf("OpenFreeMap" to "https://openfreemap.org/", "© OpenMapTiles" to "https://openmaptiles.org/",
            "© OpenStreetMap" to "https://www.openstreetmap.org/copyright").forEach { (name, url) ->
            Text(name, Modifier.clickable {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            }, style = LedgerType.label.copy(fontWeight = FontWeight.Normal, letterSpacing = 0.sp), color = c.muted, maxLines = 1)
        }
    }
}

@SuppressLint("MissingPermission")
@Composable
internal fun rememberLocator(found: (LedgerPoint) -> Unit, failed: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    val onFound by rememberUpdatedState(found)
    val onFailed by rememberUpdatedState(failed)
    val cancellation = remember { arrayOfNulls<android.os.CancellationSignal>(1) }
    DisposableEffect(Unit) { onDispose { cancellation[0]?.cancel() } }
    val permissions = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    val grant = { permission: String -> ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED }
    val request = {
        val manager = context.getSystemService(LocationManager::class.java)
        val providers = if (grant(permissions[0])) listOf("fused", LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            else listOf("fused", LocationManager.NETWORK_PROVIDER)
        val provider = manager?.let { m -> providers.firstOrNull { it in m.getProviders(true) } }
        if (manager == null || provider == null) onFailed("暂时找不到可用定位")
        else runCatching {
            cancellation[0]?.cancel()
            val signal = android.os.CancellationSignal()
            cancellation[0] = signal
            LocationManagerCompat.getCurrentLocation(manager, provider, signal, ContextCompat.getMainExecutor(context)) { location: android.location.Location? ->
                if (location == null) onFailed("暂时未获取到当前位置")
                else onFound(LedgerPoint(location.latitude, location.longitude, location.accuracy.toDouble(), "device"))
            }
        }.onFailure { onFailed("暂时未获取到当前位置") }
        Unit
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.any { it }) request() else onFailed("可以在系统设置中允许定位")
    }
    return { if (permissions.any(grant)) request() else launcher.launch(permissions) }
}

@Suppress("DEPRECATION")
internal suspend fun namePoint(context: android.content.Context, point: LedgerPoint): String = withContext(Dispatchers.IO) {
    if (!Geocoder.isPresent()) return@withContext ""
    runCatching {
        val address = Geocoder(context, Locale.SIMPLIFIED_CHINESE).getFromLocation(point.lat, point.lng, 1)?.firstOrNull()
        address?.let { listOf(it.featureName, it.thoroughfare, it.subLocality, it.locality).firstOrNull { part -> !part.isNullOrBlank() } }.orEmpty()
    }.getOrDefault("")
}

private fun drawCatPaw(canvas: Canvas, cx: Float, cy: Float, sizePx: Float, paint: Paint) {
    val left = cx - sizePx / 2f
    val top = cy - sizePx / 2f
    val s = sizePx / 24f
    val main = Path().apply {
        moveTo(left + 12f * s, top + 11.2f * s)
        cubicTo(left + 15.8f * s, top + 11.2f * s, left + 18.8f * s, top + 14.2f * s, left + 18.6f * s, top + 17.7f * s)
        cubicTo(left + 18.4f * s, top + 20.2f * s, left + 15.8f * s, top + 21.2f * s, left + 13.7f * s, top + 20.6f * s)
        cubicTo(left + 12.6f * s, top + 20.3f * s, left + 11.4f * s, top + 20.3f * s, left + 10.3f * s, top + 20.6f * s)
        cubicTo(left + 8.2f * s, top + 21.2f * s, left + 5.6f * s, top + 20.2f * s, left + 5.4f * s, top + 17.7f * s)
        cubicTo(left + 5.2f * s, top + 14.2f * s, left + 8.2f * s, top + 11.2f * s, left + 12f * s, top + 11.2f * s)
        close()
    }
    val toes = listOf(
        Triple(5.2f, 10.2f, -24f),
        Triple(9.4f, 6.7f, -9f),
        Triple(14.6f, 6.7f, 9f),
        Triple(18.8f, 10.2f, 24f),
    )
    canvas.drawPath(main, paint)
    toes.forEach { (tx, ty, deg) ->
        val px = left + tx * s
        val py = top + ty * s
        canvas.save()
        canvas.rotate(deg, px, py)
        canvas.drawOval(px - 2.15f * s, py - 2.85f * s, px + 2.15f * s, py + 2.85f * s, paint)
        canvas.restore()
    }
}

private fun createCatPawBitmap(density: Float, sizeDp: Float, fillColor: Int, haloColor: Int): Bitmap {
    val px = (sizeDp * density).roundToInt().coerceAtLeast(24)
    val bitmap = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val center = px / 2f
    val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = haloColor
        style = Paint.Style.FILL_AND_STROKE
        strokeWidth = 2.8f * density
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = fillColor
        style = Paint.Style.FILL
    }
    drawCatPaw(canvas, center, center, px.toFloat(), haloPaint)
    drawCatPaw(canvas, center, center, px.toFloat(), fillPaint)
    return bitmap
}

@Composable
private fun SelectedPawOverlay(dot: MapDot, pos: android.graphics.PointF) {
    val c = Ledger.colors
    val single = dot.label.isEmpty()
    val canvasDp = if (single) 54.dp else 58.dp
    val badgeDp = if (single) 38.dp else 42.dp
    val pawDp = if (single) 24.dp else 28.dp
    val canvasPx = with(LocalDensity.current) { canvasDp.toPx() }
    val pawPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL } }
    val badgeColor = c.pawSelected
    val auraColor = badgeColor.copy(alpha = if (c.dark) 0.28f else 0.22f)
    val cardColor = c.card

    Box(
        Modifier.offset { IntOffset((pos.x - canvasPx / 2f).roundToInt(), (pos.y - canvasPx / 2f).roundToInt()) }.size(canvasDp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val auraRadius = (canvasDp.toPx() - 2.dp.toPx()) / 2f
            val badgeRadius = badgeDp.toPx() / 2f
            drawCircle(auraColor, radius = auraRadius, center = Offset(cx, cy))
            drawCircle(Color.Black.copy(alpha = 0.22f), radius = badgeRadius + 0.5.dp.toPx(), center = Offset(cx, cy + 1.8.dp.toPx()))
            drawCircle(badgeColor, radius = badgeRadius, center = Offset(cx, cy))
            drawCircle(cardColor, radius = badgeRadius, center = Offset(cx, cy), style = Stroke(width = 2.5.dp.toPx()))
            drawIntoCanvas { canvas ->
                pawPaint.color = cardColor.toArgb()
                drawCatPaw(canvas.nativeCanvas, cx, cy, pawDp.toPx(), pawPaint)
            }
        }
        if (!single) {
            Text(
                dot.label,
                Modifier.offset(y = pawDp * 0.16f),
                style = LedgerType.label.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.sp),
                color = badgeColor,
            )
        }
    }
}
