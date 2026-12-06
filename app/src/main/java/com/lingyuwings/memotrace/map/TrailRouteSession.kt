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
    OverRange(R.string.amap_route_over_range),
    QuotaExceeded(R.string.amap_route_quota),
    Failed(R.string.amap_route_failed),
    Offline(R.string.amap_route_offline),
    Disabled(R.string.amap_route_disabled),
    NoKey(R.string.amap_route_no_key),
    Authentication(R.string.amap_route_authentication),
    ProviderUnavailable(R.string.google_route_placeholder),
}

@Composable
fun rememberTrailRouteSession(
    photos: List<TripPhoto>,
    onlineMapEnabled: Boolean,
    apiKey: String,
    mapProvider: MapProvider = MapProvider.Amap,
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
    SideEffect { session.update(trail, mapProvider, onlineMapEnabled, apiKey.trim()) }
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
    private val errorCodes = mutableStateMapOf<PhotoSegment, Int>()
    private val routeOptions = mutableStateMapOf<PhotoSegment, List<RouteOption>>()
    private val selectedIndices = mutableStateMapOf<PhotoSegment, Int>()
    private val requests = mutableMapOf<PhotoSegment, Job>()
    private val preferences = context.getSharedPreferences(ModePreferences, Context.MODE_PRIVATE)
    private val prefix = tripId?.let { "$it/" }
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private var callbackRegistered = false
    private var provider by mutableStateOf(MapProvider.Amap)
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
        if (routeOptions.containsKey(segment)) return RouteStatus.Reference
        return blockedReason() ?: statuses[segment] ?: RouteStatus.Saved
    }

    internal fun errorCode(segment: PhotoSegment): Int? =
        if (blockedReason() == null && !routeOptions.containsKey(segment)) errorCodes[segment] else null

    internal fun options(segment: PhotoSegment): List<RouteOption> = routeOptions[segment].orEmpty()

    internal fun selectedOptionIndex(segment: PhotoSegment): Int = selectedIndices[segment] ?: 0

    internal fun option(segment: PhotoSegment): RouteOption? {
        val list = routeOptions[segment] ?: return null
        if (list.isEmpty()) return null
        return list[selectedOptionIndex(segment).coerceIn(0, list.lastIndex)]
    }

    internal fun geometry(segment: PhotoSegment): List<List<RoutePoint>>? = option(segment)?.lines

    internal fun selectOption(segment: PhotoSegment, index: Int) {
        val list = routeOptions[segment] ?: return
        if (index in list.indices) selectedIndices[segment] = index
    }

    internal fun applyPlannedOption(
        segment: PhotoSegment,
        mode: RouteMode,
        options: List<RouteOption>,
        selectedIndex: Int = 0,
    ) {
        if (segment !in trail.segments || options.isEmpty()) return
        if (prefix != null) {
            preferences.edit().putString(preferenceKey(segment), mode.name).apply()
        }
        requests.remove(segment)?.cancel()
        modes[segment] = mode
        routeOptions[segment] = options
        selectedIndices[segment] = selectedIndex.coerceIn(0, options.lastIndex)
        statuses[segment] = RouteStatus.Reference
        errorCodes.remove(segment)
    }

    internal fun update(trail: PhotoTrail, provider: MapProvider, enabled: Boolean, key: String) {
        if (this.provider != provider || this.enabled != enabled || this.key != key) {
            requests.values.forEach { it.cancel() }
            requests.clear()
            routeOptions.clear()
            selectedIndices.clear()
            statuses.clear()
            errorCodes.clear()
        }
        this.provider = provider
        this.enabled = enabled
        this.key = key
        val needsNetwork = enabled
        if (needsNetwork && !callbackRegistered && connectivity != null) {
            try {
                connectivity.registerDefaultNetworkCallback(connectivityCallback, Handler(Looper.getMainLooper()))
                callbackRegistered = true
            } catch (_: RuntimeException) {
                // The network is also checked at the point of request.
            }
            refreshNetwork()
        } else if (!needsNetwork && callbackRegistered) {
            unregisterNetworkCallback()
        }

        if (trailLoaded && this.trail == trail) return
        trailLoaded = true
        this.trail = trail
        val segments = trail.segments.toSet()
        for (segment in (requests.keys + routeOptions.keys + modes.keys + statuses.keys + errorCodes.keys) - segments) {
            requests.remove(segment)?.cancel()
            routeOptions.remove(segment)
            selectedIndices.remove(segment)
            modes.remove(segment)
            statuses.remove(segment)
            errorCodes.remove(segment)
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
        routeOptions.remove(segment)
        selectedIndices.remove(segment)
        statuses.remove(segment)
        errorCodes.remove(segment)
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
        routeOptions.remove(segment)
        selectedIndices.remove(segment)
        errorCodes.remove(segment)
        statuses[segment] = RouteStatus.Planning
        val requestProvider = provider
        val requestKey = key
        val request = scope.launch(start = CoroutineStart.LAZY) {
            val result = try {
                withTimeoutOrNull(25_000) {
                    routePlannerFor(requestProvider).plan(context, requestKey, segment, mode)
                } ?: RoutePlanResult.Failed()
            } catch (canceled: CancellationException) {
                throw canceled
            } catch (_: Exception) {
                RoutePlanResult.Failed()
            } catch (_: LinkageError) {
                RoutePlanResult.Failed()
            }
            ensureActive()
            if (requests[segment] != coroutineContext[Job]) return@launch
            when (result) {
                is RoutePlanResult.Success -> {
                    routeOptions[segment] = result.options
                    selectedIndices[segment] = 0
                    statuses[segment] = RouteStatus.Reference
                    errorCodes.remove(segment)
                }
                is RoutePlanResult.NoRoute -> {
                    statuses[segment] = RouteStatus.NoRoute
                    setErrorCode(segment, result.errorCode)
                }
                is RoutePlanResult.Authentication -> {
                    statuses[segment] = RouteStatus.Authentication
                    setErrorCode(segment, result.errorCode)
                }
                is RoutePlanResult.QuotaExceeded -> {
                    statuses[segment] = RouteStatus.QuotaExceeded
                    setErrorCode(segment, result.errorCode)
                }
                is RoutePlanResult.OverRange -> {
                    statuses[segment] = RouteStatus.OverRange
                    setErrorCode(segment, result.errorCode)
                }
                RoutePlanResult.ProviderUnavailable -> {
                    statuses[segment] = RouteStatus.ProviderUnavailable
                    errorCodes.remove(segment)
                }
                is RoutePlanResult.Failed -> {
                    statuses[segment] = RouteStatus.Failed
                    setErrorCode(segment, result.errorCode)
                }
            }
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

    private fun setErrorCode(segment: PhotoSegment, code: Int?) {
        if (code != null) errorCodes[segment] = code else errorCodes.remove(segment)
    }

    private fun blockedReason(): RouteStatus? = when {
        !enabled -> RouteStatus.Disabled
        !provider.isImplemented -> RouteStatus.ProviderUnavailable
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
                errorCodes.remove(segment)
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
