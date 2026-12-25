package com.lingyuwings.memotrace.ui

import android.content.Context
import android.text.format.Formatter
import androidx.activity.compose.LocalActivity
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.lingyuwings.memotrace.AppLanguage
import com.lingyuwings.memotrace.R
import com.lingyuwings.memotrace.appLanguage
import com.lingyuwings.memotrace.map.AMAP_SDK_INCLUDED
import com.lingyuwings.memotrace.map.MAP_CACHE_LIMIT_MIB
import com.lingyuwings.memotrace.map.MapApiKeys
import com.lingyuwings.memotrace.map.MapProvider
import com.lingyuwings.memotrace.map.MapTileStyle
import com.lingyuwings.memotrace.map.mapCacheBytes
import com.lingyuwings.memotrace.map.maskMapApiKey
import com.lingyuwings.memotrace.selectLanguage
import com.lingyuwings.memotrace.ui.theme.ThemeMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    model: TripViewModel,
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    onlineMapEnabled: Boolean,
    mapProvider: MapProvider,
    onMapProviderChange: (MapProvider) -> Unit,
    userApiKeys: MapApiKeys,
    onOpenApiKeySettings: () -> Unit,
    onOnlineMapEnabledChange: (Boolean) -> Unit,
    onBack: () -> Unit,
    mapTileStyle: MapTileStyle = MapTileStyle.Auto,
    onMapTileStyleChange: (MapTileStyle) -> Unit = {},
) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            painterResource(R.drawable.ic_back),
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { insets ->
        SettingsContent(
            model = model,
            themeMode = themeMode,
            onThemeModeChange = onThemeModeChange,
            onlineMapEnabled = onlineMapEnabled,
            mapProvider = mapProvider,
            onMapProviderChange = onMapProviderChange,
            mapTileStyle = mapTileStyle,
            onMapTileStyleChange = onMapTileStyleChange,
            userApiKeys = userApiKeys,
            onOpenApiKeySettings = onOpenApiKeySettings,
            onOnlineMapEnabledChange = onOnlineMapEnabledChange,
            modifier = Modifier.padding(insets),
        )
    }
}

@Composable
internal fun SettingsContent(
    model: TripViewModel,
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    onlineMapEnabled: Boolean,
    mapProvider: MapProvider,
    onMapProviderChange: (MapProvider) -> Unit,
    userApiKeys: MapApiKeys,
    onOpenApiKeySettings: () -> Unit,
    onOnlineMapEnabledChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    mapTileStyle: MapTileStyle = MapTileStyle.Auto,
    onMapTileStyleChange: (MapTileStyle) -> Unit = {},
) {
    var disclosureTarget by rememberSaveable { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val version = remember(context) { appVersion(context) }
    val availableMapProviders = remember { MapProvider.entries.filter { AMAP_SDK_INCLUDED || it != MapProvider.Amap } }
    val effectiveMapProvider = if (!AMAP_SDK_INCLUDED && mapProvider == MapProvider.Amap) MapProvider.Esri else mapProvider

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 640.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            SettingsSection(title = stringResource(R.string.settings_appearance)) {
                Column(modifier = Modifier.selectableGroup()) {
                    ThemeMode.entries.forEachIndexed { index, option ->
                        if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                        PreferenceOption(
                            label = when (option) {
                                ThemeMode.System -> R.string.settings_theme_system
                                ThemeMode.Light -> R.string.settings_theme_light
                                ThemeMode.Dark -> R.string.settings_theme_dark
                            },
                            selected = option == themeMode,
                            onSelect = { onThemeModeChange(option) },
                        )
                    }
                }
            }

            LanguageSetting()

            SettingsSection(title = stringResource(R.string.settings_map)) {
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .toggleable(
                            value = onlineMapEnabled,
                            role = Role.Switch,
                            onValueChange = { enable ->
                                if (enable) {
                                    disclosureTarget = effectiveMapProvider.name
                                } else {
                                    onOnlineMapEnabledChange(false)
                                }
                            },
                        )
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            stringResource(R.string.settings_online_map),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            stringResource(R.string.settings_online_map_description),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    Switch(checked = onlineMapEnabled, onCheckedChange = null)
                }
                HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                Text(
                    text = stringResource(R.string.settings_map_provider),
                    modifier = Modifier.padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 4.dp)
                        .semantics { heading() },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelLarge,
                )
                Column(modifier = Modifier.selectableGroup()) {
                    availableMapProviders.forEachIndexed { index, provider ->
                        if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                        MapProviderOption(
                            provider = provider,
                            selected = provider == effectiveMapProvider,
                            onSelect = {
                                if (provider == effectiveMapProvider) return@MapProviderOption
                                if (onlineMapEnabled && provider.requiresApiKey) {
                                    disclosureTarget = provider.name
                                } else {
                                    onMapProviderChange(provider)
                                }
                            },
                        )
                    }
                }
                HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                Text(
                    text = stringResource(R.string.settings_map_tile_style),
                    modifier = Modifier.padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 2.dp)
                        .semantics { heading() },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelLarge,
                )
                Text(
                    text = stringResource(R.string.settings_map_tile_style_hint),
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
                Column(modifier = Modifier.selectableGroup()) {
                    MapTileStyle.entries.forEachIndexed { index, style ->
                        if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                        PreferenceOption(
                            label = when (style) {
                                MapTileStyle.Auto -> R.string.settings_map_tile_style_auto
                                MapTileStyle.MutedLight -> R.string.settings_map_tile_style_muted_light
                                MapTileStyle.MutedDark -> R.string.settings_map_tile_style_muted_dark
                                MapTileStyle.Standard -> R.string.settings_map_tile_style_standard
                            },
                            selected = style == mapTileStyle,
                            onSelect = { onMapTileStyleChange(style) },
                        )
                    }
                }
                HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                ApiKeyEntryRow(
                    mapProvider = effectiveMapProvider,
                    apiKey = userApiKeys.forProvider(effectiveMapProvider),
                    onClick = onOpenApiKeySettings,
                )
                HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                MapCacheSetting()
            }

            SettingsSection(title = stringResource(R.string.backup_title)) {
                BackupSettings(model.backup)
            }

            if (version != null) {
                Text(
                    text = stringResource(R.string.settings_version, version),
                    modifier = Modifier.padding(horizontal = 4.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }

    val pendingProvider = disclosureTarget?.let(MapProvider::fromName)
    if (pendingProvider != null) {
        val disclosure = when (pendingProvider) {
            MapProvider.Amap -> Quad(
                R.string.settings_map_disclosure_provider,
                R.string.settings_map_disclosure_data,
                "https://lbs.amap.com/pages/privacy/",
                R.string.settings_map_privacy_link,
            )
            MapProvider.Google -> Quad(
                R.string.settings_google_disclosure_provider,
                R.string.settings_google_disclosure_data,
                "https://cloud.google.com/maps-platform/terms/",
                R.string.settings_google_privacy_link,
            )
            MapProvider.Esri -> Quad(
                R.string.settings_esri_disclosure_provider,
                R.string.settings_esri_disclosure_data,
                "https://www.esri.com/en-us/privacy/overview",
                R.string.settings_esri_privacy_link,
            )
            MapProvider.OpenStreetMap -> Quad(
                R.string.settings_osm_disclosure_provider,
                R.string.settings_osm_disclosure_data,
                "https://osmfoundation.org/wiki/Privacy_Policy",
                R.string.settings_osm_privacy_link,
            )
        }
        AlertDialog(
            onDismissRequest = { disclosureTarget = null },
            title = { Text(stringResource(R.string.settings_online_map_allow)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(stringResource(disclosure.first))
                    Text(stringResource(disclosure.second))
                    TextButton(onClick = { uriHandler.openUri(disclosure.third) }) {
                        Text(stringResource(disclosure.fourth))
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    disclosureTarget = null
                    if (pendingProvider != mapProvider) onMapProviderChange(pendingProvider)
                    if (!onlineMapEnabled) onOnlineMapEnabledChange(true)
                }) {
                    Text(stringResource(R.string.settings_online_map_allow))
                }
            },
            dismissButton = {
                TextButton(onClick = { disclosureTarget = null }) {
                    Text(stringResource(R.string.settings_online_map_decline))
                }
            },
        )
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

@Composable
private fun ApiKeyEntryRow(
    mapProvider: MapProvider,
    apiKey: String,
    onClick: () -> Unit,
) {
    val providerName = stringResource(
        when (mapProvider) {
            MapProvider.Amap -> R.string.settings_map_provider_amap
            MapProvider.Esri -> R.string.settings_map_provider_esri
            MapProvider.OpenStreetMap -> R.string.settings_map_provider_osm
            MapProvider.Google -> R.string.settings_map_provider_google
        },
    )
    val subtitle = if (!mapProvider.requiresApiKey) {
        stringResource(R.string.settings_api_key_entry_free_mode, providerName)
    } else {
        val masked = maskMapApiKey(apiKey)
        if (masked.isNotEmpty()) {
            stringResource(R.string.settings_api_key_entry_configured, providerName, masked)
        } else {
            stringResource(R.string.settings_api_key_entry_empty, providerName)
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth()
            .heightIn(min = 60.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(stringResource(R.string.settings_api_key_page_title), style = MaterialTheme.typography.bodyLarge)
            Text(
                text = subtitle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Icon(
            painterResource(R.drawable.ic_home_chevron),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun MapCacheSetting() {
    val context = LocalContext.current
    var size by remember { mutableStateOf<Long?>(null) }
    var clearing by remember { mutableStateOf(false) }
    var clearFailed by remember { mutableStateOf(false) }
    var refreshNonce by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refreshNonce++ }
    LaunchedEffect(clearing, refreshNonce, context) {
        size = mapCacheBytes(context, clear = clearing)
        if (clearing) {
            clearFailed = size != 0L
            clearing = false
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.map_cache_title), style = MaterialTheme.typography.titleMedium)
            val sizeLabel = size?.let { Formatter.formatShortFileSize(context, it) }
            val status = when {
                clearing -> stringResource(R.string.map_cache_clearing)
                clearFailed -> stringResource(R.string.map_cache_failed)
                sizeLabel == null -> stringResource(R.string.map_cache_checking)
                else -> stringResource(R.string.map_cache_size, sizeLabel, MAP_CACHE_LIMIT_MIB)
            }
            Text(
                status,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(
            enabled = !clearing && (size ?: 0L) > 0L,
            onClick = { clearing = true },
            modifier = Modifier.heightIn(min = 48.dp),
        ) {
            Text(stringResource(R.string.map_cache_clear))
        }
    }
}

@Composable
private fun SettingsSection(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            modifier = Modifier.padding(start = 4.dp).semantics { heading() },
            color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.titleMedium,
        )
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        ) {
            content()
        }
    }
}

@Composable
internal fun LanguageSetting() {
    val activity = LocalActivity.current ?: return
    var current by remember(activity) { mutableStateOf(activity.appLanguage()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { current = activity.appLanguage() }
    SettingsSection(title = stringResource(R.string.language_title)) {
        Column(Modifier.selectableGroup()) {
            AppLanguage.entries.forEachIndexed { index, option ->
                if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                PreferenceOption(option.label, current == option) {
                    activity.selectLanguage(option)
                    current = option
                }
            }
        }
    }
}

@Composable
private fun PreferenceOption(@StringRes label: Int, selected: Boolean, onSelect: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .heightIn(min = 54.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(stringResource(label), style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun MapProviderOption(provider: MapProvider, selected: Boolean, onSelect: () -> Unit) {
    val (title, description) = when (provider) {
        MapProvider.Amap -> R.string.settings_map_provider_amap to R.string.settings_map_provider_amap_description
        MapProvider.Esri -> R.string.settings_map_provider_esri to R.string.settings_map_provider_esri_description
        MapProvider.OpenStreetMap -> R.string.settings_map_provider_osm to R.string.settings_map_provider_osm_description
        MapProvider.Google -> R.string.settings_map_provider_google to R.string.settings_map_provider_google_description
    }
    Row(
        modifier = Modifier.fillMaxWidth()
            .heightIn(min = 60.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(description),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Suppress("DEPRECATION")
private fun appVersion(context: Context): String? =
    context.packageManager.getPackageInfo(context.packageName, 0).versionName
