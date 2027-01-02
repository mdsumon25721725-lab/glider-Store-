package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.AlternateEmail
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.InstallMobile
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.data.AppConfig
import com.example.data.AppReview
import com.example.data.DownloadProgressState
import com.example.data.GliderMailBridge
import com.example.data.PublishedApp
import com.example.data.ReviewSummary
import com.example.data.UiState
import com.example.data.isNewRelease
import com.example.data.isUpdatedRelease
import com.example.ui.components.ErrorStateCard
import com.example.ui.components.GliderAppGlyph
import com.example.ui.components.LoadingStatePanel
import com.example.ui.components.MonospaceMetadataRow
import com.example.ui.components.RatingsAndReviewsSection
import com.example.ui.components.StatusPill
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.util.Formatters
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CatalogScreen(
    appsState: UiState<List<PublishedApp>>,
    selectedCategory: String,
    searchQuery: String,
    currentUserUid: String?,
    downloadStates: Map<String, DownloadProgressState>,
    reviewSummaries: Map<String, ReviewSummary>,
    selectedAppReviews: UiState<List<AppReview>>,
    isSubmittingReview: Boolean,
    gliderLoginGlobalEnabled: Boolean,
    gliderMailId: String?,
    gliderMailAppId: String?,
    onOpenGliderConnect: () -> Unit,
    onCategorySelected: (String) -> Unit,
    onSearchChanged: (String) -> Unit,
    onDownloadAndInstall: (PublishedApp) -> Unit,
    onInstallDownloaded: (PublishedApp) -> Unit,
    onObserveReviews: (String) -> Unit,
    onStopObservingReviews: () -> Unit,
    onSubmitReview: (appId: String, rating: Int, comment: String) -> Unit,
    onNotify: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var selectedAppId by remember { mutableStateOf<String?>(null) }
    var lastSelectedSnapshot by remember { mutableStateOf<PublishedApp?>(null) }
    val filterChips = remember { listOf("All", "New") + AppConfig.UPLOAD_CATEGORIES }
    val selectedApp = remember(selectedAppId, appsState, lastSelectedSnapshot) {
        val id = selectedAppId ?: return@remember null
        (appsState as? UiState.Success)?.data?.firstOrNull { it.id == id }
            ?: lastSelectedSnapshot?.takeIf { it.id == id }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 840.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item(key = "hero_banner") {
                StoreHeroBanner()
            }

            item(key = "search_bar") {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = onSearchChanged,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("catalog_search_input"),
                    placeholder = { Text("Search apps, ZIP files, or creators") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = "Search",
                            modifier = Modifier.size(20.dp)
                        )
                    },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(
                                onClick = { onSearchChanged("") },
                                modifier = Modifier.testTag("catalog_search_clear")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Clear,
                                    contentDescription = "Clear search",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                    )
                )
            }

            item(key = "categories") {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(filterChips, key = { it }) { category ->
                        val selected = category == selectedCategory
                        FilterChip(
                            selected = selected,
                            onClick = { onCategorySelected(category) },
                            label = { Text(if (category == "New") "New (7d)" else category) },
                            modifier = Modifier.testTag("category_chip_${category.lowercase().replace(" ", "_")}"),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        )
                    }
                }
            }

            when (appsState) {
                is UiState.Loading -> {
                    item(key = "loading") {
                        LoadingStatePanel(label = "Loading real-time catalog…")
                    }
                }
                is UiState.Error -> {
                    item(key = "error") {
                        ErrorStateCard(
                            title = "Unable to load catalog",
                            message = appsState.message
                        )
                    }
                }
                is UiState.Success -> {
                    val apps = appsState.data
                    if (apps.isEmpty()) {
                        item(key = "empty") {
                            EmptyCatalogCard(
                                hasFilter = searchQuery.isNotBlank() || selectedCategory != "All"
                            )
                        }
                    } else {
                        item(key = "count_header") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Live Releases",
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = MaterialTheme.colorScheme.onBackground
                                )
                                StatusPill(
                                    label = "${apps.size} LIVE",
                                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                                )
                            }
                        }
                        itemsIndexed(apps, key = { _, app -> app.id }) { index, app ->
                            PublishedAppCard(
                                serialNumber = index + 1,
                                app = app,
                                downloadState = downloadStates[app.id],
                                ratingSummary = reviewSummaries[app.id],
                                onClick = {
                                    lastSelectedSnapshot = app
                                    selectedAppId = app.id
                                }
                            )
                        }
                    }
                }
            }

            item(key = "bottom_spacer") {
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    selectedApp?.let { app ->
        DisposableEffect(app.id) {
            onObserveReviews(app.id)
            onDispose { onStopObservingReviews() }
        }
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = {
                selectedAppId = null
                lastSelectedSnapshot = null
            },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            AppDetailSheetContent(
                app = app,
                downloadState = downloadStates[app.id],
                reviewsState = selectedAppReviews,
                currentUserUid = currentUserUid,
                isSubmittingReview = isSubmittingReview,
                gliderLoginGlobalEnabled = gliderLoginGlobalEnabled,
                gliderMailId = gliderMailId,
                gliderMailAppId = gliderMailAppId,
                onOpenGliderConnect = {
                    selectedAppId = null
                    lastSelectedSnapshot = null
                    onOpenGliderConnect()
                },
                onNotify = onNotify,
                onDownloadOrInstall = {
                    val dl = downloadStates[app.id]
                    if (dl?.isReadyToInstall == true) {
                        onInstallDownloaded(app)
                    } else {
                        onDownloadAndInstall(app)
                    }
                },
                onRedownload = { onDownloadAndInstall(app) },
                onSubmitReview = { rating, comment -> onSubmitReview(app.id, rating, comment) },
                onCopySha = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("SHA-256", app.sha256))
                    onNotify("SHA-256 checksum copied.")
                }
            )
        }
    }
}

@Composable
private fun StoreHeroBanner() {
    val previewPainter = if (LocalInspectionMode.current) {
        painterResource(R.drawable.img_store_hero_banner)
    } else {
        null
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 7.8f)
            .clip(MaterialTheme.shapes.large)
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
                shape = MaterialTheme.shapes.large
            )
    ) {
        AsyncImage(
            model = R.drawable.img_store_hero_banner,
            contentDescription = "Glider Store banner",
            placeholder = previewPainter,
            error = previewPainter,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(
                            Color(0xE6070F1C),
                            Color(0xB3070F1C),
                            Color(0x33070F1C)
                        )
                    )
                )
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(20.dp),
            verticalArrangement = Arrangement.Center
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Verified,
                    contentDescription = null,
                    tint = Color(0xFF38BDF8),
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "GLIDER STORE",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = Color(0xFF38BDF8),
                        fontWeight = FontWeight.Bold
                    )
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Open Real-Time App Store",
                style = MaterialTheme.typography.headlineMedium.copy(color = Color.White),
                maxLines = 2
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Upload any APK or ZIP, download with live progress, and share reviews instantly.",
                style = MaterialTheme.typography.bodySmall.copy(color = Color(0xFFCBD5E1)),
                modifier = Modifier.fillMaxWidth(0.76f)
            )
        }
    }
}

@Composable
private fun PublishedAppCard(
    serialNumber: Int,
    app: PublishedApp,
    downloadState: DownloadProgressState?,
    ratingSummary: ReviewSummary?,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .clickable(onClick = onClick)
            .testTag("app_card_${app.id}"),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        ),
        shape = MaterialTheme.shapes.large
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                GliderAppGlyph(
                    appName = app.appName,
                    packageName = app.packageName,
                    iconUrl = app.iconUrl,
                    size = 56.dp
                )
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "#$serialNumber",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = app.appName,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (app.isNewRelease()) {
                            StatusPill(
                                label = "NEW",
                                containerColor = Color(0xFF10B981).copy(alpha = 0.2f),
                                contentColor = Color(0xFF10B981)
                            )
                        } else if (app.isUpdatedRelease()) {
                            StatusPill(
                                label = "UPDATED",
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                    Text(
                        text = "${app.developerName} · ${app.category}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (ratingSummary != null && ratingSummary.totalCount > 0) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = String.format(Locale.US, "%.1f", ratingSummary.avgRating),
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Icon(
                                    imageVector = Icons.Rounded.Star,
                                    contentDescription = null,
                                    tint = Color(0xFFF59E0B),
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }
                        Text(
                            text = "v${app.versionName}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = Formatters.fileSize(app.fileSizeBytes),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "${app.downloadCount} dl",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Surface(
                    color = if (downloadState?.isReadyToInstall == true) {
                        MaterialTheme.colorScheme.tertiaryContainer
                    } else {
                        MaterialTheme.colorScheme.primaryContainer
                    },
                    contentColor = if (downloadState?.isReadyToInstall == true) {
                        MaterialTheme.colorScheme.onTertiaryContainer
                    } else {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    },
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (downloadState?.isDownloading == true) {
                            Text(
                                text = "${downloadState.percent}%",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontWeight = FontWeight.Bold
                                )
                            )
                        } else {
                            Icon(
                                imageVector = if (downloadState?.isReadyToInstall == true) {
                                    Icons.Outlined.InstallMobile
                                } else {
                                    Icons.Outlined.Download
                                },
                                contentDescription = "View install options",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            if (downloadState?.isDownloading == true) {
                LinearProgressIndicator(
                    progress = { downloadState.percent / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(4.dp))
                )
            }
        }
    }
}

@Composable
private fun EmptyCatalogCard(hasFilter: Boolean) {
    val previewPainter = if (LocalInspectionMode.current) {
        painterResource(R.drawable.img_empty_catalog)
    } else {
        null
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        shape = MaterialTheme.shapes.large
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            AsyncImage(
                model = R.drawable.img_empty_catalog,
                contentDescription = "No published apps yet",
                placeholder = previewPainter,
                error = previewPainter,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth(0.72f)
                    .aspectRatio(4f / 3f)
                    .clip(MaterialTheme.shapes.medium)
            )
            Spacer(Modifier.height(16.dp))
            Text(
                text = if (hasFilter) "No matching releases" else "No published apps yet",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = if (hasFilter) {
                    "Try adjusting your search term or category filter."
                } else {
                    "Uploaded APK and ZIP packages appear here live in real time. Open the Upload tab to share the first one."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun AppDetailSheetContent(
    app: PublishedApp,
    downloadState: DownloadProgressState?,
    reviewsState: UiState<List<AppReview>>,
    currentUserUid: String?,
    isSubmittingReview: Boolean,
    gliderLoginGlobalEnabled: Boolean,
    gliderMailId: String?,
    gliderMailAppId: String?,
    onOpenGliderConnect: () -> Unit,
    onNotify: (String) -> Unit,
    onDownloadOrInstall: () -> Unit,
    onRedownload: () -> Unit,
    onSubmitReview: (rating: Int, comment: String) -> Unit,
    onCopySha: () -> Unit
) {
    val isDownloading = downloadState?.isDownloading == true
    val isReady = downloadState?.isReadyToInstall == true
    val summary = remember(reviewsState) {
        ReviewSummary.fromReviews((reviewsState as? UiState.Success)?.data.orEmpty())
    }
    var viewerImages by remember { mutableStateOf<List<String>?>(null) }
    var viewerStartIndex by remember { mutableStateOf(0) }
    val context = LocalContext.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Play Store Header
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .clickable(enabled = !app.iconUrl.isNullOrBlank()) {
                        app.iconUrl?.let { url ->
                            viewerImages = listOf(url)
                            viewerStartIndex = 0
                        }
                    }
                    .testTag("app_detail_logo_clickable")
            ) {
                GliderAppGlyph(
                    appName = app.appName,
                    packageName = app.packageName,
                    iconUrl = app.iconUrl,
                    size = 68.dp
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = app.appName,
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = app.developerName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusPill(
                        label = app.category.uppercase(),
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    StatusPill(
                        label = app.fileType.uppercase(),
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                    if (app.isNewRelease()) {
                        StatusPill(
                            label = "NEW",
                            containerColor = Color(0xFF10B981).copy(alpha = 0.2f),
                            contentColor = Color(0xFF10B981)
                        )
                    } else if (app.isUpdatedRelease()) {
                        StatusPill(
                            label = "UPDATED",
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                    if (gliderLoginGlobalEnabled && app.gliderLoginEnabled) {
                        StatusPill(
                            label = "GLIDER LOGIN",
                            containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                            contentColor = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }

        // Play Store Stats Strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(vertical = 12.dp, horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (summary.totalCount > 0) String.format(Locale.US, "%.1f", summary.avgRating) else "—",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (summary.totalCount > 0) {
                        Spacer(Modifier.width(2.dp))
                        Icon(
                            imageVector = Icons.Rounded.Star,
                            contentDescription = null,
                            tint = Color(0xFFF59E0B),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                Text(
                    text = "${summary.totalCount} reviews",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = Formatters.fileSize(app.fileSizeBytes),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = if (app.fileType.equals("zip", ignoreCase = true)) "ZIP Size" else "APK Size",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "${app.downloadCount}",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Downloads",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Live Percentage Download & Install Controls
        if (isDownloading) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.medium)
                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Downloading APK…",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "${downloadState!!.percent}%",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.Bold
                        ),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                LinearProgressIndicator(
                    progress = { downloadState.percent / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                )
                Text(
                    text = "${Formatters.fileSize(downloadState.bytesRead)} / ${Formatters.fileSize(downloadState.totalBytes)}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onDownloadOrInstall,
                    colors = if (isReady) {
                        ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.tertiary,
                            contentColor = MaterialTheme.colorScheme.onTertiary
                        )
                    } else {
                        ButtonDefaults.buttonColors()
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .testTag("download_apk_button")
                ) {
                    Icon(
                        imageVector = if (isReady) Icons.Outlined.InstallMobile else Icons.Outlined.Download,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    val isZip = app.fileType.equals("zip", ignoreCase = true)
                    Text(
                        when {
                            isReady && isZip -> "Open ZIP"
                            isReady -> "Install Now"
                            isZip -> "Download ZIP"
                            else -> "Download & Install"
                        }
                    )
                }
                if (isReady) {
                    OutlinedButton(
                        onClick = onRedownload,
                        modifier = Modifier
                            .height(50.dp)
                            .testTag("redownload_apk_button")
                    ) {
                        Icon(Icons.Outlined.Download, contentDescription = "Re-download", modifier = Modifier.size(18.dp))
                    }
                }
            }
            downloadState?.error?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }

        if (gliderLoginGlobalEnabled && app.gliderLoginEnabled) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.medium)
                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f))
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.AlternateEmail,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (!gliderMailId.isNullOrBlank()) "Glider Mail Connected" else "Glider Login Ready",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (!gliderMailId.isNullOrBlank()) {
                            "Auto-login as $gliderMailId"
                        } else {
                            "Connect your @glider.top account in Profile to auto-login."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2
                    )
                }
                if (!gliderMailId.isNullOrBlank()) {
                    OutlinedButton(
                        onClick = {
                            GliderMailBridge.launchAppWithGliderLogin(
                                context = context,
                                packageName = app.packageName,
                                gliderMailId = gliderMailId,
                                gliderMailAppId = gliderMailAppId,
                                loginEnabled = true
                            ).onFailure { err ->
                                onNotify(err.localizedMessage ?: "Install this app first.")
                            }
                        },
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("open_with_glider_login_button")
                    ) {
                        Text("Open")
                    }
                } else {
                    OutlinedButton(
                        onClick = onOpenGliderConnect,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("connect_glider_from_detail_button")
                    ) {
                        Text("Connect")
                    }
                }
            }
        }

        if (app.screenshotUrls.isNotEmpty()) {
            Spacer(Modifier.height(2.dp))
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                itemsIndexed(app.screenshotUrls, key = { idx, url -> "${idx}_$url" }) { idx, url ->
                    val req = remember(url, context) {
                        ImageRequest.Builder(context)
                            .data(url)
                            .addHeader("User-Agent", "GliderStoreAndroid/1.0")
                            .crossfade(true)
                            .build()
                    }
                    Box(
                        modifier = Modifier
                            .width(156.dp)
                            .height(276.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerLow)
                            .border(
                                1.dp,
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                RoundedCornerShape(14.dp)
                            )
                            .clickable {
                                viewerImages = app.screenshotUrls
                                viewerStartIndex = idx
                            }
                            .testTag("app_screenshot_$idx")
                    ) {
                        AsyncImage(
                            model = req,
                            contentDescription = "App screenshot ${idx + 1}",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        Text(
            text = "About",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = app.description,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Text(
            text = "Release Notes",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = app.releaseNotes,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        // Real-Time Firestore Ratings & Reviews
        RatingsAndReviewsSection(
            appId = app.id,
            reviewsState = reviewsState,
            currentUserUid = currentUserUid,
            isSubmittingReview = isSubmittingReview,
            onSubmitReview = onSubmitReview
        )

        Text(
            text = "Package Details",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        MonospaceMetadataRow(label = "Package", value = app.packageName)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MonospaceMetadataRow(
                label = "Version",
                value = "${app.versionName} (${app.versionCode})",
                modifier = Modifier.weight(1f)
            )
            MonospaceMetadataRow(
                label = "Min SDK",
                value = "API ${app.minSdk}",
                modifier = Modifier.weight(1f)
            )
        }
        MonospaceMetadataRow(
            label = "SHA-256",
            value = app.sha256,
            onCopy = onCopySha
        )
        Text(
            text = "Published ${Formatters.shortDate(app.publishedAt)} · ${app.downloadCount} downloads",
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    viewerImages?.let { images ->
        FullscreenImageViewerDialog(
            images = images,
            initialPage = viewerStartIndex,
            title = if (images.size == 1 && images.first() == app.iconUrl) app.appName else "${app.appName} Screenshots",
            onDismiss = { viewerImages = null }
        )
    }
}

@Composable
private fun FullscreenImageViewerDialog(
    images: List<String>,
    initialPage: Int,
    title: String,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val safeStart = initialPage.coerceIn(0, (images.size - 1).coerceAtLeast(0))
    val pagerState = rememberPagerState(initialPage = safeStart, pageCount = { images.size })

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize()
            ) { page ->
                val url = images[page]
                val req = remember(url, context) {
                    ImageRequest.Builder(context)
                        .data(url)
                        .addHeader("User-Agent", "GliderStoreAndroid/1.0")
                        .crossfade(true)
                        .build()
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) {
                    AsyncImage(
                        model = req,
                        contentDescription = "$title image ${page + 1}",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(vertical = 56.dp, horizontal = 8.dp)
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopStart)
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("fullscreen_viewer_back")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Close preview",
                        tint = Color.White
                    )
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (images.size > 1) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.18f))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "${pagerState.currentPage + 1}/${images.size}",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White
                        )
                    }
                }
            }
        }
    }
}
