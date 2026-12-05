package com.lingyuwings.memotrace.map

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import kotlinx.coroutines.withTimeoutOrNull

internal data class PreviewRoute(
    val title: String,
    val mode: RouteMode,
    val option: RouteOption,
)

@Composable
internal fun RouteQuerySheetContent(
    groups: List<PhotoPlaceGroup>,
    session: TrailRouteSession,
    onlineMapEnabled: Boolean,
    mapProvider: MapProvider,
    apiKey: String,
    onOpenSettings: () -> Unit,
    onPreviewRoute: (PreviewRoute) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val canQuery = onlineMapEnabled && mapProvider.isImplemented && apiKey.isNotBlank() && session.online
    var fromKey by rememberSaveable(groups.map { it.key }) { mutableStateOf(groups.firstOrNull()?.key) }
    var toKey by rememberSaveable(groups.map { it.key }) { mutableStateOf(groups.getOrNull(1)?.key ?: groups.firstOrNull()?.key) }
    var modeName by rememberSaveable { mutableStateOf(RouteMode.Transit.name) }
    var queryNonce by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<RoutePlanResult?>(null) }
    var selectedPlanIndex by remember { mutableIntStateOf(0) }

    val mode = RouteMode.entries.firstOrNull { it.name == modeName } ?: RouteMode.Transit
    val fromGroup = groups.firstOrNull { it.key == fromKey } ?: groups.firstOrNull()
    val toGroup = groups.firstOrNull { it.key == toKey } ?: groups.getOrNull(1) ?: groups.firstOrNull()

    val matchingSegment = remember(fromGroup, toGroup, session.trail.segments) {
        if (fromGroup == null || toGroup == null || fromGroup.key == toGroup.key) return@remember null
        val fromIds = fromGroup.photos.mapTo(HashSet()) { it.id }
        val toIds = toGroup.photos.mapTo(HashSet()) { it.id }
        session.trail.segments.firstOrNull { it.fromId in fromIds && it.toId in toIds }
    }

    LaunchedEffect(canQuery, mapProvider, fromGroup?.key, toGroup?.key, mode, apiKey, queryNonce) {
        if (!canQuery || fromGroup == null || toGroup == null || fromGroup.key == toGroup.key) {
            loading = false
            result = null
            return@LaunchedEffect
        }
        loading = true
        result = null
        selectedPlanIndex = 0
        val planned = withTimeoutOrNull(25_000) {
            queryProviderRoutes(context, mapProvider, apiKey.trim(), fromGroup.center, toGroup.center, mode)
        } ?: RoutePlanResult.Failed()
        result = planned
        loading = false
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.route_query_title), style = MaterialTheme.typography.headlineSmall)

        if (!canQuery) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = RoundedCornerShape(16.dp),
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

        if (groups.size < 2 || fromGroup == null || toGroup == null) {
            Text(
                stringResource(R.string.route_query_need_two_groups),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return
        }

        // Start & end place group selectors + swap action.
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                GroupDropdownRow(
                    label = stringResource(R.string.route_query_from),
                    selected = fromGroup,
                    groups = groups,
                    onSelect = { fromKey = it.key },
                )
                HorizontalDivider()
                GroupDropdownRow(
                    label = stringResource(R.string.route_query_to),
                    selected = toGroup,
                    groups = groups,
                    onSelect = { toKey = it.key },
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = {
                            val prevFrom = fromKey
                            fromKey = toKey
                            toKey = prevFrom
                        },
                    ) {
                        Text(stringResource(R.string.route_query_swap))
                    }
                    TextButton(onClick = { queryNonce++ }, enabled = !loading) {
                        Text(stringResource(R.string.route_query_refresh))
                    }
                }
            }
        }

        // Travel mode chips (Transit first for quick bus/subway lookup).
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(RouteMode.Transit, RouteMode.Drive, RouteMode.Cycle, RouteMode.Walk).forEach { item ->
                FilterChip(
                    selected = mode == item,
                    onClick = { modeName = item.name },
                    label = { Text(stringResource(item.label)) },
                )
            }
        }

        if (fromGroup.key == toGroup.key) {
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
            return
        }

        val currentResult = result
        when (currentResult) {
            is RoutePlanResult.Success -> {
                val options = currentResult.options
                val activeIndex = selectedPlanIndex.coerceIn(0, options.lastIndex)
                val activeOption = options[activeIndex]
                val fromName = groupDisplayName(fromGroup)
                val toName = groupDisplayName(toGroup)

                options.forEachIndexed { idx, option ->
                    RouteOptionCard(
                        index = idx,
                        total = options.size,
                        mode = mode,
                        option = option,
                        selected = idx == activeIndex,
                        onSelect = { selectedPlanIndex = idx },
                    )
                }

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = {
                            onPreviewRoute(
                                PreviewRoute(
                                    title = "$fromName → $toName",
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
private fun GroupDropdownRow(
    label: String,
    selected: PhotoPlaceGroup,
    groups: List<PhotoPlaceGroup>,
    onSelect: (PhotoPlaceGroup) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = true }
                .padding(horizontal = 4.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = groupDisplayName(selected),
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(R.string.route_query_change),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            groups.forEach { group ->
                DropdownMenuItem(
                    text = { Text(groupDisplayName(group)) },
                    onClick = {
                        expanded = false
                        onSelect(group)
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
        shape = RoundedCornerShape(14.dp),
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
        shape = RoundedCornerShape(12.dp),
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
