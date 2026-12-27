package com.example

import android.app.Application
import com.example.core.model.AppSettings
import com.example.data.database.AppDatabase
import com.example.data.database.MediaRepository
import com.example.data.engine.AudioExtractor
import com.example.data.engine.StorageManager
import com.example.data.network.DownloadEngine
import com.example.data.provider.ProviderRegistry
import com.example.media.PlaybackBridge
import com.example.media.PlaybackController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Shared process-wide dependency container so MainActivity, ShareDownloadActivity,
 * and foreground services operate on a single DownloadEngine, Repository, and PlaybackController.
 */
class PulseAppContainer(application: Application) {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val database = AppDatabase.getInstance(application)
    val repository = MediaRepository(database)
    val providers = ProviderRegistry()
    val storageManager = StorageManager(application)
    val audioExtractor = AudioExtractor(application, repository)

    @Volatile
    var cachedSettings: AppSettings = AppSettings()
        private set

    val settings: StateFlow<AppSettings> = repository.settings
        .stateIn(appScope, SharingStarted.Eagerly, AppSettings())

    val downloadEngine = DownloadEngine(
        context = application,
        repository = repository,
        settingsProvider = { cachedSettings },
    )

    val playbackController = PlaybackController(
        context = application,
        repository = repository,
        settingsProvider = { cachedSettings },
    )

    init {
        appScope.launch {
            settings.collect { cachedSettings = it }
        }
        appScope.launch {
            repository.recoverInterruptedDownloads()
        }
        PlaybackBridge.onTogglePlayPause = { playbackController.togglePlayPause() }
        PlaybackBridge.onNext = { playbackController.playNext() }
        PlaybackBridge.onPrevious = { playbackController.playPrevious() }
    }
}

class PulseMediaApplication : Application() {
    lateinit var container: PulseAppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = PulseAppContainer(this)
    }
}
