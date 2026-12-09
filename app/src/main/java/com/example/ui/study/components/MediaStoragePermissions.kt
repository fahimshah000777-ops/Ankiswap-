package com.example.ui.study.components

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.PermMedia
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

object MediaStoragePermissions {
    fun requiredPermissions(): Array<String> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(
                Manifest.permission.READ_MEDIA_AUDIO,
                Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.READ_MEDIA_IMAGES
            )
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }

    fun hasMediaPermissions(context: Context): Boolean {
        return requiredPermissions().all { permission ->
            ContextCompat.checkSelfPermission(context, permission) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    fun hasAudioPermission(context: Context): Boolean {
        val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        return ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
    }

    fun buildAnkiMediaInitialUri(): Uri? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                DocumentsContract.buildDocumentUri(
                    "com.android.externalstorage.documents",
                    "primary:AnkiDroid/collection.media"
                )
            }.getOrNull()
        } else {
            null
        }
    }
}

@Composable
fun rememberMediaStoragePermissionController(
    savedMediaTreeUri: String? = null,
    onSaveMediaTreeUri: (String?) -> Unit = {}
): MediaPermissionState {
    val context = LocalContext.current
    var hasRuntimePermissions by remember {
        mutableStateOf(MediaStoragePermissions.hasMediaPermissions(context))
    }
    var hasAudioAccess by remember {
        mutableStateOf(MediaStoragePermissions.hasAudioPermission(context))
    }
    var hasRequestedOnce by rememberSaveable { mutableStateOf(false) }
    var grantVersion by remember { mutableIntStateOf(0) }

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        hasRequestedOnce = true
        val allGranted = results.values.all { it } || MediaStoragePermissions.hasMediaPermissions(context)
        val audioGranted = MediaStoragePermissions.hasAudioPermission(context)
        hasRuntimePermissions = allGranted
        hasAudioAccess = audioGranted
        if (allGranted || audioGranted) {
            grantVersion++
        }
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { pickedUri ->
        if (pickedUri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    pickedUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            onSaveMediaTreeUri(pickedUri.toString())
            grantVersion++
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val currentAll = MediaStoragePermissions.hasMediaPermissions(context)
        val currentAudio = MediaStoragePermissions.hasAudioPermission(context)
        if ((currentAll && !hasRuntimePermissions) || (currentAudio && !hasAudioAccess)) {
            grantVersion++
        }
        hasRuntimePermissions = currentAll
        hasAudioAccess = currentAudio
    }

    val hasSafFolder = !savedMediaTreeUri.isNullOrBlank()
    val effectiveGranted = hasRuntimePermissions || hasAudioAccess || hasSafFolder

    return remember(effectiveGranted, hasSafFolder, hasRequestedOnce, grantVersion) {
        MediaPermissionState(
            isGranted = effectiveGranted,
            hasSafFolder = hasSafFolder,
            hasRequestedOnce = hasRequestedOnce,
            grantVersion = grantVersion,
            requestPermissions = {
                launcher.launch(MediaStoragePermissions.requiredPermissions())
            },
            pickMediaFolder = {
                folderPickerLauncher.launch(MediaStoragePermissions.buildAnkiMediaInitialUri())
            },
            openAppSettings = {
                val intent = Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", context.packageName, null)
                ).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            }
        )
    }
}

data class MediaPermissionState(
    val isGranted: Boolean,
    val hasSafFolder: Boolean,
    val hasRequestedOnce: Boolean,
    val grantVersion: Int,
    val requestPermissions: () -> Unit,
    val pickMediaFolder: () -> Unit,
    val openAppSettings: () -> Unit
)

@Composable
fun MediaPermissionBanner(
    permissionState: MediaPermissionState,
    autoPromptWhenNeeded: Boolean,
    requiresLocalMedia: Boolean,
    modifier: Modifier = Modifier
) {
    LaunchedEffect(requiresLocalMedia, permissionState.isGranted, autoPromptWhenNeeded) {
        if (autoPromptWhenNeeded && requiresLocalMedia && !permissionState.isGranted && !permissionState.hasRequestedOnce) {
            permissionState.requestPermissions()
        }
    }

    if (requiresLocalMedia && !permissionState.isGranted) {
        Surface(
            modifier = modifier
                .fillMaxWidth()
                .testTag("media_permission_banner"),
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PermMedia,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Allow media access or link your AnkiDroid/collection.media folder to play audio, video, and images.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = permissionState.requestPermissions,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("grant_media_permission_button")
                    ) {
                        Text("Allow Media")
                    }
                    OutlinedButton(
                        onClick = permissionState.pickMediaFolder,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("link_media_folder_banner_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FolderOpen,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(" Link Folder")
                    }
                    if (permissionState.hasRequestedOnce) {
                        OutlinedButton(
                            onClick = permissionState.openAppSettings,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Text("Settings")
                        }
                    }
                }
            }
        }
    }
}
