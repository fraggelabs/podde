package com.fraggelabs.podde.data.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.poddeDataStore: DataStore<Preferences> by preferencesDataStore(name = "podde_settings")

@Singleton
class UserPreferencesDataStore @Inject constructor(
    @ApplicationContext private val context: Context,
    private val secretCipher: SyncSecretCipher
) {
    private object Keys {
        val APP_LANGUAGE = stringPreferencesKey("app_language")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val USE_DYNAMIC_COLOR = booleanPreferencesKey("use_dynamic_color")
        val COLOR_PRESET = stringPreferencesKey("color_preset")
        val NEW_RELEASES_WINDOW_DAYS = intPreferencesKey("new_releases_window_days")
        val AUTO_DOWNLOAD_ENABLED = booleanPreferencesKey("auto_download_enabled")
        val AUTO_DOWNLOAD_WIFI_ONLY = booleanPreferencesKey("auto_download_wifi_only")
        val AUTO_DOWNLOAD_ON_SUBSCRIBE = stringPreferencesKey("auto_download_on_subscribe")
        val AUTO_DELETE_MODE = stringPreferencesKey("auto_delete_mode")
        val KEEP_LATEST_DOWNLOADS = intPreferencesKey("keep_latest_downloads")
        val SKIP_BACK_SECONDS = intPreferencesKey("skip_back_seconds")
        val SKIP_FORWARD_SECONDS = intPreferencesKey("skip_forward_seconds")
        val PLAYBACK_SPEED = floatPreferencesKey("playback_speed")
        val SYNC_ENABLED = booleanPreferencesKey("sync_enabled")
        val SYNC_SERVER_URL = stringPreferencesKey("sync_server_url")
        val SYNC_API_KEY = stringPreferencesKey("sync_api_key")
        val LAST_SYNC_AT = longPreferencesKey("last_sync_at")
        val QUEUE_UPDATED_AT = longPreferencesKey("queue_updated_at")
    }

    val settings: Flow<UserSettings> = context.poddeDataStore.data.map { prefs ->
        UserSettings(
            appLanguage = prefs[Keys.APP_LANGUAGE]?.let { enumOrDefault(it, AppLanguage.SYSTEM) } ?: AppLanguage.SYSTEM,
            themeMode = prefs[Keys.THEME_MODE]?.let { enumOrDefault(it, ThemeMode.SYSTEM) } ?: ThemeMode.SYSTEM,
            useDynamicColor = prefs[Keys.USE_DYNAMIC_COLOR] ?: true,
            colorPreset = prefs[Keys.COLOR_PRESET]?.let { enumOrDefault(it, ColorPreset.OCEAN) } ?: ColorPreset.OCEAN,
            newReleasesWindowDays = prefs[Keys.NEW_RELEASES_WINDOW_DAYS] ?: 14,
            autoDownloadEnabled = prefs[Keys.AUTO_DOWNLOAD_ENABLED] ?: true,
            autoDownloadWifiOnly = prefs[Keys.AUTO_DOWNLOAD_WIFI_ONLY] ?: true,
            autoDownloadOnSubscribe = prefs[Keys.AUTO_DOWNLOAD_ON_SUBSCRIBE]
                ?.let { enumOrDefault(it, AutoDownloadOnSubscribe.LATEST_ONE) }
                ?: AutoDownloadOnSubscribe.LATEST_ONE,
            autoDeleteMode = prefs[Keys.AUTO_DELETE_MODE]
                ?.let { enumOrDefault(it, AutoDeleteMode.AFTER_24_HOURS) }
                ?: AutoDeleteMode.AFTER_24_HOURS,
            keepLatestDownloadsPerShow = prefs[Keys.KEEP_LATEST_DOWNLOADS] ?: 5,
            skipBackSeconds = prefs[Keys.SKIP_BACK_SECONDS] ?: 15,
            skipForwardSeconds = prefs[Keys.SKIP_FORWARD_SECONDS] ?: 30,
            playbackSpeed = prefs[Keys.PLAYBACK_SPEED] ?: 1.0f,
            syncEnabled = prefs[Keys.SYNC_ENABLED] ?: false,
            syncServerUrl = prefs[Keys.SYNC_SERVER_URL] ?: "",
            syncApiKey = secretCipher.decrypt(prefs[Keys.SYNC_API_KEY]),
            lastSyncAt = prefs[Keys.LAST_SYNC_AT] ?: 0L,
            queueUpdatedAt = prefs[Keys.QUEUE_UPDATED_AT] ?: 0L
        )
    }

    suspend fun setAppLanguage(language: AppLanguage) {
        context.poddeDataStore.edit { it[Keys.APP_LANGUAGE] = language.name }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.poddeDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setUseDynamicColor(enabled: Boolean) {
        context.poddeDataStore.edit { it[Keys.USE_DYNAMIC_COLOR] = enabled }
    }

    suspend fun setColorPreset(preset: ColorPreset) {
        context.poddeDataStore.edit { it[Keys.COLOR_PRESET] = preset.name }
    }

    suspend fun setNewReleasesWindowDays(days: Int) {
        context.poddeDataStore.edit { it[Keys.NEW_RELEASES_WINDOW_DAYS] = days }
    }

    suspend fun setAutoDownloadEnabled(enabled: Boolean) {
        context.poddeDataStore.edit { it[Keys.AUTO_DOWNLOAD_ENABLED] = enabled }
    }

    suspend fun setAutoDownloadWifiOnly(wifiOnly: Boolean) {
        context.poddeDataStore.edit { it[Keys.AUTO_DOWNLOAD_WIFI_ONLY] = wifiOnly }
    }

    suspend fun setAutoDownloadOnSubscribe(mode: AutoDownloadOnSubscribe) {
        context.poddeDataStore.edit { it[Keys.AUTO_DOWNLOAD_ON_SUBSCRIBE] = mode.name }
    }

    suspend fun setAutoDeleteMode(mode: AutoDeleteMode) {
        context.poddeDataStore.edit { it[Keys.AUTO_DELETE_MODE] = mode.name }
    }

    suspend fun setKeepLatestDownloadsPerShow(count: Int) {
        context.poddeDataStore.edit { it[Keys.KEEP_LATEST_DOWNLOADS] = count }
    }

    suspend fun setSkipIntervals(backSeconds: Int, forwardSeconds: Int) {
        context.poddeDataStore.edit {
            it[Keys.SKIP_BACK_SECONDS] = backSeconds
            it[Keys.SKIP_FORWARD_SECONDS] = forwardSeconds
        }
    }

    suspend fun setPlaybackSpeed(speed: Float) {
        context.poddeDataStore.edit { it[Keys.PLAYBACK_SPEED] = speed.coerceIn(0.5f, 3.0f) }
    }

    suspend fun setSyncEnabled(enabled: Boolean) {
        context.poddeDataStore.edit { it[Keys.SYNC_ENABLED] = enabled }
    }

    suspend fun setSyncServerConfig(serverUrl: String, apiKey: String) {
        val cleanedUrl = serverUrl.trim().trimEnd('/')
        val cleanedKey = apiKey.trim()
        val encryptedKey = if (cleanedKey.isEmpty()) "" else secretCipher.encrypt(cleanedKey)
        context.poddeDataStore.edit { prefs ->
            val previousUrl = prefs[Keys.SYNC_SERVER_URL] ?: ""
            prefs[Keys.SYNC_SERVER_URL] = cleanedUrl
            prefs[Keys.SYNC_API_KEY] = encryptedKey
            if (previousUrl != cleanedUrl) {
                prefs[Keys.LAST_SYNC_AT] = 0L
            }
        }
    }

    suspend fun setLastSyncAt(epochMs: Long) {
        context.poddeDataStore.edit { it[Keys.LAST_SYNC_AT] = epochMs }
    }

    suspend fun setQueueUpdatedAt(epochMs: Long) {
        context.poddeDataStore.edit { it[Keys.QUEUE_UPDATED_AT] = epochMs }
    }

    private inline fun <reified T : Enum<T>> enumOrDefault(name: String, default: T): T =
        runCatching { enumValueOf<T>(name) }.getOrDefault(default)
}
