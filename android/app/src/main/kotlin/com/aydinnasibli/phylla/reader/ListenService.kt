// Keeps listen mode going with the screen off or in other apps: a media
// notification with play, pause and sentence skipping, which headphones and
// the lock screen use too.
package com.aydinnasibli.phylla.reader

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import com.aydinnasibli.phylla.PhyllaApp
import com.aydinnasibli.phylla.MainActivity
import com.aydinnasibli.phylla.R

private const val CHANNEL = "listen"
private const val NOTIFICATION = 1
private const val ACTION = "action"

class ListenService : Service() {
    private var session: MediaSession? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = this
        val channel = NotificationChannel(CHANNEL, "Listening", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        session = MediaSession(this, "Phylla").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = Unit.also { listener?.resume() }
                override fun onPause() = Unit.also { listener?.pause() }
                override fun onStop() = Unit.also { listener?.stop() }
                override fun onSkipToNext() = Unit.also { listener?.skip(1) }
                override fun onSkipToPrevious() = Unit.also { listener?.skip(-1) }
            })
            isActive = true
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Android closes an app whose service doesn't show itself once started, even one about to end.
        show()
        val l = listener
        if (l == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent?.getStringExtra(ACTION)) {
            "toggle" -> l.toggle()
            "back" -> l.skip(-1)
            "on" -> l.skip(1)
            "stop" -> l.stop()
        }
        return START_NOT_STICKY
    }

    private fun show() {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0
        runCatching { ServiceCompat.startForeground(this, NOTIFICATION, notification(), type) }
    }

    private fun action(icon: Int, label: String, what: String): Notification.Action {
        val intent = Intent(this, ListenService::class.java).putExtra(ACTION, what)
        // Told apart by their number: extras don't make two intents different.
        val pending = PendingIntent.getService(this, what.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Action.Builder(Icon.createWithResource(this, icon), label, pending).build()
    }

    private fun notification(): Notification {
        val lib = PhyllaApp.get().lib
        val l = listener
        val book = l?.let { lib.getBook(it.id) }
        val playing = l?.playing == true
        val cover = book?.let { lib.library.coverFile(it) }?.let { f -> runCatching { BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = 2 }) }.getOrNull() }
        session?.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, book?.title ?: "Phylla")
                .putString(MediaMetadata.METADATA_KEY_ARTIST, book?.author ?: "")
                .apply { if (cover != null) putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, cover) }
                .build(),
        )
        session?.setPlaybackState(
            PlaybackState.Builder()
                .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP or
                        PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS,
                )
                .build(),
        )
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_listen)
            .setContentTitle(book?.title ?: "Phylla")
            .setContentText(book?.author)
            .setLargeIcon(cover)
            .setContentIntent(open)
            .setOngoing(playing)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(action(android.R.drawable.ic_media_previous, "Previous sentence", "back"))
            .addAction(if (playing) action(android.R.drawable.ic_media_pause, "Pause", "toggle") else action(android.R.drawable.ic_media_play, "Play", "toggle"))
            .addAction(action(android.R.drawable.ic_media_next, "Next sentence", "on"))
            .addAction(action(android.R.drawable.ic_menu_close_clear_cancel, "Stop", "stop"))
            .setStyle(Notification.MediaStyle().setMediaSession(session?.sessionToken).setShowActionsInCompactView(0, 1, 2))
            .build()
    }

    /** Swiped away from recent apps: the reader is gone, and so is the voice. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        listener?.stop()
        stopSelf()
    }

    override fun onDestroy() {
        if (running === this) running = null
        session?.release()
        session = null
        super.onDestroy()
    }

    companion object {
        /** What the notification's buttons act on. */
        var listener: Listener? = null
        private var running: ListenService? = null

        fun refresh() {
            running?.show()
        }

        fun end(context: Context) {
            listener = null
            context.stopService(Intent(context, ListenService::class.java))
        }
    }
}
