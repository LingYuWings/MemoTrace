package com.lingyuwings.memotrace.map

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lingyuwings.memotrace.R
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal data class PreviewRoute(
    val title: String,
    val mode: RouteMode,
    val option: RouteOption,
)

private enum class QuerySheetTab { Route, PlaceSearch }

@Composable
internal fun RouteQuerySheetContent(
    groups: List<PhotoPlaceGroup>,
    session: TrailRouteSession,
    onlineMapEnabled: Boolean,
    mapProvider: MapProvider,
    apiKey: String,
    onOpenSettings: () -> Unit,
    onPreviewRoute: (PreviewRoute) -> Unit,
    onLocateAmapPlace: (AmapPlaceCandidate) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val canQuery = onlineMapEnabled && mapProvider.isImplemented && apiKey.isNotBlank() && session.online
    val isAmap = mapProvider == MapProvider.Amap
    var activeTabName by rememberSaveable { mutableStateOf(QuerySheetTab.Route.name) }
    val activeTab = QuerySheetTab.entries.firstOrNull { it.name == activeTabName } ?: QuerySheetTab.Route

    var fromKey by rememberSaveable(groups.map { it.key }) { mutableStateOf(groups.firstOrNull()?.key) }
    var toKey by rememberSaveable(groups.map { it.key }) {
        mutableStateOf(groups.getOrNull(1)?.key ?: groups.firstOrNull()?.key)
    }
    var customFromPlace by remember { mutableStateOf<AmapPlaceCandidate?>(null) }
    var customToPlace by remember { mutableStateOf<AmapPlaceCandidate?>(null) }
    var modeName by rememberSaveable { mutableStateOf(RouteMode.Transit.name) }
    var queryNonce by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<RoutePlanResult?>(null) }
    var selectedPlanIndex by remember { mutableIntStateOf(0) }

    // AMap POI keyword search state
    var keyword by rememberSaveable { mutableStateOf("") }
    var searchingPlace by remember { mutableStateOf(false) }
    var placeSearchResult by remember { mutableStateOf<AmapPlaceSearchResult?>(null) }

    val mode = RouteMode.entries.firstOrNull { it.name == modeName } ?: RouteMode.Transit
    val fromGroup = groups.firstOrNull { it.key == fromKey } ?: groups.firstOrNull()
    val toGroup = groups.firstOrNull { it.key == toKey } ?: groups.getOrNull(1) ?: groups.firstOrNull()

    val effectiveFromLabel = customFromPlace?.name ?: fromGroup?.let { groupDisplayName(it) }
    val effectiveToLabel = customToPlace?.name ?: toGroup?.let { groupDisplayName(it) }
    val sameEndpoint = customFromPlace == null && customToPlace == null &&
        fromGroup != null && toGroup != null && fromGroup.key == toGroup.key

    val matchingSegment = remember(fromGroup, toGroup, customFromPlace, customToPlace, session.trail.segments) {
        if (customFromPlace != null || customToPlace != null) return@remember null
        if (fromGroup == null || toGroup == null || fromGroup.key == toGroup.key) return@remember null
        val fromIds = fromGroup.photos.mapTo(HashSet()) { it.id }
        val toIds = toGroup.photos.mapTo(HashSet()) { it.id }
        session.trail.segments.firstOrNull { it.fromId in fromIds && it.toId in toIds }
    }

    LaunchedEffect(
        canQuery,
        activeTab,
        mapProvider,
        fromGroup?.key,
        toGroup?.key,
        customFromPlace,
        customToPlace,
        mode,
        apiKey,
        queryNonce,
    ) {
        if (!canQuery || activeTab != QuerySheetTab.Route || sameEndpoint) {
            loading = false
            result = null
            return@LaunchedEffect
        }
        val fromWgs = fromGroup?.center
        val toWgs = toGroup?.center
        val amapFrom = customFromPlace?.let { AmapEndpoint.FromGcj02(it.gcjLat, it.gcjLon) }
            ?: fromWgs?.let { AmapEndpoint.FromWgs84(it) }
        val amapTo = customToPlace?.let { AmapEndpoint.FromGcj02(it.gcjLat, it.gcjLon) }
            ?: toWgs?.let { AmapEndpoint.FromWgs84(it) }

        if ((isAmap && (amapFrom == null || amapTo == null)) || (!isAmap && (fromWgs == null || toWgs == null))) {
            loading = false
            result = null
            return@LaunchedEffect
        }

        loading = true
        result = null
        selectedPlanIndex = 0
        val planned = withTimeoutOrNull(25_000) {
            if (isAmap) {
                queryAmapRoutesByEndpoints(context, apiKey.trim(), amapFrom!!, amapTo!!, mode)
            } else {
                queryProviderRoutes(context, mapProvider, apiKey.trim(), fromWgs!!, toWgs!!, mode)
            }
        } ?: RoutePlanResult.Failed()
        result = planned
        loading = false
    }

    val providerDisplayName = stringResource(
        when (mapProvider) {
            MapProvider.Amap -> R.string.settings_map_provider_amap
            MapProvider.Google -> R.string.settings_map_provider_google
            MapProvider.Esri -> R.string.settings_map_provider_esri
            MapProvider.OpenStreetMap -> R.string.settings_map_provider_osm
        },
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .imePadding()
            .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(R.string.route_query_title), style = MaterialTheme.typography.headlineSmall)
            Text(
                text = stringResource(R.string.route_query_provider_badge, providerDisplayName),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (!canQuery) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val reason = when {
                        !onlineMapEnabled -> R.string.route_query_need_online
                        mapProvider.freeTileSource != null -> R.string.route_query_need_amap_for_free_map
                        !mapProvider.isImplemented -> R.string.route_query_need_amap_provider
                        apiKey.isBlank() -> R.string.route_query_need_key
                        else -> R.string.amap_route_offline
                    }
                    Text(stringResource(reason), style = MaterialTheme.typography.bodyMedium)
                    Button(
                        onClick = {
                            onDismiss()
                            onOpenSettings()
                        },
                    ) {
                        Text(stringResource(R.string.route_query_open_settings))
                    }
                }
            }
            return
        }

        // Top mode switch: Route / Transit Query vs Place Keyword Search (AMap POI).
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = activeTab == QuerySheetTab.Route,
                onClick = { activeTabName = QuerySheetTab.Route.name },
                label = { Text(stringResource(R.string.route_query_tab_route)) },
            )
            FilterChip(
                selected = activeTab == QuerySheetTab.PlaceSearch,
                onClick = { activeTabName = QuerySheetTab.PlaceSearch.name },
                label = { Text(stringResource(R.string.route_query_tab_place)) },
            )
        }

        if (activeTab == QuerySheetTab.PlaceSearch) {
            if (!isAmap) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(R.string.place_search_amap_only),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(14.dp),
                    )
                }
                return
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = keyword,
                    onValueChange = { keyword = it },
                    label = { Text(stringResource(R.string.place_search_label)) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    enabled = !searchingPlace && keyword.trim().isNotEmpty(),
                    onClick = {
                        searchingPlace = true
                        placeSearchResult = null
                        scope.launch {
                            placeSearchResult = withTimeoutOrNull(15_000) {
                                searchAmapPlaces(context, apiKey.trim(), keyword, groups.firstOrNull()?.center)
                            } ?: AmapPlaceSearchResult.Error(null)
                            searchingPlace = false
                        }
                    },
                ) {
                    Text(stringResource(R.string.place_search_button))
                }
            }

            if (searchingPlace) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }

            when (val searchRes = placeSearchResult) {
                is AmapPlaceSearchResult.Error -> QueryErrorBox(
                    R.string.amap_route_failed,
                    searchRes.errorCode,
                ) {
                    searchingPlace = true
                    scope.launch {
                        placeSearchResult = withTimeoutOrNull(15_000) {
                            searchAmapPlaces(context, apiKey.trim(), keyword, groups.firstOrNull()?.center)
                        } ?: AmapPlaceSearchResult.Error(null)
                        searchingPlace = false
                    }
                }

                is AmapPlaceSearchResult.Success -> {
                    if (searchRes.items.isEmpty()) {
                        Text(
                            text = stringResource(R.string.place_search_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        searchRes.items.forEach { place ->
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                                shape = MaterialTheme.shapes.medium,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = place.name,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    if (place.address.isNotBlank()) {
                                        Text(
                                            text = place.address,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(
                                            onClick = {
                                                onLocateAmapPlace(place)
                                                onDismiss()
                                            },
                                        ) {
                                            Text(stringResource(R.string.place_search_locate))
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                customToPlace = place
                                                activeTabName = QuerySheetTab.Route.name
                                                queryNonce++
                                            },
                                        ) {
                                            Text(stringResource(R.string.place_search_set_to))
                                        }
                                        TextButton(
                                            onClick = {
                                                customFromPlace = place
                                                activeTabName = QuerySheetTab.Route.name
                                                queryNonce++
                                            },
                                        ) {
                                            Text(stringResource(R.string.place_search_set_from))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                null -> Unit
            }
            return
        }

        // Route / Transit Query tab
        if (groups.isEmpty() && (customFromPlace == null || customToPlace == null)) {
            Text(
                stringResource(R.string.route_query_need_two_groups),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            shape = MaterialTheme.shapes.large,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                EndpointDropdownRow(
                    label = stringResource(R.string.route_query_from),
                    displayText = effectiveFromLabel ?: stringResource(R.string.route_query_custom_point_tag),
                    groups = groups,
                    onSelectGroup = {
                        customFromPlace = null
                        fromKey = it.key
                    },
                )
                HorizontalDivider()
                EndpointDropdownRow(
                    label = stringResource(R.string.route_query_to),
                    displayText = effectiveToLabel ?: stringResource(R.string.route_query_custom_point_tag),
                    groups = groups,
                    onSelectGroup = {
                        customToPlace = null
                        toKey = it.key
                    },
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    TextButton(
                        onClick = {
                            val prevKey = fromKey
                            val prevCustom = customFromPlace
                            fromKey = toKey
                            customFromPlace = customToPlace
                            toKey = prevKey
                            customToPlace = prevCustom
                        },
                    ) {
                        Text(stringResource(R.string.route_query_swap))
                    }
                    TextButton(
                        enabled = !loading && !sameEndpoint,
                        onClick = { queryNonce++ },
                    ) {
                        Text(stringResource(R.string.route_query_refresh))
                    }
                }
            }
        }

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(RouteMode.Transit, RouteMode.Drive, RouteMode.Walk, RouteMode.Cycle).forEach { candidate ->
                FilterChip(
                    selected = mode == candidate,
                    onClick = { modeName = candidate.name },
                    label = { Text(stringResource(candidate.label)) },
                )
            }
        }

        if (sameEndpoint) {
            Text(
                stringResource(R.string.route_query_same_endpoint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return
        }

        if (loading) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(
                stringResource(R.string.amap_route_planning),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        when (val currentResult = result) {
            is RoutePlanResult.Success -> {
                val options = currentResult.options
                val activeIndex = selectedPlanIndex.coerceIn(0, options.lastIndex)
                val activeOption = options[activeIndex]
                options.forEachIndexed { idx, opt ->
                    RouteOptionCard(
                        index = idx,
                        total = options.size,
                        mode = mode,
                        option = opt,
                        selected = idx == activeIndex,
                        onSelect = { selectedPlanIndex = idx },
                    )
                }
                val fromTitle = effectiveFromLabel.orEmpty()
                val toTitle = effectiveToLabel.orEmpty()
                val routeTitle = stringResource(R.string.amap_endpoints, fromTitle, toTitle)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            onPreviewRoute(
                                PreviewRoute(
                                    title = routeTitle,
                                    mode = mode,
                                    option = activeOption,
                                ),
                            )
                            onDismiss()
                        },
                    ) {
                        Text(stringResource(R.string.route_query_show_on_map))
                    }
                    if (matchingSegment != null) {
                        OutlinedButton(
                            onClick = {
                                session.applyPlannedOption(matchingSegment, mode, options, activeIndex)
                                onDismiss()
                            },
                        ) {
                            Text(stringResource(R.string.route_query_apply_segment))
                        }
                    }
                }
            }

            is RoutePlanResult.NoRoute -> QueryErrorBox(R.string.amap_route_no_result, currentResult.errorCode) { queryNonce++ }
            is RoutePlanResult.Authentication -> QueryErrorBox(R.string.amap_route_authentication, currentResult.errorCode) { queryNonce++ }
            is RoutePlanResult.QuotaExceeded -> QueryErrorBox(R.string.amap_route_quota, currentResult.errorCode) { queryNonce++ }
            is RoutePlanResult.OverRange -> QueryErrorBox(R.string.amap_route_over_range, currentResult.errorCode) { queryNonce++ }
            is RoutePlanResult.Failed -> QueryErrorBox(R.string.amap_route_failed, currentResult.errorCode) { queryNonce++ }
            RoutePlanResult.ProviderUnavailable -> QueryErrorBox(R.string.google_route_placeholder, null) { queryNonce++ }
            null -> Unit
        }
    }
}

@Composable
private fun EndpointDropdownRow(
    label: String,
    displayText: String,
    groups: List<PhotoPlaceGroup>,
    onSelectGroup: (PhotoPlaceGroup) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(enabled = groups.isNotEmpty()) { expanded = true }
                .padding(horizontal = 4.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = displayText,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (groups.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.route_query_change),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            groups.forEach { group ->
                DropdownMenuItem(
                    text = { Text(groupDisplayName(group)) },
                    onClick = {
                        expanded = false
                        onSelectGroup(group)
                    },
                )
            }
        }
    }
}

@Composable
private fun RouteOptionCard(
    index: Int,
    total: Int,
    mode: RouteMode,
    option: RouteOption,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    Card(
        onClick = onSelect,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
        colors = CardDefaults.cardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
            } else {
                MaterialTheme.colorScheme.surfaceContainer
            },
        ),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val headlineParts = buildList {
                if (total > 1) add(stringResource(R.string.route_query_plan_index, index + 1))
                if (option.durationSeconds > 0) add(formatRouteDuration(option.durationSeconds))
                if (option.distanceMeters > 0) add(formatRouteDistance(option.distanceMeters))
                val fare = option.fareText ?: option.costYuan?.let { stringResource(R.string.route_query_cost, it) }
                if (!fare.isNullOrBlank()) add(fare)
            }
            Text(
                text = headlineParts.joinToString(" · ").ifEmpty { stringResource(mode.label) },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            if (option.summary.isNotBlank()) {
                Text(
                    text = option.summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (selected && option.steps.isNotEmpty()) {
                HorizontalDivider(Modifier.padding(vertical = 2.dp))
                option.steps.forEach { step ->
                    Text(
                        text = "• $step",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun QueryErrorBox(messageRes: Int, errorCode: Int?, onRetry: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f),
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val text = if (errorCode != null) {
                stringResource(R.string.amap_route_with_code, stringResource(messageRes), errorCode)
            } else {
                stringResource(messageRes)
            }
            Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onRetry) { Text(stringResource(R.string.amap_replan)) }
        }
    }
}

@Composable
private fun groupDisplayName(group: PhotoPlaceGroup): String =
    group.customName ?: stringResource(R.string.place_group_default_name, group.index)
