package com.clipforge.feature.recorder

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.clipforge.core.data.formatDuration
import com.clipforge.core.ui.R

class ClipForgeWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        WidgetUpdater.update(context, force = true)
    }
}

object WidgetUpdater {
    @Volatile private var lastSignature = ""
    @Volatile private var lastAt = 0L

    @Synchronized
    fun update(context: Context, force: Boolean = false) {
        val st = RecorderBus.state.value
        val sig = "${st.phase}:${st.elapsedMs / 10_000}:${st.markers}"
        val now = System.currentTimeMillis()
        if (!force && sig == lastSignature && now - lastAt < 10_000L) return
        lastSignature = sig; lastAt = now
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(ComponentName(context, ClipForgeWidgetProvider::class.java))
        if (ids.isEmpty()) return

        val views = RemoteViews(context.packageName, com.clipforge.feature.recorder.R.layout.widget_clipforge)
        val active = st.phase != Phase.IDLE && st.phase != Phase.STOPPING
        val statusText = when (st.phase) {
            Phase.RECORDING -> "● " + formatDuration(st.elapsedMs)
            Phase.PAUSED -> context.getString(R.string.action_pause)
            Phase.COUNTDOWN -> context.getString(R.string.notif_starting)
            Phase.STOPPING -> context.getString(R.string.rec_saving)
            Phase.IDLE -> context.getString(R.string.widget_ready)
        }
        views.setTextViewText(com.clipforge.feature.recorder.R.id.widget_status, statusText)
        views.setViewVisibility(com.clipforge.feature.recorder.R.id.widget_stop, if (active) android.view.View.VISIBLE else android.view.View.GONE)

        val recordIntent = if (active) context.packageManager.getLaunchIntentForPackage(context.packageName)
            else Intent(context, RecordRequestActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (recordIntent != null) {
            views.setOnClickPendingIntent(com.clipforge.feature.recorder.R.id.widget_record, PendingIntent.getActivity(context, 501, recordIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        }
        views.setTextViewText(com.clipforge.feature.recorder.R.id.widget_record, context.getString(if (active) R.string.widget_open else R.string.widget_record))

        val shotIntent = Intent(context, ScreenshotRequestActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        views.setOnClickPendingIntent(com.clipforge.feature.recorder.R.id.widget_shot, PendingIntent.getActivity(context, 502, shotIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))

        val stopIntent = Intent(context, RecordingService::class.java).setAction(RecordingService.ACTION_STOP)
        views.setOnClickPendingIntent(com.clipforge.feature.recorder.R.id.widget_stop, PendingIntent.getService(context, 503, stopIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        manager.updateAppWidget(ids, views)
    }
}
