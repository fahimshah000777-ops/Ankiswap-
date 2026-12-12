package com.example.ui.study.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SwipeLeft
import androidx.compose.material.icons.rounded.SwipeRight
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.ankidroid.AnkiField
import com.example.data.ankidroid.AnkiReviewRating
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign

private const val SWIPE_TRANSITION_MS = 130
private const val FADE_TRANSITION_MS = 120

@Composable
fun SwipeFlashcardDeck(
    cardKey: String,
    fields: List<AnkiField>,
    currentFieldIndex: Int,
    modelName: String,
    hapticsEnabled: Boolean,
    showProgressBar: Boolean,
    onNextField: () -> Unit,
    onPreviousField: () -> Unit,
    onEditClick: (() -> Unit)? = null,
    isFullScreen: Boolean = false,
    onToggleFullScreen: (() -> Unit)? = null,
    againInterval: String? = null,
    goodInterval: String? = null,
    isSubmittingReview: Boolean = false,
    submittingRating: AnkiReviewRating? = null,
    submissionError: String? = null,
    onAgainClick: (() -> Unit)? = null,
    onGoodClick: (() -> Unit)? = null,
    mediaPermissionGrantVersion: Int = 0,
    mediaFolderTreeUri: String? = null,
    hasAllFilesAccess: Boolean = true,
    onOpenAllFilesAccess: (() -> Unit)? = null,
    onPickMediaFolder: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val currentField = fields.getOrNull(currentFieldIndex) ?: return
    val canGoNext = currentFieldIndex < fields.lastIndex
    val canGoPrevious = currentFieldIndex > 0

    val latestCanGoNext by rememberUpdatedState(canGoNext)
    val latestCanGoPrevious by rememberUpdatedState(canGoPrevious)
    val latestHapticsEnabled by rememberUpdatedState(hapticsEnabled)
    val latestOnNextField by rememberUpdatedState(onNextField)
    val latestOnPreviousField by rememberUpdatedState(onPreviousField)

    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    val offsetX = remember { Animatable(0f) }
    val enterAlpha = remember { Animatable(1f) }
    var isAnimatingOut by remember { mutableStateOf(false) }
    var lastEntryDirection by remember { mutableIntStateOf(0) }
    var thresholdCrossedDuringDrag by remember { mutableStateOf(false) }
    var totalDrag by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(cardKey, currentFieldIndex) {
        isAnimatingOut = false
        totalDrag = 0f
        thresholdCrossedDuringDrag = false
        val startOffset = when (lastEntryDirection) {
            1 -> with(density) { 56.dp.toPx() }
            -1 -> with(density) { -56.dp.toPx() }
            else -> 0f
        }
        offsetX.snapTo(startOffset)
        enterAlpha.snapTo(if (lastEntryDirection == 0) 1f else 0.6f)
        if (startOffset != 0f) {
            launch {
                offsetX.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(
                        durationMillis = SWIPE_TRANSITION_MS,
                        easing = FastOutSlowInEasing
                    )
                )
            }
        }
        if (enterAlpha.value < 1f) {
            launch {
                enterAlpha.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = FADE_TRANSITION_MS,
                        easing = FastOutSlowInEasing
                    )
                )
            }
        }
    }

    fun triggerSwipeNavigation(direction: Int, widthPx: Float) {
        if (isAnimatingOut) return
        val allowed = if (direction < 0) latestCanGoNext else latestCanGoPrevious
        if (!allowed) {
            scope.launch {
                offsetX.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(
                        durationMillis = SWIPE_TRANSITION_MS,
                        easing = FastOutSlowInEasing
                    )
                )
            }
            return
        }

        isAnimatingOut = true
        lastEntryDirection = if (direction < 0) 1 else -1
        if (latestHapticsEnabled) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }

        scope.launch {
            val targetExit = direction * (widthPx * 1.15f)
            launch {
                enterAlpha.animateTo(
                    targetValue = 0.15f,
                    animationSpec = tween(
                        durationMillis = FADE_TRANSITION_MS,
                        easing = FastOutSlowInEasing
                    )
                )
            }
            offsetX.animateTo(
                targetValue = targetExit,
                animationSpec = tween(
                    durationMillis = SWIPE_TRANSITION_MS,
                    easing = FastOutSlowInEasing
                )
            )
            if (direction < 0) latestOnNextField() else latestOnPreviousField()
        }
    }

    fun snapBackCard() {
        if (isAnimatingOut) return
        scope.launch {
            offsetX.animateTo(
                targetValue = 0f,
                animationSpec = tween(
                    durationMillis = SWIPE_TRANSITION_MS,
                    easing = FastOutSlowInEasing
                )
            )
        }
    }

    val baseContainerModifier = if (isFullScreen) {
        modifier.fillMaxSize()
    } else {
        modifier
            .fillMaxWidth()
            .widthIn(max = 560.dp)
    }

    BoxWithConstraints(
        modifier = baseContainerModifier,
        contentAlignment = Alignment.Center
    ) {
        val cardWidthPx = with(density) { maxWidth.toPx().coerceAtLeast(300f) }
        val commitThresholdPx = maxOf(cardWidthPx * 0.25f, with(density) { 84.dp.toPx() })
        val minFlingDragPx = with(density) { 30.dp.toPx() }
        val latestCardWidthPx by rememberUpdatedState(cardWidthPx)
        val latestCommitThresholdPx by rememberUpdatedState(commitThresholdPx)
        val latestMinFlingDragPx by rememberUpdatedState(minFlingDragPx)

        val dragProgress = (offsetX.value / commitThresholdPx).coerceIn(-1.2f, 1.2f)
        val absProgress = abs(dragProgress).coerceIn(0f, 1f)

        val peekField = when {
            offsetX.value < -12f && canGoNext -> fields.getOrNull(currentFieldIndex + 1)
            offsetX.value > 12f && canGoPrevious -> fields.getOrNull(currentFieldIndex - 1)
            canGoNext -> fields.getOrNull(currentFieldIndex + 1)
            else -> null
        }

        fun onDragStartShared() {
            if (isAnimatingOut) return
            thresholdCrossedDuringDrag = false
            totalDrag = offsetX.value
        }

        fun onDragDeltaShared(dragAmount: Float) {
            if (isAnimatingOut) return
            val isTryingRightBeyondStart = !latestCanGoPrevious && (totalDrag + dragAmount) > 0f
            val isTryingLeftBeyondEnd = !latestCanGoNext && (totalDrag + dragAmount) < 0f
            val dampedDelta = if (isTryingRightBeyondStart || isTryingLeftBeyondEnd) {
                dragAmount * 0.22f
            } else {
                dragAmount
            }
            totalDrag += dampedDelta

            val crossedNow = abs(totalDrag) >= latestCommitThresholdPx
            if (crossedNow && !thresholdCrossedDuringDrag) {
                thresholdCrossedDuringDrag = true
                val dirAllowed = if (totalDrag < 0f) latestCanGoNext else latestCanGoPrevious
                if (dirAllowed && latestHapticsEnabled) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
            } else if (!crossedNow) {
                thresholdCrossedDuringDrag = false
            }

            scope.launch {
                offsetX.snapTo(totalDrag)
            }
        }

        fun onDragEndShared(velocityX: Float) {
            if (isAnimatingOut) return
            val currentX = offsetX.value
            val isFling = abs(velocityX) > 850f &&
                abs(currentX) > latestMinFlingDragPx &&
                sign(velocityX) == sign(currentX)

            when {
                (currentX <= -latestCommitThresholdPx || (isFling && currentX < 0f)) -> {
                    triggerSwipeNavigation(-1, latestCardWidthPx)
                }
                (currentX >= latestCommitThresholdPx || (isFling && currentX > 0f)) -> {
                    triggerSwipeNavigation(1, latestCardWidthPx)
                }
                else -> snapBackCard()
            }
        }

        if (peekField != null && (!isFullScreen || abs(offsetX.value) > 4f)) {
            Surface(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(
                        horizontal = if (isFullScreen) 0.dp else 10.dp,
                        vertical = if (isFullScreen) 0.dp else 12.dp
                    )
                    .graphicsLayer {
                        val scale = 0.95f + (0.03f * absProgress)
                        scaleX = scale
                        scaleY = scale
                        translationY = with(density) { (8.dp.toPx()) * (1f - absProgress) }
                    },
                shape = RoundedCornerShape(if (isFullScreen) 0.dp else 28.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = if (isFullScreen) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                tonalElevation = 0.dp,
                shadowElevation = 0.dp
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = peekField.name.uppercase(),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                    )
                }
            }
        }

        val cardCornerRadius = if (isFullScreen) 0.dp else 28.dp

        // Keep a single Card & RichFieldWebView instance alive across card/field updates
        // so WebView never tears down or stutters during rapid swipes.
        Card(
            modifier = Modifier
                .fillMaxSize()
                .testTag("swipe_flashcard")
                .graphicsLayer {
                    translationX = offsetX.value
                    translationY = abs(offsetX.value) * 0.035f
                    rotationZ = (offsetX.value / cardWidthPx) * 12f
                    alpha = enterAlpha.value
                    transformOrigin = TransformOrigin(0.5f, 0.85f)
                }
                .pointerInput(Unit) {
                    val velocityTracker = VelocityTracker()
                    detectHorizontalDragGestures(
                        onDragStart = {
                            velocityTracker.resetTracking()
                            onDragStartShared()
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            velocityTracker.addPosition(change.uptimeMillis, change.position)
                            onDragDeltaShared(dragAmount)
                        },
                        onDragEnd = {
                            onDragEndShared(velocityTracker.calculateVelocity().x)
                        },
                        onDragCancel = {
                            snapBackCard()
                        }
                    )
                },
            shape = RoundedCornerShape(cardCornerRadius),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface
            ),
            border = if (isFullScreen) {
                null
            } else {
                BorderStroke(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant
                )
            },
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(
                            horizontal = if (isFullScreen) 0.dp else 16.dp,
                            vertical = if (isFullScreen) 8.dp else 18.dp
                        ),
                    verticalArrangement = Arrangement.spacedBy(if (isFullScreen) 6.dp else 10.dp)
                ) {
                    Box(
                        modifier = Modifier.padding(
                            horizontal = if (isFullScreen) 12.dp else 0.dp
                        )
                    ) {
                        SwipeCardHeader(
                            fieldName = currentField.name,
                            currentFieldIndex = currentFieldIndex,
                            totalFields = fields.size,
                            showProgressBar = showProgressBar,
                            isFullScreen = isFullScreen,
                            onToggleFullScreen = onToggleFullScreen,
                            onEditClick = onEditClick
                        )
                    }

                    RichFieldWebView(
                        cardKey = cardKey,
                        fieldIndex = currentFieldIndex,
                        rawFieldValue = currentField.rawValue,
                        isFirstField = currentFieldIndex == 0,
                        mediaPermissionGrantVersion = mediaPermissionGrantVersion,
                        mediaFolderTreeUri = mediaFolderTreeUri,
                        hasAllFilesAccess = hasAllFilesAccess,
                        onOpenAllFilesAccess = onOpenAllFilesAccess,
                        onPickMediaFolder = onPickMediaFolder,
                        onHorizontalDragStart = ::onDragStartShared,
                        onHorizontalDrag = ::onDragDeltaShared,
                        onHorizontalDragEnd = ::onDragEndShared,
                        onHorizontalDragCancel = ::snapBackCard,
                        cornerRadius = if (isFullScreen) 0.dp else 18.dp,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    )

                    Box(
                        modifier = Modifier.padding(
                            horizontal = if (isFullScreen) 10.dp else 0.dp
                        )
                    ) {
                        if (isFullScreen && onAgainClick != null && onGoodClick != null) {
                            FullScreenCardDock(
                                canGoPrevious = canGoPrevious,
                                canGoNext = canGoNext,
                                isAnimatingOut = isAnimatingOut,
                                againInterval = againInterval,
                                goodInterval = goodInterval,
                                isSubmitting = isSubmittingReview,
                                submittingRating = submittingRating,
                                submissionError = submissionError,
                                onPreviousClick = { triggerSwipeNavigation(1, cardWidthPx) },
                                onNextClick = { triggerSwipeNavigation(-1, cardWidthPx) },
                                onAgainClick = onAgainClick,
                                onGoodClick = onGoodClick
                            )
                        } else {
                            SwipeCardFooter(
                                modelName = modelName,
                                canGoPrevious = canGoPrevious,
                                canGoNext = canGoNext,
                                isAnimatingOut = isAnimatingOut,
                                onPreviousClick = { triggerSwipeNavigation(1, cardWidthPx) },
                                onNextClick = { triggerSwipeNavigation(-1, cardWidthPx) }
                            )
                        }
                    }
                }

                SwipeDirectionBadge(
                    visible = offsetX.value < -36f && canGoNext,
                    label = "NEXT FIELD",
                    icon = Icons.Rounded.SwipeLeft,
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    alpha = (abs(offsetX.value) / commitThresholdPx).coerceIn(0.25f, 1f),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(22.dp)
                )

                SwipeDirectionBadge(
                    visible = offsetX.value > 36f && canGoPrevious,
                    label = "PREVIOUS",
                    icon = Icons.Rounded.SwipeRight,
                    containerColor = MaterialTheme.colorScheme.tertiary,
                    contentColor = MaterialTheme.colorScheme.onTertiary,
                    alpha = (abs(offsetX.value) / commitThresholdPx).coerceIn(0.25f, 1f),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(22.dp)
                )
            }
        }
    }
}
