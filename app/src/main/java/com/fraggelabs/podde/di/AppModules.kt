package com.fraggelabs.podde.di

import android.content.Context
import androidx.room.Room
import com.fraggelabs.podde.core.database.PoddeDatabase
import com.fraggelabs.podde.core.database.dao.EpisodeDao
import com.fraggelabs.podde.core.database.dao.PodcastDao
import com.fraggelabs.podde.core.database.dao.QueueDao
import com.fraggelabs.podde.core.database.dao.SyncTombstoneDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import okhttp3.Cache
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Qualifier
import javax.inject.Singleton

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class SyncHttpClient

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun providePoddeDatabase(@ApplicationContext context: Context): PoddeDatabase =
        Room.databaseBuilder(
            context,
            PoddeDatabase::class.java,
            "podde.db"
        )
            .addMigrations(PoddeDatabase.MIGRATION_1_2)
            .build()

    @Provides
    fun providePodcastDao(database: PoddeDatabase): PodcastDao = database.podcastDao()

    @Provides
    fun provideEpisodeDao(database: PoddeDatabase): EpisodeDao = database.episodeDao()

    @Provides
    fun provideQueueDao(database: PoddeDatabase): QueueDao = database.queueDao()

    @Provides
    fun provideSyncTombstoneDao(database: PoddeDatabase): SyncTombstoneDao = database.syncTombstoneDao()
}

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    @Provides
    @Singleton
    fun provideJson(): Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    @Provides
    @Singleton
    fun provideOkHttpClient(@ApplicationContext context: Context): OkHttpClient {
        val cacheDir = File(context.cacheDir, "http_cache")
        return OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .cache(Cache(cacheDir, 25L * 1024L * 1024L))
            .addInterceptor { chain ->
                val request = chain.request().newBuilder()
                    .header("User-Agent", "Podde/0.3 (Android Podcast Player)")
                    .build()
                chain.proceed(request)
            }
            .build()
    }

    @Provides
    @Singleton
    fun provideKtorHttpClient(
        okHttpClient: OkHttpClient,
        json: Json
    ): HttpClient = HttpClient(OkHttp) {
        engine {
            preconfigured = okHttpClient
        }
        install(ContentNegotiation) {
            json(json, contentType = ContentType.Application.Json)
            // iTunes Search API returns text/javascript for JSON responses
            json(json, contentType = ContentType.Text.JavaScript)
        }
    }

    /**
     * Dedicated HttpClient for optional Self-Hosted Sync:
     * disables automatic HTTP/SSL redirects so Authorization: Bearer is never leaked
     * via HTTPS -> HTTP downgrade or unexpected cross-host redirects.
     */
    @Provides
    @Singleton
    @SyncHttpClient
    fun provideSyncKtorHttpClient(
        okHttpClient: OkHttpClient,
        json: Json
    ): HttpClient {
        val noRedirectOkHttp = okHttpClient.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .cache(null)
            .build()
        return HttpClient(OkHttp) {
            followRedirects = false
            engine {
                preconfigured = noRedirectOkHttp
            }
            install(ContentNegotiation) {
                json(json, contentType = ContentType.Application.Json)
            }
        }
    }
}
