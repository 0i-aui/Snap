package com.snap.downloader.ui

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.snap.downloader.data.TrendingFeed
import com.snap.downloader.data.TrendingVideo
import com.snap.downloader.download.DownloadItem
import com.snap.downloader.download.ProbeResult
import com.snap.downloader.download.QualityChoice
import com.snap.downloader.download.SnapDownloader
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

class AppViewModel(application: Application) : AndroidViewModel(application) {

    val items: StateFlow<List<DownloadItem>> = SnapDownloader.items
    val engineState = SnapDownloader.engineState

    private val prefs = application.getSharedPreferences("snap_settings", Context.MODE_PRIVATE)

    private val _language = MutableStateFlow(prefs.getString(KEY_LANGUAGE, "en") ?: "en")
    val language: StateFlow<String> = _language.asStateFlow()

    private val _themeMode = MutableStateFlow(prefs.getString(KEY_THEME, "dark") ?: "dark")
    val themeMode: StateFlow<String> = _themeMode.asStateFlow()

    private val _trending = MutableStateFlow<List<TrendingVideo>>(emptyList())
    val trending: StateFlow<List<TrendingVideo>> = _trending.asStateFlow()

    private val _trendingLoading = MutableStateFlow(false)
    val trendingLoading: StateFlow<Boolean> = _trendingLoading.asStateFlow()

    private var trendingLoaded = false

    private val _probe = MutableStateFlow<ProbeResult?>(null)
    val probe: StateFlow<ProbeResult?> = _probe.asStateFlow()

    private val _probing = MutableStateFlow(false)
    val probing: StateFlow<Boolean> = _probing.asStateFlow()

    fun setLanguage(code: String) {
        _language.value = code
        prefs.edit().putString(KEY_LANGUAGE, code).apply()
    }

    fun setThemeMode(mode: String) {
        _themeMode.value = mode
        prefs.edit().putString(KEY_THEME, mode).apply()
    }

    fun loadTrending(force: Boolean = false) {
        if (_trendingLoading.value) return
        if (trendingLoaded && !force) return
        _trendingLoading.value = true
        viewModelScope.launch {
            val loaded = TrendingFeed.load()
            _trending.value = loaded
            trendingLoaded = loaded.isNotEmpty()
            _trendingLoading.value = false
        }
    }

    fun probeUrl(url: String) {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return
        _probing.value = true
        viewModelScope.launch {
            val result = SnapDownloader.probe(trimmed)
            _probe.value = result
            _probing.value = false
        }
    }

    fun clearProbe() {
        _probe.value = null
    }

    fun startDownload(choice: QualityChoice) {
        val current = _probe.value ?: return
        SnapDownloader.enqueue(current.url, current.title, current.thumbnail, choice)
        _probe.value = null
    }

    fun libraryFiles(): List<File> {
        val dir = SnapDownloader.downloadDir(getApplication())
        return dir.listFiles()
            ?.filter { it.isFile && it.length() > 0 }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()
    }

    fun storagePath(): String = SnapDownloader.downloadDir(getApplication()).absolutePath

    fun ytDlpVersion(): String = SnapDownloader.ytDlpVersion(getApplication())

    fun coreLabel(): String = SnapDownloader.coreLabel()

    fun deleteFile(file: File): Boolean = runCatching { file.delete() }.getOrDefault(false)

    companion object {
        private const val KEY_LANGUAGE = "language"
        private const val KEY_THEME = "theme"
    }
}
