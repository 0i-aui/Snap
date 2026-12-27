package com.example

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.core.i18n.LocalAppStrings
import com.example.core.i18n.stringsFor
import com.example.core.model.MediaFormatOption
import com.example.core.model.MediaItem
import com.example.core.util.Formatters
import com.example.data.provider.PlatformDetector
import com.example.ui.components.QualityBadge
import com.example.ui.theme.PulseMediaTheme
import com.example.ui.theme.StatusSuccess
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class ShareMediaTab { VIDEO, AUDIO, IMAGE }

private sealed class ShareSheetState {
    data object Loading : ShareSheetState()
    data class ReadyLink(val item: MediaItem) : ShareSheetState()
    data class ReadyImageUri(val uri: Uri, val label: String) : ShareSheetState()
    data class Failed(val message: String, val rawUrl: String?) : ShareSheetState()
    data class Queued(val message: String) : ShareSheetState()
}

/**
 * Lightweight translucent floating bottom-sheet Activity triggered from Android's Share Sheet.
 * Appears directly over the calling app (e.g., TikTok, YouTube, browser) instead of launching
 * the full PulseMedia workspace, mirroring SnapTube's instant share-to-download experience.
 */
class ShareDownloadActivity : ComponentActivity() {

    private var currentIntentState by mutableStateOf<Intent?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        currentIntentState = intent

        val container = (application as PulseMediaApplication).container

        setContent {
            val settings by container.settings.collectAsStateWithLifecycle()
            val strings = stringsFor(settings.language)
            val scope = rememberCoroutineScope()

            var sheetState by remember { mutableStateOf<ShareSheetState>(ShareSheetState.Loading) }
            var retryTrigger by remember { mutableStateOf(0) }

            val activeIntent = currentIntentState
            LaunchedEffect(activeIntent, retryTrigger) {
                sheetState = ShareSheetState.Loading
                if (activeIntent?.action != Intent.ACTION_SEND) {
                    sheetState = ShareSheetState.Failed(strings.shareUnsupportedPayload, null)
                    return@LaunchedEffect
                }

                val mime = activeIntent.type.orEmpty()
                if (mime.startsWith("image/")) {
                    val streamUri = extractStreamUri(activeIntent)
                    if (streamUri != null) {
                        val subject = activeIntent.getStringExtra(Intent.EXTRA_SUBJECT)
                        sheetState = ShareSheetState.ReadyImageUri(
                            uri = streamUri,
                            label = subject?.ifBlank { null } ?: strings.shareImageReady,
                        )
                    } else {
                        sheetState = ShareSheetState.Failed(strings.shareUnsupportedPayload, null)
                    }
                    return@LaunchedEffect
                }

                val sharedText = activeIntent.getStringExtra(Intent.EXTRA_TEXT)
                    ?: activeIntent.getStringExtra(Intent.EXTRA_SUBJECT)
                val extractedUrl = Formatters.extractFirstUrl(sharedText)
                if (extractedUrl == null) {
                    sheetState = ShareSheetState.Failed(strings.shareNoUrlFound, null)
                    return@LaunchedEffect
                }
                if (!Formatters.isValidMediaUrl(extractedUrl)) {
                    sheetState = ShareSheetState.Failed(strings.shareInvalidUrl, extractedUrl)
                    return@LaunchedEffect
                }

                container.providers.resolveAnyUrl(extractedUrl)
                    .onSuccess { item ->
                        container.repository.recordBrowsing(
                            item.pageUrl,
                            item.title,
                            item.sourceName,
                            item.thumbnailUrl,
                        )
                        sheetState = ShareSheetState.ReadyLink(item)
                    }
                    .onFailure { e ->
                        sheetState = ShareSheetState.Failed(
                            e.message ?: strings.shareInvalidUrl,
                            extractedUrl,
                        )
                    }
            }

            PulseMediaTheme(
                themeMode = settings.themeMode,
                accentOption = settings.accentOption,
                useDynamicColor = settings.useDynamicColor,
                isArabic = settings.language.isRtl,
            ) {
                CompositionLocalProvider(LocalAppStrings provides strings) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.25f))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) { finish() },
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 560.dp)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) { /* Absorb taps inside sheet */ }
                                .testTag("share_floating_window"),
                            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            tonalElevation = 6.dp,
                            shadowElevation = 16.dp,
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .navigationBarsPadding()
                                    .padding(horizontal = 20.dp)
                                    .padding(top = 12.dp, bottom = 20.dp),
                            ) {
                                // Drag handle
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.CenterHorizontally)
                                        .width(40.dp)
                                        .height(4.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.outlineVariant),
                                )
                                Spacer(Modifier.height(10.dp))

                                // Header
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Box(
                                            modifier = Modifier
                                                .size(32.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(MaterialTheme.colorScheme.primaryContainer),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                Icons.Rounded.Download,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                        Spacer(Modifier.width(10.dp))
                                        Text(
                                            text = strings.shareWindowTitle,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                    IconButton(
                                        onClick = { finish() },
                                        modifier = Modifier.testTag("share_close_button"),
                                    ) {
                                        Icon(Icons.Rounded.Close, contentDescription = strings.close)
                                    }
                                }

                                Spacer(Modifier.height(10.dp))

                                AnimatedContent(targetState = sheetState, label = "share_state") { st ->
                                    when (st) {
                                        is ShareSheetState.Loading -> ShareLoadingContent()
                                        is ShareSheetState.Failed -> ShareErrorContent(
                                            message = st.message,
                                            rawUrl = st.rawUrl,
                                            onRetry = { retryTrigger++ },
                                            onOpenBrowser = { url -> openExternalUrl(url) },
                                            onOpenFullApp = { openMainApp(st.rawUrl) },
                                        )
                                        is ShareSheetState.Queued -> ShareQueuedContent(st.message)
                                        is ShareSheetState.ReadyImageUri -> ShareImageUriContent(
                                            uri = st.uri,
                                            label = st.label,
                                            onSaveImage = {
                                                scope.launch {
                                                    container.downloadEngine.saveSharedImageUri(st.uri, st.label)
                                                        .onSuccess {
                                                            sheetState = ShareSheetState.Queued(strings.shareImageSaved)
                                                            delay(950L)
                                                            finish()
                                                        }
                                                        .onFailure { e ->
                                                            sheetState = ShareSheetState.Failed(
                                                                e.message ?: strings.shareUnsupportedPayload,
                                                                null,
                                                            )
                                                        }
                                                }
                                            },
                                            onOpenFullApp = { openMainApp(null) },
                                        )
                                        is ShareSheetState.ReadyLink -> ShareReadyLinkContent(
                                            item = st.item,
                                            onDownload = { chosen ->
                                                scope.launch {
                                                    container.downloadEngine.enqueue(st.item, chosen)
                                                        .onSuccess {
                                                            sheetState = ShareSheetState.Queued(strings.shareDownloadStarted)
                                                            delay(950L)
                                                            finish()
                                                        }
                                                        .onFailure { e ->
                                                            sheetState = ShareSheetState.Failed(
                                                                e.message ?: strings.shareInvalidUrl,
                                                                st.item.pageUrl,
                                                            )
                                                        }
                                                }
                                            },
                                            onOpenBrowser = { openExternalUrl(st.item.pageUrl) },
                                            onOpenFullApp = { openMainApp(st.item.pageUrl) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        currentIntentState = intent
    }

    private fun extractStreamUri(intent: Intent): Uri? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
    }

    private fun openExternalUrl(url: String) {
        if (!Formatters.isValidMediaUrl(url)) return
        runCatching {
            val viewIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            startActivity(viewIntent)
        }
        finish()
    }

    private fun openMainApp(url: String?) {
        val mainIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            if (url != null && Formatters.isValidMediaUrl(url)) {
                putExtra(MainActivity.EXTRA_INSPECT_URL, url)
            }
        }
        startActivity(mainIntent)
        finish()
    }
}

@Composable
private fun ShareLoadingContent() {
    val s = LocalAppStrings.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(
            color = MaterialTheme.colorScheme.primary,
            strokeWidth = 3.dp,
            modifier = Modifier.size(36.dp),
        )
        Spacer(Modifier.height(14.dp))
        Text(
            text = s.shareInspecting,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun ShareQueuedContent(message: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(StatusSuccess.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.CheckCircle,
                contentDescription = null,
                tint = StatusSuccess,
                modifier = Modifier.size(32.dp),
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun ShareErrorContent(
    message: String,
    rawUrl: String?,
    onRetry: () -> Unit,
    onOpenBrowser: (String) -> Unit,
    onOpenFullApp: () -> Unit,
) {
    val s = LocalAppStrings.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            Icons.Rounded.ErrorOutline,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.size(36.dp),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedButton(
                onClick = onRetry,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(s.retry)
            }
            if (rawUrl != null) {
                Button(
                    onClick = { onOpenBrowser(rawUrl) },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(s.open)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        TextButton(onClick = onOpenFullApp) {
            Text(s.shareOpenFullApp)
        }
    }
}

@Composable
private fun ShareImageUriContent(
    uri: Uri,
    label: String,
    onSaveImage: () -> Unit,
    onOpenFullApp: () -> Unit,
) {
    val s = LocalAppStrings.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AsyncImage(
                    model = uri,
                    contentDescription = label,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(72.dp)
                        .clip(RoundedCornerShape(14.dp)),
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    QualityBadge(
                        text = s.imageLabel,
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = label,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Button(
            onClick = onSaveImage,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .testTag("share_save_image_button"),
        ) {
            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(s.shareSaveImage, style = MaterialTheme.typography.labelLarge)
        }
        TextButton(
            onClick = onOpenFullApp,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        ) {
            Text(s.shareOpenFullApp)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShareReadyLinkContent(
    item: MediaItem,
    onDownload: (MediaFormatOption) -> Unit,
    onOpenBrowser: () -> Unit,
    onOpenFullApp: () -> Unit,
) {
    val s = LocalAppStrings.current
    val videoFormats = remember(item.formats) { item.formats.filter { !it.isAudioOnly && !it.isImage } }
    val audioFormats = remember(item.formats) { item.formats.filter { it.isAudioOnly } }
    val imageFormats = remember(item.formats) { item.formats.filter { it.isImage } }

    val availableTabs = remember(videoFormats, audioFormats, imageFormats) {
        buildList {
            if (videoFormats.isNotEmpty()) add(ShareMediaTab.VIDEO)
            if (audioFormats.isNotEmpty()) add(ShareMediaTab.AUDIO)
            if (imageFormats.isNotEmpty()) add(ShareMediaTab.IMAGE)
        }
    }

    var activeTab by remember(availableTabs) {
        mutableStateOf(availableTabs.firstOrNull() ?: ShareMediaTab.VIDEO)
    }
    val visibleFormats = when (activeTab) {
        ShareMediaTab.VIDEO -> videoFormats
        ShareMediaTab.AUDIO -> audioFormats
        ShareMediaTab.IMAGE -> imageFormats
    }
    var selectedFormatId by remember(visibleFormats) {
        mutableStateOf(visibleFormats.firstOrNull()?.id)
    }
    val platformName = item.platformBadge ?: PlatformDetector.detect(item.pageUrl).displayName

    Column(modifier = Modifier.fillMaxWidth()) {
        // Preview Header Card
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AsyncImage(
                    model = item.thumbnailUrl ?: R.drawable.img_music_vinyl,
                    contentDescription = item.title,
                    error = painterResource(R.drawable.img_music_vinyl),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(width = 84.dp, height = 64.dp)
                        .clip(RoundedCornerShape(12.dp)),
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        QualityBadge(
                            text = platformName,
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                        if (item.durationSec != null && item.durationSec > 0L) {
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = Formatters.formatDurationSec(item.durationSec),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = item.creator.ifBlank { item.sourceName },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // Transparent notice when platform does not provide direct unprotected streams
        item.noticeMessage?.let { note ->
            Spacer(Modifier.height(10.dp))
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Icon(
                        Icons.Rounded.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = note,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (availableTabs.size > 1) {
            Spacer(Modifier.height(14.dp))
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                availableTabs.forEachIndexed { idx, tab ->
                    val label = when (tab) {
                        ShareMediaTab.VIDEO -> s.videos
                        ShareMediaTab.AUDIO -> s.audioLabel
                        ShareMediaTab.IMAGE -> s.imageLabel
                    }
                    val icon = when (tab) {
                        ShareMediaTab.VIDEO -> Icons.Rounded.Movie
                        ShareMediaTab.AUDIO -> Icons.Rounded.Audiotrack
                        ShareMediaTab.IMAGE -> Icons.Rounded.Image
                    }
                    SegmentedButton(
                        selected = activeTab == tab,
                        onClick = { activeTab = tab },
                        shape = SegmentedButtonDefaults.itemShape(index = idx, count = availableTabs.size),
                        icon = { Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text(label, maxLines = 1) },
                    )
                }
            }
        }

        if (visibleFormats.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 220.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(visibleFormats, key = { it.id }) { fmt ->
                    val selected = fmt.id == selectedFormatId
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { selectedFormatId = fmt.id },
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainer
                        },
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                        ),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = when {
                                    fmt.isImage -> Icons.Rounded.Image
                                    fmt.isAudioOnly -> Icons.Rounded.Audiotrack
                                    else -> Icons.Rounded.Movie
                                },
                                contentDescription = null,
                                tint = if (fmt.isAudioOnly) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(22.dp),
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = fmt.labelOverride ?: listOfNotNull(fmt.format, fmt.resolution).joinToString(" • "),
                                        style = MaterialTheme.typography.titleSmall,
                                    )
                                    if (fmt.supportsRange) {
                                        Spacer(Modifier.width(6.dp))
                                        QualityBadge(
                                            text = s.rangeSupported,
                                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                        )
                                    }
                                }
                                val sub = buildList {
                                    add(fmt.format)
                                    fmt.fileSizeBytes?.let { add(Formatters.formatBytes(it)) }
                                    if (fmt.isAudioOnly) add(s.audioOnly)
                                    else if (fmt.isImage) add(s.imageLabel)
                                    else if (fmt.hasAudio) add(s.audioIncluded)
                                }.distinct().joinToString(" • ")
                                Text(
                                    text = sub,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            RadioButton(selected = selected, onClick = { selectedFormatId = fmt.id })
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            val chosen = visibleFormats.firstOrNull { it.id == selectedFormatId } ?: visibleFormats.first()
            Button(
                onClick = { onDownload(chosen) },
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("share_confirm_download"),
            ) {
                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                val suffix = listOfNotNull(chosen.format, chosen.resolution).joinToString(" ")
                Text("${s.startDownload} ($suffix)", style = MaterialTheme.typography.labelLarge)
            }
        } else {
            Spacer(Modifier.height(14.dp))
            Button(
                onClick = onOpenBrowser,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
            ) {
                Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(s.openInBrowser, style = MaterialTheme.typography.labelLarge)
            }
        }

        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Rounded.VerifiedUser,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = item.license.ifBlank { "Open Media" },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = onOpenFullApp) {
                Icon(Icons.Rounded.Public, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(s.shareOpenFullApp)
            }
        }
    }
}
