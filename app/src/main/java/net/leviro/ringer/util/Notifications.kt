package net.leviro.ringer.util

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import net.leviro.ringer.R
import net.leviro.ringer.alert.AlertActivity
import net.leviro.ringer.alert.StopAlertReceiver

/** Notification surfaces; audible alarm audio belongs to the service. */
object Notifications {
    /**
     * Android eats volume keys while a call rings: it silences the ringer and the current
     * notification sound, and no app sees the key. The alert channel therefore loops a silent
     * sound with these attributes; AlarmService stops the alert when that sound is cleared.
     * SPEECH tells it apart from the service's own player (SONIFICATION) and from clock apps.
     */
    val SILENCE_MARKER: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    fun isSilenceMarker(attributes: AudioAttributes): Boolean =
        attributes.usage == SILENCE_MARKER.usage && attributes.contentType == SILENCE_MARKER.contentType

    fun createChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.deleteNotificationChannel(Const.CHANNEL_ALERT_OLD)
        manager.createNotificationChannel(NotificationChannel(Const.CHANNEL_ALERT,
            context.getString(R.string.channel_alert_name), NotificationManager.IMPORTANCE_HIGH).apply {
            description = context.getString(R.string.channel_alert_desc)
            // Alarm usage plays through silent and vibrate modes, like the alert itself.
            // The name form survives resource id changes between app updates.
            val silence = context.resources.getResourceEntryName(R.raw.alert_silence)
            setSound(Uri.parse("android.resource://${context.packageName}/raw/$silence"), SILENCE_MARKER)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        })
        manager.createNotificationChannel(NotificationChannel(Const.CHANNEL_SERVICE,
            context.getString(R.string.channel_service_name), NotificationManager.IMPORTANCE_LOW).apply {
            description = context.getString(R.string.channel_service_desc)
            setSound(null, null)
            enableVibration(false)
        })
    }

    fun canUseFullScreenIntent(context: Context): Boolean = Build.VERSION.SDK_INT < 34 ||
        context.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()

    internal fun build(context: Context, call: AlarmController.CallAlert, waiting: Boolean,
                       fullScreen: Boolean, channel: String): Notification {
        createChannels(context)
        val open = PendingIntent.getActivity(context, 0,
            Intent(context, AlertActivity::class.java)
                .setData(Uri.parse("leviro://alert/${call.generation}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(Const.EXTRA_GENERATION, call.generation)
                .putExtra(Const.EXTRA_NAME, call.name)
                .putExtra(Const.EXTRA_NUMBER, call.number)
                .putExtra(Const.EXTRA_NOTE, call.note)
                .putExtra(Const.EXTRA_PHOTO, call.photoPath),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getBroadcast(context, 0,
            Intent(context, StopAlertReceiver::class.java).setAction(Const.ACTION_USER_STOP)
                .setData(Uri.parse("leviro://stop/${call.generation}"))
                .putExtra(Const.EXTRA_GENERATION, call.generation),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_ring)
            .setLargeIcon(PhotoStore.load(call.photoPath, 256))
            .setContentTitle(call.name.ifBlank { call.number.ifBlank { context.getString(R.string.alert_title) } })
            .setContentText(context.getString(if (waiting) R.string.engine_waiting else R.string.engine_alerting,
                call.delaySeconds))
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(if (channel == Const.CHANNEL_ALERT) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(waiting)
            .setContentIntent(open)
            .addAction(R.drawable.ic_ring, context.getString(R.string.engine_stop_alert), stop)
            .apply { if (fullScreen) setFullScreenIntent(open, true) }
            .build()
            .apply { if (!waiting) flags = flags or Notification.FLAG_INSISTENT }
    }

    internal fun postAlert(context: Context, call: AlarmController.CallAlert, waiting: Boolean, fullScreen: Boolean) {
        try {
            context.getSystemService(NotificationManager::class.java).notify(Const.NOTIF_ALERT,
                build(context, call, waiting, fullScreen, Const.CHANNEL_ALERT))
        } catch (e: SecurityException) {
            Log.w("LeviroRinger", "generation=${call.generation} notification denied")
        }
    }

    fun cancel(context: Context) {
        context.getSystemService(NotificationManager::class.java).apply {
            cancel(Const.NOTIF_ALERT)
            cancel(Const.NOTIF_SERVICE)
        }
    }
}
