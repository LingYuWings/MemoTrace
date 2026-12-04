package com.lingyuwings.memotrace.map

import android.content.Context
import android.view.View
import android.widget.FrameLayout
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.amap.api.maps.AMap
import com.amap.api.maps.CameraUpdateFactory
import com.amap.api.maps.TextureMapView
import com.amap.api.maps.model.BitmapDescriptorFactory
import com.amap.api.maps.model.LatLng
import com.amap.api.maps.model.LatLngBounds
import com.amap.api.maps.model.MarkerOptions
import com.amap.api.maps.model.PolylineOptions
import com.lingyuwings.memotrace.R
import kotlinx.coroutines.delay

internal enum class MapLoadState { Loading, Ready, Failed }

internal enum class TrailLineStyle(val argb: Int) {
    Nearby(0xff505b65.toInt()),
    Distant(0xff9c5b05.toInt()),
    Reference(0xff007a69.toInt()),
}

@Composable
internal fun AmapTrailView(
    apiKey: String,
    session: TrailRouteSession,
    onMarkerClick: (List<Long>) -> Unit,
    onSegmentClick: (PhotoSegment) -> Unit,
    onLoadState: (MapLoadState) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentMarkerClick by rememberUpdatedState(onMarkerClick)
    val currentSegmentClick by rememberUpdatedState(onSegmentClick)
    val currentLoadState by rememberUpdatedState(onLoadState)
    var state by remember { mutableStateOf(MapLoadState.Loading) }
    val dark = isSystemInDarkTheme()
    val view = remember(context, apiKey) {
        AmapTrailController(
            context,
            apiKey,
            onMarker = { currentMarkerClick(it) },
            onSegment = { currentSegmentClick(it) },
            onLoad = { state = it },
        )
    }
    val markers = session.trail.markers
    val segments = session.trail.segments.associateWith { session.geometry(it) }
    AndroidView(
        factory = { view.create() },
        modifier = modifier,
        update = { view.draw(markers, segments, dark) },
    )
    DisposableEffect(lifecycle, view) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> view.resume()
                Lifecycle.Event.ON_PAUSE -> view.pause()
                Lifecycle.Event.ON_DESTROY -> view.destroy()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            view.destroy()
        }
    }
    LaunchedEffect(state, view) {
        currentLoadState(state)
        if (state == MapLoadState.Loading) {
            delay(12_000)
            if (state == MapLoadState.Loading) currentLoadState(MapLoadState.Failed)
        }
    }
}

private class AmapTrailController(
    private val context: Context,
    private val key: String,
    private val onMarker: (List<Long>) -> Unit,
    private val onSegment: (PhotoSegment) -> Unit,
    private val onLoad: (MapLoadState) -> Unit,
) {
    private val density = context.resources.displayMetrics.density
    private var mapView: TextureMapView? = null
    private var map: AMap? = null
    private var resumed = false
    private var loaded = false
    private var cameraFitted = false
    private var dark: Boolean? = null
    private var markers = emptyMap<Wgs84, List<Long>>()
    private var segments = emptyMap<PhotoSegment, List<List<RoutePoint>>?>()
    private var mapCoordinates = emptyMap<Wgs84, LatLng>()
    private val markerIds = mutableMapOf<String, List<Long>>()
    private val polylineIds = mutableMapOf<String, PhotoSegment>()

    fun create(): View {
        val container = FrameLayout(context)
        try {
            configureAmap(context, key)
            val view = TextureMapView(context)
            mapView = view
            view.onCreate(null)
            val controller = checkNotNull(view.map)
            map = controller
            controller.uiSettings.isZoomControlsEnabled = false
            controller.uiSettings.isTiltGesturesEnabled = false
            controller.uiSettings.isRotateGesturesEnabled = false
            controller.setOnMarkerClickListener { marker ->
                markerIds[marker.id]?.let(onMarker)
                true
            }
            controller.setOnPolylineClickListener { polyline ->
                polylineIds[polyline.id]?.let(onSegment)
            }
            controller.setOnMapLoadedListener {
                loaded = true
                fitInitialCamera()
                onLoad(MapLoadState.Ready)
            }
            container.addView(view, FrameLayout.LayoutParams(-1, -1))
        } catch (_: Exception) {
            destroy()
            onLoad(MapLoadState.Failed)
        } catch (_: LinkageError) {
            destroy()
            onLoad(MapLoadState.Failed)
        }
        return container
    }

    fun draw(
        newMarkers: Map<Wgs84, List<Long>>,
        newSegments: Map<PhotoSegment, List<List<RoutePoint>>?>,
        useDarkMap: Boolean,
    ) {
        val map = map ?: return
        try {
            if (dark != useDarkMap) {
                map.mapType = if (useDarkMap) AMap.MAP_TYPE_NIGHT else AMap.MAP_TYPE_NORMAL
                dark = useDarkMap
            }
            if (newMarkers == markers && newSegments == segments) return
            if (newMarkers.keys != markers.keys) {
                mapCoordinates = newMarkers.keys.associateWith { it.toAmapCoordinate(context) }
            }
            markers = newMarkers
            segments = newSegments
            map.clear()
            markerIds.clear()
            polylineIds.clear()

            for ((segment, geometry) in segments) {
                val style = when {
                    geometry != null -> TrailLineStyle.Reference
                    segment.isNearby -> TrailLineStyle.Nearby
                    else -> TrailLineStyle.Distant
                }
                val lines = geometry?.map { segmentLine ->
                    segmentLine.map { LatLng(it.latitude, it.longitude) }
                } ?: listOf(
                    listOfNotNull(mapCoordinates[segment.from], mapCoordinates[segment.to]),
                )
                for (line in lines) {
                    if (line.size < 2) continue
                    val options = PolylineOptions().addAll(line).color(style.argb)
                        .width(6 * density)
                        .zIndex(if (geometry != null) 2f else 1f)
                        .setDottedLine(style != TrailLineStyle.Reference)
                        .setDottedLineType(
                            if (style == TrailLineStyle.Nearby) PolylineOptions.DOTTEDLINE_TYPE_SQUARE
                            else PolylineOptions.DOTTEDLINE_TYPE_CIRCLE,
                        )
                    map.addPolyline(options)?.let { polylineIds[it.id] = segment }
                }
            }
            val icon = BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_CYAN)
            for ((point, ids) in markers) {
                val coordinate = mapCoordinates.getValue(point)
                val marker = map.addMarker(
                    MarkerOptions().position(coordinate).icon(icon)
                        .title(context.resources.getQuantityString(R.plurals.amap_marker_photos, ids.size, ids.size)),
                )
                if (marker != null) markerIds[marker.id] = ids
            }
            fitInitialCamera()
        } catch (_: Exception) {
            onLoad(MapLoadState.Failed)
        } catch (_: LinkageError) {
            onLoad(MapLoadState.Failed)
        }
    }

    fun resume() {
        if (resumed) return
        mapView?.let {
            it.onResume()
            resumed = true
        }
    }

    fun pause() {
        if (!resumed) return
        resumed = false
        mapView?.onPause()
    }

    fun destroy() {
        pause()
        val view = mapView
        mapView = null
        map = null
        view?.onDestroy()
    }

    private fun fitInitialCamera() {
        val map = map ?: return
        val points = mapCoordinates.values.distinct()
        if (!loaded || cameraFitted || points.isEmpty()) return
        val update = if (points.size == 1) {
            CameraUpdateFactory.newLatLngZoom(points.single(), 15f)
        } else {
            val bounds = LatLngBounds.builder()
            points.forEach(bounds::include)
            CameraUpdateFactory.newLatLngBounds(bounds.build(), (24 * density).toInt())
        }
        map.moveCamera(update)
        cameraFitted = true
    }
}
