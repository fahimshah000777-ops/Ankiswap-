package com.example.ui.study.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.ankidroid.AnkiReviewRating
import com.example.ui.theme.ReviewAgainDark
import com.example.ui.theme.ReviewAgainLight
import com.example.ui.theme.ReviewGoodDark
import com.example.ui.theme.ReviewGoodLight

@Composable
fun ReviewActionBar(
    againInterval: String?,
    goodInterval: String?,
    isSubmitting: Boolean,
    submittingRating: AnkiReviewRating?,
    submissionError: String?,
    onAgainClick: () -> Unit,
    onGoodClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = isSystemInDarkTheme()
    val againColor = if (isDark) ReviewAgainDark else ReviewAgainLight
    val goodColor = if (isDark) ReviewGoodDark else ReviewGoodLight

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        AnimatedVisibility(
            visible = !submissionError.isNullOrBlank(),
            enter = fadeIn(animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing)),
            exit = fadeOut(animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing))
        ) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = submissionError.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = onAgainClick,
                enabled = !isSubmitting,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.5.dp, againColor.copy(alpha = if (isSubmitting) 0.35f else 0.75f)),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = againColor.copy(alpha = 0.08f),
                    contentColor = againColor
                ),
                contentPadding = PaddingValues(vertical = 14.dp, horizontal = 16.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(62.dp)
                    .minimumInteractiveComponentSize()
                    .testTag("review_again_button")
            ) {
                if (isSubmitting && submittingRating == AnkiReviewRating.AGAIN) {
                    CircularProgressIndicator(
                        color = againColor,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(20.dp)
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Replay,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(horizontalAlignment = Alignment.Start) {
                        Text(
                            text = "Again",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        if (!againInterval.isNullOrBlank()) {
                            Text(
                                text = againInterval,
                                style = MaterialTheme.typography.labelSmall,
                                color = againColor.copy(alpha = 0.85f)
                            )
                        }
                    }
                }
            }

            Button(
                onClick = onGoodClick,
                enabled = !isSubmitting,
                shape = RoundedCornerShape(20.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = goodColor,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                contentPadding = PaddingValues(vertical = 14.dp, horizontal = 16.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(62.dp)
                    .minimumInteractiveComponentSize()
                    .testTag("review_good_button")
            ) {
                if (isSubmitting && submittingRating == AnkiReviewRating.GOOD) {
                    CircularProgressIndicator(
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(20.dp)
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(horizontalAlignment = Alignment.Start) {
                        Text(
                            text = "Good",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        if (!goodInterval.isNullOrBlank()) {
                            Text(
                                text = goodInterval,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.85f)
                            )
                        }
                    }
                }
            }
        }
    }
}
