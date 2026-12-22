package com.fraggelabs.podde.ui.settings

import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.fraggelabs.podde.core.designsystem.theme.seedColor
import com.fraggelabs.podde.data.datastore.AutoDeleteMode
import com.fraggelabs.podde.data.datastore.AutoDownloadOnSubscribe
import com.fraggelabs.podde.data.datastore.ColorPreset
import com.fraggelabs.podde.data.datastore.ThemeMode
import com.fraggelabs.podde.data.datastore.UserPreferencesDataStore
import com.fraggelabs.podde.data.datastore.UserSettings
import com.fraggelabs.podde.data.opml.OpmlHandler
import com.fraggelabs.podde.data.repository.PodcastRepository
import com.fraggelabs.podde.data.storage.EpisodeFileManager
import com.fraggelabs.podde.worker.WorkScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val preferencesDataStore: UserPreferencesDataStore,
    private val podcastRepository: PodcastRepository,
    private val opmlHandler: OpmlHandler,
    private val fileManager: EpisodeFileManager,
    private val workScheduler: WorkScheduler
) : ViewModel() {

    val settings: StateFlow<UserSettings> = preferencesDataStore.settings
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = UserSettings()
        )

    private val _downloadedBytes = MutableStateFlow(0L)
    val downloadedBytes: StateFlow<Long> = _downloadedBytes.asStateFlow()

    private val _isOpmlBusy = MutableStateFlow(false)
    val isOpmlBusy: StateFlow<Boolean> = _isOpmlBusy.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    init {
        refreshStorageUsage()
    }

    fun refreshStorageUsage() {
        viewModelScope.launch {
            _downloadedBytes.value = withContext(Dispatchers.IO) {
                fileManager.calculateTotalDownloadedBytes()
            }
        }
    }

    fun setThemeMode(mode: ThemeMode) = viewModelScope.launch {
        preferencesDataStore.setThemeMode(mode)
    }

    fun setUseDynamicColor(enabled: Boolean) = viewModelScope.launch {
        preferencesDataStore.setUseDynamicColor(enabled)
    }

    fun setColorPreset(preset: ColorPreset) = viewModelScope.launch {
        preferencesDataStore.setColorPreset(preset)
    }

    fun setNewReleasesWindowDays(days: Int) = viewModelScope.launch {
        preferencesDataStore.setNewReleasesWindowDays(days)
    }

    fun setSkipIntervals(backSeconds: Int, forwardSeconds: Int) = viewModelScope.launch {
        preferencesDataStore.setSkipIntervals(backSeconds, forwardSeconds)
    }

    fun setAutoDownloadEnabled(enabled: Boolean) = viewModelScope.launch {
        preferencesDataStore.setAutoDownloadEnabled(enabled)
        if (enabled) {
            workScheduler.enqueueAutoDownloadChain(wifiOnly = settings.value.autoDownloadWifiOnly)
        }
    }

    fun setAutoDownloadWifiOnly(wifiOnly: Boolean) = viewModelScope.launch {
        preferencesDataStore.setAutoDownloadWifiOnly(wifiOnly)
    }

    fun setAutoDownloadOnSubscribe(mode: AutoDownloadOnSubscribe) = viewModelScope.launch {
        preferencesDataStore.setAutoDownloadOnSubscribe(mode)
    }

    fun setAutoDeleteMode(mode: AutoDeleteMode) = viewModelScope.launch {
        preferencesDataStore.setAutoDeleteMode(mode)
        if (mode != AutoDeleteMode.OFF) {
            workScheduler.enqueueStorageCleanup()
        }
    }

    fun setKeepLatestDownloadsPerShow(limit: Int) = viewModelScope.launch {
        preferencesDataStore.setKeepLatestDownloadsPerShow(limit)
        if (limit > 0) {
            workScheduler.enqueueStorageCleanup()
        }
    }

    fun clearAllDownloads() = viewModelScope.launch {
        workScheduler.clearAllDownloads()
        refreshStorageUsage()
        _message.value = "All downloads cleared"
    }

    fun importOpml(uri: Uri) = viewModelScope.launch {
        if (_isOpmlBusy.value) return@launch
        _isOpmlBusy.value = true
        try {
            val subscriptions = withContext(Dispatchers.IO) {
                appContext.contentResolver.openInputStream(uri)?.use { stream ->
                    opmlHandler.parse(stream)
                } ?: emptyList()
            }
            if (subscriptions.isEmpty()) {
                _message.value = "No podcast feeds found in OPML file"
            } else {
                val summary = podcastRepository.importOpmlSubscriptions(subscriptions)
                _message.value = buildString {
                    append("Imported ${summary.importedCount} podcast${if (summary.importedCount == 1) "" else "s"}")
                    if (summary.alreadySubscribedCount > 0) {
                        append(" · ${summary.alreadySubscribedCount} existing")
                    }
                    if (summary.failedCount > 0) {
                        append(" · ${summary.failedCount} failed")
                    }
                }
            }
        } catch (e: Exception) {
            _message.value = e.localizedMessage ?: "Failed to import OPML"
        } finally {
            _isOpmlBusy.value = false
        }
    }

    fun exportOpml(uri: Uri) = viewModelScope.launch {
        if (_isOpmlBusy.value) return@launch
        _isOpmlBusy.value = true
        try {
            val podcasts = podcastRepository.getAllPodcasts()
            withContext(Dispatchers.IO) {
                appContext.contentResolver.openOutputStream(uri)?.use { stream ->
                    opmlHandler.export(podcasts, stream)
                } ?: error("Could not open destination file")
            }
            _message.value = "Exported ${podcasts.size} podcast${if (podcasts.size == 1) "" else "s"}"
        } catch (e: Exception) {
            _message.value = e.localizedMessage ?: "Failed to export OPML"
        } finally {
            _isOpmlBusy.value = false
        }
    }

    fun consumeMessage() {
        _message.value = null
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val downloadedBytes by viewModel.downloadedBytes.collectAsStateWithLifecycle()
    val isOpmlBusy by viewModel.isOpmlBusy.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showClearDownloadsDialog by remember { mutableStateOf(false) }

    val importOpmlLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let(viewModel::importOpml)
    }

    val exportOpmlLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/x-opml")
    ) { uri ->
        uri?.let(viewModel::exportOpml)
    }

    LaunchedEffect(Unit) {
        viewModel.refreshStorageUsage()
    }

    LaunchedEffect(message) {
        message?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.consumeMessage()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("Settings", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // 1. APPEARANCE
            item {
                SettingsSectionCard(title = "Appearance") {
                    Text(
                        text = "Theme",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    ConnectedToggleRow(
                        options = listOf(
                            ThemeMode.SYSTEM to "System",
                            ThemeMode.LIGHT to "Light",
                            ThemeMode.DARK to "Dark"
                        ),
                        selected = settings.themeMode,
                        onSelect = viewModel::setThemeMode
                    )

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        Spacer(modifier = Modifier.height(14.dp))
                        SettingsSwitchRow(
                            title = "Dynamic Color",
                            subtitle = "Match your Android wallpaper palette",
                            checked = settings.useDynamicColor,
                            onCheckedChange = viewModel::setUseDynamicColor
                        )
                    }

                    if (!settings.useDynamicColor || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = "Accent Palette",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            ColorPreset.entries.forEach { preset ->
                                val selected = settings.colorPreset == preset
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable { viewModel.setColorPreset(preset) }
                                        .padding(4.dp)
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(44.dp)
                                            .clip(CircleShape)
                                            .background(preset.seedColor)
                                            .then(
                                                if (selected) {
                                                    Modifier.border(
                                                        width = 3.dp,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        shape = CircleShape
                                                    )
                                                } else {
                                                    Modifier
                                                }
                                            )
                                    ) {
                                        if (selected) {
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = "Selected",
                                                tint = Color.White,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = preset.label,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 2. DOWNLOADS & STORAGE
            item {
                SettingsSectionCard(title = "Downloads & Storage") {
                    SettingsSwitchRow(
                        title = "Auto-download new episodes",
                        subtitle = "Downloads newly published episodes from enabled shows",
                        checked = settings.autoDownloadEnabled,
                        onCheckedChange = viewModel::setAutoDownloadEnabled
                    )

                    Spacer(modifier = Modifier.height(10.dp))
                    SettingsSwitchRow(
                        title = "Wi-Fi only",
                        subtitle = "Wait for unmetered Wi-Fi before automatic downloads",
                        checked = settings.autoDownloadWifiOnly,
                        onCheckedChange = viewModel::setAutoDownloadWifiOnly
                    )

                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "On new subscription",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    ConnectedToggleRow(
                        options = listOf(
                            AutoDownloadOnSubscribe.NONE to "None",
                            AutoDownloadOnSubscribe.LATEST_ONE to "Latest 1"
                        ),
                        selected = settings.autoDownloadOnSubscribe,
                        onSelect = viewModel::setAutoDownloadOnSubscribe
                    )

                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "Auto-delete after completion",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    ConnectedToggleRow(
                        options = listOf(
                            AutoDeleteMode.OFF to "Off",
                            AutoDeleteMode.IMMEDIATE to "Immediately",
                            AutoDeleteMode.AFTER_24_HOURS to "After 24h"
                        ),
                        selected = settings.autoDeleteMode,
                        onSelect = viewModel::setAutoDeleteMode
                    )

                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "Keep latest downloaded per show",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    ConnectedToggleRow(
                        options = listOf(1 to "1", 3 to "3", 5 to "5", 10 to "10", 0 to "All"),
                        selected = settings.keepLatestDownloadsPerShow,
                        onSelect = viewModel::setKeepLatestDownloadsPerShow
                    )

                    Spacer(modifier = Modifier.height(16.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column {
                            Text(
                                text = "Local audio storage",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "${EpisodeFileManager.formatBytes(downloadedBytes)} used on device",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        OutlinedButton(
                            onClick = { showClearDownloadsDialog = true },
                            enabled = downloadedBytes > 0L
                        ) {
                            Text("Clear All")
                        }
                    }
                }
            }

            // 3. PLAYBACK
            item {
                SettingsSectionCard(title = "Playback") {
                    Text(
                        text = "Skip Back",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    ConnectedToggleRow(
                        options = listOf(10 to "10s", 15 to "15s", 30 to "30s"),
                        selected = settings.skipBackSeconds,
                        onSelect = { sec -> viewModel.setSkipIntervals(sec, settings.skipForwardSeconds) }
                    )

                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "Skip Forward",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    ConnectedToggleRow(
                        options = listOf(15 to "15s", 30 to "30s", 45 to "45s", 60 to "60s"),
                        selected = settings.skipForwardSeconds,
                        onSelect = { sec -> viewModel.setSkipIntervals(settings.skipBackSeconds, sec) }
                    )
                }
            }

            // 4. SMART PLAYLISTS
            item {
                SettingsSectionCard(title = "Smart Playlists") {
                    Text(
                        text = "New Releases Window",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    ConnectedToggleRow(
                        options = listOf(7 to "7d", 14 to "14d", 30 to "30d", 0 to "All"),
                        selected = settings.newReleasesWindowDays,
                        onSelect = viewModel::setNewReleasesWindowDays
                    )
                }
            }

            // 5. LIBRARY BACKUP (OPML)
            item {
                SettingsSectionCard(title = "Library Backup") {
                    Text(
                        text = "Migrate your podcast subscriptions cleanly with standard OPML files. Importing never auto-downloads back catalogs.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    if (isOpmlBusy) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            LoadingIndicator(modifier = Modifier.size(30.dp))
                            Text(
                                text = "Processing OPML subscriptions...",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    } else {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            FilledTonalButton(
                                onClick = {
                                    importOpmlLauncher.launch(
                                        arrayOf("text/x-opml", "text/xml", "application/xml", "*/*")
                                    )
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Rounded.FileDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Import OPML")
                            }
                            OutlinedButton(
                                onClick = { exportOpmlLauncher.launch("podde-subscriptions.opml") },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Export OPML")
                            }
                        }
                    }
                }
            }
        }
    }

    if (showClearDownloadsDialog) {
        AlertDialog(
            onDismissRequest = { showClearDownloadsDialog = false },
            title = { Text("Clear all downloads?") },
            text = {
                Text("This deletes ${EpisodeFileManager.formatBytes(downloadedBytes)} of offline audio files. Your subscriptions and listening progress stay intact.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearDownloadsDialog = false
                        viewModel.clearAllDownloads()
                    }
                ) {
                    Text("Clear", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDownloadsDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun <T> ConnectedToggleRow(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
        modifier = Modifier.fillMaxWidth()
    ) {
        options.forEachIndexed { index, (value, label) ->
            val shapes = when (index) {
                0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                options.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
            }
            ToggleButton(
                checked = selected == value,
                onCheckedChange = { if (it) onSelect(value) },
                shapes = shapes,
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = label,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(12.dp))
            content()
        }
    }
}
