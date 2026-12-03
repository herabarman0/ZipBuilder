package com.example.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.crypto.KeystoreManager
import com.example.data.WorkspaceRepository
import com.example.engine.ZipApkBuilder
import com.example.model.ArchiveInspection
import com.example.model.BuildConfigOptions
import com.example.model.BuildLogLine
import com.example.model.BuildResult
import com.example.model.BuildStage
import com.example.model.FileSortOption
import com.example.model.SigningKeyInfo
import com.example.model.WorkspaceItem
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class MainTab {
    BUILD,
    FILES,
    KEYSTORE
}

data class FilePreviewData(
    val file: File,
    val title: String,
    val content: String
)

data class FileDetailsData(
    val item: WorkspaceItem,
    val sha256: String
)

data class ZipBuilderUiState(
    val activeTab: MainTab = MainTab.BUILD,
    val isDarkThemeOverride: Boolean? = null,
    // Build tab state
    val selectedInspection: ArchiveInspection? = null,
    val isInspecting: Boolean = false,
    val buildConfig: BuildConfigOptions = BuildConfigOptions(
        outputFileName = "app-signed.apk",
        packageName = "com.herabarman.zipapp",
        appLabel = "ZipApp"
    ),
    val buildStage: BuildStage = BuildStage.IDLE,
    val buildLogs: List<BuildLogLine> = emptyList(),
    val buildResult: BuildResult? = null,
    val buildError: String? = null,
    val customIconPng: ByteArray? = null,
    val customIconName: String? = null,
    // File manager tab state
    val currentDirectory: File? = null,
    val breadcrumbs: List<File> = emptyList(),
    val workspaceItems: List<WorkspaceItem> = emptyList(),
    val searchQuery: String = "",
    val sortOption: FileSortOption = FileSortOption.NAME_ASC,
    val selectedFilePaths: Set<String> = emptySet(),
    val isSelectionMode: Boolean = false,
    val textPreview: FilePreviewData? = null,
    val archiveModalInspection: ArchiveInspection? = null,
    val fileDetails: FileDetailsData? = null,
    // Keystore tab state
    val signingKeys: List<SigningKeyInfo> = emptyList(),
    // Feedback message
    val statusMessage: String? = null
)

class ZipBuilderViewModel(application: Application) : AndroidViewModel(application) {

    val workspaceRepo = WorkspaceRepository(application)
    private val keystoreManager = KeystoreManager(application)
    private val apkBuilder = ZipApkBuilder(keystoreManager, application.cacheDir) { assetName ->
        application.assets.open(assetName).use { it.readBytes() }
    }

    private val _uiState = MutableStateFlow(ZipBuilderUiState())
    val uiState: StateFlow<ZipBuilderUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    workspaceRepo.ensureBaseFolders()
                    keystoreManager.ensureDefaultKeyExists()
                }
                val keys = withContext(Dispatchers.IO) { keystoreManager.listSigningKeys() }
                val activeAlias = keys.firstOrNull { it.isDefault }?.alias ?: KeystoreManager.DEFAULT_ALIAS
                _uiState.update {
                    it.copy(
                        currentDirectory = workspaceRepo.workspaceRoot,
                        signingKeys = keys,
                        buildConfig = it.buildConfig.copy(signingAlias = activeAlias)
                    )
                }
                refreshFiles()
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _uiState.update {
                    it.copy(statusMessage = "Initialization warning: ${t.message ?: t.javaClass.simpleName}")
                }
            }
        }
    }

    fun selectTab(tab: MainTab) {
        _uiState.update { it.copy(activeTab = tab) }
        if (tab == MainTab.FILES) {
            refreshFiles()
        }
    }

    fun toggleTheme(currentlyDark: Boolean) {
        _uiState.update { it.copy(isDarkThemeOverride = !currentlyDark) }
    }

    fun consumeStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    fun importZipForBuild(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isInspecting = true, buildError = null, buildResult = null) }
            try {
                val importedFile = withContext(Dispatchers.IO) {
                    workspaceRepo.importFromUri(uri, workspaceRepo.importsDir)
                }
                loadZipForBuild(importedFile)
                refreshFiles()
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _uiState.update {
                    it.copy(
                        isInspecting = false,
                        buildError = t.message ?: t.javaClass.simpleName
                    )
                }
            }
        }
    }

    fun loadZipForBuild(file: File) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    activeTab = MainTab.BUILD,
                    isInspecting = true,
                    buildError = null,
                    buildResult = null,
                    buildStage = BuildStage.IDLE,
                    buildLogs = emptyList()
                )
            }
            try {
                val inspection = withContext(Dispatchers.IO) {
                    apkBuilder.inspectArchive(file)
                }
                val baseName = file.nameWithoutExtension.replace(Regex("[^A-Za-z0-9_-]"), "_")
                    .ifBlank { "zipbuilder_app" }
                val cleanPkgSuffix = baseName.lowercase().replace(Regex("[^a-z0-9]"), "")
                    .ifBlank { "zipapp" }
                    .take(18)
                val suggestedPkg = inspection.detectedPackageName ?: "com.herabarman.$cleanPkgSuffix"
                val suggestedLabel = inspection.detectedAppLabel ?: file.nameWithoutExtension.take(24).ifBlank { "ZipApp" }
                val activeAlias = _uiState.value.signingKeys.firstOrNull { it.isDefault }?.alias
                    ?: KeystoreManager.DEFAULT_ALIAS

                _uiState.update {
                    it.copy(
                        isInspecting = false,
                        selectedInspection = inspection,
                        buildConfig = it.buildConfig.copy(
                            outputFileName = "${baseName}-signed.apk",
                            packageName = suggestedPkg,
                            appLabel = suggestedLabel,
                            signingAlias = activeAlias
                        )
                    )
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _uiState.update {
                    it.copy(
                        isInspecting = false,
                        buildError = "Could not inspect archive: ${t.message ?: t.javaClass.simpleName}"
                    )
                }
            }
        }
    }

    fun setCustomAppIcon(uri: Uri) {
        viewModelScope.launch {
            try {
                val pngBytes = withContext(Dispatchers.IO) {
                    getApplication<Application>().contentResolver.openInputStream(uri)?.use { input ->
                        val raw = BitmapFactory.decodeStream(input) ?: return@use null
                        val scaled = Bitmap.createScaledBitmap(raw, 192, 192, true)
                        val out = java.io.ByteArrayOutputStream()
                        scaled.compress(Bitmap.CompressFormat.PNG, 100, out)
                        if (scaled != raw) scaled.recycle()
                        raw.recycle()
                        out.toByteArray()
                    }
                }
                if (pngBytes != null) {
                    _uiState.update {
                        it.copy(
                            customIconPng = pngBytes,
                            customIconName = "Custom PNG (${pngBytes.size / 1024} KB)",
                            statusMessage = "Custom APK icon selected"
                        )
                    }
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _uiState.update { it.copy(statusMessage = "Could not load icon: ${t.message ?: t.javaClass.simpleName}") }
            }
        }
    }

    fun clearCustomAppIcon() {
        _uiState.update { it.copy(customIconPng = null, customIconName = null) }
    }

    fun clearBuildSelection() {
        _uiState.update {
            it.copy(
                selectedInspection = null,
                buildStage = BuildStage.IDLE,
                buildLogs = emptyList(),
                buildResult = null,
                buildError = null
            )
        }
    }

    fun updateBuildConfig(transform: (BuildConfigOptions) -> BuildConfigOptions) {
        _uiState.update { it.copy(buildConfig = transform(it.buildConfig)) }
    }

    fun startBuild() {
        val inspection = _uiState.value.selectedInspection ?: return
        val config = _uiState.value.buildConfig
        val customIcon = _uiState.value.customIconPng
        if (_uiState.value.buildStage in listOf(BuildStage.INSPECTING, BuildStage.PACKAGING, BuildStage.ALIGNING, BuildStage.SIGNING)) {
            return
        }

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    buildStage = BuildStage.INSPECTING,
                    buildLogs = listOf(logLine("Starting ZipBuilder APK pipeline…")),
                    buildResult = null,
                    buildError = null
                )
            }
            try {
                val result = withContext(Dispatchers.IO) {
                    apkBuilder.buildApk(
                        inspection = inspection,
                        options = config,
                        outputDir = workspaceRepo.buildsDir,
                        customIconPng = customIcon
                    ) { stageName, detail ->
                        val stage = when (stageName) {
                            "INSPECTING" -> BuildStage.INSPECTING
                            "PACKAGING" -> BuildStage.PACKAGING
                            "ALIGNING" -> BuildStage.ALIGNING
                            "SIGNING" -> BuildStage.SIGNING
                            "COMPLETED" -> BuildStage.COMPLETED
                            else -> BuildStage.PACKAGING
                        }
                        _uiState.update { state ->
                            state.copy(
                                buildStage = stage,
                                buildLogs = state.buildLogs + logLine(detail, isSuccess = stage == BuildStage.COMPLETED)
                            )
                        }
                    }
                }
                _uiState.update {
                    it.copy(
                        buildStage = BuildStage.COMPLETED,
                        buildResult = result
                    )
                }
                refreshFiles()
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                val msg = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
                _uiState.update {
                    it.copy(
                        buildStage = BuildStage.FAILED,
                        buildError = msg,
                        buildLogs = it.buildLogs + logLine("ERROR (${t.javaClass.simpleName}): $msg", isError = true)
                    )
                }
            }
        }
    }

    fun openBuildsFolderInFiles() {
        _uiState.update {
            it.copy(
                activeTab = MainTab.FILES,
                currentDirectory = workspaceRepo.buildsDir,
                selectedFilePaths = emptySet(),
                isSelectionMode = false
            )
        }
        refreshFiles()
    }

    // --- File Manager Operations ---

    fun refreshFiles() {
        val dir = _uiState.value.currentDirectory ?: workspaceRepo.workspaceRoot
        val query = _uiState.value.searchQuery
        val sort = _uiState.value.sortOption
        viewModelScope.launch {
            val (crumbs, items) = withContext(Dispatchers.IO) {
                val c = workspaceRepo.getRelativeBreadcrumbs(dir)
                val list = workspaceRepo.listItems(dir, query, sort)
                c to list
            }
            _uiState.update {
                it.copy(
                    currentDirectory = dir,
                    breadcrumbs = crumbs,
                    workspaceItems = items
                )
            }
        }
    }

    fun navigateToDirectory(dir: File) {
        _uiState.update {
            it.copy(
                currentDirectory = dir,
                selectedFilePaths = emptySet(),
                isSelectionMode = false
            )
        }
        refreshFiles()
    }

    fun navigateUpDirectory(): Boolean {
        val current = _uiState.value.currentDirectory ?: return false
        if (current.canonicalPath == workspaceRepo.workspaceRoot.canonicalPath) return false
        val parent = current.parentFile ?: workspaceRepo.workspaceRoot
        navigateToDirectory(parent)
        return true
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
        refreshFiles()
    }

    fun updateSortOption(option: FileSortOption) {
        _uiState.update { it.copy(sortOption = option) }
        refreshFiles()
    }

    fun toggleFileSelection(item: WorkspaceItem) {
        val path = item.file.absolutePath
        _uiState.update { state ->
            val updated = if (path in state.selectedFilePaths) {
                state.selectedFilePaths - path
            } else {
                state.selectedFilePaths + path
            }
            state.copy(
                selectedFilePaths = updated,
                isSelectionMode = updated.isNotEmpty()
            )
        }
    }

    fun clearFileSelection() {
        _uiState.update { it.copy(selectedFilePaths = emptySet(), isSelectionMode = false) }
    }

    fun importFilesIntoCurrentDir(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val dir = _uiState.value.currentDirectory ?: workspaceRepo.importsDir
        viewModelScope.launch {
            try {
                val count = withContext(Dispatchers.IO) {
                    uris.forEach { uri -> workspaceRepo.importFromUri(uri, dir) }
                    uris.size
                }
                refreshFiles()
                _uiState.update { it.copy(statusMessage = "Imported $count file(s)") }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _uiState.update { it.copy(statusMessage = "Import failed: ${t.message ?: t.javaClass.simpleName}") }
            }
        }
    }

    fun exportFileToUri(sourceFile: File, targetUri: Uri) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    workspaceRepo.exportToUri(sourceFile, targetUri)
                }
                _uiState.update { it.copy(statusMessage = "Saved ${sourceFile.name}") }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _uiState.update { it.copy(statusMessage = "Export failed: ${t.message ?: t.javaClass.simpleName}") }
            }
        }
    }

    fun createNewFolder(name: String) {
        val dir = _uiState.value.currentDirectory ?: workspaceRepo.workspaceRoot
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { workspaceRepo.createFolder(dir, name) }
                refreshFiles()
                _uiState.update { it.copy(statusMessage = "Folder created") }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _uiState.update { it.copy(statusMessage = t.message ?: "Could not create folder") }
            }
        }
    }

    fun renameWorkspaceItem(item: WorkspaceItem, newName: String) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { workspaceRepo.renameItem(item.file, newName) }
                refreshFiles()
                _uiState.update { it.copy(statusMessage = "Renamed to $newName") }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _uiState.update { it.copy(statusMessage = t.message ?: "Rename failed") }
            }
        }
    }

    fun deleteWorkspaceItem(item: WorkspaceItem) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { workspaceRepo.deleteItem(item.file) }
            refreshFiles()
            _uiState.update {
                it.copy(statusMessage = if (ok) "Deleted ${item.name}" else "Unable to delete item")
            }
        }
    }

    fun deleteSelectedItems() {
        val paths = _uiState.value.selectedFilePaths.toList()
        if (paths.isEmpty()) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                paths.forEach { p -> workspaceRepo.deleteItem(File(p)) }
            }
            clearFileSelection()
            refreshFiles()
            _uiState.update { it.copy(statusMessage = "Deleted ${paths.size} item(s)") }
        }
    }

    fun extractZipItem(item: WorkspaceItem) {
        viewModelScope.launch {
            try {
                val dest = withContext(Dispatchers.IO) {
                    workspaceRepo.extractZip(item.file, workspaceRepo.extractedDir)
                }
                _uiState.update {
                    it.copy(
                        currentDirectory = dest,
                        statusMessage = "Extracted to Extracted/${dest.name}"
                    )
                }
                refreshFiles()
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _uiState.update { it.copy(statusMessage = "Extract failed: ${t.message ?: t.javaClass.simpleName}") }
            }
        }
    }

    fun createZipFromSelected(archiveName: String) {
        val paths = _uiState.value.selectedFilePaths.map { File(it) }
        val destDir = _uiState.value.currentDirectory ?: workspaceRepo.workspaceRoot
        if (paths.isEmpty()) return
        viewModelScope.launch {
            try {
                val created = withContext(Dispatchers.IO) {
                    workspaceRepo.createZipArchive(paths, destDir, archiveName)
                }
                clearFileSelection()
                refreshFiles()
                _uiState.update { it.copy(statusMessage = "Created ${created.name}") }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _uiState.update { it.copy(statusMessage = "ZIP creation failed: ${t.message ?: t.javaClass.simpleName}") }
            }
        }
    }

    fun createSampleZipProject() {
        viewModelScope.launch {
            try {
                val sample = withContext(Dispatchers.IO) { workspaceRepo.createStarterSampleZip() }
                _uiState.update {
                    it.copy(
                        currentDirectory = workspaceRepo.importsDir,
                        statusMessage = "Created ${sample.name} in Imports/"
                    )
                }
                refreshFiles()
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _uiState.update { it.copy(statusMessage = "Error: ${t.message ?: t.javaClass.simpleName}") }
            }
        }
    }

    fun openTextPreview(item: WorkspaceItem) {
        viewModelScope.launch {
            val content = withContext(Dispatchers.IO) { workspaceRepo.readTextPreview(item.file) }
            _uiState.update {
                it.copy(textPreview = FilePreviewData(item.file, item.name, content))
            }
        }
    }

    fun closeTextPreview() {
        _uiState.update { it.copy(textPreview = null) }
    }

    fun inspectArchiveModal(item: WorkspaceItem) {
        viewModelScope.launch {
            try {
                val inspection = withContext(Dispatchers.IO) { apkBuilder.inspectArchive(item.file) }
                _uiState.update { it.copy(archiveModalInspection = inspection) }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _uiState.update { it.copy(statusMessage = "Cannot inspect archive: ${t.message ?: t.javaClass.simpleName}") }
            }
        }
    }

    fun closeArchiveModal() {
        _uiState.update { it.copy(archiveModalInspection = null) }
    }

    fun showFileDetails(item: WorkspaceItem) {
        viewModelScope.launch {
            val sha = withContext(Dispatchers.IO) {
                if (item.isDirectory) "Directory (${item.childCount} items)"
                else workspaceRepo.computeSha256(item.file)
            }
            _uiState.update { it.copy(fileDetails = FileDetailsData(item, sha)) }
        }
    }

    fun closeFileDetails() {
        _uiState.update { it.copy(fileDetails = null) }
    }

    // --- Keystore Operations ---

    fun refreshKeys() {
        viewModelScope.launch {
            val keys = withContext(Dispatchers.IO) { keystoreManager.listSigningKeys() }
            _uiState.update { it.copy(signingKeys = keys) }
        }
    }

    fun setActiveSigningKey(alias: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { keystoreManager.setActiveAlias(alias) }
            val keys = withContext(Dispatchers.IO) { keystoreManager.listSigningKeys() }
            _uiState.update {
                it.copy(
                    signingKeys = keys,
                    buildConfig = it.buildConfig.copy(signingAlias = alias),
                    statusMessage = "Active key set to $alias"
                )
            }
        }
    }

    fun generateSigningKey(alias: String, cn: String, org: String, years: Int) {
        viewModelScope.launch {
            try {
                val info = withContext(Dispatchers.IO) {
                    keystoreManager.generateAndStoreKey(
                        alias = alias,
                        commonName = cn,
                        organization = org,
                        validityYears = years
                    )
                }
                val keys = withContext(Dispatchers.IO) { keystoreManager.listSigningKeys() }
                _uiState.update {
                    it.copy(
                        signingKeys = keys,
                        buildConfig = it.buildConfig.copy(signingAlias = info.alias),
                        statusMessage = "Generated RSA-2048 key '${info.alias}'"
                    )
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _uiState.update { it.copy(statusMessage = "Key generation failed: ${t.message ?: t.javaClass.simpleName}") }
            }
        }
    }

    fun deleteSigningKey(alias: String) {
        viewModelScope.launch {
            val deleted = withContext(Dispatchers.IO) { keystoreManager.deleteKey(alias) }
            val keys = withContext(Dispatchers.IO) { keystoreManager.listSigningKeys() }
            val activeAlias = keys.firstOrNull { it.isDefault }?.alias ?: KeystoreManager.DEFAULT_ALIAS
            _uiState.update {
                it.copy(
                    signingKeys = keys,
                    buildConfig = it.buildConfig.copy(signingAlias = activeAlias),
                    statusMessage = if (deleted) "Deleted key '$alias'" else "Cannot delete default release key"
                )
            }
        }
    }

    private fun logLine(msg: String, isError: Boolean = false, isSuccess: Boolean = false): BuildLogLine {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        return BuildLogLine(ts, msg, isError, isSuccess)
    }
}
