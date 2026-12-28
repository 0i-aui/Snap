package com.snap.downloader

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.webkit.MimeTypeMap
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import com.snap.downloader.data.TrendingVideo
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.snap.downloader.download.EngineState
import com.snap.downloader.i18n.Strings
import com.snap.downloader.ui.AppViewModel
import com.snap.downloader.ui.screens.BrowserScreen
import com.snap.downloader.ui.screens.DownloadsScreen
import com.snap.downloader.ui.screens.HomeScreen
import com.snap.downloader.ui.screens.LibraryScreen
import com.snap.downloader.ui.screens.PlayerScreen
import com.snap.downloader.ui.screens.QualitySheet
import com.snap.downloader.ui.screens.SettingsScreen
import com.snap.downloader.ui.theme.SnapTheme
import java.io.File

class MainActivity : ComponentActivity() {

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        askForNotificationPermission()
        val sharedUrl = intent?.getStringExtra(EXTRA_SHARED_URL)
        setContent {
            val vm: AppViewModel = viewModel()
            val language by vm.language.collectAsStateWithLifecycle()
            val themeMode by vm.themeMode.collectAsStateWithLifecycle()
            val dark = when (themeMode) {
                "light" -> false
                "dark" -> true
                else -> isSystemInDarkTheme()
            }
            val strings = remember(language) { Strings(language) }
            val direction = if (strings.isArabic) LayoutDirection.Rtl else LayoutDirection.Ltr
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                SnapTheme(darkTheme = dark) {
                    SnapRoot(vm = vm, strings = strings, sharedUrl = sharedUrl)
                }
            }
        }
    }

    private fun askForNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    companion object {
        const val EXTRA_SHARED_URL = "com.snap.downloader.extra.SHARED_URL"
    }
}

private enum class Tab { HOME, DOWNLOADS, LIBRARY, SETTINGS }

private sealed interface Route {
    data object Tabs : Route
    data object Browser : Route
    data class Player(val file: File) : Route
}

@Composable
private fun SnapRoot(
    vm: AppViewModel,
    strings: Strings,
    sharedUrl: String?
) {
    val context = LocalContext.current
    val items by vm.items.collectAsStateWithLifecycle()
    val engineState by vm.engineState.collectAsStateWithLifecycle()
    val probe by vm.probe.collectAsStateWithLifecycle()
    val probing by vm.probing.collectAsStateWithLifecycle()
    val language by vm.language.collectAsStateWithLifecycle()
    val themeMode by vm.themeMode.collectAsStateWithLifecycle()

    val trending by vm.trending.collectAsStateWithLifecycle()
    val trendingLoading by vm.trendingLoading.collectAsStateWithLifecycle()

    var route by remember { mutableStateOf<Route>(Route.Tabs) }
    var browserUrl by remember { mutableStateOf("https://m.youtube.com") }
    var tab by remember { mutableStateOf(Tab.HOME) }
    var link by rememberSaveable { mutableStateOf("") }
    var libraryFiles by remember { mutableStateOf(vm.libraryFiles()) }
    var pendingDelete by remember { mutableStateOf<File?>(null) }

    LaunchedEffect(sharedUrl) {
        if (!sharedUrl.isNullOrBlank()) {
            link = sharedUrl
            tab = Tab.HOME
            vm.probeUrl(sharedUrl)
        }
    }

    LaunchedEffect(Unit) {
        vm.loadTrending()
    }

    LaunchedEffect(tab, items) {
        if (tab == Tab.LIBRARY) libraryFiles = vm.libraryFiles()
    }

    if (route is Route.Browser) {
        BrowserScreen(
            strings = strings,
            startUrl = browserUrl,
            onClose = { route = Route.Tabs },
            onDownload = { url -> vm.probeUrl(url) }
        )
    } else if (route is Route.Player) {
        PlayerScreen(
            strings = strings,
            file = (route as Route.Player).file,
            onClose = { route = Route.Tabs }
        )
    } else Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == Tab.HOME,
                    onClick = { tab = Tab.HOME },
                    icon = { Icon(Icons.Filled.Home, contentDescription = strings.home) },
                    label = { Text(strings.home) }
                )
                NavigationBarItem(
                    selected = tab == Tab.DOWNLOADS,
                    onClick = { tab = Tab.DOWNLOADS },
                    icon = {
                        Icon(Icons.Filled.KeyboardArrowDown, contentDescription = strings.downloads)
                    },
                    label = { Text(strings.downloads) }
                )
                NavigationBarItem(
                    selected = tab == Tab.LIBRARY,
                    onClick = { tab = Tab.LIBRARY },
                    icon = { Icon(Icons.Filled.List, contentDescription = strings.library) },
                    label = { Text(strings.library) }
                )
                NavigationBarItem(
                    selected = tab == Tab.SETTINGS,
                    onClick = { tab = Tab.SETTINGS },
                    icon = { Icon(Icons.Filled.Settings, contentDescription = strings.settings) },
                    label = { Text(strings.settings) }
                )
            }
        }
    ) { padding ->
        val contentModifier = Modifier.padding(padding)
        when (tab) {
            Tab.HOME -> HomeScreen(
                strings = strings,
                engineState = engineState,
                link = link,
                onLinkChange = { link = it },
                onFetch = { vm.probeUrl(link) },
                onClear = { link = "" },
                probing = probing,
                onBrowse = {
                    browserUrl = "https://m.youtube.com"
                    route = Route.Browser
                },
                recent = items.takeLast(6).reversed(),
                onOpenSite = { url ->
                    browserUrl = url
                    route = Route.Browser
                },
                onOpenDownloads = { tab = Tab.DOWNLOADS },
                trending = trending,
                trendingLoading = trendingLoading,
                onTrendingTap = { video: TrendingVideo -> vm.probeUrl(video.url) },
                onRetryTrending = { vm.loadTrending(force = true) }
            )

            Tab.DOWNLOADS -> DownloadsScreen(
                strings = strings,
                items = items.reversed(),
                onPause = { vm.let { _ -> com.snap.downloader.download.SnapDownloader.pause(it) } },
                onResume = { com.snap.downloader.download.SnapDownloader.resume(it) },
                onCancel = { com.snap.downloader.download.SnapDownloader.cancel(it) },
                onRemove = { com.snap.downloader.download.SnapDownloader.remove(it) }
            )

            Tab.LIBRARY -> LibraryScreen(
                strings = strings,
                files = libraryFiles,
                onOpen = { file -> route = Route.Player(file) },
                onShare = { file -> shareFile(context, file) },
                onDelete = { file -> pendingDelete = file },
                onRefresh = { libraryFiles = vm.libraryFiles() }
            )

            Tab.SETTINGS -> SettingsScreen(
                strings = strings,
                language = language,
                onLanguage = { vm.setLanguage(it) },
                themeMode = themeMode,
                onThemeMode = { vm.setThemeMode(it) },
                storagePath = vm.storagePath(),
                ytDlpVersion = vm.ytDlpVersion(),
                coreLabel = vm.coreLabel(),
                abis = "arm64-v8a · armeabi-v7a"
            )
        }
    }

    if (probe != null) {
        QualitySheet(
            strings = strings,
            probe = probe!!,
            onDismiss = { vm.clearProbe() },
            onPick = { choice -> vm.startDownload(choice) }
        )
    }

    pendingDelete?.let { file ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(strings.deleteConfirm) },
            text = { Text(file.name) },
            confirmButton = {
                TextButton(onClick = {
                    vm.deleteFile(file)
                    libraryFiles = vm.libraryFiles()
                    pendingDelete = null
                }) { Text(strings.yes) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text(strings.no) }
            }
        )
    }
}

private fun openFile(context: android.content.Context, file: File) {
    val uri = fileUri(context, file)
    val mime = mimeOf(file) ?: "video/*"
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, mime)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching { context.startActivity(intent) }
}

private fun shareFile(context: android.content.Context, file: File) {
    val uri = fileUri(context, file)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = mimeOf(file) ?: "video/*"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching { context.startActivity(Intent.createChooser(intent, file.name)) }
}

private fun fileUri(context: android.content.Context, file: File): Uri =
    FileProvider.getUriForFile(context, context.packageName + ".files", file)

private fun mimeOf(file: File): String? {
    val extension = file.extension.lowercase()
    return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
}
