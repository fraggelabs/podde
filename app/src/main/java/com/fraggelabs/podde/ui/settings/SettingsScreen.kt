package com.fraggelabs.podde.ui.settings

import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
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
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.fraggelabs.podde.R
import com.fraggelabs.podde.core.designsystem.theme.seedColor
import com.fraggelabs.podde.data.datastore.AppLanguage
import com.fraggelabs.podde.data.datastore.AutoDeleteMode
import com.fraggelabs.podde.data.datastore.AutoDownloadOnSubscribe
import com.fraggelabs.podde.data.datastore.ColorPreset
import com.fraggelabs.podde.data.datastore.ThemeMode
import com.fraggelabs.podde.data.datastore.UserPreferencesDataStore
import com.fraggelabs.podde.data.datastore.UserSettings
import com.fraggelabs.podde.data.opml.OpmlHandler
import com.fraggelabs.podde.data.repository.EpisodeRepository
import com.fraggelabs.podde.data.repository.PodcastRepository
import com.fraggelabs.podde.data.storage.EpisodeFileManager
import com.fraggelabs.podde.data.sync.PoddeSyncClient
import com.fraggelabs.podde.data.sync.PoddeSyncManager
import com.fraggelabs.podde.data.sync.SyncAuthException
import com.fraggelabs.podde.data.sync.SyncOutcome
import com.fraggelabs.podde.ui.podcasts.UiText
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
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val preferencesDataStore: UserPreferencesDataStore,
    private val podcastRepository: PodcastRepository,
    private val episodeRepository: EpisodeRepository,
    private val opmlHandler: OpmlHandler,
    private val fileManager: EpisodeFileManager,
    private val workScheduler: WorkScheduler,
    private val syncClient: PoddeSyncClient,
    private val syncManager: PoddeSyncManager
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

    private val _isSyncBusy = MutableStateFlow(false)
    val isSyncBusy: StateFlow<Boolean> = _isSyncBusy.asStateFlow()

    private val _message = MutableStateFlow<UiText?>(null)
    val message: StateFlow<UiText?> = _message.asStateFlow()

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

    fun setAppLanguage(language: AppLanguage) = viewModelScope.launch {
        preferencesDataStore.setAppLanguage(language)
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
        _message.value = UiText.Res(R.string.feedback_downloads_cleared)
    }

    fun markAllEpisodesPlayedGlobally() = viewModelScope.launch {
        val count = episodeRepository.markAllCompletedGlobally()
        _message.value = if (count > 0) {
            UiText.Res(R.string.feedback_marked_count_played, listOf(count))
        } else {
            UiText.Res(R.string.feedback_all_already_played)
        }
    }

    fun importOpml(uri: Uri, uiContext: Context) = viewModelScope.launch {
        if (_isOpmlBusy.value) return@launch
        _isOpmlBusy.value = true
        try {
            val subscriptions = withContext(Dispatchers.IO) {
                appContext.contentResolver.openInputStream(uri)?.use { stream ->
                    opmlHandler.parse(stream)
                } ?: emptyList()
            }
            if (subscriptions.isEmpty()) {
                _message.value = UiText.Res(R.string.feedback_opml_empty)
            } else {
                val summary = podcastRepository.importOpmlSubscriptions(subscriptions)
                val text = buildString {
                    append(uiContext.getString(R.string.feedback_opml_imported, summary.importedCount))
                    if (summary.alreadySubscribedCount > 0) {
                        append(uiContext.getString(R.string.feedback_opml_existing, summary.alreadySubscribedCount))
                    }
                    if (summary.failedCount > 0) {
                        append(uiContext.getString(R.string.feedback_opml_failed, summary.failedCount))
                    }
                }
                _message.value = UiText.Dynamic(text)
            }
        } catch (_: Exception) {
            _message.value = UiText.Res(R.string.feedback_opml_import_error)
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
            _message.value = UiText.Res(R.string.feedback_opml_exported, listOf(podcasts.size))
        } catch (_: Exception) {
            _message.value = UiText.Res(R.string.feedback_opml_export_error)
        } finally {
            _isOpmlBusy.value = false
        }
    }

    fun setSyncEnabled(enabled: Boolean) = viewModelScope.launch {
        preferencesDataStore.setSyncEnabled(enabled)
        workScheduler.updatePeriodicServerSync(enabled)
        if (enabled && settings.value.syncServerUrl.isNotBlank() && settings.value.syncApiKey.isNotBlank()) {
            workScheduler.enqueueSyncIfEnabled(delaySeconds = 0L)
        }
    }

    fun testSyncConnection(serverUrl: String, apiKey: String) = viewModelScope.launch {
        if (_isSyncBusy.value) return@launch
        if (serverUrl.isBlank() || apiKey.isBlank()) {
            _message.value = UiText.Res(R.string.feedback_sync_missing_fields)
            return@launch
        }
        _isSyncBusy.value = true
        try {
            preferencesDataStore.setSyncServerConfig(serverUrl, apiKey)
            val result = withContext(Dispatchers.IO) {
                syncClient.testConnection(serverUrl, apiKey)
            }
            result.fold(
                onSuccess = {
                    _message.value = UiText.Res(R.string.feedback_sync_connected)
                },
                onFailure = { err ->
                    _message.value = if (err is SyncAuthException) {
                        UiText.Res(R.string.feedback_sync_auth_error)
                    } else {
                        UiText.Res(R.string.feedback_sync_network_error, listOf(err.message ?: ""))
                    }
                }
            )
        } finally {
            _isSyncBusy.value = false
        }
    }

    fun saveAndSyncNow(serverUrl: String, apiKey: String) = viewModelScope.launch {
        if (_isSyncBusy.value) return@launch
        if (serverUrl.isBlank() || apiKey.isBlank()) {
            _message.value = UiText.Res(R.string.feedback_sync_missing_fields)
            return@launch
        }
        _isSyncBusy.value = true
        try {
            preferencesDataStore.setSyncServerConfig(serverUrl, apiKey)
            preferencesDataStore.setSyncEnabled(true)
            workScheduler.updatePeriodicServerSync(true)
            val outcome = withContext(Dispatchers.IO) { syncManager.syncNow() }
            _message.value = when (outcome) {
                is SyncOutcome.Success -> UiText.Res(R.string.feedback_sync_success)
                is SyncOutcome.AuthError -> UiText.Res(R.string.feedback_sync_auth_error)
                is SyncOutcome.NetworkError -> UiText.Res(
                    R.string.feedback_sync_network_error,
                    listOf(outcome.message)
                )
                SyncOutcome.Disabled -> UiText.Res(R.string.feedback_sync_missing_fields)
            }
        } finally {
            _isSyncBusy.value = false
        }
    }

    fun consumeMessage() {
        _message.value = null
    }
}

@StringRes
private fun ColorPreset.labelRes(): Int = when (this) {
    ColorPreset.OCEAN -> R.string.preset_ocean
    ColorPreset.FOREST -> R.string.preset_forest
    ColorPreset.TERRACOTTA -> R.string.preset_terracotta
    ColorPreset.VIOLET -> R.string.preset_violet
    ColorPreset.MONOCHROME -> R.string.preset_monochrome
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
    val isSyncBusy by viewModel.isSyncBusy.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    var showClearDownloadsDialog by remember { mutableStateOf(false) }
    var showMarkAllGlobalDialog by remember { mutableStateOf(false) }
    var serverUrlInput by rememberSaveable { mutableStateOf("") }
    var apiKeyInput by rememberSaveable { mutableStateOf("") }
    var apiKeyVisible by rememberSaveable { mutableStateOf(false) }
    var syncFieldsInitialized by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(settings.syncServerUrl, settings.syncApiKey) {
        if (!syncFieldsInitialized && (settings.syncServerUrl.isNotEmpty() || settings.syncApiKey.isNotEmpty())) {
            serverUrlInput = settings.syncServerUrl
            apiKeyInput = settings.syncApiKey
            syncFieldsInitialized = true
        }
    }

    val importOpmlLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let { viewModel.importOpml(it, context) }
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
        message?.let { msg ->
            snackbarHostState.showSnackbar(msg.resolve(context))
            viewModel.consumeMessage()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title), fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back)
                        )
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
            // 1. APPEARANCE & LANGUAGE
            item {
                SettingsSectionCard(title = stringResource(R.string.settings_section_appearance)) {
                    Text(
                        text = stringResource(R.string.settings_language),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    ConnectedToggleRow(
                        options = listOf(
                            AppLanguage.SYSTEM to stringResource(R.string.settings_language_system),
                            AppLanguage.ENGLISH to stringResource(R.string.settings_language_english),
                            AppLanguage.SWEDISH to stringResource(R.string.settings_language_swedish)
                        ),
                        selected = settings.appLanguage,
                        onSelect = viewModel::setAppLanguage
                    )

                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = stringResource(R.string.settings_theme),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    ConnectedToggleRow(
                        options = listOf(
                            ThemeMode.SYSTEM to stringResource(R.string.settings_theme_system),
                            ThemeMode.LIGHT to stringResource(R.string.settings_theme_light),
                            ThemeMode.DARK to stringResource(R.string.settings_theme_dark)
                        ),
                        selected = settings.themeMode,
                        onSelect = viewModel::setThemeMode
                    )

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        Spacer(modifier = Modifier.height(14.dp))
                        SettingsSwitchRow(
                            title = stringResource(R.string.settings_dynamic_color_title),
                            subtitle = stringResource(R.string.settings_dynamic_color_subtitle),
                            checked = settings.useDynamicColor,
                            onCheckedChange = viewModel::setUseDynamicColor
                        )
                    }

                    if (!settings.useDynamicColor || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = stringResource(R.string.settings_accent_palette),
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
                                                contentDescription = null,
                                                tint = Color.White,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = stringResource(preset.labelRes()),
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
                SettingsSectionCard(title = stringResource(R.string.settings_section_downloads)) {
                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_auto_download_title),
                        subtitle = stringResource(R.string.settings_auto_download_subtitle),
                        checked = settings.autoDownloadEnabled,
                        onCheckedChange = viewModel::setAutoDownloadEnabled
                    )

                    Spacer(modifier = Modifier.height(10.dp))
                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_wifi_only_title),
                        subtitle = stringResource(R.string.settings_wifi_only_subtitle),
                        checked = settings.autoDownloadWifiOnly,
                        onCheckedChange = viewModel::setAutoDownloadWifiOnly
                    )

                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = stringResource(R.string.settings_on_new_subscribe),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    ConnectedToggleRow(
                        options = listOf(
                            AutoDownloadOnSubscribe.NONE to stringResource(R.string.settings_option_none),
                            AutoDownloadOnSubscribe.LATEST_ONE to stringResource(R.string.settings_option_latest_one)
                        ),
                        selected = settings.autoDownloadOnSubscribe,
                        onSelect = viewModel::setAutoDownloadOnSubscribe
                    )

                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = stringResource(R.string.settings_auto_delete),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    ConnectedToggleRow(
                        options = listOf(
                            AutoDeleteMode.OFF to stringResource(R.string.settings_option_off),
                            AutoDeleteMode.IMMEDIATE to stringResource(R.string.settings_option_immediately),
                            AutoDeleteMode.AFTER_24_HOURS to stringResource(R.string.settings_option_after_24h)
                        ),
                        selected = settings.autoDeleteMode,
                        onSelect = viewModel::setAutoDeleteMode
                    )

                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = stringResource(R.string.settings_keep_latest),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    ConnectedToggleRow(
                        options = listOf(
                            1 to "1",
                            3 to "3",
                            5 to "5",
                            10 to "10",
                            0 to stringResource(R.string.settings_option_all)
                        ),
                        selected = settings.keepLatestDownloadsPerShow,
                        onSelect = viewModel::setKeepLatestDownloadsPerShow
                    )

                    Spacer(modifier = Modifier.height(16.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.settings_local_storage_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = stringResource(
                                    R.string.settings_local_storage_used,
                                    EpisodeFileManager.formatBytes(downloadedBytes)
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        OutlinedButton(
                            onClick = { showClearDownloadsDialog = true },
                            enabled = downloadedBytes > 0L
                        ) {
                            Text(stringResource(R.string.action_clear_all))
                        }
                    }
                }
            }

            // 3. PLAYBACK
            item {
                SettingsSectionCard(title = stringResource(R.string.settings_section_playback)) {
                    Text(
                        text = stringResource(R.string.settings_skip_back),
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
                        text = stringResource(R.string.settings_skip_forward),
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
                SettingsSectionCard(title = stringResource(R.string.settings_section_playlists)) {
                    Text(
                        text = stringResource(R.string.settings_new_releases_window),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    ConnectedToggleRow(
                        options = listOf(
                            7 to "7d",
                            14 to "14d",
                            30 to "30d",
                            0 to stringResource(R.string.settings_option_all)
                        ),
                        selected = settings.newReleasesWindowDays,
                        onSelect = viewModel::setNewReleasesWindowDays
                    )
                }
            }

            // 5. LIBRARY BACKUP & MIGRATION (OPML + Mark All Played)
            item {
                SettingsSectionCard(title = stringResource(R.string.settings_section_backup)) {
                    Text(
                        text = stringResource(R.string.settings_backup_body),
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
                                text = stringResource(R.string.settings_opml_busy),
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
                                Text(
                                    text = stringResource(R.string.action_import_opml),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            OutlinedButton(
                                onClick = { exportOpmlLauncher.launch("podde-subscriptions.opml") },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.action_export_opml),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    Spacer(modifier = Modifier.height(14.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.settings_mark_all_global_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = stringResource(R.string.settings_mark_all_global_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        FilledTonalButton(onClick = { showMarkAllGlobalDialog = true }) {
                            Icon(Icons.Rounded.DoneAll, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }

            // 6. SELF-HOSTED SYNC (100% OPT-IN)
            item {
                SettingsSectionCard(title = stringResource(R.string.settings_section_sync)) {
                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_sync_enable_title),
                        subtitle = stringResource(R.string.settings_sync_enable_subtitle),
                        checked = settings.syncEnabled,
                        onCheckedChange = viewModel::setSyncEnabled
                    )

                    if (settings.syncEnabled) {
                        Spacer(modifier = Modifier.height(14.dp))
                        OutlinedTextField(
                            value = serverUrlInput,
                            onValueChange = { serverUrlInput = it },
                            label = { Text(stringResource(R.string.settings_sync_server_url)) },
                            placeholder = { Text(stringResource(R.string.settings_sync_server_url_hint)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedTextField(
                            value = apiKeyInput,
                            onValueChange = { apiKeyInput = it },
                            label = { Text(stringResource(R.string.settings_sync_api_key)) },
                            singleLine = true,
                            visualTransformation = if (apiKeyVisible) {
                                VisualTransformation.None
                            } else {
                                PasswordVisualTransformation()
                            },
                            trailingIcon = {
                                IconButton(onClick = { apiKeyVisible = !apiKeyVisible }) {
                                    Icon(
                                        imageVector = if (apiKeyVisible) {
                                            Icons.Rounded.VisibilityOff
                                        } else {
                                            Icons.Rounded.Visibility
                                        },
                                        contentDescription = stringResource(R.string.cd_toggle_api_key_visibility)
                                    )
                                }
                            },
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(modifier = Modifier.height(10.dp))
                        val lastSyncLabel = if (settings.lastSyncAt > 0L) {
                            DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                                .format(Date(settings.lastSyncAt))
                        } else {
                            stringResource(R.string.settings_sync_never)
                        }
                        Text(
                            text = stringResource(R.string.settings_sync_last_synced, lastSyncLabel),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Spacer(modifier = Modifier.height(12.dp))
                        if (isSyncBusy) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                LoadingIndicator(modifier = Modifier.size(30.dp))
                                Text(
                                    text = stringResource(R.string.settings_sync_busy),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        } else {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                FilledTonalButton(
                                    onClick = { viewModel.saveAndSyncNow(serverUrlInput, apiKeyInput) },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Sync,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = stringResource(R.string.action_sync_now),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                OutlinedButton(
                                    onClick = { viewModel.testSyncConnection(serverUrlInput, apiKeyInput) },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(
                                        text = stringResource(R.string.action_test_connection),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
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
            title = { Text(stringResource(R.string.dialog_clear_downloads_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.dialog_clear_downloads_body,
                        EpisodeFileManager.formatBytes(downloadedBytes)
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearDownloadsDialog = false
                        viewModel.clearAllDownloads()
                    }
                ) {
                    Text(
                        text = stringResource(R.string.action_clear),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDownloadsDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    if (showMarkAllGlobalDialog) {
        AlertDialog(
            onDismissRequest = { showMarkAllGlobalDialog = false },
            title = { Text(stringResource(R.string.dialog_mark_all_played_title)) },
            text = { Text(stringResource(R.string.dialog_mark_all_played_global_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showMarkAllGlobalDialog = false
                        viewModel.markAllEpisodesPlayedGlobally()
                    }
                ) {
                    Text(stringResource(R.string.action_mark_all_played))
                }
            },
            dismissButton = {
                TextButton(onClick = { showMarkAllGlobalDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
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
