package com.lingyuwings.memotrace.map

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.amap.api.maps.model.LatLng
import com.amap.api.services.core.AMapException
import com.lingyuwings.memotrace.R
import com.lingyuwings.memotrace.photo.TripPhoto
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal enum class RouteMode(val label: Int) {
    Walk(R.string.amap_walk),
    Cycle(R.string.amap_cycle),
    Drive(R.string.amap_drive),
    Transit(R.string.amap_transit),
}

internal enum class RouteStatus(val label: Int) {
    Planning(R.string.amap_route_planning),
    Reference(R.string.amap_route_reference),
    Saved(R.string.amap_route_saved),
    NoRoute(R.string.amap_route_no_result),
    Failed(R.string.amap_route_failed),
    Offline(R.string.amap_route_offline),
    Disabled(R.string.amap_route_disabled),
    NoKey(R.string.amap_route_no_key),
    Authentication(R.string.amap_route_authentication),
}

@Composable
fun rememberTrailRouteSession(
    photos: List<TripPhoto>,
    onlineMapEnabled: Boolean,
    apiKey: String,
    tripId: Long? = photos.firstOrNull()?.tripId,
): TrailRouteSession {
    val application = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val trail = remember(photos) {
        buildPhotoTrail(photos.map { TrailPhoto(it.id, it.capturedAtMillis, Wgs84.from(it.latitude, it.longitude)) })
    }
    val session = remember(application, scope, tripId) { TrailRouteSession(application, scope, tripId) }
    DisposableEffect(session) {
        onDispose { session.close() }
    }
    SideEffect { session.update(trail, onlineMapEnabled, apiKey.trim()) }
    return session
}

private const val ModePreferences = "trail_route_modes"

fun clearTrailRouteModes(context: Context, tripId: Long) {
    val preferences = context.getSharedPreferences(ModePreferences, Context.MODE_PRIVATE)
    val prefix = "$tripId/"
    val editor = preferences.edit()
    preferences.all.keys.filter { it.startsWith(prefix) }.forEach { editor.remove(it) }
    editor.apply()
}

class TrailRouteSession internal constructor(
    private val context: Context,
    private val scope: CoroutineScope,
    tripId: Long?,
) {
    private val modes = mutableStateMapOf<PhotoSegment, RouteMode>()
    private val statuses = mutableStateMapOf<PhotoSegment, RouteStatus>()
    private val geometry = mutableStateMapOf<PhotoSegment, List<List<LatLng>>>()
    private val requests = mutableMapOf<PhotoSegment, Job>()
    private val preferences = context.getSharedPreferences(ModePreferences, Context.MODE_PRIVATE)
    private val prefix = tripId?.let { "$it/" }
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private var callbackRegistered = false
    private var enabled by mutableStateOf(false)
    private var key by mutableStateOf("")
    private var trailLoaded = false

    internal var trail by mutableStateOf(PhotoTrail(emptyMap(), emptyList(), 0))
        private set

    internal var online by mutableStateOf(networkAvailable())
        private set

    private val connectivityCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = refreshNetwork()
        override fun onLost(network: Network) = refreshNetwork()
        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) = refreshNetwork()
    }

    internal fun mode(segment: PhotoSegment): RouteMode? = modes[segment]

    internal fun status(segment: PhotoSegment): RouteStatus? {
        if (mode(segment) == null) return null
        if (geometry.containsKey(segment)) return RouteStatus.Reference
        return blockedReason() ?: statuses[segment] ?: RouteStatus.Saved
    }

    internal fun geometry(segment: PhotoSegment): List<List<LatLng>>? = geometry[segment]

    internal fun update(trail: PhotoTrail, enabled: Boolean, key: String) {
        if (this.enabled != enabled || this.key != key) {
            requests.values.forEach { it.cancel() }
            requests.clear()
            geometry.clear()
            statuses.clear()
        }
        this.enabled = enabled
        this.key = key
        if (enabled && key.isNotEmpty() && !callbackRegistered && connectivity != null) {
            try {
                connectivity.registerDefaultNetworkCallback(connectivityCallback, Handler(Looper.getMainLooper()))
                callbackRegistered = true
            } catch (_: RuntimeException) {
                // The network is also checked at the point of request.
            }
            refreshNetwork()
        } else if ((!enabled || key.isEmpty()) && callbackRegistered) {
            unregisterNetworkCallback()
        }

        if (trailLoaded && this.trail == trail) return
        trailLoaded = true
        this.trail = trail
        val segments = trail.segments.toSet()
        for (segment in (requests.keys + geometry.keys + modes.keys + statuses.keys) - segments) {
            requests.remove(segment)?.cancel()
            geometry.remove(segment)
            modes.remove(segment)
            statuses.remove(segment)
        }
        if (prefix != null) {
            val segmentKeys = trail.segments.associateWith(::preferenceKey)
            val saved = preferences.all
            for ((segment, preference) in segmentKeys) {
                val mode = RouteMode.entries.firstOrNull { it.name == saved[preference] }
                if (mode != null) modes[segment] = mode
            }
            val validKeys = segmentKeys.values.toSet()
            val obsolete = saved.keys.filter { it.startsWith(prefix) && it !in validKeys }
            if (obsolete.isNotEmpty()) {
                val editor = preferences.edit()
                obsolete.forEach { editor.remove(it) }
                editor.apply()
            }
        }
    }

    internal fun save(segment: PhotoSegment, mode: RouteMode?) {
        if (segment !in trail.segments) return
        if (prefix != null) {
            preferences.edit().putString(preferenceKey(segment), mode?.name).apply()
        }
        requests.remove(segment)?.cancel()
        geometry.remove(segment)
        statuses.remove(segment)
        if (mode == null) {
            modes.remove(segment)
        } else {
            modes[segment] = mode
            plan(segment)
        }
    }

    internal fun plan(segment: PhotoSegment) {
        val mode = modes[segment] ?: return
        refreshNetwork()
        if (segment !in trail.segments || blockedReason() != null) return
        requests.remove(segment)?.cancel()
        geometry.remove(segment)
        statuses[segment] = RouteStatus.Planning
        val requestKey = key
        val request = scope.launch(start = CoroutineStart.LAZY) {
            var reference: List<List<LatLng>>? = null
            val status = try {
                val lines = withTimeoutOrNull(25_000) { planAmapRoute(context, requestKey, segment, mode) }
                when {
                    lines == null -> RouteStatus.Failed
                    lines.isEmpty() -> RouteStatus.NoRoute
                    else -> {
                        reference = lines
                        RouteStatus.Reference
                    }
                }
            } catch (canceled: CancellationException) {
                throw canceled
            } catch (error: AMapException) {
                when (error.errorCode) {
                    AMapException.CODE_AMAP_SIGNATURE_ERROR,
                    AMapException.CODE_AMAP_INVALID_USER_KEY,
                    AMapException.CODE_AMAP_USERKEY_PLAT_NOMATCH,
                    AMapException.CODE_AMAP_INSUFFICIENT_PRIVILEGES,
                    AMapException.CODE_AMAP_USER_KEY_RECYCLED,
                    -> RouteStatus.Authentication

                    AMapException.CODE_AMAP_ROUTE_OUT_OF_SERVICE,
                    AMapException.CODE_AMAP_ROUTE_NO_ROADS_NEARBY,
                    AMapException.CODE_AMAP_ROUTE_FAIL,
                    -> RouteStatus.NoRoute

                    else -> RouteStatus.Failed
                }
            } catch (_: Exception) {
                RouteStatus.Failed
            } catch (_: LinkageError) {
                RouteStatus.Failed
            }
            ensureActive()
            if (requests[segment] != coroutineContext[Job]) return@launch
            reference?.let { geometry[segment] = it }
            statuses[segment] = status
            requests.remove(segment)
        }
        requests[segment] = request
        request.start()
    }

    internal fun close() {
        requests.values.forEach { it.cancel() }
        requests.clear()
        unregisterNetworkCallback()
    }

    private fun blockedReason(): RouteStatus? = when {
        !enabled -> RouteStatus.Disabled
        key.isEmpty() -> RouteStatus.NoKey
        !online -> RouteStatus.Offline
        else -> null
    }

    private fun refreshNetwork() {
        online = networkAvailable()
        if (!online) {
            requests.forEach { (segment, request) ->
                request.cancel()
                statuses[segment] = RouteStatus.Saved
            }
            requests.clear()
        }
    }

    private fun networkAvailable(): Boolean = try {
        val network = connectivity?.activeNetwork
        connectivity?.getNetworkCapabilities(network)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    } catch (_: SecurityException) {
        false
    }

    private fun unregisterNetworkCallback() {
        if (!callbackRegistered) return
        callbackRegistered = false
        connectivity?.unregisterNetworkCallback(connectivityCallback)
    }

    private fun preferenceKey(segment: PhotoSegment): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(segment.identity.toByteArray())
        return prefix + digest.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }
}
