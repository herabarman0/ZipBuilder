package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.BuildScreen
import com.example.ui.FileManagerScreen
import com.example.ui.KeystoreScreen
import com.example.ui.MainTab
import com.example.ui.ZipBuilderViewModel
import com.example.ui.theme.ZipBuilderTheme
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: ZipBuilderViewModel = viewModel()
            val state by vm.uiState.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            val useDark = state.isDarkThemeOverride ?: systemDark

            ZipBuilderTheme(darkTheme = useDark) {
                ZipBuilderRoot(
                    vm = vm,
                    isDark = useDark,
                    onToggleTheme = { vm.toggleTheme(useDark) }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ZipBuilderRoot(
    vm: ZipBuilderViewModel,
    isDark: Boolean,
    onToggleTheme: () -> Unit
) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var pendingExportFile by remember { mutableStateOf<File?>(null) }

    LaunchedEffect(state.statusMessage) {
        val msg = state.statusMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            vm.consumeStatusMessage()
        }
    }

    // SAF Pick ZIP for Build
    val pickZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            vm.importZipForBuild(uri)
        }
    }

    // SAF Multi-file import into Workspace File Manager
    val importFilesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            vm.importFilesIntoCurrentDir(uris)
        }
    }

    // SAF CreateDocument for exporting built APK or any workspace file
    val exportApkLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/vnd.android.package-archive")
    ) { uri ->
        val src = pendingExportFile
        if (uri != null && src != null) {
            vm.exportFileToUri(src, uri)
        }
        pendingExportFile = null
    }

    val exportFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        val src = pendingExportFile
        if (uri != null && src != null) {
            vm.exportFileToUri(src, uri)
        }
        pendingExportFile = null
    }

    // Zero-permission Photo Picker for custom APK launcher icon
    val pickIconLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            vm.setCustomAppIcon(uri)
        }
    }

    val navItems = listOf(
        Triple(MainTab.BUILD, stringResource(R.string.nav_build), Pair(Icons.Rounded.Build, Icons.Outlined.Build)),
        Triple(MainTab.FILES, stringResource(R.string.nav_files), Pair(Icons.Rounded.Folder, Icons.Outlined.Folder)),
        Triple(MainTab.KEYSTORE, stringResource(R.string.nav_keys), Pair(Icons.Rounded.Key, Icons.Outlined.Key))
    )

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = { SnackbarHost(snackbarHostState, modifier = Modifier.navigationBarsPadding()) },
            topBar = {
                CenterAlignedTopAppBar(
                    colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    ),
                    navigationIcon = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(start = 12.dp)
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.ic_zipbuilder_logo_1796298994256),
                                contentDescription = stringResource(R.string.app_name),
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(RoundedCornerShape(8.dp))
                            )
                        }
                    },
                    title = {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.titleLarge
                            )
                            Text(
                                text = stringResource(R.string.app_subtitle),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = onToggleTheme,
                            modifier = Modifier.testTag("toggle_theme_button")
                        ) {
                            Icon(
                                imageVector = if (isDark) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                                contentDescription = "Toggle theme"
                            )
                        }
                    }
                )
            },
            bottomBar = {
                if (!useRail) {
                    NavigationBar {
                        navItems.forEach { (tab, label, icons) ->
                            val selected = state.activeTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { vm.selectTab(tab) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) icons.first else icons.second,
                                        contentDescription = label
                                    )
                                },
                                label = { Text(label) },
                                modifier = Modifier.testTag("nav_${tab.name.lowercase()}")
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail {
                        Spacer(Modifier.size(8.dp))
                        navItems.forEach { (tab, label, icons) ->
                            val selected = state.activeTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { vm.selectTab(tab) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) icons.first else icons.second,
                                        contentDescription = label
                                    )
                                },
                                label = { Text(label) },
                                modifier = Modifier.testTag("nav_${tab.name.lowercase()}")
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                    when (state.activeTab) {
                        MainTab.BUILD -> {
                            BuildScreen(
                                state = state,
                                onPickZipFromDevice = {
                                    pickZipLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream", "*/*"))
                                },
                                onChooseFromWorkspace = {
                                    vm.navigateToDirectory(vm.workspaceRepo.importsDir)
                                    vm.selectTab(MainTab.FILES)
                                },
                                onClearSelection = vm::clearBuildSelection,
                                onUpdateConfig = vm::updateBuildConfig,
                                onPickCustomIcon = {
                                    pickIconLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                },
                                onClearCustomIcon = vm::clearCustomAppIcon,
                                onStartBuild = vm::startBuild,
                                onExportApk = { apkFile ->
                                    pendingExportFile = apkFile
                                    exportApkLauncher.launch(apkFile.name)
                                },
                                onOpenInFiles = vm::openBuildsFolderInFiles
                            )
                        }
                        MainTab.FILES -> {
                            FileManagerScreen(
                                state = state,
                                workspaceRoot = vm.workspaceRepo.workspaceRoot,
                                onNavigateDir = vm::navigateToDirectory,
                                onNavigateUp = vm::navigateUpDirectory,
                                onSearchChange = vm::updateSearchQuery,
                                onSortChange = vm::updateSortOption,
                                onImportFiles = {
                                    importFilesLauncher.launch(arrayOf("*/*"))
                                },
                                onCreateFolder = vm::createNewFolder,
                                onCreateSampleZip = vm::createSampleZipProject,
                                onToggleSelect = vm::toggleFileSelection,
                                onClearSelection = vm::clearFileSelection,
                                onCreateZipFromSelected = vm::createZipFromSelected,
                                onDeleteSelected = vm::deleteSelectedItems,
                                onBuildApkFromZip = vm::loadZipForBuild,
                                onExtractZip = vm::extractZipItem,
                                onInspectArchive = vm::inspectArchiveModal,
                                onPreviewText = vm::openTextPreview,
                                onRenameItem = vm::renameWorkspaceItem,
                                onExportItem = { file ->
                                    pendingExportFile = file
                                    exportFileLauncher.launch(file.name)
                                },
                                onDeleteItem = vm::deleteWorkspaceItem,
                                onShowDetails = vm::showFileDetails,
                                onCloseTextPreview = vm::closeTextPreview,
                                onCloseArchiveModal = vm::closeArchiveModal,
                                onCloseDetails = vm::closeFileDetails
                            )
                        }
                        MainTab.KEYSTORE -> {
                            KeystoreScreen(
                                keys = state.signingKeys,
                                onSetActiveKey = vm::setActiveSigningKey,
                                onGenerateKey = vm::generateSigningKey,
                                onDeleteKey = vm::deleteSigningKey
                            )
                        }
                    }
                }
            }
        }
    }
}
