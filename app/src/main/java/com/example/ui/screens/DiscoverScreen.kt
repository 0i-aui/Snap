package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.i18n.LocalAppStrings
import com.example.core.model.MediaItem
import com.example.core.model.MediaKind
import com.example.core.model.ProviderInfo
import com.example.core.model.UiState
import com.example.data.database.BrowsingHistoryEntity
import com.example.ui.components.ErrorStateCard
import com.example.ui.components.LoadingStateBox
import com.example.ui.components.QualityBadge
import com.example.ui.components.RemoteMediaCard
import com.example.ui.components.SectionHeader

private data class ExploreTopic(val labelEn: String, val labelAr: String, val query: String)

private val EXPLORE_TOPICS = listOf(
    ExploreTopic("NASA", "ناسا والفضاء", "NASA"),
    ExploreTopic("Blender Open Movies", "أفلام Blender المفتوحة", "Blender Open Movies"),
    ExploreTopic("Ambient Music", "موسيقى هادئة", "Ambient Music"),
    ExploreTopic("Classical Piano", "بيانو كلاسيكي", "Classical Piano"),
    ExploreTopic("Classic Animation", "رسوم متحركة كلاسيكية", "Classic Animation"),
    ExploreTopic("Nature Documentary", "وثائقيات الطبيعة", "Nature Documentary"),
    ExploreTopic("Electronic Beats", "إيقاعات إلكترونية", "Electronic Beats"),
    ExploreTopic("Science Talks", "محاضرات علمية", "Science Talks"),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DiscoverScreen(
    query: String,
    kindFilter: MediaKind?,
    searchResults: UiState<List<MediaItem>>,
    searchHistory: List<String>,
    browsingHistory: List<BrowsingHistoryEntity>,
    providers: List<ProviderInfo>,
    canGoBack: Boolean,
    canGoForward: Boolean,
    onQueryChange: (String) -> Unit,
    onSubmitQuery: (String) -> Unit,
    onKindFilterChange: (MediaKind?) -> Unit,
    onBackNav: () -> Unit,
    onForwardNav: () -> Unit,
    onReloadNav: () -> Unit,
    onDeleteSearch: (String) -> Unit,
    onClearSearchHistory: () -> Unit,
    onClearBrowsingHistory: () -> Unit,
    onItemClick: (MediaItem) -> Unit,
    onInspectUrl: (String) -> Unit,
) {
    val s = LocalAppStrings.current

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 110.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text(
                    text = s.discoverTitle,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(10.dp))

                // Browser-like URL / Search navigation bar
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBackNav, enabled = canGoBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = s.back)
                    }
                    IconButton(onClick = onForwardNav, enabled = canGoForward) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = "Forward")
                    }
                    IconButton(onClick = onReloadNav, enabled = canGoBack || query.isNotBlank()) {
                        Icon(Icons.Rounded.Refresh, contentDescription = s.retry)
                    }
                    OutlinedTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        placeholder = { Text(s.discoverUrlHint, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                        ),
                        trailingIcon = {
                            if (query.isNotBlank()) {
                                IconButton(onClick = { onQueryChange("") }) {
                                    Icon(Icons.Rounded.Close, contentDescription = s.clearAll, modifier = Modifier.size(18.dp))
                                }
                            } else {
                                IconButton(onClick = { onSubmitQuery(query) }) {
                                    Icon(Icons.Rounded.Search, contentDescription = s.discoverTitle)
                                }
                            }
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { onSubmitQuery(query) }),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("discover_search_input"),
                    )
                }

                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = kindFilter == null,
                        onClick = { onKindFilterChange(null) },
                        label = { Text(s.tabAll) },
                    )
                    FilterChip(
                        selected = kindFilter == MediaKind.VIDEO,
                        onClick = { onKindFilterChange(MediaKind.VIDEO) },
                        label = { Text(s.videos) },
                    )
                    FilterChip(
                        selected = kindFilter == MediaKind.AUDIO,
                        onClick = { onKindFilterChange(MediaKind.AUDIO) },
                        label = { Text(s.music) },
                    )
                    FilterChip(
                        selected = kindFilter == MediaKind.IMAGE,
                        onClick = { onKindFilterChange(MediaKind.IMAGE) },
                        label = { Text(s.images) },
                    )
                }
            }
        }

        // Search Results
        when (searchResults) {
            is UiState.Loading -> item { LoadingStateBox(s.loadingCatalog) }
            is UiState.Error -> item {
                ErrorStateCard(
                    message = searchResults.message,
                    onRetry = { onSubmitQuery(query) },
                )
            }
            is UiState.Success -> {
                if (searchResults.data.isNotEmpty()) {
                    item { SectionHeader(title = "${s.searchResults} (${searchResults.data.size})") }
                    items(searchResults.data, key = { it.id }) { item ->
                        RemoteMediaCard(
                            item = item,
                            onClick = { onItemClick(item) },
                            onDownload = { onItemClick(item) },
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                } else {
                    // Show discovery aids when no results displayed yet
                    if (query.isNotBlank()) {
                        item {
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp),
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surface,
                            ) {
                                Column(
                                    modifier = Modifier.padding(18.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text(s.noResults, style = MaterialTheme.typography.titleMedium)
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        s.noResultsHint,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }

                    // Explore Topics
                    item {
                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(s.suggestions, style = MaterialTheme.typography.titleMedium)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                EXPLORE_TOPICS.forEach { topic ->
                                    AssistChip(
                                        onClick = { onSubmitQuery(topic.query) },
                                        label = { Text(if (s.isArabic) topic.labelAr else topic.labelEn) },
                                        leadingIcon = {
                                            Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                                        },
                                    )
                                }
                            }
                        }
                    }

                    // Recent Searches
                    if (searchHistory.isNotEmpty()) {
                        item {
                            SectionHeader(
                                title = s.recentSearches,
                                actionLabel = s.clearAll,
                                onAction = onClearSearchHistory,
                            )
                        }
                        items(searchHistory.take(8), key = { it }) { q ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSubmitQuery(q) }
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    Icons.Rounded.History,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(12.dp))
                                Text(q, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                                IconButton(onClick = { onDeleteSearch(q) }) {
                                    Icon(Icons.Rounded.Close, contentDescription = s.delete, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }

                    // Supported Providers Card
                    item {
                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(s.supportedProviders, style = MaterialTheme.typography.titleLarge)
                            providers.forEach { p ->
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = MaterialTheme.colorScheme.surface,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(
                                            imageVector = if (p.supportsSearch) Icons.Rounded.Public else Icons.Rounded.VerifiedUser,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.secondary,
                                            modifier = Modifier.size(26.dp),
                                        )
                                        Spacer(Modifier.width(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(p.name, style = MaterialTheme.typography.titleSmall)
                                                Spacer(Modifier.width(8.dp))
                                                QualityBadge(
                                                    text = "ACTIVE",
                                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                                )
                                            }
                                            Spacer(Modifier.height(2.dp))
                                            Text(
                                                p.description,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            }

                            // Transparent policy note
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                            ) {
                                Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.Top) {
                                    Icon(
                                        Icons.Rounded.Info,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Column {
                                        Text(s.providerDisclosureTitle, style = MaterialTheme.typography.titleSmall)
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            s.providerDisclosureBody,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Browsing History
                    if (browsingHistory.isNotEmpty()) {
                        item {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(s.browsingHistory, style = MaterialTheme.typography.titleMedium)
                                TextButton(onClick = onClearBrowsingHistory) { Text(s.clearAll) }
                            }
                        }
                        items(browsingHistory.take(6), key = { it.url }) { h ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onInspectUrl(h.url) }
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Rounded.Public, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(h.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(h.url, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
