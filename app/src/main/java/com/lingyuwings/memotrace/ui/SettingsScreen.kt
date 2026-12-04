package com.lingyuwings.memotrace.ui

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.lingyuwings.memotrace.R
import com.lingyuwings.memotrace.map.MapApiKeys
import com.lingyuwings.memotrace.map.MapProvider
import com.lingyuwings.memotrace.map.maskMapApiKey
import com.lingyuwings.memotrace.map.normalizeMapApiKey
import com.lingyuwings.memotrace.ui.theme.ThemeMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    onlineMapEnabled: Boolean,
    mapProvider: MapProvider,
    onMapProviderChange: (MapProvider) -> Unit,
    userApiKeys: MapApiKeys,
    bundledApiKeys: MapApiKeys,
    onUserApiKeyChange: (MapProvider, String) -> Unit,
    onOnlineMapEnabledChange: (Boolean) -> Unit,
    onBack: () -> Unit,
) {
    var disclosureTarget by rememberSaveable { mutableStateOf<String?>(null) }
    var editingKeyProvider by rememberSaveable { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val version = remember(context) { appVersion(context) }

    Scaffold(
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
            )
        },
    ) { insets ->
        Box(
            modifier = Modifier.padding(insets).fillMaxSize(),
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
                            ThemeOption(
                                option = option,
                                selected = option == themeMode,
                                onSelect = { onThemeModeChange(option) },
                            )
                        }
                    }
                }
                SettingsSection(title = stringResource(R.string.settings_map)) {
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .toggleable(
                                value = onlineMapEnabled,
                                role = Role.Switch,
                                onValueChange = { enable ->
                                    if (enable) {
                                        disclosureTarget = mapProvider.name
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
                        MapProvider.entries.forEachIndexed { index, provider ->
                            if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                            MapProviderOption(
                                provider = provider,
                                selected = provider == mapProvider,
                                onSelect = {
                                    if (provider == mapProvider) return@MapProviderOption
                                    if (onlineMapEnabled && provider == MapProvider.Amap) {
                                        disclosureTarget = provider.name
                                    } else {
                                        onMapProviderChange(provider)
                                    }
                                },
                            )
                        }
                    }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    MapApiKeyRow(
                        provider = mapProvider,
                        userKey = userApiKeys.forProvider(mapProvider),
                        hasBundledKey = bundledApiKeys.forProvider(mapProvider).isNotBlank(),
                        onClick = { editingKeyProvider = mapProvider.name },
                    )
                    if (mapProvider == MapProvider.Google) {
                        HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                        Text(
                            text = stringResource(R.string.settings_google_placeholder_notice),
                            modifier = Modifier.padding(16.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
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
    }

    val pendingProvider = disclosureTarget?.let(MapProvider::fromName)
    if (pendingProvider != null) {
        val isAmap = pendingProvider == MapProvider.Amap
        AlertDialog(
            onDismissRequest = { disclosureTarget = null },
            title = { Text(stringResource(R.string.settings_online_map_allow)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        stringResource(
                            if (isAmap) R.string.settings_map_disclosure_provider
                            else R.string.settings_google_disclosure_provider,
                        ),
                    )
                    Text(
                        stringResource(
                            if (isAmap) R.string.settings_map_disclosure_data
                            else R.string.settings_google_disclosure_data,
                        ),
                    )
                    TextButton(
                        onClick = {
                            uriHandler.openUri(
                                if (isAmap) "https://lbs.amap.com/pages/privacy/"
                                else "https://cloud.google.com/maps-platform/terms/",
                            )
                        },
                    ) {
                        Text(
                            stringResource(
                                if (isAmap) R.string.settings_map_privacy_link
                                else R.string.settings_google_privacy_link,
                            ),
                        )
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

    val keyDialogProvider = editingKeyProvider?.let(MapProvider::fromName)
    if (keyDialogProvider != null) {
        MapApiKeyDialog(
            provider = keyDialogProvider,
            currentKey = userApiKeys.forProvider(keyDialogProvider),
            onSave = { value ->
                onUserApiKeyChange(keyDialogProvider, value)
                editingKeyProvider = null
            },
            onDismiss = { editingKeyProvider = null },
        )
    }
}

@Composable
private fun MapApiKeyRow(
    provider: MapProvider,
    userKey: String,
    hasBundledKey: Boolean,
    onClick: () -> Unit,
) {
    val titleRes = when (provider) {
        MapProvider.Amap -> R.string.settings_map_key_title_amap
        MapProvider.Google -> R.string.settings_map_key_title_google
    }
    val masked = maskMapApiKey(userKey)
    val subtitle = when {
        masked.isNotEmpty() -> stringResource(R.string.settings_map_key_saved, masked)
        hasBundledKey -> stringResource(R.string.settings_map_key_bundled)
        else -> stringResource(R.string.settings_map_key_empty)
    }
    val actionLabel = stringResource(
        if (masked.isNotEmpty() || hasBundledKey) R.string.settings_map_key_action_edit
        else R.string.settings_map_key_action_fill,
    )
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
            Text(stringResource(titleRes), style = MaterialTheme.typography.bodyLarge)
            Text(
                text = subtitle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Text(
            text = actionLabel,
            color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

@Composable
private fun MapApiKeyDialog(
    provider: MapProvider,
    currentKey: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var draft by rememberSaveable(provider.name) { mutableStateOf(currentKey) }
    var visible by rememberSaveable(provider.name) { mutableStateOf(false) }
    val titleRes = when (provider) {
        MapProvider.Amap -> R.string.settings_map_key_title_amap
        MapProvider.Google -> R.string.settings_map_key_title_google
    }
    val hintRes = when (provider) {
        MapProvider.Amap -> R.string.settings_map_key_dialog_hint_amap
        MapProvider.Google -> R.string.settings_map_key_dialog_hint_google
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(titleRes)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = stringResource(hintRes),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    label = { Text(stringResource(R.string.settings_map_key_label)) },
                    singleLine = true,
                    visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { visible = !visible }) {
                        Text(
                            stringResource(
                                if (visible) R.string.settings_map_key_hide else R.string.settings_map_key_show,
                            ),
                        )
                    }
                    if (currentKey.isNotBlank() || draft.isNotBlank()) {
                        TextButton(onClick = { onSave("") }) {
                            Text(stringResource(R.string.settings_map_key_clear))
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSave(normalizeMapApiKey(draft)) }) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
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
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        ) {
            content()
        }
    }
}

@Composable
private fun ThemeOption(option: ThemeMode, selected: Boolean, onSelect: () -> Unit) {
    val label = when (option) {
        ThemeMode.System -> R.string.settings_theme_system
        ThemeMode.Light -> R.string.settings_theme_light
        ThemeMode.Dark -> R.string.settings_theme_dark
    }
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
