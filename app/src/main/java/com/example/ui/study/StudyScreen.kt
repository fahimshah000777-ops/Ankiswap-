package com.example.ui.study

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.ankidroid.AnkiFieldMediaParser
import com.example.data.ankidroid.AnkiReviewRating
import com.example.ui.study.components.EditCardBottomSheet
import com.example.ui.study.components.MediaPermissionBanner
import com.example.ui.study.components.ReviewActionBar
import com.example.ui.study.components.SwipeFlashcardDeck
import com.example.ui.study.components.rememberMediaStoragePermissionController

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudyScreen(
    deckId: Long,
    deckName: String,
    viewModel: StudyViewModel,
    onNavigateBack: () -> Unit,
    onOpenFieldOrder: (Long, String) -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val hapticsEnabled by viewModel.hapticsEnabled.collectAsStateWithLifecycle()
    val showProgressBar by viewModel.showFieldProgressBar.collectAsStateWithLifecycle()
    val isFullScreen by viewModel.isFullScreen.collectAsStateWithLifecycle()
    val mediaFolderTreeUri by viewModel.mediaFolderTreeUri.collectAsStateWithLifecycle()
    val mediaPermissionState = rememberMediaStoragePermissionController(
        savedMediaTreeUri = mediaFolderTreeUri,
        onSaveMediaTreeUri = viewModel::setMediaFolderTreeUri
    )

    val activeFullScreen = isFullScreen && uiState is StudyUiState.Ready

    BackHandler(enabled = activeFullScreen) {
        viewModel.setFullScreen(false)
    }

    val view = LocalView.current
    val activityWindow = remember(view) { view.context.findActivity()?.window }

    DisposableEffect(activityWindow, activeFullScreen) {
        val controller = activityWindow?.let { WindowCompat.getInsetsController(it, view) }
        if (controller != null) {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (activeFullScreen) {
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose { }
    }

    DisposableEffect(activityWindow) {
        onDispose {
            activityWindow?.let { window ->
                WindowCompat.getInsetsController(window, view)
                    .show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    LaunchedEffect(deckId) {
        viewModel.loadDeckStudySession(deckId, deckName)
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refreshFieldOrder()
    }

    Scaffold(
        contentWindowInsets = if (activeFullScreen) WindowInsets.displayCutout else WindowInsets.safeDrawing,
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            AnimatedVisibility(
                visible = !activeFullScreen,
                enter = fadeIn(animationSpec = tween(durationMillis = 130, easing = FastOutSlowInEasing)),
                exit = fadeOut(animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing))
            ) {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background
                    ),
                    navigationIcon = {
                        IconButton(
                            onClick = onNavigateBack,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("study_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Back to decks"
                            )
                        }
                    },
                    title = {
                        val titleText = when (val state = uiState) {
                            is StudyUiState.Ready -> state.deckName
                            is StudyUiState.Empty -> state.deckName
                            else -> deckName
                        }
                        Column {
                            Text(
                                text = titleText,
                                style = MaterialTheme.typography.titleLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val ready = uiState as? StudyUiState.Ready
                            if (ready?.remainingDueCount != null) {
                                Text(
                                    text = "${ready.remainingDueCount} due in deck",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    },
                    actions = {
                        if (uiState is StudyUiState.Ready) {
                            IconButton(
                                onClick = { viewModel.setFullScreen(true) },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("study_fullscreen_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Fullscreen,
                                    contentDescription = "Enter full screen view"
                                )
                            }
                        }
                        IconButton(
                            onClick = { onOpenFieldOrder(deckId, deckName) },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("study_field_order_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Tune,
                                contentDescription = "Customize field order"
                            )
                        }
                        IconButton(
                            onClick = { viewModel.reloadCurrentDeck() },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("study_refresh_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Refresh due cards"
                            )
                        }
                    }
                )
            }
        }
    ) { innerPadding ->
        val contentModifier = if (activeFullScreen) {
            Modifier
                .fillMaxSize()
                .padding(innerPadding)
        } else {
            Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp)
        }

        Box(
            modifier = contentModifier,
            contentAlignment = Alignment.Center
        ) {
            when (val state = uiState) {
                is StudyUiState.Loading -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                        Text(
                            text = "Fetching due card from AnkiDroid...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                is StudyUiState.Ready -> {
                    val cardRequiresLocalMedia = androidx.compose.runtime.remember(
                        state.card.noteId,
                        state.card.fields
                    ) {
                        state.card.fields.any { field ->
                            AnkiFieldMediaParser.parse(field.rawValue).requiresLocalMediaPermission
                        }
                    }

                    val columnModifier = if (activeFullScreen) {
                        Modifier.fillMaxSize()
                    } else {
                        Modifier
                            .fillMaxSize()
                            .widthIn(max = 560.dp)
                    }

                    Column(
                        modifier = columnModifier,
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(if (activeFullScreen) 4.dp else 12.dp)
                    ) {
                        MediaPermissionBanner(
                            permissionState = mediaPermissionState,
                            autoPromptWhenNeeded = true,
                            requiresLocalMedia = cardRequiresLocalMedia
                        )

                        SwipeFlashcardDeck(
                            cardKey = "${state.card.noteId}_${state.card.cardOrd}",
                            fields = state.orderedFields,
                            currentFieldIndex = state.currentFieldIndex,
                            modelName = state.card.modelName,
                            hapticsEnabled = hapticsEnabled,
                            showProgressBar = showProgressBar,
                            onNextField = viewModel::nextField,
                            onPreviousField = viewModel::previousField,
                            onEditClick = viewModel::openEditSheet,
                            isFullScreen = activeFullScreen,
                            onToggleFullScreen = viewModel::toggleFullScreen,
                            againInterval = state.card.againInterval,
                            goodInterval = state.card.goodInterval,
                            isSubmittingReview = state.isSubmittingReview,
                            submittingRating = state.submittingRating,
                            submissionError = state.submissionError,
                            onAgainClick = { viewModel.submitReview(AnkiReviewRating.AGAIN) },
                            onGoodClick = { viewModel.submitReview(AnkiReviewRating.GOOD) },
                            mediaPermissionGrantVersion = mediaPermissionState.grantVersion,
                            mediaFolderTreeUri = mediaFolderTreeUri,
                            hasAllFilesAccess = mediaPermissionState.hasAllFilesAccess,
                            onOpenAllFilesAccess = mediaPermissionState.openAllFilesAccessSettings,
                            onPickMediaFolder = mediaPermissionState.pickMediaFolder,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                        )

                        if (!activeFullScreen) {
                            ReviewActionBar(
                                againInterval = state.card.againInterval,
                                goodInterval = state.card.goodInterval,
                                isSubmitting = state.isSubmittingReview,
                                submittingRating = state.submittingRating,
                                submissionError = state.submissionError,
                                onAgainClick = { viewModel.submitReview(AnkiReviewRating.AGAIN) },
                                onGoodClick = { viewModel.submitReview(AnkiReviewRating.GOOD) }
                            )
                        }
                    }

                    if (state.isEditingSheetOpen) {
                        EditCardBottomSheet(
                            noteId = state.card.noteId,
                            modelName = state.card.modelName,
                            allFields = state.card.fields,
                            isSaving = state.isSavingEdit,
                            saveError = state.editError,
                            onSave = viewModel::saveNoteEdits,
                            onDismiss = viewModel::closeEditSheet
                        )
                    }
                }

                is StudyUiState.Empty -> {
                    Column(
                        modifier = Modifier.widthIn(max = 420.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.img_empty_deck),
                            contentDescription = "Deck complete illustration",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(200.dp)
                                .clip(RoundedCornerShape(24.dp))
                        )
                        Text(
                            text = "All caught up!",
                            style = MaterialTheme.typography.headlineMedium
                        )
                        Text(
                            text = "No cards are currently due in ${state.deckName}.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        Button(
                            onClick = onNavigateBack,
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Text("Choose another deck")
                        }
                    }
                }

                is StudyUiState.Error -> {
                    Column(
                        modifier = Modifier.widthIn(max = 420.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text(
                            text = "Could not load study session",
                            style = MaterialTheme.typography.headlineSmall
                        )
                        Text(
                            text = state.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        Button(
                            onClick = { viewModel.reloadCurrentDeck() },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Text("Retry")
                        }
                    }
                }
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
