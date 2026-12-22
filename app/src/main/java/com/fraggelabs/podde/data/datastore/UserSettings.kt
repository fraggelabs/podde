package com.fraggelabs.podde.data.datastore

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK
}

enum class AppLanguage(val tag: String) {
    SYSTEM(""),
    ENGLISH("en"),
    SWEDISH("sv")
}

enum class ColorPreset(val label: String) {
    OCEAN("Ocean"),
    FOREST("Forest"),
    TERRACOTTA("Terracotta"),
    VIOLET("Violet"),
    MONOCHROME("Monochrome")
}

enum class AutoDownloadOnSubscribe {
    NONE,
    LATEST_ONE
}

enum class AutoDeleteMode {
    OFF,
    IMMEDIATE,
    AFTER_24_HOURS
}

data class UserSettings(
    val appLanguage: AppLanguage = AppLanguage.SYSTEM,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val useDynamicColor: Boolean = true,
    val colorPreset: ColorPreset = ColorPreset.OCEAN,
    val newReleasesWindowDays: Int = 14, // 7, 14, 30, or 0 = All time
    val autoDownloadEnabled: Boolean = true,
    val autoDownloadWifiOnly: Boolean = true,
    val autoDownloadOnSubscribe: AutoDownloadOnSubscribe = AutoDownloadOnSubscribe.LATEST_ONE,
    val autoDeleteMode: AutoDeleteMode = AutoDeleteMode.AFTER_24_HOURS,
    val keepLatestDownloadsPerShow: Int = 5, // 1, 3, 5, 10, or 0 = Unlimited
    val skipBackSeconds: Int = 15,
    val skipForwardSeconds: Int = 30,
    val playbackSpeed: Float = 1.0f,
    // Optional self-hosted Podde Server sync (100% opt-in, disabled by default)
    val syncEnabled: Boolean = false,
    val syncServerUrl: String = "",
    val syncApiKey: String = "",
    val lastSyncAt: Long = 0L,
    val queueUpdatedAt: Long = 0L
)
