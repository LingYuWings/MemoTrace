package com.lingyuwings.memotrace.map

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.lingyuwings.memotrace.R

/**
 * Placeholder route planner for Google Maps Routes API (computeRoutes).
 * Kept separate from AMap so provider geometries are never mixed.
 */
internal object GoogleRoutePlanner : TrailRoutePlanner {
    override suspend fun plan(
        context: Context,
        key: String,
        segment: PhotoSegment,
        mode: RouteMode,
    ): RoutePlanResult = RoutePlanResult.ProviderUnavailable
}

@Composable
internal fun GoogleTrailPlaceholder(
    keyConfigured: Boolean,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenTimeline: (() -> Unit)? = null,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = stringResource(R.string.google_map_placeholder_title),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = stringResource(
                    if (keyConfigured) R.string.google_map_placeholder_body_with_key
                    else R.string.google_map_placeholder_body,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onOpenSettings) {
                    Text(stringResource(R.string.google_map_switch_provider))
                }
                if (onOpenTimeline != null) {
                    TextButton(onClick = onOpenTimeline) {
                        Text(stringResource(R.string.amap_open_timeline))
                    }
                }
            }
        }
    }
}
