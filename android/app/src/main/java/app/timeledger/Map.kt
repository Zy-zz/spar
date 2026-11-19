package app.timeledger

import android.Manifest
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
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
private const val LABELS = "ledger-labels"

internal data class MapCamera(val lat: Double, val lng: Double, val zoom: Double, val bearing: Double = 0.0, val tilt: Double = 0.0) {
    fun position(): CameraPosition = CameraPosition.Builder().target(LatLng(lat, lng)).zoom(zoom).bearing(bearing).tilt(tilt).build()
}

internal data class MapDot(val id: String, val point: LedgerPoint, val label: String = "", val current: Boolean = false)
private data class Scale(val meters: Int, val width: Double)

@Composable
internal fun LedgerMap(
    records: List<LedgerRecord>, focus: LedgerPoint?, camera: MapCamera?, onCamera: (MapCamera) -> Unit,
    back: () -> Unit, filters: () -> Unit, openGroup: (List<String>) -> Unit,
) {
    var user by remember { mutableStateOf<LedgerPoint?>(null) }
    var warning by remember { mutableStateOf<String?>(null) }
    var selected by remember(focus) { mutableStateOf<String?>(null) }
    val groups = remember(records) {
        records.filter { it.point != null }.groupBy {
            val point = it.point!!
            "${(point.lat * 10000).roundToInt()}|${(point.lng * 10000).roundToInt()}"
        }
    }
    val dots = remember(groups, user) {
        groups.map { (key, group) -> MapDot(key, group.first().point!!, group.size.toString()) } +
            listOfNotNull(user?.let { MapDot("user", it, current = true) })
    }
    val current by rememberUpdatedState(user)
    val locate = rememberLocator({ user = it; warning = null }, { warning = it })
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize()) {
        LedgerMapSurface(dots, user ?: focus, camera, onCamera, marker = { selected = it.takeIf(groups::containsKey) })
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                LedgerIcon("返回记录", back) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, null, tint = colors.onSurface) }
                LedgerIcon("更多", filters) { LedgerGlyph("more", colors.onSurface, 23.dp) }
            }
            Box(Modifier.weight(1f))
            warning?.let {
                Text(it, Modifier.padding(18.dp).background(colors.surface.copy(alpha = .92f)).padding(8.dp), fontSize = 13.sp)
            }
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, bottom = 37.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                Box(Modifier.weight(1f)) {
                    groups[selected]?.let { group ->
                        val first = group.first()
                        Column(Modifier.clip(RoundedCornerShape(12.dp)).background(colors.surface)
                            .clickable { openGroup(group.map(LedgerRecord::id)); selected = null }.padding(12.dp)) {
                            Text(if (group.size == 1) first.title else first.place.ifBlank { "地图标记" }, fontWeight = FontWeight.SemiBold)
                            Text(if (group.size == 1) first.place else "${group.size} 条记录", color = colors.onSurfaceVariant, fontSize = 12.sp)
                        }
                    }
                }
                LedgerIcon("获取当前位置", locate) { LedgerGlyph("locate", if (current == null) colors.onSurface else colors.primary, 23.dp) }
            }
        }
    }
}

@Composable
internal fun LedgerMapSurface(
    dots: List<MapDot>, focus: LedgerPoint?, camera: MapCamera? = null, onCamera: (MapCamera) -> Unit = {},
    marker: (String) -> Unit = {}, pick: ((LedgerPoint) -> Unit)? = null,
) {
    val context = LocalContext.current
    val life = LocalLifecycleOwner.current.lifecycle
    val colors = MaterialTheme.colorScheme
    val dark = isSystemInDarkTheme()
    val density = LocalDensity.current.density
    val mapColor = if (dark) Color(0xFF343936) else Color(0xFFE9E8E0)
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var loaded by remember { mutableStateOf<Style?>(null) }
    var scale by remember { mutableStateOf<Scale?>(null) }
    val tap by rememberUpdatedState(pick)
    val tapMarker by rememberUpdatedState(marker)
    val atCamera by rememberUpdatedState(onCamera)
    val look = if (dark) "dark" else "positron"
    val view = remember(context) {
        val point = focus ?: dots.firstOrNull()?.point ?: initialPoint
        val start = camera ?: MapCamera(point.lat, point.lng, 13.6)
        MapView(context, MapLibreMapOptions.createFromAttributes(context).textureMode(true).compassEnabled(false)
            .logoEnabled(false).attributionEnabled(false).camera(start.position())).also { it.onCreate(null) }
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
        view.getMapAsync { ready ->
            if (!active) return@getMapAsync
            map = ready
            ready.addOnMapClickListener { at ->
                if (tap != null) {
                    tap?.invoke(LedgerPoint(at.latitude, at.longitude))
                } else {
                    val screen = ready.projection.toScreenLocation(at)
                    val hit = 22f * density
                    ready.queryRenderedFeatures(android.graphics.RectF(screen.x - hit, screen.y - hit, screen.x + hit, screen.y + hit), DOTS)
                        .firstOrNull()?.getStringProperty("id")?.let(tapMarker)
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
            ready.addOnCameraMoveListener(::updateScale)
            ready.addOnCameraIdleListener {
                updateScale()
                val position = ready.cameraPosition
                position.target?.let { atCamera(MapCamera(it.latitude, it.longitude, position.zoom, position.bearing, position.tilt)) }
            }
            updateScale()
        }
        onDispose { active = false }
    }
    LaunchedEffect(map, look) {
        val active = map ?: return@LaunchedEffect
        loaded = null
        active.setStyle(Style.Builder().fromUri("https://tiles.openfreemap.org/styles/$look")) { style ->
            style.addSource(GeoJsonSource(SOURCE))
            style.addLayer(CircleLayer(DOTS, SOURCE).withProperties(
                PropertyFactory.circleRadius(Expression.switchCase(Expression.get("current"), Expression.literal(6), Expression.literal(12))),
                PropertyFactory.circleColor(Expression.switchCase(Expression.get("current"),
                    Expression.color(Color(0xFF1675F3).toArgb()), Expression.color(colors.primary.toArgb()))),
                PropertyFactory.circleStrokeColor(colors.surface.toArgb()), PropertyFactory.circleStrokeWidth(1.8f),
            ))
            style.addLayer(SymbolLayer(LABELS, SOURCE).withProperties(
                PropertyFactory.textField(Expression.get("label")), PropertyFactory.textSize(12f),
                PropertyFactory.textFont(arrayOf("Noto Sans Regular")), PropertyFactory.textAllowOverlap(true),
                PropertyFactory.textColor(colors.surface.toArgb()),
            ))
            loaded = style
        }
    }
    LaunchedEffect(loaded, dots) {
        val features = dots.map { dot ->
            Feature.fromGeometry(Point.fromLngLat(dot.point.lng, dot.point.lat)).apply {
                addStringProperty("id", dot.id); addStringProperty("label", dot.label); addBooleanProperty("current", dot.current)
            }
        }
        loaded?.getSourceAs<GeoJsonSource>(SOURCE)?.setGeoJson(FeatureCollection.fromFeatures(features))
    }
    LaunchedEffect(map, focus) {
        if (focus != null) {
            val update = CameraUpdateFactory.newLatLngZoom(LatLng(focus.lat, focus.lng), 15.0)
            if (ValueAnimator.areAnimatorsEnabled()) map?.animateCamera(update, 390) else map?.moveCamera(update)
        }
    }
    Box(Modifier.fillMaxSize().background(mapColor)) {
        AndroidView(factory = { view }, Modifier.fillMaxSize())
        Column(Modifier.align(Alignment.BottomStart).windowInsetsPadding(WindowInsets.safeDrawing).padding(start = 13.dp, bottom = 24.dp)) {
            scale?.let { value ->
                if (pick == null) {
                    AnimatedContent(value.meters, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "比例尺") { meters ->
                        Text(if (meters < 1000) "$meters 米" else "${meters / 1000} 公里", fontSize = 10.sp,
                            modifier = Modifier.background(colors.surface.copy(alpha = .83f)).padding(horizontal = 2.dp))
                    }
                    Box(Modifier.width(value.width.dp.coerceIn(12.dp, 90.dp)).height(1.dp).background(colors.onSurface))
                }
            }
        }
        MapCredits()
    }
}

@Composable
private fun BoxScope.MapCredits() {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.align(Alignment.BottomEnd).windowInsetsPadding(WindowInsets.safeDrawing).padding(end = 3.dp, bottom = 2.dp)
            .background(colors.surface.copy(alpha = .85f)).padding(horizontal = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        listOf("OpenFreeMap" to "https://openfreemap.org/", "© OpenMapTiles" to "https://openmaptiles.org/",
            "© OpenStreetMap" to "https://www.openstreetmap.org/copyright").forEach { (name, url) ->
            Text(name, Modifier.clickable {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            }, fontSize = 9.sp, color = colors.onSurfaceVariant, maxLines = 1)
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
