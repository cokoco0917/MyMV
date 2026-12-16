package com.mymv.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.IBinder
import androidx.media3.common.Player

/** The detail page owns the player. Share it with system controls only while opted in. */
class BackgroundPlaybackService : Service(), Player.Listener {
    private lateinit var session: MediaSession
    private lateinit var manager: NotificationManager
    private var attached: Player? = null
    private val openApp by lazy {
        PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    companion object {
        private const val CHANNEL = "playback"
        private const val ID = 41
        // Accessed on the main thread. An outgoing episode cannot stop its replacement.
        private var owner: Player? = null
        private var title = ""
        private var running: BackgroundPlaybackService? = null

        fun connect(context: Context, player: Player, name: String): Boolean {
            if (owns(player)) return true
            owner = player
            title = name
            return try {
                running?.attach(player)
                    ?: context.startForegroundService(Intent(context, BackgroundPlaybackService::class.java))
                true
            } catch (_: RuntimeException) {
                owner = null
                false
            }
        }

        fun owns(player: Player) = owner === player

        fun disconnect(context: Context, player: Player) {
            if (!owns(player)) return
            owner = null
            title = ""
            running?.detach()
            context.stopService(Intent(context, BackgroundPlaybackService::class.java))
        }
    }

    override fun onBind(intent: Intent): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "后台播放", NotificationManager.IMPORTANCE_LOW))
        session = MediaSession(this, "MyMV").apply {
            setSessionActivity(openApp)
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { attached?.play() }
                override fun onPause() { attached?.pause() }
                override fun onStop() { attached?.pause() }
            })
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val player = owner
        if (player == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        attach(player)
        when (intent?.action) {
            "pause" -> player.pause()
            "play" -> player.play()
        }
        return START_NOT_STICKY
    }

    private fun attach(player: Player) {
        if (attached !== player) {
            detach()
            running = this
            attached = player
            player.addListener(this)
            session.setMetadata(MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title).build())
            session.isActive = true
        }
        publish(player)
    }

    private fun detach() {
        attached?.removeListener(this)
        attached = null
        session.isActive = false
        if (running === this) running = null
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (player === attached && events.containsAny(
                Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED,
                Player.EVENT_PLAYBACK_PARAMETERS_CHANGED, Player.EVENT_POSITION_DISCONTINUITY
            )) publish(player)
    }

    private fun publish(player: Player) {
        val playing = player.playWhenReady && player.playbackState != Player.STATE_ENDED && player.playerError == null
        val state = when {
            !playing -> PlaybackState.STATE_PAUSED
            player.isPlaying -> PlaybackState.STATE_PLAYING
            else -> PlaybackState.STATE_BUFFERING
        }
        session.setPlaybackState(PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE)
            .setState(state, PlaybackState.PLAYBACK_POSITION_UNKNOWN,
                if (playing) player.playbackParameters.speed else 0f)
            .build())
        val action = PendingIntent.getService(this, 1, Intent(this, javaClass)
            .setAction(if (playing) "pause" else "play"), PendingIntent.FLAG_IMMUTABLE)
        val icon = if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title)
            .setContentText(if (playing) "MyMV · 播放中" else "MyMV · 已暂停")
            .setOnlyAlertOnce(true).setShowWhen(false).setContentIntent(openApp)
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0))
            .addAction(Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this, icon), if (playing) "暂停" else "继续", action).build())
            .build()
        startForeground(ID, notification)
    }

    override fun onDestroy() {
        if (owner === attached) owner = null
        detach()
        session.release()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
