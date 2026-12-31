package uk.co.aaronburt.nowthen.engine

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import uk.co.aaronburt.nowthen.App
import uk.co.aaronburt.nowthen.R
import uk.co.aaronburt.nowthen.model.Action

/** Plays one sound at full alarm volume, then puts the volume back. */
object Sounds {
    private const val NOTIFICATION = 2
    private const val LONGEST_SECONDS = 600
    private val main = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var oldVolume = 0
    private var stopper: Runnable? = null

    @Synchronized
    fun play(context: Context, action: Action.Sound, title: String) {
        val app = context.applicationContext
        stop(app)
        val type = when (action.sound) {
            Action.Sound.Kind.ALARM -> RingtoneManager.TYPE_ALARM
            Action.Sound.Kind.RINGTONE -> RingtoneManager.TYPE_RINGTONE
            Action.Sound.Kind.NOTIFICATION -> RingtoneManager.TYPE_NOTIFICATION
        }
        val uri = RingtoneManager.getActualDefaultRingtoneUri(app, type)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: error("this phone has no sound set")
        val seconds = if (action.seconds <= 0) LONGEST_SECONDS else action.seconds
        val next = MediaPlayer()
        try {
            next.setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
            )
            next.setDataSource(app, uri)
            next.isLooping = true
            next.setWakeMode(app, PowerManager.PARTIAL_WAKE_LOCK)
            next.prepare()
        } catch (e: Exception) {
            next.release()
            throw e
        }
        val audio = app.getSystemService(AudioManager::class.java)
        oldVolume = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        audio.setStreamVolume(AudioManager.STREAM_ALARM, audio.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0)
        next.start()
        player = next
        stopper = Runnable { stop(app) }.also { main.postDelayed(it, seconds * 1000L) }

        val stop = PendingIntent.getBroadcast(app, 0, Intent(app, StopSoundReceiver::class.java), PendingIntent.FLAG_IMMUTABLE)
        app.getSystemService(NotificationManager::class.java).notify(
            NOTIFICATION,
            NotificationCompat.Builder(app, App.CHANNEL_RULES)
                .setSmallIcon(R.drawable.ic_stat).setContentTitle(title).setContentText("Playing a loud sound")
                .setOngoing(true).setSilent(true).setContentIntent(stop).addAction(0, "Stop", stop).build(),
        )
    }

    @Synchronized
    fun stop(context: Context) {
        val playing = player ?: return
        player = null
        stopper?.let(main::removeCallbacks)
        runCatching { playing.stop() }
        playing.release()
        context.getSystemService(AudioManager::class.java).setStreamVolume(AudioManager.STREAM_ALARM, oldVolume, 0)
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION)
    }
}

class StopSoundReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Sounds.stop(context.applicationContext)
}
