package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Unarchive
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.FileSortOption
import com.example.model.WorkspaceItem
import com.example.ui.theme.JetBrainsMonoFontFamily
import java.io.File

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun FileManagerScreen(
    state: ZipBuilderUiState,
    workspaceRoot: File,
    onNavigateDir: (File) -> Unit,
    onNavigateUp: () -> Boolean,
    onSearchChange: (String) -> Unit,
    onSortChange: (FileSortOption) -> Unit,
    onImportFiles: () -> Unit,
    onCreateFolder: (String) -> Unit,
    onCreateSampleZip: () -> Unit,
    onToggleSelect: (WorkspaceItem) -> Unit,
    onClearSelection: () -> Unit,
    onCreateZipFromSelected: (String) -> Unit,
    onDeleteSelected: () -> Unit,
    onBuildApkFromZip: (File) -> Unit,
    onExtractZip: (WorkspaceItem) -> Unit,
    onInspectArchive: (WorkspaceItem) -> Unit,
    onPreviewText: (WorkspaceItem) -> Unit,
    onRenameItem: (WorkspaceItem, String) -> Unit,
    onExportItem: (File) -> Unit,
    onDeleteItem: (WorkspaceItem) -> Unit,
    onShowDetails: (WorkspaceItem) -> Unit,
    onCloseTextPreview: () -> Unit,
    onCloseArchiveModal: () -> Unit,
    onCloseDetails: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    var showNewFolderDialog by remember { mutableStateOf(false) }
    var showCreateZipDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<WorkspaceItem?>(null) }
    var deleteTarget by remember { mutableStateOf<WorkspaceItem?>(null) }
    var sortMenuExpanded by remember { mutableStateOf(false) }

    val canNavigateUp = state.currentDirectory != null &&
        state.currentDirectory.canonicalPath != workspaceRoot.canonicalPath

    // Handle system Back button inside subfolders or selection mode or preview modals
    BackHandler(
        enabled = state.textPreview != null ||
            state.archiveModalInspection != null ||
            state.isSelectionMode ||
            canNavigateUp
    ) {
        when {
            state.textPreview != null -> onCloseTextPreview()
            state.archiveModalInspection != null -> onCloseArchiveModal()
            state.isSelectionMode -> onClearSelection()
            canNavigateUp -> onNavigateUp()
        }
    }

    Column(
        modifier = modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 760.dp)
                .fillMaxSize()
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(8.dp))

            // Search + Sort Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = state.searchQuery,
                    onValueChange = onSearchChange,
                    placeholder = { Text(stringResource(R.string.files_search_hint)) },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    trailingIcon = {
                        if (state.searchQuery.isNotEmpty()) {
                            IconButton(onClick = { onSearchChange("") }) {
                                Icon(Icons.Rounded.Close, contentDescription = "Clear search")
                            }
                        }
                    },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.weight(1f).testTag("files_search_input")
                )

                Box {
                    FilledTonalButton(
                        onClick = { sortMenuExpanded = true },
                        modifier = Modifier.height(54.dp).testTag("files_sort_button"),
                        shape = MaterialTheme.shapes.medium
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.Sort, contentDescription = "Sort files")
                    }
                    DropdownMenu(
                        expanded = sortMenuExpanded,
                        onDismissRequest = { sortMenuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Name (A–Z)") },
                            onClick = { onSortChange(FileSortOption.NAME_ASC); sortMenuExpanded = false }
                        )
                        DropdownMenuItem(
                            text = { Text("Newest First") },
                            onClick = { onSortChange(FileSortOption.DATE_DESC); sortMenuExpanded = false }
                        )
                        DropdownMenuItem(
                            text = { Text("Largest First") },
                            onClick = { onSortChange(FileSortOption.SIZE_DESC); sortMenuExpanded = false }
                        )
                        DropdownMenuItem(
                            text = { Text("File Type") },
                            onClick = { onSortChange(FileSortOption.TYPE_ASC); sortMenuExpanded = false }
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // Contextual Multi-Select Bar OR Action Toolbar
            if (state.isSelectionMode) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onClearSelection) {
                            Icon(Icons.Rounded.Close, contentDescription = "Cancel selection")
                        }
                        Text(
                            text = "${state.selectedFilePaths.size} selected",
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.weight(1f)
                        )
                        FilledTonalButton(
                            onClick = { showCreateZipDialog = true },
                            modifier = Modifier.height(44.dp).testTag("zip_selected_button")
                        ) {
                            Icon(Icons.Rounded.FolderZip, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.btn_create_zip))
                        }
                        Spacer(Modifier.width(6.dp))
                        IconButton(
                            onClick = onDeleteSelected,
                            modifier = Modifier.testTag("delete_selected_button")
                        ) {
                            Icon(
                                Icons.Rounded.Delete,
                                contentDescription = stringResource(R.string.action_delete),
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onImportFiles,
                        modifier = Modifier.height(44.dp).testTag("import_files_button")
                    ) {
                        Icon(Icons.Rounded.UploadFile, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.btn_import_files))
                    }
                    FilledTonalButton(
                        onClick = { showNewFolderDialog = true },
                        modifier = Modifier.height(44.dp).testTag("new_folder_button")
                    ) {
                        Icon(Icons.Rounded.CreateNewFolder, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.btn_new_folder))
                    }
                    OutlinedButton(
                        onClick = onCreateSampleZip,
                        modifier = Modifier.height(44.dp).testTag("create_sample_zip_button")
                    ) {
                        Icon(Icons.Rounded.Add, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.btn_sample_zip))
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // Breadcrumbs bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (canNavigateUp) {
                    IconButton(
                        onClick = { onNavigateUp() },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Up folder",
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                }
                state.breadcrumbs.forEachIndexed { index, dir ->
                    val label = if (index == 0) "Workspace" else dir.name
                    val isLast = index == state.breadcrumbs.lastIndex
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (isLast) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.clip(RoundedCornerShape(8.dp))
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isLast) FontWeight.Bold else FontWeight.Medium,
                            color = if (isLast) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                                .combinedClickable(onClick = { onNavigateDir(dir) })
                        )
                    }
                    if (!isLast) {
                        Icon(
                            Icons.Rounded.ChevronRight,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // File list or empty state
            if (state.workspaceItems.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        shape = MaterialTheme.shapes.large
                    ) {
                        Column(
                            modifier = Modifier.padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                Icons.Rounded.Folder,
                                contentDescription = null,
                                modifier = Modifier.size(48.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = stringResource(R.string.files_empty_title),
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = stringResource(R.string.files_empty_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(4.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = onImportFiles) {
                                    Text(stringResource(R.string.btn_import_files))
                                }
                                OutlinedButton(onClick = onCreateSampleZip) {
                                    Text(stringResource(R.string.btn_sample_zip))
                                }
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(state.workspaceItems, key = { it.file.absolutePath }) { item ->
                        val isSelected = item.file.absolutePath in state.selectedFilePaths
                        WorkspaceItemRow(
                            item = item,
                            isSelected = isSelected,
                            isSelectionMode = state.isSelectionMode,
                            onClick = {
                                when {
                                    state.isSelectionMode -> onToggleSelect(item)
                                    item.isDirectory -> onNavigateDir(item.file)
                                    item.extension == "zip" -> onInspectArchive(item)
                                    item.extension == "apk" -> onInspectArchive(item)
                                    FormatUtils.isPreviewableText(item.extension) -> onPreviewText(item)
                                    else -> onShowDetails(item)
                                }
                            },
                            onLongClick = { onToggleSelect(item) },
                            onBuildApk = { onBuildApkFromZip(item.file) },
                            onExtractZip = { onExtractZip(item) },
                            onInspectArchive = { onInspectArchive(item) },
                            onPreviewText = { onPreviewText(item) },
                            onRename = { renameTarget = item },
                            onExport = { onExportItem(item.file) },
                            onShare = { FormatUtils.shareFile(context, item.file) },
                            onDetails = { onShowDetails(item) },
                            onDelete = { deleteTarget = item }
                        )
                    }
                }
            }
        }
    }

    // Text/Code Preview Modal Sheet
    val preview = state.textPreview
    if (preview != null) {
        ModalBottomSheet(onDismissRequest = onCloseTextPreview) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 24.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Code, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = preview.title,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    TextButton(onClick = onCloseTextPreview) {
                        Text(stringResource(R.string.dialog_close))
                    }
                }
                HorizontalDivider()
                Spacer(Modifier.height(10.dp))
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.background,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(380.dp)
                ) {
                    Text(
                        text = preview.content.ifEmpty { "(Empty file)" },
                        fontFamily = JetBrainsMonoFontFamily,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .horizontalScroll(rememberScrollState())
                            .padding(14.dp)
                    )
                }
            }
        }
    }

    // ZIP / APK Entry Inspector Modal Sheet
    val archiveModal = state.archiveModalInspection
    if (archiveModal != null) {
        ModalBottomSheet(onDismissRequest = onCloseArchiveModal) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        if (archiveModal.sourceFile.extension.equals("apk", true)) Icons.Rounded.Android else Icons.Rounded.FolderZip,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = archiveModal.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${archiveModal.entryCount} entries • ${FormatUtils.formatBytes(archiveModal.fileSizeBytes)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (archiveModal.sourceFile.extension.equals("zip", true)) {
                        Button(
                            onClick = {
                                val src = archiveModal.sourceFile
                                onCloseArchiveModal()
                                onBuildApkFromZip(src)
                            }
                        ) {
                            Icon(Icons.Rounded.Build, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.action_build_from_zip))
                        }
                    }
                }
                HorizontalDivider()
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().height(340.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(archiveModal.entries.filter { !it.isDirectory }) { entry ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = entry.path,
                                fontFamily = JetBrainsMonoFontFamily,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = FormatUtils.formatBytes(entry.uncompressedSize),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }

    // File Details Dialog
    val details = state.fileDetails
    if (details != null) {
        AlertDialog(
            onDismissRequest = onCloseDetails,
            title = { Text(details.item.name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DetailRow("Type", if (details.item.isDirectory) "Folder" else details.item.extension.uppercase().ifBlank { "File" })
                    DetailRow("Size", if (details.item.isDirectory) "${details.item.childCount} items" else FormatUtils.formatBytes(details.item.sizeBytes))
                    DetailRow("Modified", FormatUtils.formatDateTime(details.item.lastModifiedMillis))
                    DetailRow("Path", details.item.file.name)
                    Text("SHA-256", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        text = details.sha256,
                        fontFamily = JetBrainsMonoFontFamily,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = onCloseDetails) {
                    Text(stringResource(R.string.dialog_close))
                }
            }
        )
    }

    // New Folder Dialog
    if (showNewFolderDialog) {
        var folderName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
            title = { Text(stringResource(R.string.dialog_new_folder_title)) },
            text = {
                OutlinedTextField(
                    value = folderName,
                    onValueChange = { folderName = it },
                    label = { Text("Folder name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onCreateFolder(folderName)
                        showNewFolderDialog = false
                    },
                    enabled = folderName.isNotBlank()
                ) {
                    Text(stringResource(R.string.dialog_create))
                }
            },
            dismissButton = {
                TextButton(onClick = { showNewFolderDialog = false }) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            }
        )
    }

    // Create ZIP Dialog
    if (showCreateZipDialog) {
        var zipName by remember { mutableStateOf("Archive_${System.currentTimeMillis() % 10000}.zip") }
        AlertDialog(
            onDismissRequest = { showCreateZipDialog = false },
            title = { Text(stringResource(R.string.dialog_create_zip_title)) },
            text = {
                OutlinedTextField(
                    value = zipName,
                    onValueChange = { zipName = it },
                    label = { Text("Archive filename") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onCreateZipFromSelected(zipName)
                        showCreateZipDialog = false
                    },
                    enabled = zipName.isNotBlank()
                ) {
                    Text(stringResource(R.string.dialog_create))
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateZipDialog = false }) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            }
        )
    }

    // Rename Dialog
    val rTarget = renameTarget
    if (rTarget != null) {
        var newName by remember(rTarget) { mutableStateOf(rTarget.name) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text(stringResource(R.string.dialog_rename_title)) },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text("New name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRenameItem(rTarget, newName)
                        renameTarget = null
                    },
                    enabled = newName.isNotBlank() && newName != rTarget.name
                ) {
                    Text(stringResource(R.string.dialog_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            }
        )
    }

    // Delete Confirmation Dialog
    val dTarget = deleteTarget
    if (dTarget != null) {
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.dialog_delete_title)) },
            text = { Text("Remove '${dTarget.name}' permanently from your workspace?") },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteItem(dTarget)
                        deleteTarget = null
                    }
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            }
        )
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WorkspaceItemRow(
    item: WorkspaceItem,
    isSelected: Boolean,
    isSelectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onBuildApk: () -> Unit,
    onExtractZip: () -> Unit,
    onInspectArchive: () -> Unit,
    onPreviewText: () -> Unit,
    onRename: () -> Unit,
    onExport: () -> Unit,
    onShare: () -> Unit,
    onDetails: () -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    val (icon, tint, badgeBg) = resolveItemVisual(item)
    val containerColor = if (isSelected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
    } else {
        MaterialTheme.colorScheme.surfaceContainer
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = containerColor)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isSelectionMode) {
                Checkbox(
                    checked = isSelected,
                    onCheckedChange = { onLongClick() }
                )
                Spacer(Modifier.width(4.dp))
            }

            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(badgeBg),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
            }

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                val metaText = if (item.isDirectory) {
                    "${item.childCount} items • ${FormatUtils.formatDateShort(item.lastModifiedMillis)}"
                } else {
                    "${FormatUtils.formatBytes(item.sizeBytes)} • ${FormatUtils.formatDateShort(item.lastModifiedMillis)}"
                }
                Text(
                    text = metaText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (!isSelectionMode && item.extension == "zip") {
                FilledTonalButton(
                    onClick = onBuildApk,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.height(36.dp)
                ) {
                    Icon(Icons.Rounded.Build, null, Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("APK", style = MaterialTheme.typography.labelMedium)
                }
            }

            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(Icons.Rounded.MoreVert, contentDescription = "More options")
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    if (item.extension == "zip") {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_build_from_zip)) },
                            leadingIcon = { Icon(Icons.Rounded.Build, null) },
                            onClick = { menuExpanded = false; onBuildApk() }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_extract_zip)) },
                            leadingIcon = { Icon(Icons.Rounded.Unarchive, null) },
                            onClick = { menuExpanded = false; onExtractZip() }
                        )
                    }
                    if (item.extension in setOf("zip", "apk")) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_inspect_zip)) },
                            leadingIcon = { Icon(Icons.Rounded.Visibility, null) },
                            onClick = { menuExpanded = false; onInspectArchive() }
                        )
                    }
                    if (!item.isDirectory && FormatUtils.isPreviewableText(item.extension)) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_preview_file)) },
                            leadingIcon = { Icon(Icons.Rounded.Code, null) },
                            onClick = { menuExpanded = false; onPreviewText() }
                        )
                    }
                    if (!item.isDirectory) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_export)) },
                            leadingIcon = { Icon(Icons.Rounded.Download, null) },
                            onClick = { menuExpanded = false; onExport() }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_share)) },
                            leadingIcon = { Icon(Icons.Rounded.Share, null) },
                            onClick = { menuExpanded = false; onShare() }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.action_rename)) },
                        leadingIcon = { Icon(Icons.Rounded.DriveFileRenameOutline, null) },
                        onClick = { menuExpanded = false; onRename() }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.action_details)) },
                        leadingIcon = { Icon(Icons.Rounded.Info, null) },
                        onClick = { menuExpanded = false; onDetails() }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.action_delete)) },
                        leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = MaterialTheme.colorScheme.error) },
                        onClick = { menuExpanded = false; onDelete() }
                    )
                }
            }
        }
    }
}

@Composable
private fun resolveItemVisual(item: WorkspaceItem): Triple<ImageVector, Color, Color> {
    return when {
        item.isDirectory -> Triple(
            Icons.Rounded.Folder,
            MaterialTheme.colorScheme.tertiary,
            MaterialTheme.colorScheme.tertiaryContainer
        )
        item.extension == "apk" -> Triple(
            Icons.Rounded.Android,
            MaterialTheme.colorScheme.primary,
            MaterialTheme.colorScheme.primaryContainer
        )
        item.extension == "zip" -> Triple(
            Icons.Rounded.FolderZip,
            MaterialTheme.colorScheme.secondary,
            MaterialTheme.colorScheme.secondaryContainer
        )
        FormatUtils.isPreviewableText(item.extension) -> Triple(
            Icons.Rounded.Code,
            MaterialTheme.colorScheme.onSurfaceVariant,
            MaterialTheme.colorScheme.surfaceVariant
        )
        else -> Triple(
            Icons.Rounded.Description,
            MaterialTheme.colorScheme.onSurfaceVariant,
            MaterialTheme.colorScheme.surfaceVariant
        )
    }
}
