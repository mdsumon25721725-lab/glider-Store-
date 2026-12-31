package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.data.ApkInspector
import com.example.data.AppConfig
import com.example.data.ParsedApkInfo
import com.example.data.PendingSubmission
import com.example.data.UiState
import com.example.data.UploadProgressState
import com.example.ui.components.ErrorStateCard
import com.example.ui.components.LoadingStatePanel
import com.example.ui.components.MonospaceMetadataRow
import com.example.ui.components.StatusPill
import com.example.ui.components.WhatsAppUploadAccessCard
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.PendingAmber
import com.example.ui.theme.PendingContainerDark
import com.example.util.Formatters
import kotlinx.coroutines.launch

@Composable
fun SubmitScreen(
    canUploadApk: Boolean,
    isVerifiedAdmin: Boolean,
    submissionsState: UiState<List<PendingSubmission>>,
    uploadState: UploadProgressState,
    defaultDeveloperName: String,
    onSubmitApk: (
        uri: Uri,
        parsed: ParsedApkInfo,
        appName: String,
        category: String,
        developerName: String,
        description: String,
        releaseNotes: String
    ) -> Unit,
    onPublishDirectAdmin: (
        apkUri: Uri,
        iconUri: Uri?,
        parsed: ParsedApkInfo,
        appName: String,
        category: String,
        developerName: String,
        description: String,
        releaseNotes: String
    ) -> Unit,
    onClearUploadStatus: () -> Unit,
    onWithdrawSubmission: (PendingSubmission) -> Unit,
    onNotify: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    if (!canUploadApk && !isVerifiedAdmin) {
        Box(
            modifier = modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 720.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                item(key = "locked_header") {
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
                                .padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Lock,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(32.dp)
                            )
                            Text(
                                text = "Upload Access Required",
                                style = MaterialTheme.typography.headlineSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Everyone can browse, download, rate, and review apps on Glider Store. To upload your APK, contact the owner on WhatsApp below. After manual testing, your app will be published or upload access will be enabled on your @${AppConfig.ALLOWED_DOMAIN} account.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                item(key = "whatsapp_card") {
                    WhatsAppUploadAccessCard(onNotify = onNotify)
                }
            }
        }
        return
    }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var selectedUri by remember { mutableStateOf<Uri?>(null) }
    var selectedIconUri by remember { mutableStateOf<Uri?>(null) }
    var parsedApk by remember { mutableStateOf<ParsedApkInfo?>(null) }
    var inspectError by remember { mutableStateOf<String?>(null) }
    var isInspecting by remember { mutableStateOf(false) }
    var directPublish by remember(isVerifiedAdmin) { mutableStateOf(isVerifiedAdmin) }

    var appName by remember { mutableStateOf("") }
    var developerName by remember(defaultDeveloperName) { mutableStateOf(defaultDeveloperName) }
    var category by remember { mutableStateOf(AppConfig.SUBMISSION_CATEGORIES.first()) }
    var description by remember { mutableStateOf("") }
    var releaseNotes by remember { mutableStateOf("") }

    val apkPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        onClearUploadStatus()
        inspectError = null
        parsedApk = null
        selectedUri = uri
        isInspecting = true
        scope.launch {
            val result = ApkInspector.inspect(context, uri)
            isInspecting = false
            result.onSuccess { info ->
                parsedApk = info
                if (appName.isBlank()) appName = info.appName
            }.onFailure { err ->
                inspectError = err.localizedMessage ?: "Failed to inspect selected APK."
                selectedUri = null
            }
        }
    }

    val iconPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            selectedIconUri = uri
        }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item(key = "header") {
                Column {
                    Text(
                        text = if (isVerifiedAdmin && directPublish) "Publish App to Store" else "Submit an APK",
                        style = MaterialTheme.typography.headlineLarge,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = if (isVerifiedAdmin && directPublish) {
                            "Upload tested APK & optional app logo directly to the live Glider Store catalog."
                        } else {
                            "Uploads go directly to Firebase Storage and enter the review queue before appearing in the catalog."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            item(key = "upload_card") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    ),
                    shape = MaterialTheme.shapes.large
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (isVerifiedAdmin) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(MaterialTheme.shapes.medium)
                                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f))
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Publish Directly to Store",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "Admin mode: skip review queue after WhatsApp testing",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = directPublish,
                                    onCheckedChange = { directPublish = it },
                                    modifier = Modifier.testTag("direct_publish_switch")
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                apkPicker.launch(
                                    arrayOf(
                                        "application/vnd.android.package-archive",
                                        "application/octet-stream"
                                    )
                                )
                            },
                            enabled = !uploadState.isUploading && !isInspecting,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("pick_apk_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Android,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = when {
                                    isInspecting -> "Inspecting APK manifest…"
                                    parsedApk != null -> "Replace APK (${parsedApk!!.fileName})"
                                    else -> "Select .apk File"
                                }
                            )
                        }

                        if (isVerifiedAdmin && directPublish) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(56.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                        .border(
                                            1.dp,
                                            MaterialTheme.colorScheme.outlineVariant,
                                            RoundedCornerShape(14.dp)
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (selectedIconUri != null) {
                                        AsyncImage(
                                            model = selectedIconUri,
                                            contentDescription = "Selected app logo",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Outlined.Image,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                OutlinedButton(
                                    onClick = {
                                        iconPicker.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                        )
                                    },
                                    enabled = !uploadState.isUploading,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("pick_app_icon_button")
                                ) {
                                    Text(if (selectedIconUri != null) "Change App Logo" else "Add App Logo (Optional)")
                                }
                            }
                        }

                        AnimatedVisibility(visible = inspectError != null) {
                            inspectError?.let { msg ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(MaterialTheme.shapes.small)
                                        .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f))
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.Outlined.ErrorOutline,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = msg,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer
                                    )
                                }
                            }
                        }

                        parsedApk?.let { apk ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(MaterialTheme.shapes.medium)
                                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                    .border(
                                        width = 1.dp,
                                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
                                        shape = MaterialTheme.shapes.medium
                                    )
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                MonospaceMetadataRow(label = "Package", value = apk.packageName)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    MonospaceMetadataRow(
                                        label = "Version",
                                        value = "${apk.versionName} (${apk.versionCode})",
                                        modifier = Modifier.weight(1f)
                                    )
                                    MonospaceMetadataRow(
                                        label = "Size",
                                        value = Formatters.fileSize(apk.fileSizeBytes),
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                MonospaceMetadataRow(
                                    label = "SHA-256",
                                    value = Formatters.shortSha256(apk.sha256)
                                )
                            }
                        }

                        OutlinedTextField(
                            value = appName,
                            onValueChange = { appName = it.take(80) },
                            label = { Text("App Name") },
                            singleLine = true,
                            enabled = !uploadState.isUploading,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("submit_app_name_input")
                        )

                        OutlinedTextField(
                            value = developerName,
                            onValueChange = { developerName = it.take(80) },
                            label = { Text("Developer / Publisher Name") },
                            singleLine = true,
                            enabled = !uploadState.isUploading,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("submit_developer_input")
                        )

                        Text(
                            text = "Category",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(AppConfig.SUBMISSION_CATEGORIES, key = { it }) { cat ->
                                FilterChip(
                                    selected = cat == category,
                                    onClick = { category = cat },
                                    enabled = !uploadState.isUploading,
                                    label = { Text(cat) }
                                )
                            }
                        }

                        OutlinedTextField(
                            value = description,
                            onValueChange = { description = it.take(4000) },
                            label = { Text("Description (min 10 chars)") },
                            minLines = 3,
                            enabled = !uploadState.isUploading,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("submit_description_input")
                        )

                        OutlinedTextField(
                            value = releaseNotes,
                            onValueChange = { releaseNotes = it.take(2000) },
                            label = { Text("Release Notes") },
                            minLines = 2,
                            enabled = !uploadState.isUploading,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("submit_notes_input")
                        )

                        AnimatedVisibility(visible = uploadState.isUploading) {
                            val pct = if (uploadState.totalBytes > 0L) {
                                ((uploadState.bytesTransferred * 100L) / uploadState.totalBytes).toInt().coerceIn(0, 100)
                            } else 0
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                LinearProgressIndicator(
                                    progress = { uploadState.fraction },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "${uploadState.statusLabel} (${Formatters.fileSize(uploadState.bytesTransferred)} / ${Formatters.fileSize(uploadState.totalBytes)})",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = "$pct%",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontWeight = FontWeight.Bold
                                        ),
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }

                        AnimatedVisibility(visible = uploadState.error != null) {
                            uploadState.error?.let { err ->
                                Text(
                                    text = err,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }

                        AnimatedVisibility(visible = uploadState.submittedId != null) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(MaterialTheme.shapes.small)
                                    .background(MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.7f))
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.tertiary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "${uploadState.statusLabel} (${uploadState.submittedId}).",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer
                                )
                            }
                        }

                        val canSubmit = !uploadState.isUploading &&
                            selectedUri != null &&
                            parsedApk != null &&
                            appName.trim().length >= 2 &&
                            developerName.trim().length >= 2 &&
                            description.trim().length >= 10 &&
                            releaseNotes.trim().isNotEmpty()

                        Button(
                            onClick = {
                                val uri = selectedUri ?: return@Button
                                val parsed = parsedApk ?: return@Button
                                if (isVerifiedAdmin && directPublish) {
                                    onPublishDirectAdmin(
                                        uri,
                                        selectedIconUri,
                                        parsed,
                                        appName,
                                        category,
                                        developerName,
                                        description,
                                        releaseNotes
                                    )
                                } else {
                                    onSubmitApk(
                                        uri,
                                        parsed,
                                        appName,
                                        category,
                                        developerName,
                                        description,
                                        releaseNotes
                                    )
                                }
                            },
                            enabled = canSubmit,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("submit_apk_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.CloudUpload,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(if (isVerifiedAdmin && directPublish) "Publish Live Now" else "Upload for Review")
                        }
                    }
                }
            }

            item(key = "my_submissions_header") {
                Text(
                    text = "My Submissions",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }

            when (submissionsState) {
                is UiState.Loading -> {
                    item(key = "sub_loading") { LoadingStatePanel(label = "Loading your submissions…") }
                }
                is UiState.Error -> {
                    item(key = "sub_error") {
                        ErrorStateCard(
                            title = "Could not load submissions",
                            message = submissionsState.message
                        )
                    }
                }
                is UiState.Success -> {
                    if (submissionsState.data.isEmpty()) {
                        item(key = "sub_empty") {
                            Text(
                                text = "You haven't submitted any APKs yet.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 8.dp)
                            )
                        }
                    } else {
                        items(submissionsState.data, key = { it.id }) { sub ->
                            SubmissionStatusRow(
                                submission = sub,
                                onWithdraw = { onWithdrawSubmission(sub) }
                            )
                        }
                    }
                }
            }

            item(key = "bottom_pad") { Spacer(Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun SubmissionStatusRow(
    submission: PendingSubmission,
    onWithdraw: () -> Unit
) {
    val (bg, fg) = when (submission.status) {
        "approved" -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
        "rejected" -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
        else -> PendingContainerDark to PendingAmber
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        shape = MaterialTheme.shapes.medium
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = submission.appName,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    StatusPill(
                        label = submission.status.uppercase(),
                        containerColor = bg,
                        contentColor = fg
                    )
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "${submission.packageName} · v${submission.versionName}",
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                submission.reviewNote?.takeIf { it.isNotBlank() }?.let { note ->
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Review note: $note",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (submission.status == "pending") {
                IconButton(
                    onClick = onWithdraw,
                    modifier = Modifier.testTag("withdraw_${submission.id}")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = "Withdraw pending submission",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}
