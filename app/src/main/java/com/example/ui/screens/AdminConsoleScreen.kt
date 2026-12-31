package com.example.ui.screens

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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.AuditLogRecord
import com.example.data.PendingSubmission
import com.example.data.PublishedApp
import com.example.data.UiState
import com.example.data.UserAccount
import com.example.ui.components.ErrorStateCard
import com.example.ui.components.GliderAppGlyph
import com.example.ui.components.LoadingStatePanel
import com.example.ui.components.MonospaceMetadataRow
import com.example.ui.components.StatusPill
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.PendingAmber
import com.example.ui.theme.PendingContainerDark
import com.example.util.Formatters

@Composable
fun AdminConsoleScreen(
    submissionsState: UiState<List<PendingSubmission>>,
    appsState: UiState<List<PublishedApp>>,
    usersState: UiState<List<UserAccount>>,
    activityState: UiState<List<AuditLogRecord>>,
    isBusy: Boolean,
    onApproveSubmission: (submissionId: String, note: String) -> Unit,
    onRejectSubmission: (submissionId: String, note: String) -> Unit,
    onToggleAppPublished: (PublishedApp) -> Unit,
    onToggleUserStatus: (UserAccount) -> Unit,
    onToggleUserUploadAccess: (UserAccount) -> Unit,
    modifier: Modifier = Modifier
) {
    var sectionIndex by remember { mutableIntStateOf(0) }
    val sections = listOf("Queue", "Catalog", "Users", "Records")

    var reviewTarget by remember { mutableStateOf<Pair<PendingSubmission, Boolean>?>(null) }
    var reviewNote by remember { mutableStateOf("") }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 860.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item(key = "header") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Admin Console",
                            style = MaterialTheme.typography.headlineLarge,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        StatusPill(
                            label = "ADMIN MODE",
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        sections.forEachIndexed { idx, label ->
                            SegmentedButton(
                                selected = sectionIndex == idx,
                                onClick = { sectionIndex = idx },
                                shape = SegmentedButtonDefaults.itemShape(index = idx, count = sections.size),
                                modifier = Modifier.testTag("admin_tab_${label.lowercase()}")
                            ) {
                                Text(label, maxLines = 1)
                            }
                        }
                    }
                    if (isBusy) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            }

            when (sectionIndex) {
                0 -> {
                    when (submissionsState) {
                        is UiState.Loading -> item("q_load") { LoadingStatePanel("Loading review queue…") }
                        is UiState.Error -> item("q_err") { ErrorStateCard("Queue access failed", submissionsState.message) }
                        is UiState.Success -> {
                            val list = submissionsState.data
                            if (list.isEmpty()) {
                                item("q_empty") {
                                    Text(
                                        "No submissions in queue.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(vertical = 24.dp)
                                    )
                                }
                            } else {
                                items(list, key = { it.id }) { sub ->
                                    AdminSubmissionCard(
                                        submission = sub,
                                        isBusy = isBusy,
                                        onApprove = {
                                            reviewNote = ""
                                            reviewTarget = sub to true
                                        },
                                        onReject = {
                                            reviewNote = ""
                                            reviewTarget = sub to false
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
                1 -> {
                    when (appsState) {
                        is UiState.Loading -> item("c_load") { LoadingStatePanel("Loading store catalog…") }
                        is UiState.Error -> item("c_err") { ErrorStateCard("Catalog query failed", appsState.message) }
                        is UiState.Success -> {
                            val list = appsState.data
                            if (list.isEmpty()) {
                                item("c_empty") {
                                    Text(
                                        "No catalog apps yet.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(vertical = 24.dp)
                                    )
                                }
                            } else {
                                items(list, key = { it.id }) { app ->
                                    AdminAppRow(
                                        app = app,
                                        isBusy = isBusy,
                                        onToggle = { onToggleAppPublished(app) }
                                    )
                                }
                            }
                        }
                    }
                }
                2 -> {
                    when (usersState) {
                        is UiState.Loading -> item("u_load") { LoadingStatePanel("Loading member accounts…") }
                        is UiState.Error -> item("u_err") { ErrorStateCard("Users query failed", usersState.message) }
                        is UiState.Success -> {
                            val list = usersState.data
                            if (list.isEmpty()) {
                                item("u_empty") {
                                    Text(
                                        "No member records yet.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(vertical = 24.dp)
                                    )
                                }
                            } else {
                                items(list, key = { it.uid.ifBlank { it.id } }) { user ->
                                    AdminUserRow(
                                        user = user,
                                        isBusy = isBusy,
                                        onToggleStatus = { onToggleUserStatus(user) },
                                        onToggleUploadAccess = { onToggleUserUploadAccess(user) }
                                    )
                                }
                            }
                        }
                    }
                }
                3 -> {
                    when (activityState) {
                        is UiState.Loading -> item("a_load") { LoadingStatePanel("Loading activity records…") }
                        is UiState.Error -> item("a_err") { ErrorStateCard("Records query failed", activityState.message) }
                        is UiState.Success -> {
                            val list = activityState.data
                            if (list.isEmpty()) {
                                item("a_empty") {
                                    Text(
                                        "No activity records recorded yet.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(vertical = 24.dp)
                                    )
                                }
                            } else {
                                items(list, key = { it.id }) { log ->
                                    AdminRecordRow(log = log)
                                }
                            }
                        }
                    }
                }
            }

            item(key = "bottom_pad") { Spacer(Modifier.height(16.dp)) }
        }
    }

    reviewTarget?.let { (sub, approve) ->
        AlertDialog(
            onDismissRequest = { reviewTarget = null },
            title = {
                Text(if (approve) "Approve & Publish APK" else "Reject Submission")
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "${sub.appName} v${sub.versionName} (${sub.packageName})",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    OutlinedTextField(
                        value = reviewNote,
                        onValueChange = { reviewNote = it.take(1000) },
                        label = { Text("Review note (optional)") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (approve) onApproveSubmission(sub.id, reviewNote)
                        else onRejectSubmission(sub.id, reviewNote)
                        reviewTarget = null
                    },
                    colors = if (approve) ButtonDefaults.buttonColors()
                    else ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text(if (approve) "Approve" else "Reject")
                }
            },
            dismissButton = {
                TextButton(onClick = { reviewTarget = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun AdminSubmissionCard(
    submission: PendingSubmission,
    isBusy: Boolean,
    onApprove: () -> Unit,
    onReject: () -> Unit
) {
    val (bg, fg) = when (submission.status) {
        "approved" -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
        "rejected" -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
        else -> PendingContainerDark to PendingAmber
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = MaterialTheme.shapes.large
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GliderAppGlyph(appName = submission.appName, packageName = submission.packageName, size = 46.dp)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(submission.appName, style = MaterialTheme.typography.titleMedium)
                    Text(
                        "${submission.submitterEmail} · v${submission.versionName}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                StatusPill(submission.status.uppercase(), bg, fg)
            }
            MonospaceMetadataRow(
                label = "SHA-256 · ${Formatters.fileSize(submission.fileSizeBytes)}",
                value = Formatters.shortSha256(submission.sha256)
            )
            Text(
                text = submission.releaseNotes,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (submission.status == "pending") {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onReject,
                        enabled = !isBusy,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("reject_${submission.id}")
                    ) {
                        Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Reject")
                    }
                    Button(
                        onClick = onApprove,
                        enabled = !isBusy,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("approve_${submission.id}")
                    ) {
                        Icon(Icons.Outlined.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Approve")
                    }
                }
            }
        }
    }
}

@Composable
private fun AdminAppRow(
    app: PublishedApp,
    isBusy: Boolean,
    onToggle: () -> Unit
) {
    val isLive = app.status == "published"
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
            GliderAppGlyph(
                appName = app.appName,
                packageName = app.packageName,
                iconUrl = app.iconUrl,
                size = 44.dp
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(app.appName, style = MaterialTheme.typography.titleMedium)
                Text(
                    "v${app.versionName} · ${app.downloadCount} downloads",
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            OutlinedButton(
                onClick = onToggle,
                enabled = !isBusy,
                modifier = Modifier
                    .height(48.dp)
                    .testTag("toggle_publish_${app.id}")
            ) {
                Text(if (isLive) "Unpublish" else "Publish")
            }
        }
    }
}

@Composable
private fun AdminUserRow(
    user: UserAccount,
    isBusy: Boolean,
    onToggleStatus: () -> Unit,
    onToggleUploadAccess: () -> Unit
) {
    val isActive = user.status == "active"
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        shape = MaterialTheme.shapes.medium
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column {
                Text(user.email, style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusPill(
                        label = user.role.uppercase(),
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    StatusPill(
                        label = user.status.uppercase(),
                        containerColor = if (isActive) MaterialTheme.colorScheme.tertiaryContainer
                        else MaterialTheme.colorScheme.errorContainer,
                        contentColor = if (isActive) MaterialTheme.colorScheme.onTertiaryContainer
                        else MaterialTheme.colorScheme.onErrorContainer
                    )
                    if (user.uploadAccess) {
                        StatusPill(
                            label = "UPLOADER",
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
            }
            if (user.role != "admin") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onToggleUploadAccess,
                        enabled = !isBusy && isActive,
                        colors = if (user.uploadAccess) {
                            ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        } else {
                            ButtonDefaults.buttonColors()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("toggle_upload_${user.uid}")
                    ) {
                        Text(if (user.uploadAccess) "Revoke Upload" else "Grant Upload", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = onToggleStatus,
                        enabled = !isBusy,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("toggle_user_${user.uid}")
                    ) {
                        Text(if (isActive) "Suspend" else "Restore")
                    }
                }
            }
        }
    }
}

@Composable
private fun AdminRecordRow(log: AuditLogRecord) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        shape = MaterialTheme.shapes.medium
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                StatusPill(
                    label = log.eventType.uppercase(),
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Text(
                    text = Formatters.dateTime(log.createdAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                text = log.summary,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "${log.actorEmail} · ${log.source} · ${log.targetType}:${log.targetId}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
