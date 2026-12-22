package com.fraggelabs.podde

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fraggelabs.podde.core.designsystem.theme.PoddeTheme
import com.fraggelabs.podde.data.datastore.AppLanguage
import com.fraggelabs.podde.data.datastore.ThemeMode
import com.fraggelabs.podde.data.datastore.UserPreferencesDataStore
import com.fraggelabs.podde.data.datastore.UserSettings
import com.fraggelabs.podde.ui.navigation.PoddeAppHost
import dagger.hilt.android.AndroidEntryPoint
import java.util.Locale
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var preferencesDataStore: UserPreferencesDataStore

    private val requestNotificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* User decision handled gracefully by OS notification channels */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestNotificationsIfNeeded()

        setContent {
            val settings by preferencesDataStore.settings.collectAsStateWithLifecycle(
                initialValue = UserSettings()
            )
            val isDark = when (settings.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }

            // Live localized context so switching English / Svenska / System updates immediately
            val baseContext = LocalContext.current
            val baseConfig = LocalConfiguration.current
            val localizedContext = remember(baseContext, baseConfig, settings.appLanguage) {
                val targetLocale = when (settings.appLanguage) {
                    AppLanguage.SYSTEM -> Resources.getSystem().configuration.locales[0] ?: Locale.getDefault()
                    AppLanguage.ENGLISH -> Locale.ENGLISH
                    AppLanguage.SWEDISH -> Locale.forLanguageTag("sv")
                }
                Locale.setDefault(targetLocale)
                val updatedConfig = Configuration(baseConfig).apply {
                    setLocale(targetLocale)
                }
                val configContext = baseContext.createConfigurationContext(updatedConfig)
                // Wrap the Activity context so HiltViewModel / Window lookups still find MainActivity
                object : ContextWrapper(baseContext) {
                    override fun getResources(): Resources = configContext.resources
                }
            }

            // Keep status bar & navigation bar icon polarity synced with Podde's in-app theme mode
            DisposableEffect(isDark) {
                enableEdgeToEdge(
                    statusBarStyle = if (isDark) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    },
                    navigationBarStyle = if (isDark) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    }
                )
                onDispose {}
            }

            CompositionLocalProvider(
                LocalContext provides localizedContext,
                LocalConfiguration provides localizedContext.resources.configuration,
                LocalResources provides localizedContext.resources
            ) {
                PoddeTheme(
                    themeMode = settings.themeMode,
                    useDynamicColor = settings.useDynamicColor,
                    colorPreset = settings.colorPreset
                ) {
                    PoddeAppHost()
                }
            }
        }
    }

    private fun requestNotificationsIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                requestNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}
