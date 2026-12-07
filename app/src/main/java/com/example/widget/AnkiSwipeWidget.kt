package com.example.widget

import android.content.Context
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.Button
import androidx.glance.ButtonDefaults
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.example.MainActivity
import com.example.data.preferences.AppPreferencesRepository
import com.example.data.preferences.WidgetStudySnapshot

class AnkiSwipeWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val prefsRepository = AppPreferencesRepository(context.applicationContext)
        provideContent {
            val snapshot by prefsRepository.widgetSnapshot.collectAsState(
                initial = WidgetStudySnapshot()
            )
            GlanceTheme {
                WidgetContent(snapshot = snapshot)
            }
        }
    }

    @Composable
    private fun WidgetContent(snapshot: WidgetStudySnapshot) {
        val cardRadius = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            24.dp
        } else {
            20.dp
        }

        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .background(ColorProvider(Color(0xFFFAF6F0)))
                .cornerRadius(cardRadius)
                .padding(14.dp),
            verticalAlignment = Alignment.Vertical.Top
        ) {
            // Header: Selected deck + field indicator + Refresh button
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.Vertical.CenterVertically
            ) {
                Column(
                    modifier = GlanceModifier
                        .defaultWeight()
                        .clickable(actionStartActivity<MainActivity>())
                ) {
                    Text(
                        text = snapshot.deckName.ifBlank { "AnkiSwipe" },
                        style = TextStyle(
                            color = ColorProvider(Color(0xFF1B5E52)),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        maxLines = 1
                    )
                    if (!snapshot.isCompleted && snapshot.totalFields > 0) {
                        Text(
                            text = "${snapshot.fieldName} • ${snapshot.fieldIndex + 1}/${snapshot.totalFields}",
                            style = TextStyle(
                                color = ColorProvider(Color(0xFF5D5952)),
                                fontSize = 11.sp
                            ),
                            maxLines = 1
                        )
                    }
                }

                Spacer(modifier = GlanceModifier.width(8.dp))

                Button(
                    text = "Refresh",
                    onClick = actionRunCallback<RefreshWidgetAction>(),
                    colors = ButtonDefaults.buttonColors(
                        backgroundColor = ColorProvider(Color(0xFFEAE1D5)),
                        contentColor = ColorProvider(Color(0xFF1C1B18))
                    )
                )
            }

            Spacer(modifier = GlanceModifier.height(10.dp))

            // Main Field Card Surface
            Box(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .defaultWeight()
                    .background(ColorProvider(Color(0xFFFFFFFF)))
                    .cornerRadius(16.dp)
                    .padding(12.dp)
                    .clickable(actionStartActivity<MainActivity>()),
                contentAlignment = Alignment.Center
            ) {
                when {
                    !snapshot.statusMessage.isNullOrBlank() -> {
                        Text(
                            text = snapshot.statusMessage,
                            style = TextStyle(
                                color = ColorProvider(Color(0xFF5D5952)),
                                fontSize = 14.sp,
                                textAlign = TextAlign.Center
                            ),
                            maxLines = 4
                        )
                    }
                    snapshot.noteId <= 0L -> {
                        Text(
                            text = "Tap Refresh or open AnkiSwipe to load your due cards.",
                            style = TextStyle(
                                color = ColorProvider(Color(0xFF5D5952)),
                                fontSize = 14.sp,
                                textAlign = TextAlign.Center
                            ),
                            maxLines = 3
                        )
                    }
                    else -> {
                        Text(
                            text = snapshot.fieldValue.ifBlank { "(Empty field)" },
                            style = TextStyle(
                                color = ColorProvider(Color(0xFF1C1B18)),
                                fontSize = if (snapshot.fieldValue.length <= 24) 22.sp else 16.sp,
                                fontWeight = FontWeight.Medium,
                                textAlign = TextAlign.Center
                            ),
                            maxLines = 5
                        )
                    }
                }
            }

            if (snapshot.noteId > 0L && !snapshot.isCompleted) {
                Spacer(modifier = GlanceModifier.height(10.dp))

                // Prev / Next Field Navigation Row
                Row(
                    modifier = GlanceModifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Vertical.CenterVertically
                ) {
                    Button(
                        text = "Prev Field",
                        onClick = actionRunCallback<PreviousFieldWidgetAction>(),
                        enabled = snapshot.fieldIndex > 0,
                        colors = ButtonDefaults.buttonColors(
                            backgroundColor = ColorProvider(Color(0xFFF1EAE0)),
                            contentColor = ColorProvider(Color(0xFF1C1B18))
                        ),
                        modifier = GlanceModifier.defaultWeight()
                    )

                    Spacer(modifier = GlanceModifier.width(8.dp))

                    Button(
                        text = "Next Field",
                        onClick = actionRunCallback<NextFieldWidgetAction>(),
                        enabled = snapshot.fieldIndex < snapshot.totalFields - 1,
                        colors = ButtonDefaults.buttonColors(
                            backgroundColor = ColorProvider(Color(0xFFF1EAE0)),
                            contentColor = ColorProvider(Color(0xFF1C1B18))
                        ),
                        modifier = GlanceModifier.defaultWeight()
                    )
                }

                Spacer(modifier = GlanceModifier.height(8.dp))

                // Again / Good Review Row
                Row(
                    modifier = GlanceModifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Vertical.CenterVertically
                ) {
                    val againLabel = if (!snapshot.againInterval.isNullOrBlank()) {
                        "Again (${snapshot.againInterval})"
                    } else {
                        "Again"
                    }
                    val goodLabel = if (!snapshot.goodInterval.isNullOrBlank()) {
                        "Good (${snapshot.goodInterval})"
                    } else {
                        "Good"
                    }

                    Button(
                        text = againLabel,
                        onClick = actionRunCallback<AgainReviewWidgetAction>(),
                        colors = ButtonDefaults.buttonColors(
                            backgroundColor = ColorProvider(Color(0xFFFFDAD4)),
                            contentColor = ColorProvider(Color(0xFF8C1D18))
                        ),
                        modifier = GlanceModifier.defaultWeight()
                    )

                    Spacer(modifier = GlanceModifier.width(8.dp))

                    Button(
                        text = goodLabel,
                        onClick = actionRunCallback<GoodReviewWidgetAction>(),
                        colors = ButtonDefaults.buttonColors(
                            backgroundColor = ColorProvider(Color(0xFF1B5E52)),
                            contentColor = ColorProvider(Color(0xFFFFFFFF))
                        ),
                        modifier = GlanceModifier.defaultWeight()
                    )
                }
            }
        }
    }
}
