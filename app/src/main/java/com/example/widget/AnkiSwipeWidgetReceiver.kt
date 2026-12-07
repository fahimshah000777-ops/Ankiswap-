package com.example.widget

import android.content.Context
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AnkiSwipeWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = AnkiSwipeWidget()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            AnkiSwipeWidgetSynchronizer.refreshFromAnkiDroid(context.applicationContext)
        }
    }
}
