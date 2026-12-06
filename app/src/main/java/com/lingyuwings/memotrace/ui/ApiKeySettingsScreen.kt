package com.lingyuwings.memotrace.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.lingyuwings.memotrace.R
import com.lingyuwings.memotrace.map.MapApiKeys
import com.lingyuwings.memotrace.map.MapProvider
import com.lingyuwings.memotrace.map.maskMapApiKey
import com.lingyuwings.memotrace.map.normalizeMapApiKey
import kotlinx.coroutines.launch
import java.security.MessageDigest

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ApiKeySettingsScreen(
    userApiKeys: MapApiKeys,
    onUserApiKeyChange: (MapProvider, String) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val packageName = context.packageName
    val sha1 = remember(context) { readAppSigningSha1(context) }
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    fun showMessage(message: String) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message)
        }
    }

    fun copyText(label: String, value: String) {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        clipboard?.setPrimaryClip(ClipData.newPlainText(label, value))
        showMessage(context.getString(R.string.settings_copied, label))
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_api_key_page_title)) },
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
        snackbarHost = { SnackbarHost(snackbarHostState) },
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
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                ApiKeySection(title = stringResource(R.string.settings_api_key_inputs_section)) {
                    ApiKeyInputBlock(
                        provider = MapProvider.Amap,
                        title = stringResource(R.string.settings_map_key_title_amap),
                        hint = stringResource(R.string.settings_map_key_dialog_hint_amap),
                        savedKey = userApiKeys.amap,
                        onSave = { value ->
                            onUserApiKeyChange(MapProvider.Amap, value)
                            showMessage(
                                context.getString(
                                    if (value.isEmpty()) R.string.settings_api_key_cleared
                                    else R.string.settings_api_key_saved_toast,
                                ),
                            )
                        },
                    )
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    ApiKeyInputBlock(
                        provider = MapProvider.Google,
                        title = stringResource(R.string.settings_map_key_title_google),
                        hint = stringResource(R.string.settings_map_key_dialog_hint_google),
                        savedKey = userApiKeys.google,
                        onSave = { value ->
                            onUserApiKeyChange(MapProvider.Google, value)
                            showMessage(
                                context.getString(
                                    if (value.isEmpty()) R.string.settings_api_key_cleared
                                    else R.string.settings_api_key_saved_toast,
                                ),
                            )
                        },
                    )
                }

                ApiKeySection(title = stringResource(R.string.settings_api_key_app_info_section)) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.settings_api_key_app_info_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        CopyableInfoRow(
                            label = stringResource(R.string.settings_api_key_package_label),
                            value = packageName,
                            onCopy = { copyText(context.getString(R.string.settings_api_key_package_label), packageName) },
                        )
                        HorizontalDivider()
                        CopyableInfoRow(
                            label = stringResource(R.string.settings_api_key_sha1_label),
                            value = sha1 ?: stringResource(R.string.settings_api_key_sha1_unavailable),
                            onCopy = sha1?.let { value ->
                                { copyText(context.getString(R.string.settings_api_key_sha1_label), value) }
                            },
                        )
                    }
                }

                ApiKeySection(title = stringResource(R.string.settings_api_key_tutorial_section)) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        val steps = listOf(
                            R.string.settings_api_key_step_1,
                            R.string.settings_api_key_step_2,
                            R.string.settings_api_key_step_3,
                            R.string.settings_api_key_step_4,
                            R.string.settings_api_key_step_5,
                        )
                        steps.forEachIndexed { index, textRes ->
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Text(
                                    text = "${index + 1}.",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Text(
                                    text = stringResource(textRes),
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                        OutlinedButton(
                            onClick = { uriHandler.openUri("https://console.amap.com/") },
                            modifier = Modifier.padding(top = 4.dp),
                        ) {
                            Text(stringResource(R.string.settings_api_key_open_amap_console))
                        }
                    }
                }

                ApiKeySection(title = stringResource(R.string.settings_api_key_google_tutorial_section)) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        val googleSteps = listOf(
                            R.string.settings_api_key_google_step_1,
                            R.string.settings_api_key_google_step_2,
                            R.string.settings_api_key_google_step_3,
                            R.string.settings_api_key_google_step_4,
                        )
                        googleSteps.forEachIndexed { index, textRes ->
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Text(
                                    text = "${index + 1}.",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Text(
                                    text = stringResource(textRes),
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                        OutlinedButton(
                            onClick = { uriHandler.openUri("https://console.cloud.google.com/google/maps-apis/overview") },
                            modifier = Modifier.padding(top = 4.dp),
                        ) {
                            Text(stringResource(R.string.settings_api_key_open_google_console))
                        }
                    }
                }

                ApiKeySection(title = stringResource(R.string.settings_api_key_nokey_section)) {
                    Text(
                        text = stringResource(R.string.settings_api_key_nokey_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ApiKeySection(title: String, content: @Composable () -> Unit) {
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
private fun ApiKeyInputBlock(
    provider: MapProvider,
    title: String,
    hint: String,
    savedKey: String,
    onSave: (String) -> Unit,
) {
    var draft by rememberSaveable(provider.name, savedKey) { mutableStateOf(savedKey) }
    var visible by rememberSaveable(provider.name) { mutableStateOf(false) }
    val masked = maskMapApiKey(savedKey)
    val cleanedDraft = normalizeMapApiKey(draft)

    Column(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(
                text = if (masked.isNotEmpty()) {
                    stringResource(R.string.settings_map_key_saved, masked)
                } else {
                    stringResource(R.string.settings_api_key_status_empty)
                },
                style = MaterialTheme.typography.labelMedium,
                color = if (masked.isNotEmpty()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = hint,
            style = MaterialTheme.typography.bodySmall,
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
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Button(
                onClick = { onSave(cleanedDraft) },
                enabled = cleanedDraft != savedKey,
            ) {
                Text(stringResource(R.string.save))
            }
            TextButton(onClick = { visible = !visible }) {
                Text(
                    stringResource(
                        if (visible) R.string.settings_map_key_hide else R.string.settings_map_key_show,
                    ),
                )
            }
            if (savedKey.isNotEmpty() || draft.isNotEmpty()) {
                TextButton(
                    onClick = {
                        draft = ""
                        if (savedKey.isNotEmpty()) onSave("")
                    },
                ) {
                    Text(stringResource(R.string.settings_map_key_clear))
                }
            }
        }
    }
}

@Composable
private fun CopyableInfoRow(
    label: String,
    value: String,
    onCopy: (() -> Unit)?,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
        }
        if (onCopy != null) {
            TextButton(onClick = onCopy) {
                Text(stringResource(R.string.settings_copy))
            }
        }
    }
}

private fun readAppSigningSha1(context: Context): String? = try {
    val info = context.packageManager.getPackageInfo(
        context.packageName,
        PackageManager.GET_SIGNING_CERTIFICATES,
    )
    val signingInfo = info.signingInfo
    val signatures = if (signingInfo?.hasMultipleSigners() == true) {
        signingInfo.apkContentsSigners
    } else {
        signingInfo?.signingCertificateHistory
    }
    val certBytes = signatures?.firstOrNull()?.toByteArray() ?: return null
    val digest = MessageDigest.getInstance("SHA-1").digest(certBytes)
    digest.joinToString(":") { "%02X".format(it.toInt() and 0xff) }
} catch (_: Exception) {
    null
}
