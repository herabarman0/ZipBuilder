package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.ArchiveInspection
import com.example.model.ArchiveType
import com.example.model.BuildConfigOptions
import com.example.model.BuildResult
import com.example.model.BuildStage
import com.example.model.SigningKeyInfo
import com.example.ui.theme.JetBrainsMonoFontFamily
import java.io.File

@Composable
fun BuildScreen(
    state: ZipBuilderUiState,
    onPickZipFromDevice: () -> Unit,
    onChooseFromWorkspace: () -> Unit,
    onClearSelection: () -> Unit,
    onUpdateConfig: ((BuildConfigOptions) -> BuildConfigOptions) -> Unit,
    onPickCustomIcon: () -> Unit,
    onClearCustomIcon: () -> Unit,
    onStartBuild: () -> Unit,
    onExportApk: (File) -> Unit,
    onOpenInFiles: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val isBuilding = state.buildStage in listOf(
        BuildStage.INSPECTING,
        BuildStage.PACKAGING,
        BuildStage.ALIGNING,
        BuildStage.SIGNING
    )

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Hero Banner Card
        item {
            Box(modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
                BuildHeroCard(
                    onPickZipFromDevice = onPickZipFromDevice,
                    onChooseFromWorkspace = onChooseFromWorkspace
                )
            }
        }

        // Loading indicator during inspection
        if (state.isInspecting) {
            item {
                Box(modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(20.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
                            Text(
                                text = "Inspecting ZIP entries and manifest…",
                                style = MaterialTheme.typography.titleSmall
                            )
                        }
                    }
                }
            }
        }

        // Empty state or Selected Archive Inspector + Config
        val inspection = state.selectedInspection
        if (inspection == null && !state.isInspecting) {
            item {
                Box(modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
                    EmptyZipPromptCard(
                        onPickZipFromDevice = onPickZipFromDevice,
                        onChooseFromWorkspace = onChooseFromWorkspace
                    )
                }
            }
        } else if (inspection != null) {
            item {
                Box(modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
                    ArchiveInspectionCard(
                        inspection = inspection,
                        onClear = onClearSelection
                    )
                }
            }

            item {
                Box(modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
                    BuildConfigCard(
                        config = state.buildConfig,
                        keys = state.signingKeys,
                        customIconName = state.customIconName,
                        enabled = !isBuilding,
                        onUpdateConfig = onUpdateConfig,
                        onPickCustomIcon = onPickCustomIcon,
                        onClearCustomIcon = onClearCustomIcon
                    )
                }
            }

            // Build Action Button
            item {
                Box(modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
                    Button(
                        onClick = onStartBuild,
                        enabled = !isBuilding && state.buildConfig.outputFileName.isNotBlank(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp)
                            .testTag("build_apk_button"),
                        shape = MaterialTheme.shapes.medium
                    ) {
                        if (isBuilding) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 2.5.dp
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = stringResource(R.string.btn_building),
                                style = MaterialTheme.typography.titleSmall
                            )
                        } else {
                            Icon(Icons.Rounded.Build, contentDescription = null)
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = stringResource(R.string.btn_build_apk),
                                style = MaterialTheme.typography.titleSmall
                            )
                        }
                    }
                }
            }
        }

        // Build Progress & Terminal Log
        if (state.buildLogs.isNotEmpty() || isBuilding) {
            item {
                Box(modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
                    BuildPipelineLogCard(
                        stage = state.buildStage,
                        logs = state.buildLogs
                    )
                }
            }
        }

        // Error card
        if (state.buildError != null) {
            item {
                Box(modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer
                        )
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Text(
                                text = state.buildError,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }
            }
        }

        // Build Result Success Card
        val result = state.buildResult
        if (result != null) {
            item {
                AnimatedVisibility(
                    visible = true,
                    enter = fadeIn(),
                    exit = fadeOut()
                ) {
                    Box(modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
                        BuildResultSuccessCard(
                            result = result,
                            onSaveApk = { onExportApk(result.apkFile) },
                            onShareApk = { FormatUtils.shareFile(context, result.apkFile) },
                            onOpenInFiles = onOpenInFiles
                        )
                    }
                }
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun BuildHeroCard(
    onPickZipFromDevice: () -> Unit,
    onChooseFromWorkspace: () -> Unit
) {
    val gradient = Brush.linearGradient(
        colors = listOf(
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.surfaceContainerHigh
        )
    )
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        tonalElevation = 3.dp
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(gradient)
                .padding(20.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_zipbuilder_logo_1796298994256),
                        contentDescription = stringResource(R.string.app_name),
                        modifier = Modifier
                            .size(54.dp)
                            .clip(RoundedCornerShape(14.dp))
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.build_hero_title),
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = stringResource(R.string.build_hero_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = onPickZipFromDevice,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("pick_zip_device_button"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        Icon(
                            Icons.Rounded.FolderZip,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.btn_pick_zip),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    FilledTonalButton(
                        onClick = onChooseFromWorkspace,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("pick_zip_workspace_button")
                    ) {
                        Icon(
                            Icons.Outlined.FolderOpen,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.btn_pick_workspace),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyZipPromptCard(
    onPickZipFromDevice: () -> Unit,
    onChooseFromWorkspace: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
                shape = MaterialTheme.shapes.large
            ),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.secondaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Rounded.Archive,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(28.dp)
                )
            }
            Text(
                text = stringResource(R.string.label_no_zip_title),
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = stringResource(R.string.label_no_zip_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onPickZipFromDevice,
                    modifier = Modifier.height(48.dp)
                ) {
                    Text(stringResource(R.string.btn_pick_zip))
                }
                TextButton(
                    onClick = onChooseFromWorkspace,
                    modifier = Modifier.height(48.dp)
                ) {
                    Text(stringResource(R.string.btn_pick_workspace))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ArchiveInspectionCard(
    inspection: ArchiveInspection,
    onClear: () -> Unit
) {
    val typeLabel = when (inspection.archiveType) {
        ArchiveType.ANDROID_APK_BUNDLE -> "Android APK Bundle"
        ArchiveType.JAVA_ANDROID_PROJECT -> "Java / Android Project"
        ArchiveType.WEB_APP_ARCHIVE -> "WebApp Archive"
        ArchiveType.GENERAL_ARCHIVE -> "Standard ZIP Archive"
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Rounded.FolderZip,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(26.dp)
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.label_source_archive),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = inspection.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = onClear,
                    modifier = Modifier.testTag("clear_zip_button")
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.btn_clear_selection))
                }
            }

            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.tertiaryContainer
            ) {
                Text(
                    text = "$typeLabel  •  ${inspection.entryCount} files  •  ${FormatUtils.formatBytes(inspection.fileSizeBytes)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (inspection.hasBinaryManifest) {
                    StatChip("Binary AXML")
                } else if (inspection.hasTextManifest) {
                    StatChip("Text Manifest -> AXML")
                } else {
                    StatChip("Auto AXML Manifest")
                }
                if (inspection.dexCount > 0) StatChip("${inspection.dexCount} DEX")
                if (inspection.javaKotlinCount > 0) StatChip("${inspection.javaKotlinCount} Java/Kt")
                if (inspection.nativeLibCount > 0) StatChip("${inspection.nativeLibCount} Native .so")
                if (inspection.resourceCount > 0) StatChip("${inspection.resourceCount} Res")
                if (inspection.assetCount > 0) StatChip("${inspection.assetCount} Assets")
                if (inspection.webEntryCount > 0) StatChip("${inspection.webEntryCount} Web")
            }

            if (!inspection.hasDex) {
                Text(
                    text = when (inspection.archiveType) {
                        ArchiveType.JAVA_ANDROID_PROJECT ->
                            "Java / Kotlin Compiler mode: ZipBuilder will compile your .java / .kt sources into classes.dex (ECJ + DX), bundle resources.arsc & icon, and sign an installable APK."
                        ArchiveType.WEB_APP_ARCHIVE ->
                            "WebApp mode: ZipBuilder will package your HTML/CSS/JS assets with a Dalvik WebView launcher (classes.dex), binary resources.arsc, and icon into an installable APK."
                        else ->
                            "App Shell mode: ZipBuilder will package your ZIP contents with a Dalvik launcher (classes.dex), binary resources.arsc, and icon into an installable APK."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
private fun StatChip(label: String) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun BuildConfigCard(
    config: BuildConfigOptions,
    keys: List<SigningKeyInfo>,
    customIconName: String?,
    enabled: Boolean,
    onUpdateConfig: ((BuildConfigOptions) -> BuildConfigOptions) -> Unit,
    onPickCustomIcon: () -> Unit,
    onClearCustomIcon: () -> Unit
) {
    var keyMenuExpanded by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.label_output_config),
                style = MaterialTheme.typography.titleMedium
            )

            OutlinedTextField(
                value = config.outputFileName,
                onValueChange = { v -> onUpdateConfig { it.copy(outputFileName = v) } },
                label = { Text(stringResource(R.string.label_output_filename)) },
                singleLine = true,
                enabled = enabled,
                modifier = Modifier.fillMaxWidth().testTag("output_apk_name_input")
            )

            OutlinedTextField(
                value = config.packageName,
                onValueChange = { v -> onUpdateConfig { it.copy(packageName = v) } },
                label = { Text(stringResource(R.string.label_package_name)) },
                singleLine = true,
                enabled = enabled,
                modifier = Modifier.fillMaxWidth().testTag("package_name_input")
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = config.appLabel,
                    onValueChange = { v -> onUpdateConfig { it.copy(appLabel = v) } },
                    label = { Text(stringResource(R.string.label_app_label)) },
                    singleLine = true,
                    enabled = enabled,
                    modifier = Modifier.weight(1.4f)
                )
                OutlinedTextField(
                    value = config.versionName,
                    onValueChange = { v -> onUpdateConfig { it.copy(versionName = v) } },
                    label = { Text(stringResource(R.string.label_version_name)) },
                    singleLine = true,
                    enabled = enabled,
                    modifier = Modifier.weight(1f)
                )
            }

            // Custom App Icon Picker
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = enabled) { onPickCustomIcon() }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Rounded.Android,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("APK Launcher Icon", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            text = customIconName ?: "Default ZipBuilder Icon (Tap to customize)",
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (customIconName != null) {
                        IconButton(onClick = onClearCustomIcon, enabled = enabled) {
                            Icon(Icons.Rounded.Close, contentDescription = "Reset icon")
                        }
                    }
                }
            }

            // Signing Key Selector
            Box(modifier = Modifier.fillMaxWidth()) {
                val activeKey = keys.find { it.alias == config.signingAlias } ?: keys.firstOrNull()
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = enabled) { keyMenuExpanded = true }
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Rounded.Key,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.label_signing_profile),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = activeKey?.let { "${it.commonName} (${it.alias})" } ?: config.signingAlias,
                                style = MaterialTheme.typography.titleSmall
                            )
                        }
                        Text(
                            text = "RSA-2048",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                DropdownMenu(
                    expanded = keyMenuExpanded,
                    onDismissRequest = { keyMenuExpanded = false }
                ) {
                    keys.forEach { key ->
                        DropdownMenuItem(
                            text = { Text("${key.commonName} (${key.alias})") },
                            onClick = {
                                onUpdateConfig { it.copy(signingAlias = key.alias) }
                                keyMenuExpanded = false
                            }
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))

            OptionToggleRow(
                title = stringResource(R.string.label_opt_zipalign),
                subtitle = stringResource(R.string.label_opt_zipalign_desc),
                checked = config.zipAlign,
                enabled = enabled,
                onCheckedChange = { c -> onUpdateConfig { it.copy(zipAlign = c) } }
            )
            OptionToggleRow(
                title = stringResource(R.string.label_opt_v1_sign),
                subtitle = stringResource(R.string.label_opt_v1_sign_desc),
                checked = config.signV1,
                enabled = enabled,
                onCheckedChange = { c -> onUpdateConfig { it.copy(signV1 = c) } }
            )
            OptionToggleRow(
                title = stringResource(R.string.label_opt_v2_sign),
                subtitle = stringResource(R.string.label_opt_v2_sign_desc),
                checked = config.signV2,
                enabled = enabled,
                onCheckedChange = { c -> onUpdateConfig { it.copy(signV2 = c) } }
            )
            OptionToggleRow(
                title = stringResource(R.string.label_opt_strip_meta),
                subtitle = stringResource(R.string.label_opt_strip_meta_desc),
                checked = config.stripExistingMetaInf,
                enabled = enabled,
                onCheckedChange = { c -> onUpdateConfig { it.copy(stripExistingMetaInf = c) } }
            )
        }
    }
}

@Composable
private fun OptionToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange
        )
    }
}

@Composable
private fun BuildPipelineLogCard(
    stage: BuildStage,
    logs: List<com.example.model.BuildLogLine>
) {
    val isBuilding = stage in listOf(
        BuildStage.INSPECTING,
        BuildStage.PACKAGING,
        BuildStage.ALIGNING,
        BuildStage.SIGNING
    )

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Rounded.Terminal,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.label_build_log),
                    style = MaterialTheme.typography.titleSmall
                )
            }
            if (isBuilding) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.background
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    logs.forEach { line ->
                        val color = when {
                            line.isError -> MaterialTheme.colorScheme.error
                            line.isSuccess -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        Text(
                            text = "[${line.timestamp}] ${line.message}",
                            fontFamily = JetBrainsMonoFontFamily,
                            style = MaterialTheme.typography.labelSmall,
                            color = color
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BuildResultSuccessCard(
    result: BuildResult,
    onSaveApk: () -> Unit,
    onShareApk: () -> Unit,
    onOpenInFiles: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(
                1.5.dp,
                MaterialTheme.colorScheme.primary.copy(alpha = 0.6f),
                MaterialTheme.shapes.large
            ),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp)
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.label_build_success),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "${result.apkFile.name} • ${FormatUtils.formatBytes(result.sizeBytes)} • ${result.durationMs}ms",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                AssistChip(
                    onClick = {},
                    label = { Text(result.packageName, style = MaterialTheme.typography.labelSmall) },
                    leadingIcon = { Icon(Icons.Rounded.Android, null, Modifier.size(16.dp)) }
                )
                if (result.v1Signed) {
                    AssistChip(
                        onClick = {},
                        label = { Text("v1 JAR Signed") },
                        leadingIcon = { Icon(Icons.Rounded.VerifiedUser, null, Modifier.size(16.dp)) }
                    )
                }
                if (result.v2Signed) {
                    AssistChip(
                        onClick = {},
                        label = { Text("v2 Block Signed") },
                        leadingIcon = { Icon(Icons.Rounded.VerifiedUser, null, Modifier.size(16.dp)) }
                    )
                }
                if (result.alignedEntries > 0) {
                    AssistChip(
                        onClick = {},
                        label = { Text("${result.alignedEntries} Aligned") },
                        leadingIcon = { Icon(Icons.Rounded.Code, null, Modifier.size(16.dp)) }
                    )
                }
            }

            Text(
                text = "SHA-256: ${result.sha256Checksum}",
                fontFamily = JetBrainsMonoFontFamily,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onSaveApk,
                    modifier = Modifier.weight(1f).height(48.dp).testTag("export_apk_button")
                ) {
                    Icon(Icons.Rounded.Download, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.btn_export_apk), maxLines = 1)
                }
                FilledTonalButton(
                    onClick = onShareApk,
                    modifier = Modifier.weight(1f).height(48.dp).testTag("share_apk_button")
                ) {
                    Icon(Icons.Rounded.Share, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.btn_share_apk), maxLines = 1)
                }
            }

            TextButton(
                onClick = onOpenInFiles,
                modifier = Modifier.align(Alignment.End)
            ) {
                Text(stringResource(R.string.btn_view_in_files))
            }
        }
    }
}
