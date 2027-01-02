package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.AlternateEmail
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.data.ApkInspector
import com.example.data.AppConfig
import com.example.data.GliderMailBridge
import com.example.data.ParsedPackageInfo
import com.example.data.PublishedApp
import com.example.data.UiState
import com.example.data.UserProfile
import com.example.ui.components.StatusPill
import com.example.util.BiometricHelper
import com.example.util.Formatters
import kotlinx.coroutines.launch

@Composable
fun ProfileScreen(
    userProfile: UserProfile,
    profileSaving: Boolean,
    myAppsState: UiState<List<PublishedApp>>,
    lockEnabled: Boolean,
    darkTheme: Boolean,
    gliderMailId: String?,
    gliderMailAppId: String?,
    gliderLoginEnabled: Boolean,
    backupStatus: String,
    recoveryCode: String,
    isUpdatingApp: Boolean,
    updateStatusLabel: String,
    onSaveProfile: (displayName: String, bio: String, newPhotoUri: Uri?) -> Unit,
    onToggleLock: (Boolean) -> Unit,
    onToggleDarkTheme: () -> Unit,
    onToggleGliderLogin: (Boolean) -> Unit,
    onConnectGliderMail: (mailId: String, appId: String?) -> Unit,
    onDisconnectGliderMail: () -> Unit,
    onSaveBackupNow: () -> Unit,
    onRestoreBackupUri: (Uri) -> Unit,
    onRestoreRecoveryCode: (String) -> Unit,
    onUpdateApp: (
        app: PublishedApp,
        name: String,
        version: String,
        category: String,
        description: String,
        releaseNotes: String,
        iconUri: Uri?,
        fileUri: Uri?,
        parsedInfo: ParsedPackageInfo?,
        keepScreenshotUrls: List<String>?,
        newScreenshotUris: List<Uri>,
        newGliderLoginEnabled: Boolean?
    ) -> Unit,
    onDeleteApp: (PublishedApp) -> Unit,
    onNotify: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activity = context as? FragmentActivity

    var editing by remember { mutableStateOf(false) }
    var draftName by remember(userProfile.displayName) { mutableStateOf(userProfile.displayName) }
    var draftBio by remember(userProfile.bio) { mutableStateOf(userProfile.bio) }
    var pendingPhotoUri by remember { mutableStateOf<Uri?>(null) }

    var editingApp by remember { mutableStateOf<PublishedApp?>(null) }
    var showRecoveryDialog by remember { mutableStateOf(false) }
    var pastedRecoveryCode by remember { mutableStateOf("") }
    var showGliderMailDialog by remember { mutableStateOf(false) }
    var draftGliderMail by remember(gliderMailId) { mutableStateOf(gliderMailId.orEmpty()) }
    var draftGliderAppId by remember(gliderMailAppId) { mutableStateOf(gliderMailAppId.orEmpty()) }

    val backupPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            onRestoreBackupUri(uri)
        }
    }

    val avatarPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            pendingPhotoUri = uri
            onSaveProfile(
                draftName.ifBlank { userProfile.displayName },
                draftBio,
                uri
            )
        }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item(key = "title") {
                Text(
                    text = "Profile",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }

            item(key = "profile_card") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = MaterialTheme.shapes.large
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(80.dp)
                                    .clickable {
                                        avatarPicker.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                        )
                                    }
                                    .testTag("change_avatar_button")
                            ) {
                                val displayModel: Any? = pendingPhotoUri ?: userProfile.photoUrl
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primaryContainer)
                                        .border(2.dp, MaterialTheme.colorScheme.primary, CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (displayModel != null) {
                                        val req = remember(displayModel, context) {
                                            ImageRequest.Builder(context)
                                                .data(displayModel)
                                                .addHeader("User-Agent", "GliderStoreAndroid/1.0")
                                                .crossfade(true)
                                                .build()
                                        }
                                        AsyncImage(
                                            model = req,
                                            contentDescription = "Profile photo",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        Text(
                                            text = userProfile.displayName.take(1).uppercase().ifBlank { "C" },
                                            style = MaterialTheme.typography.headlineLarge,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                    }
                                }
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primary)
                                        .border(2.dp, MaterialTheme.colorScheme.surface, CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (profileSaving) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(14.dp),
                                            strokeWidth = 2.dp,
                                            color = MaterialTheme.colorScheme.onPrimary
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Rounded.CameraAlt,
                                            contentDescription = "Change profile photo",
                                            tint = MaterialTheme.colorScheme.onPrimary,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                }
                            }

                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = userProfile.displayName.ifBlank { "Creator" },
                                    style = MaterialTheme.typography.titleLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "Public Creator Profile",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                if (userProfile.bio.isNotBlank()) {
                                    Text(
                                        text = userProfile.bio,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            IconButton(
                                onClick = { editing = !editing },
                                modifier = Modifier.testTag("edit_profile_toggle")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Edit,
                                    contentDescription = "Edit profile",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }

                        Text(
                            text = "Tap your photo anytime to change it from your gallery. No login required.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        if (editing) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            OutlinedTextField(
                                value = draftName,
                                onValueChange = { draftName = it },
                                label = { Text("Display Name") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("profile_name_input")
                            )
                            OutlinedTextField(
                                value = draftBio,
                                onValueChange = { draftBio = it },
                                label = { Text("Bio") },
                                minLines = 2,
                                maxLines = 4,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("profile_bio_input")
                            )
                            Button(
                                onClick = {
                                    if (draftName.isBlank()) {
                                        onNotify("Name cannot be empty.")
                                        return@Button
                                    }
                                    onSaveProfile(draftName, draftBio, pendingPhotoUri)
                                    pendingPhotoUri = null
                                    editing = false
                                },
                                enabled = !profileSaving,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("save_profile_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Save,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(if (profileSaving) "Saving…" else "Save Profile")
                            }
                        }
                    }
                }
            }

            item(key = "preferences") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = MaterialTheme.shapes.large
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Fingerprint,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "App Security Lock",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Fingerprint, Face Lock, or phone PIN on launch",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = lockEnabled,
                                onCheckedChange = { wantEnabled ->
                                    if (!wantEnabled) {
                                        onToggleLock(false)
                                    } else if (!BiometricHelper.canUseDeviceLock(context)) {
                                        onNotify("Set up Fingerprint, Face Lock, or a PIN in phone Settings first.")
                                    } else if (activity != null) {
                                        BiometricHelper.authenticate(
                                            activity = activity,
                                            title = "Confirm Security Lock",
                                            subtitle = "Verify to enable app lock",
                                            onSuccess = { onToggleLock(true) },
                                            onError = { msg -> onNotify(msg) }
                                        )
                                    }
                                },
                                modifier = Modifier.testTag("lock_toggle_switch")
                            )
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = if (darkTheme) Icons.Outlined.DarkMode else Icons.Outlined.LightMode,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (darkTheme) "Dark Theme" else "Light Theme",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Switch between dark and light look",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = darkTheme,
                                onCheckedChange = { onToggleDarkTheme() },
                                modifier = Modifier.testTag("theme_toggle_switch")
                            )
                        }
                    }
                }
            }

            item(key = "glider_mail_card") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = MaterialTheme.shapes.large
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AlternateEmail,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Glider Mail (@glider.top)",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = if (!gliderMailId.isNullOrBlank()) {
                                        "Connected: $gliderMailId"
                                    } else {
                                        "Not connected yet"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (!gliderMailId.isNullOrBlank()) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                            if (!gliderMailId.isNullOrBlank()) {
                                StatusPill(
                                    label = "LINKED",
                                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                                )
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Glider Login Option",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "When ON, compatible downloaded apps show the Glider Mail auto-login option. When OFF, it stays hidden.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = gliderLoginEnabled,
                                onCheckedChange = onToggleGliderLogin,
                                modifier = Modifier.testTag("glider_login_global_switch")
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = {
                                    draftGliderMail = gliderMailId.orEmpty()
                                    draftGliderAppId = gliderMailAppId.orEmpty()
                                    showGliderMailDialog = true
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("connect_glider_mail_button")
                            ) {
                                Text(
                                    if (gliderMailId.isNullOrBlank()) "Connect Account" else "Manage Account",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    GliderMailBridge.openGliderMailForConnect(context, userProfile.uid)
                                        .onFailure { err -> onNotify(err.localizedMessage ?: "Open Glider Mail to link.") }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("open_glider_mail_button")
                            ) {
                                Text("Open Mail App", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }

                        if (!gliderMailId.isNullOrBlank()) {
                            TextButton(
                                onClick = onDisconnectGliderMail,
                                modifier = Modifier.align(Alignment.End)
                            ) {
                                Text("Disconnect", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }

            item(key = "account_backup_card") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = MaterialTheme.shapes.large
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Folder,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Account Backup File",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = backupStatus,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Text(
                            text = "Your account ID, profile, and uploaded app list are saved automatically in My Files so you can restore everything even after deleting and reinstalling the app.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = onSaveBackupNow,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("save_backup_button")
                            ) {
                                Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Save Backup", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            OutlinedButton(
                                onClick = {
                                    backupPicker.launch(arrayOf("application/json", "text/plain", "*/*"))
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("restore_backup_button")
                            ) {
                                Icon(Icons.Outlined.Restore, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Restore File", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            TextButton(
                                onClick = {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    clipboard.setPrimaryClip(ClipData.newPlainText("Glider Recovery Code", recoveryCode))
                                    onNotify("Recovery code copied.")
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Copy Code", maxLines = 1)
                            }
                            TextButton(
                                onClick = {
                                    pastedRecoveryCode = ""
                                    showRecoveryDialog = true
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Enter Code", maxLines = 1)
                            }
                        }
                    }
                }
            }

            item(key = "my_uploads_header") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "My Uploads",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    if (isUpdatingApp) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.medium)
                                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = updateStatusLabel.ifBlank { "Updating app…" },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(RoundedCornerShape(4.dp))
                            )
                        }
                    }
                }
            }

            when (myAppsState) {
                is UiState.Success -> {
                    if (myAppsState.data.isEmpty()) {
                        item(key = "empty_uploads") {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                                shape = MaterialTheme.shapes.large
                            ) {
                                Text(
                                    text = "You haven't uploaded any apps from this device yet. Open the Upload tab to share an APK or ZIP.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(18.dp)
                                )
                            }
                        }
                    } else {
                        itemsIndexed(myAppsState.data, key = { _, app -> app.id }) { index, app ->
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                shape = MaterialTheme.shapes.large
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(32.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(MaterialTheme.colorScheme.primaryContainer),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "#${index + 1}",
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                            color = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = app.appName,
                                                style = MaterialTheme.typography.titleMedium,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            StatusPill(
                                                label = app.fileType.uppercase(),
                                                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                                contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                                            )
                                        }
                                        Text(
                                            text = "v${app.versionName} • ${app.category} • ${app.downloadCount} dl",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    IconButton(
                                        onClick = { editingApp = app },
                                        modifier = Modifier.testTag("edit_app_${app.id}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Edit,
                                            contentDescription = "Edit ${app.appName}",
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    IconButton(
                                        onClick = { onDeleteApp(app) },
                                        modifier = Modifier.testTag("delete_app_${app.id}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.DeleteOutline,
                                            contentDescription = "Delete ${app.appName}",
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                is UiState.Loading -> {
                    item(key = "uploads_loading") {
                        CircularProgressIndicator()
                    }
                }
                is UiState.Error -> {
                    item(key = "uploads_error") {
                        Text(
                            text = myAppsState.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }

            item { Spacer(Modifier.height(16.dp)) }
        }
    }

    editingApp?.let { target ->
        EditAppDialog(
            app = target,
            onDismiss = { editingApp = null },
            onNotify = onNotify,
            onSave = { name, version, category, description, releaseNotes, newIconUri, newFileUri, newParsedInfo, keptUrls, newShots, newGliderLogin ->
                onUpdateApp(target, name, version, category, description, releaseNotes, newIconUri, newFileUri, newParsedInfo, keptUrls, newShots, newGliderLogin)
                editingApp = null
            }
        )
    }

    if (showGliderMailDialog) {
        AlertDialog(
            onDismissRequest = { showGliderMailDialog = false },
            title = { Text("Connect Glider Mail") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Enter your @glider.top ID to auto-attach it when launching apps with Glider Login enabled.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = draftGliderMail,
                        onValueChange = { draftGliderMail = it },
                        label = { Text("Glider Mail ID") },
                        placeholder = { Text("yourname@glider.top") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("glider_mail_id_input")
                    )
                    OutlinedTextField(
                        value = draftGliderAppId,
                        onValueChange = { draftGliderAppId = it },
                        label = { Text("Developer App ID (Optional)") },
                        placeholder = { Text("From Glider Mail → Security") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("glider_mail_app_id_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onConnectGliderMail(draftGliderMail, draftGliderAppId.ifBlank { null })
                        showGliderMailDialog = false
                    },
                    enabled = draftGliderMail.isNotBlank()
                ) {
                    Text("Connect")
                }
            },
            dismissButton = {
                TextButton(onClick = { showGliderMailDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showRecoveryDialog) {
        AlertDialog(
            onDismissRequest = { showRecoveryDialog = false },
            title = { Text("Restore With Code") },
            text = {
                OutlinedTextField(
                    value = pastedRecoveryCode,
                    onValueChange = { pastedRecoveryCode = it },
                    label = { Text("Paste GLIDER-... recovery code") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRestoreRecoveryCode(pastedRecoveryCode)
                        showRecoveryDialog = false
                    },
                    enabled = pastedRecoveryCode.isNotBlank()
                ) {
                    Text("Restore")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRecoveryDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun EditAppDialog(
    app: PublishedApp,
    onDismiss: () -> Unit,
    onNotify: (String) -> Unit,
    onSave: (
        name: String,
        version: String,
        category: String,
        description: String,
        releaseNotes: String,
        iconUri: Uri?,
        fileUri: Uri?,
        parsedInfo: ParsedPackageInfo?,
        keepScreenshotUrls: List<String>?,
        newScreenshotUris: List<Uri>,
        newGliderLoginEnabled: Boolean?
    ) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var name by remember(app.id) { mutableStateOf(app.appName) }
    var version by remember(app.id) { mutableStateOf(app.versionName) }
    var category by remember(app.id) { mutableStateOf(app.category) }
    var description by remember(app.id) { mutableStateOf(app.description) }
    var releaseNotes by remember(app.id) { mutableStateOf("") }
    var appGliderLoginEnabled by remember(app.id) { mutableStateOf(app.gliderLoginEnabled) }
    var newIconUri by remember(app.id) { mutableStateOf<Uri?>(null) }
    var newFileUri by remember(app.id) { mutableStateOf<Uri?>(null) }
    var newParsedInfo by remember(app.id) { mutableStateOf<ParsedPackageInfo?>(null) }
    var inspectingFile by remember(app.id) { mutableStateOf(false) }
    var keptScreenshotUrls by remember(app.id) { mutableStateOf(app.screenshotUrls) }
    var newScreenshotUris by remember(app.id) { mutableStateOf<List<Uri>>(emptyList()) }

    val iconPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) newIconUri = uri
    }

    val screenshotsPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(8)
    ) { uris ->
        if (uris.isNotEmpty()) {
            val maxNew = (8 - keptScreenshotUrls.size).coerceAtLeast(0)
            newScreenshotUris = (newScreenshotUris + uris).distinct().take(maxNew)
        }
    }

    val packagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            inspectingFile = true
            scope.launch {
                ApkInspector.inspect(context, uri)
                    .onSuccess { info ->
                        newFileUri = uri
                        newParsedInfo = info
                        if (info.versionName.isNotBlank()) {
                            version = info.versionName
                        }
                    }
                    .onFailure { err ->
                        onNotify(err.localizedMessage ?: "Pick a valid .apk or .zip file.")
                    }
                inspectingFile = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit / Update App") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .clickable {
                                iconPicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        val model: Any? = newIconUri ?: app.iconUrl
                        if (model != null) {
                            val req = remember(model, context) {
                                ImageRequest.Builder(context)
                                    .data(model)
                                    .addHeader("User-Agent", "GliderStoreAndroid/1.0")
                                    .crossfade(true)
                                    .build()
                            }
                            AsyncImage(
                                model = req,
                                contentDescription = "App logo",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Outlined.Image,
                                contentDescription = "Pick new logo",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    Text(
                        text = if (newIconUri != null) "New logo selected ✓" else "Tap logo to add or update icon",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (newIconUri != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                OutlinedButton(
                    onClick = {
                        packagePicker.launch(
                            arrayOf(
                                "application/vnd.android.package-archive",
                                "application/zip",
                                "application/x-zip-compressed",
                                "application/octet-stream",
                                "*/*"
                            )
                        )
                    },
                    enabled = !inspectingFile,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("replace_package_button")
                ) {
                    if (inspectingFile) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Reading file…")
                    } else {
                        Icon(Icons.Outlined.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(if (newParsedInfo == null) "Replace APK / ZIP (Optional)" else "Change Selected File")
                    }
                }

                newParsedInfo?.let { info ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .background(MaterialTheme.colorScheme.surfaceContainerLow)
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = if (info.fileType == "zip") Icons.Outlined.FolderZip else Icons.Rounded.Android,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "${info.fileName} (${Formatters.fileSize(info.fileSizeBytes)})",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("App Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = version,
                    onValueChange = { version = it },
                    label = { Text("Version") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(AppConfig.UPLOAD_CATEGORIES, key = { it }) { cat ->
                        FilterChip(
                            selected = category == cat,
                            onClick = { category = cat },
                            label = { Text(cat) }
                        )
                    }
                }
                OutlinedTextField(
                    value = releaseNotes,
                    onValueChange = { releaseNotes = it },
                    label = { Text("What's New / Update Notes") },
                    placeholder = { Text("Bug fixes, new features…") },
                    minLines = 2,
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
                val totalShots = keptScreenshotUrls.size + newScreenshotUris.size
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Screenshots ($totalShots/8)",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    TextButton(
                        onClick = {
                            screenshotsPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        enabled = totalShots < 8
                    ) {
                        Icon(Icons.Outlined.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Add Photos")
                    }
                }
                if (totalShots > 0) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        itemsIndexed(keptScreenshotUrls, key = { idx, u -> "kept_${idx}_$u" }) { _, url ->
                            Box(
                                modifier = Modifier
                                    .width(64.dp)
                                    .height(104.dp)
                                    .clip(RoundedCornerShape(8.dp))
                            ) {
                                val req = remember(url, context) {
                                    ImageRequest.Builder(context)
                                        .data(url)
                                        .addHeader("User-Agent", "GliderStoreAndroid/1.0")
                                        .crossfade(true)
                                        .build()
                                }
                                AsyncImage(
                                    model = req,
                                    contentDescription = "Existing screenshot",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                                IconButton(
                                    onClick = { keptScreenshotUrls = keptScreenshotUrls.filterNot { it == url } },
                                    modifier = Modifier.align(Alignment.TopEnd)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(20.dp)
                                            .clip(CircleShape)
                                            .background(Color.Black.copy(alpha = 0.65f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Outlined.Close, contentDescription = "Remove", tint = Color.White, modifier = Modifier.size(12.dp))
                                    }
                                }
                            }
                        }
                        itemsIndexed(newScreenshotUris, key = { idx, u -> "new_${idx}_$u" }) { _, uri ->
                            Box(
                                modifier = Modifier
                                    .width(64.dp)
                                    .height(104.dp)
                                    .clip(RoundedCornerShape(8.dp))
                            ) {
                                AsyncImage(
                                    model = uri,
                                    contentDescription = "New screenshot",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                                IconButton(
                                    onClick = { newScreenshotUris = newScreenshotUris.filterNot { it == uri } },
                                    modifier = Modifier.align(Alignment.TopEnd)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(20.dp)
                                            .clip(CircleShape)
                                            .background(Color.Black.copy(alpha = 0.65f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Outlined.Close, contentDescription = "Remove", tint = Color.White, modifier = Modifier.size(12.dp))
                                    }
                                }
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Description") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Glider Login (@glider.top)",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Allow auto-login option on download",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = appGliderLoginEnabled,
                        onCheckedChange = { appGliderLoginEnabled = it }
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val shotsChanged = keptScreenshotUrls != app.screenshotUrls || newScreenshotUris.isNotEmpty()
                    val loginChanged = appGliderLoginEnabled != app.gliderLoginEnabled
                    onSave(
                        name,
                        version,
                        category,
                        description,
                        releaseNotes,
                        newIconUri,
                        newFileUri,
                        newParsedInfo,
                        if (shotsChanged) keptScreenshotUrls else null,
                        newScreenshotUris,
                        if (loginChanged) appGliderLoginEnabled else null
                    )
                },
                enabled = name.isNotBlank() && !inspectingFile
            ) {
                Text(if (newFileUri != null || newScreenshotUris.isNotEmpty()) "Publish Update" else "Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
