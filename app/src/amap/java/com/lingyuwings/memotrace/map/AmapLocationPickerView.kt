package com.lingyuwings.memotrace.map

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionContext
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCompositionContext
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.amap.api.maps.AMap
import com.amap.api.maps.CameraUpdateFactory
import com.amap.api.maps.TextureMapView
import com.amap.api.maps.model.BitmapDescriptorFactory
import com.amap.api.maps.model.CameraPosition
import com.amap.api.maps.model.MarkerOptions
import com.lingyuwings.memotrace.R

/**
 * Interactive AMap 3D crosshair location picker.
 * Renders AMap in GCJ-02 while converting initial/external targets from WGS84 -> GCJ-02 and
 * converting user-panned camera centers back from GCJ-02 -> WGS84 via high-precision inverse math.
 */
@Composable
internal fun AmapLocationPickerView(
    apiKey: String,
    targetWgs84: Wgs84,
    moveNonce: Int,
    initialZoom: Double,
    groups: List<PhotoPlaceGroup>,
    onCenterChanged: (Wgs84) -> Unit,
    onSelectGroupReference: (PhotoPlaceGroup) -> Unit,
    onLoadFailed: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val parentComposition = rememberCompositionContext()
    val currentCenterChanged by rememberUpdatedState(onCenterChanged)
    val currentGroupSelect by rememberUpdatedState(onSelectGroupReference)
    val currentLoadFailed by rememberUpdatedState(onLoadFailed)
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f

    var ready by remember { mutableStateOf(false) }
    val controller = remember(context, apiKey) {
        AmapPickerController(
            context = context,
            key = apiKey,
            initialTarget = targetWgs84,
            initialZoom = initialZoom.toFloat(),
            parentComposition = parentComposition,
            onCenterWgs84 = { currentCenterChanged(it) },
            onGroupTap = { currentGroupSelect(it) },
            onReady = { ready = true },
            onFailed = { currentLoadFailed() },
        )
    }

    AndroidView(
        factory = { controller.create() },
        modifier = modifier,
        update = {
            controller.updateThemeAndGroups(dark, groups)
        },
    )

    LaunchedEffect(moveNonce, ready) {
        if (ready && moveNonce > 0) {
            controller.moveToWgs84(targetWgs84, animate = true)
        }
    }

    DisposableEffect(lifecycle, controller) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> controller.resume()
                Lifecycle.Event.ON_PAUSE -> controller.pause()
                Lifecycle.Event.ON_DESTROY -> controller.destroy()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            controller.destroy()
        }
    }
}

private class AmapPickerController(
    private val context: Context,
    private val key: String,
    private val initialTarget: Wgs84,
    private val initialZoom: Float,
    private val parentComposition: CompositionContext,
    private val onCenterWgs84: (Wgs84) -> Unit,
    private val onGroupTap: (PhotoPlaceGroup) -> Unit,
    private val onReady: () -> Unit,
    private val onFailed: () -> Unit,
) {
    private val density = context.resources.displayMetrics.density
    private var mapView: TextureMapView? = null
    private var crosshairView: ComposeView? = null
    private var controlsView: ComposeView? = null
    private var map: AMap? = null
    private var resumed = false
    private var dark: Boolean? = null
    private var drawnGroups: List<PhotoPlaceGroup> = emptyList()
    private val groupByMarkerId = mutableMapOf<String, PhotoPlaceGroup>()
    private var suppressUntilMillis = 0L

    fun create(): View {
        val container = FrameLayout(context)
        try {
            configureAmap(context, key)
            val view = TextureMapView(context)
            mapView = view
            view.onCreate(null)
            val aMap = checkNotNull(view.map)
            map = aMap
            aMap.uiSettings.isZoomControlsEnabled = false
            aMap.uiSettings.isTiltGesturesEnabled = false
            aMap.uiSettings.isRotateGesturesEnabled = false

            val startCoord = initialTarget.toAmapCoordinate(context)
            suppressUntilMillis = System.currentTimeMillis() + 500L
            aMap.moveCamera(CameraUpdateFactory.newLatLngZoom(startCoord, initialZoom.coerceIn(3f, 18f)))

            aMap.setOnMarkerClickListener { marker ->
                val group = groupByMarkerId[marker.id] ?: return@setOnMarkerClickListener false
                onGroupTap(group)
                true
            }
            aMap.setOnCameraChangeListener(object : AMap.OnCameraChangeListener {
                override fun onCameraChange(position: CameraPosition?) {
                    emitPosition(position)
                }

                override fun onCameraChangeFinish(position: CameraPosition?) {
                    emitPosition(position)
                }

                private fun emitPosition(position: CameraPosition?) {
                    if (System.currentTimeMillis() < suppressUntilMillis) return
                    val target = position?.target ?: return
                    onCenterWgs84(gcj02ToWgs84(target.latitude, target.longitude))
                }
            })
            aMap.setOnMapLoadedListener {
                onReady()
            }

            container.addView(
                view,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                ),
            )

            val crosshair = ComposeView(context).apply {
                setParentCompositionContext(parentComposition)
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
                elevation = 10f * density
                translationZ = 10f * density
                isClickable = false
                isFocusable = false
                setContent {
                    CenterCrosshairOverlay()
                }
            }
            crosshairView = crosshair
            container.addView(
                crosshair,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER,
                ),
            )

            val controls = ComposeView(context).apply {
                setParentCompositionContext(parentComposition)
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
                elevation = 12f * density
                translationZ = 12f * density
                setContent {
                    PickerZoomControls(
                        onZoomIn = { map?.animateCamera(CameraUpdateFactory.zoomIn()) },
                        onZoomOut = { map?.animateCamera(CameraUpdateFactory.zoomOut()) },
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }
            controlsView = controls
            container.addView(
                controls,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM or Gravity.END,
                ),
            )
            view.onResume()
            resumed = true
        } catch (_: Exception) {
            destroy()
            onFailed()
        } catch (_: LinkageError) {
            destroy()
            onFailed()
        }
        return container
    }

    fun updateThemeAndGroups(useDark: Boolean, groups: List<PhotoPlaceGroup>) {
        val aMap = map ?: return
        try {
            if (dark != useDark) {
                aMap.mapType = if (useDark) AMap.MAP_TYPE_NIGHT else AMap.MAP_TYPE_NORMAL
                aMap.applyLabelLanguage(context)
                dark = useDark
            }
            if (drawnGroups != groups) {
                drawnGroups = groups
                aMap.clear()
                groupByMarkerId.clear()
                for (group in groups) {
                    val coord = group.center.toAmapCoordinate(context)
                    val title = group.customName ?: context.getString(R.string.place_group_default_name, group.index)
                    val marker = aMap.addMarker(
                        MarkerOptions()
                            .position(coord)
                            .title(title)
                            .icon(BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_AZURE)),
                    )
                    if (marker != null) groupByMarkerId[marker.id] = group
                }
            }
        } catch (_: Exception) {
            onFailed()
        } catch (_: LinkageError) {
            onFailed()
        }
    }

    fun moveToWgs84(target: Wgs84, animate: Boolean) {
        val aMap = map ?: return
        val gcj = target.toAmapCoordinate(context)
        val zoom = maxOf(aMap.cameraPosition?.zoom ?: initialZoom, 15f).coerceAtMost(18f)
        suppressUntilMillis = System.currentTimeMillis() + 650L
        val update = CameraUpdateFactory.newLatLngZoom(gcj, zoom)
        if (animate) aMap.animateCamera(update) else aMap.moveCamera(update)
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
        crosshairView?.disposeComposition()
        crosshairView = null
        controlsView?.disposeComposition()
        controlsView = null
        val view = mapView
        mapView = null
        map = null
        view?.onDestroy()
    }
}
