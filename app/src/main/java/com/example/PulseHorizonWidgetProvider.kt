package com.example

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/**
 * Native lightweight AppWidget providing direct 1-tap shortcuts to:
 * 1. Web Search
 * 2. Music Visualizer
 */
class PulseHorizonWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (appWidgetId in appWidgetIds) {
            updateAppWidget(context, appWidgetManager, appWidgetId)
        }
    }

    companion object {
        const val ACTION_WIDGET_SEARCH = "com.example.ACTION_WIDGET_SEARCH"
        const val ACTION_WIDGET_VISUALIZER = "com.example.ACTION_WIDGET_VISUALIZER"

        fun updateAppWidget(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int) {
            val views = RemoteViews(context.packageName, R.layout.widget_pulse_horizon)

            // Web Search shortcut
            val searchIntent = Intent(context, MainActivity::class.java).apply {
                action = ACTION_WIDGET_SEARCH
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val searchPendingIntent = PendingIntent.getActivity(
                context, 101, searchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_btn_search, searchPendingIntent)

            // Music Visualizer shortcut
            val visIntent = Intent(context, MainActivity::class.java).apply {
                action = ACTION_WIDGET_VISUALIZER
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val visPendingIntent = PendingIntent.getActivity(
                context, 102, visIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_btn_visualizer, visPendingIntent)

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }
}
