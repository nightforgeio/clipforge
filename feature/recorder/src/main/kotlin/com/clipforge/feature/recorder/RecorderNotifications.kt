package com.clipforge.feature.recorder

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.clipforge.core.ui.R

object RecorderNotifications {
    const val CHANNEL_RECORDING = "cf_recording"
    const val CHANNEL_RESULT = "cf_result"
    const val ID_RECORDING = 4101
    const val ID_RESULT = 4102

    fun ensureChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL_RECORDING, ctx.getString(R.string.notif_channel_recording), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        nm.createNotificationChannel(NotificationChannel(CHANNEL_RESULT, ctx.getString(R.string.notif_channel_result), NotificationManager.IMPORTANCE_DEFAULT))
    }

    private fun action(ctx: Context, act: String, icon: Int, title: Int, code: Int) = NotificationCompat.Action.Builder(
        icon, ctx.getString(title),
        PendingIntent.getService(ctx, code, Intent(ctx, RecordingService::class.java).setAction(act), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
    ).build()

    private fun openApp(ctx: Context): PendingIntent? {
        val launch = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName) ?: return null
        return PendingIntent.getActivity(ctx, 0, launch, PendingIntent.FLAG_IMMUTABLE)
    }

    fun recording(ctx: Context, st: RecorderUiState, canPause: Boolean, hasReplay: Boolean): Notification {
        val b = NotificationCompat.Builder(ctx, CHANNEL_RECORDING)
            .setSmallIcon(R.drawable.cf_logo_mark)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(openApp(ctx))
            .setColor(ContextCompat.getColor(ctx, R.color.cf_notification))
        when (st.phase) {
            Phase.COUNTDOWN -> b.setContentTitle(ctx.getString(R.string.notif_starting)).setContentText(st.countdown.toString())
            Phase.PAUSED -> b.setContentTitle(ctx.getString(R.string.notif_paused)).setContentText(ctx.getString(R.string.notif_markers, st.markers))
            else -> {
                val title = if (st.replayMode) R.string.notif_replay_running else R.string.notif_recording
                b.setContentTitle(ctx.getString(title))
                    .setContentText(ctx.getString(R.string.notif_markers, st.markers))
                    .setUsesChronometer(true)
                    .setWhen(System.currentTimeMillis() - st.elapsedMs)
            }
        }
        if (st.phase == Phase.RECORDING || st.phase == Phase.PAUSED) {
            if (canPause) {
                if (st.phase == Phase.PAUSED) b.addAction(action(ctx, RecordingService.ACTION_RESUME, R.drawable.cf_ic_play, R.string.action_resume, 1))
                else b.addAction(action(ctx, RecordingService.ACTION_PAUSE, R.drawable.cf_ic_pause, R.string.action_pause, 2))
            }
            b.addAction(action(ctx, RecordingService.ACTION_STOP, R.drawable.cf_ic_stop, R.string.action_stop, 5))
            if (canPause) b.addAction(action(ctx, RecordingService.ACTION_MARKER, R.drawable.cf_ic_flag, R.string.action_marker, 3))
            if (hasReplay) b.addAction(action(ctx, RecordingService.ACTION_SAVE_REPLAY, R.drawable.cf_ic_replay, R.string.action_save_replay_short, 4))
            if (st.controlsHidden) b.addAction(action(ctx, RecordingService.ACTION_SHOW_CONTROLS, R.drawable.cf_ic_stat_record, R.string.overlay_show_controls, 6))
            else b.addAction(action(ctx, RecordingService.ACTION_HIDE_CONTROLS, R.drawable.cf_ic_hide, R.string.overlay_hide_controls, 7))
        }
        return b.build()
    }

    fun simple(ctx: Context, text: String): Notification =
        NotificationCompat.Builder(ctx, CHANNEL_RECORDING)
            .setSmallIcon(R.drawable.cf_logo_mark)
            .setContentTitle(ctx.getString(R.string.app_name_short))
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setColor(ContextCompat.getColor(ctx, R.color.cf_notification))
            .build()

    fun result(ctx: Context, title: String, text: String) {
        val n = NotificationCompat.Builder(ctx, CHANNEL_RESULT)
            .setSmallIcon(R.drawable.cf_logo_mark).setContentTitle(title).setContentText(text)
            .setAutoCancel(true).setContentIntent(openApp(ctx)).build()
        try { ctx.getSystemService(NotificationManager::class.java).notify(ID_RESULT, n) } catch (_: SecurityException) {}
    }
}
