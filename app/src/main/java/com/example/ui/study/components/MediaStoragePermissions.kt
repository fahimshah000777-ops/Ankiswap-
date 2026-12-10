package com.example.ui.study.components

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AdminPanelSettings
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

    fun hasAllFilesAccess(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            true
        }
    }

    fun openAllFilesAccessSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val appIntent = Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val launched = runCatching { context.startActivity(appIntent) }.isSuccess
            if (launched) return

            val generalIntent = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(generalIntent) }.isSuccess) return
        }

        val fallback = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null)
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(fallback) }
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
    var hasAllFilesAccess by remember {
        mutableStateOf(MediaStoragePermissions.hasAllFilesAccess())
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
        val currentManageStorage = MediaStoragePermissions.hasAllFilesAccess()
        if ((currentAll && !hasRuntimePermissions) ||
            (currentAudio && !hasAudioAccess) ||
            (currentManageStorage && !hasAllFilesAccess)
        ) {
            grantVersion++
        }
        hasRuntimePermissions = currentAll
        hasAudioAccess = currentAudio
        hasAllFilesAccess = currentManageStorage
    }

    val hasSafFolder = !savedMediaTreeUri.isNullOrBlank()
    val hasDirectMediaAccess = hasAllFilesAccess || hasSafFolder
    val effectiveGranted = hasDirectMediaAccess ||
        (Build.VERSION.SDK_INT < Build.VERSION_CODES.R && (hasRuntimePermissions || hasAudioAccess))

    return remember(
        effectiveGranted,
        hasAllFilesAccess,
        hasSafFolder,
        hasRuntimePermissions,
        hasRequestedOnce,
        grantVersion
    ) {
        MediaPermissionState(
            isGranted = effectiveGranted,
            hasAllFilesAccess = hasAllFilesAccess,
            hasSafFolder = hasSafFolder,
            hasRuntimePermissions = hasRuntimePermissions || hasAudioAccess,
            hasRequestedOnce = hasRequestedOnce,
            grantVersion = grantVersion,
            requestPermissions = {
                launcher.launch(MediaStoragePermissions.requiredPermissions())
            },
            openAllFilesAccessSettings = {
                MediaStoragePermissions.openAllFilesAccessSettings(context)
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
    val hasAllFilesAccess: Boolean,
    val hasSafFolder: Boolean,
    val hasRuntimePermissions: Boolean,
    val hasRequestedOnce: Boolean,
    val grantVersion: Int,
    val requestPermissions: () -> Unit,
    val openAllFilesAccessSettings: () -> Unit,
    val pickMediaFolder: () -> Unit,
    val openAppSettings: () -> Unit
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MediaPermissionBanner(
    permissionState: MediaPermissionState,
    autoPromptWhenNeeded: Boolean,
    requiresLocalMedia: Boolean,
    modifier: Modifier = Modifier
) {
    LaunchedEffect(requiresLocalMedia, permissionState.hasRuntimePermissions, autoPromptWhenNeeded) {
        if (autoPromptWhenNeeded &&
            requiresLocalMedia &&
            !permissionState.hasRuntimePermissions &&
            !permissionState.hasAllFilesAccess &&
            !permissionState.hasRequestedOnce
        ) {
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
                androidx.compose.foundation.layout.Row(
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
                        text = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !permissionState.hasAllFilesAccess) {
                            "Grant All Files Access so AnkiSwipe can directly read AnkiDroid/collection.media and Android/data audio, video, and images."
                        } else {
                            "Allow media storage access or link your AnkiDroid/collection.media folder to play card media."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.weight(1f)
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !permissionState.hasAllFilesAccess) {
                        Button(
                            onClick = permissionState.openAllFilesAccessSettings,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("all_files_access_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AdminPanelSettings,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Grant All Files Access")
                        }
                    }

                    if (!permissionState.hasRuntimePermissions) {
                        OutlinedButton(
                            onClick = permissionState.requestPermissions,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("grant_media_permission_button")
                        ) {
                            Text("Allow Media")
                        }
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
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Link Folder")
                    }
                }
            }
        }
    }
}
