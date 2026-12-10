package com.example.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.example.data.ankidroid.AnkiConnectionStatus
import com.example.data.preferences.ThemeMode
import com.example.ui.study.components.MediaStoragePermissions

@Composable
fun SettingsScreen(
    themeMode: ThemeMode,
    hapticsEnabled: Boolean,
    showFieldProgressBar: Boolean,
    fullScreenStudyEnabled: Boolean,
    mediaFolderTreeUri: String?,
    connectionStatus: AnkiConnectionStatus,
    widgetSyncMessage: String?,
    onThemeModeChange: (ThemeMode) -> Unit,
    onHapticsChange: (Boolean) -> Unit,
    onShowProgressBarChange: (Boolean) -> Unit,
    onFullScreenStudyChange: (Boolean) -> Unit,
    onPickMediaFolder: () -> Unit,
    onClearMediaFolder: () -> Unit,
    onRefreshConnection: () -> Unit,
    onOpenAnkiDroid: () -> Unit,
    onSyncWidget: () -> Unit,
    onViewWelcomeGuide: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Column {
                    Text(
                        text = "Settings",
                        style = MaterialTheme.typography.headlineLarge
                    )
                    Text(
                        text = "Appearance, swipe feel, and AnkiDroid sync",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Appearance Section
            item {
                SettingsCard(title = "Appearance") {
                    Text(
                        text = "Theme",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ThemeOptionChip(
                            label = "System",
                            selected = themeMode == ThemeMode.SYSTEM,
                            icon = {
                                Icon(
                                    imageVector = Icons.Rounded.PhoneAndroid,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            onClick = { onThemeModeChange(ThemeMode.SYSTEM) },
                            modifier = Modifier.weight(1f).testTag("theme_system_chip")
                        )
                        ThemeOptionChip(
                            label = "Light",
                            selected = themeMode == ThemeMode.LIGHT,
                            icon = {
                                Icon(
                                    imageVector = Icons.Rounded.LightMode,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            onClick = { onThemeModeChange(ThemeMode.LIGHT) },
                            modifier = Modifier.weight(1f).testTag("theme_light_chip")
                        )
                        ThemeOptionChip(
                            label = "Dark",
                            selected = themeMode == ThemeMode.DARK,
                            icon = {
                                Icon(
                                    imageVector = Icons.Rounded.DarkMode,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            onClick = { onThemeModeChange(ThemeMode.DARK) },
                            modifier = Modifier.weight(1f).testTag("theme_dark_chip")
                        )
                    }
                }
            }

            // Study Experience Section
            item {
                SettingsCard(title = "Study Experience") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Vibration,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Column {
                                Text("Haptic Feedback", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "Subtle vibration when a swipe threshold is reached",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Switch(
                            checked = hapticsEnabled,
                            onCheckedChange = onHapticsChange,
                            modifier = Modifier.testTag("settings_haptics_switch")
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Field Progress Pills", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Show segmented progress bar at the top of each swipe card",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = showFieldProgressBar,
                            onCheckedChange = onShowProgressBarChange,
                            modifier = Modifier.testTag("settings_progress_switch")
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Fullscreen,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Column {
                                Text("Full Screen View", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "Open study cards edge-to-edge and hide system bars by default",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Switch(
                            checked = fullScreenStudyEnabled,
                            onCheckedChange = onFullScreenStudyChange,
                            modifier = Modifier.testTag("settings_fullscreen_switch")
                        )
                    }
                }
            }

            // AnkiDroid API Diagnostics
            item {
                SettingsCard(title = "AnkiDroid Integration") {
                    val statusSummary = when (connectionStatus) {
                        is AnkiConnectionStatus.Connected ->
                            "Connected to ${connectionStatus.packageName} (API spec v${connectionStatus.specVersion})"
                        is AnkiConnectionStatus.NotInstalled ->
                            "AnkiDroid is not installed on this device."
                        is AnkiConnectionStatus.PermissionRequired ->
                            "Database read/write permission has not been granted."
                        is AnkiConnectionStatus.ApiUnavailable ->
                            connectionStatus.reason
                        is AnkiConnectionStatus.Checking ->
                            "Checking AnkiDroid connection..."
                    }

                    Text(
                        text = statusSummary,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = onRefreshConnection,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Verify API")
                        }
                        Button(
                            onClick = onOpenAnkiDroid,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                        ) {
                            Text("Open AnkiDroid")
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        var allFilesGranted by remember {
                            mutableStateOf(MediaStoragePermissions.hasAllFilesAccess())
                        }
                        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                            allFilesGranted = MediaStoragePermissions.hasAllFilesAccess()
                        }
                        val context = LocalContext.current
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                            Text(
                                text = if (allFilesGranted) {
                                    "All Files Access: Granted (can read AnkiDroid media directly)"
                                } else {
                                    "All Files Access: Not granted (required on Android 11+ to read Android/data/com.ichi2.anki/...)"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (allFilesGranted) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.error
                                }
                            )
                            if (!allFilesGranted) {
                                Button(
                                    onClick = {
                                        MediaStoragePermissions.openAllFilesAccessSettings(context)
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .minimumInteractiveComponentSize()
                                        .testTag("settings_all_files_access_button")
                                ) {
                                    Text("Grant All Files Access")
                                }
                            }
                        }

                        Text(
                            text = if (mediaFolderTreeUri.isNullOrBlank()) {
                                "Media folder: Auto-detecting AnkiDroid/collection.media"
                            } else {
                                "Media folder linked: ${android.net.Uri.parse(mediaFolderTreeUri).lastPathSegment ?: mediaFolderTreeUri}"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = onPickMediaFolder,
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .testTag("settings_pick_media_folder_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.FolderOpen,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Link Media Folder")
                            }
                            if (!mediaFolderTreeUri.isNullOrBlank()) {
                                OutlinedButton(
                                    onClick = onClearMediaFolder,
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Text("Reset")
                                }
                            }
                        }
                    }
                }
            }

            // Home Screen Widget & Guide
            item {
                SettingsCard(title = "Home Screen Widget") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Widgets,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = widgetSyncMessage
                                ?: "Use Prev/Next Field and Again/Good buttons directly on your home screen via Jetpack Glance.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    OutlinedButton(
                        onClick = onSyncWidget,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("settings_sync_widget_button")
                    ) {
                        Text("Sync Widget Now")
                    }
                }
            }

            item {
                OutlinedButton(
                    onClick = onViewWelcomeGuide,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("settings_view_welcome_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoStories,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("View Welcome Guide")
                }
            }
        }
    }
}

@Composable
private fun SettingsCard(
    title: String,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = title.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
            content()
        }
    }
}

@Composable
private fun ThemeOptionChip(
    label: String,
    selected: Boolean,
    icon: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, maxLines = 1) },
        leadingIcon = icon,
        modifier = modifier.minimumInteractiveComponentSize()
    )
}
