package com.example.widget

import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.action.ActionCallback
import com.example.data.ankidroid.AnkiReviewRating

class RefreshWidgetAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        AnkiSwipeWidgetSynchronizer.refreshFromAnkiDroid(context)
    }
}

class PreviousFieldWidgetAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        AnkiSwipeWidgetSynchronizer.stepField(context, delta = -1)
    }
}

class NextFieldWidgetAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        AnkiSwipeWidgetSynchronizer.stepField(context, delta = 1)
    }
}

class AgainReviewWidgetAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        AnkiSwipeWidgetSynchronizer.submitReview(context, AnkiReviewRating.AGAIN)
    }
}

class GoodReviewWidgetAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        AnkiSwipeWidgetSynchronizer.submitReview(context, AnkiReviewRating.GOOD)
    }
}
