package me.zhanghai.android.files.viewer.media

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaMetadata
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.IBinder
import me.zhanghai.android.files.R

class MediaPlaybackService : Service() {
    companion object {
        private const val CHANNEL_ID = "media_playback"
        private const val NOTIFICATION_ID = 4001
        private const val ACTION_PREV = "me.zhanghai.android.files.media.PREV"
        private const val ACTION_PLAY_PAUSE = "me.zhanghai.android.files.media.PLAY_PAUSE"
        private const val ACTION_NEXT = "me.zhanghai.android.files.media.NEXT"
        private const val ACTION_STOP = "me.zhanghai.android.files.media.STOP"
    }

    enum class RepeatMode { NO_REPEAT, REPEAT_ONE, REPEAT_ALL }
    data class Track(val uri: Uri, val name: String, val mime: String)

    interface Listener {
        fun onTrackChanged(index: Int, track: Track)
        fun onPrepared(durationMs: Int)
        fun onPlaybackStateChanged(isPlaying: Boolean)
        fun onError()
    }

    interface ExternalController {
        fun onPlay()
        fun onPause()
        fun onSkipToNext()
        fun onSkipToPrevious()
        fun onSeekTo(posMs: Int)
        fun onStop()
    }

    inner class LocalBinder : Binder() {
        fun getService(): MediaPlaybackService = this@MediaPlaybackService
    }

    private val binder = LocalBinder()
    private var mediaPlayer: MediaPlayer? = null
    private lateinit var mediaSession: MediaSession
    private lateinit var notificationManager: NotificationManager

    var playlist: List<Track> = emptyList()
        private set
    var currentIndex: Int = 0
        private set
    var repeatMode: RepeatMode = RepeatMode.NO_REPEAT
        set(value) {
            field = value
            updateNotificationAndSession()
        }
    var appVolume: Float = 1.0f
        set(value) {
            field = value.coerceIn(0f, 1f)
            try {
                mediaPlayer?.setVolume(field, field)
            } catch (_: IllegalStateException) {}
        }
    var isPrepared: Boolean = false
        private set
    var listener: Listener? = null
    var externalController: ExternalController? = null

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        ensureChannel()
        mediaSession = MediaSession(this, "FilesMediaSession").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() {
                    externalController?.onPlay() ?: startPlayback()
                }

                override fun onPause() {
                    externalController?.onPause() ?: pausePlayback()
                }

                override fun onSkipToNext() {
                    externalController?.onSkipToNext() ?: skipToNext()
                }

                override fun onSkipToPrevious() {
                    externalController?.onSkipToPrevious() ?: skipToPrevious()
                }

                override fun onSeekTo(pos: Long) {
                    externalController?.onSeekTo(pos.toInt()) ?: seekTo(pos.toInt())
                }

                override fun onStop() {
                    externalController?.onStop() ?: stopPlaybackAndService()
                }
            })
            isActive = true
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PREV -> externalController?.onSkipToPrevious() ?: skipToPrevious()
            ACTION_PLAY_PAUSE -> {
                val ext = externalController
                if (ext != null) {
                    if (externalPlaying) ext.onPause() else ext.onPlay()
                } else {
                    if (isPlaying()) pausePlayback() else startPlayback()
                }
            }
            ACTION_NEXT -> externalController?.onSkipToNext() ?: skipToNext()
            ACTION_STOP -> externalController?.onStop() ?: stopPlaybackAndService()
        }
        return START_NOT_STICKY
    }

    private var externalTrack: Track? = null
    private var externalPlaying: Boolean = false
    private var externalPosMs: Int = 0
    private var externalDurMs: Int = 0

    fun updateExternalSession(track: Track, isPlaying: Boolean, posMs: Int, durMs: Int) {
        externalTrack = track
        externalPlaying = isPlaying
        externalPosMs = posMs
        externalDurMs = durMs
        updateNotificationAndSession()
    }

    fun clearExternalSession() {
        externalController = null
        externalTrack = null
    }

    override fun onDestroy() {
        releasePlayer()
        mediaSession.isActive = false
        mediaSession.release()
        super.onDestroy()
    }

    fun playPlaylist(tracks: List<Track>, startIndex: Int, seekPosMs: Int = 0) {
        if (tracks.isEmpty()) return
        playlist = tracks
        playTrackAt(startIndex.coerceIn(0, tracks.lastIndex), seekPosMs)
    }

    fun playTrackAt(index: Int, seekPosMs: Int = 0) {
        if (playlist.isEmpty()) return
        currentIndex = index.coerceIn(0, playlist.lastIndex)
        val track = playlist[currentIndex]
        isPrepared = false
        releasePlayer()
        listener?.onTrackChanged(currentIndex, track)

        try {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                setDataSource(this@MediaPlaybackService, track.uri)
                setOnPreparedListener { player ->
                    isPrepared = true
                    player.setVolume(appVolume, appVolume)
                    if (seekPosMs > 0) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            player.seekTo(seekPosMs.toLong(), MediaPlayer.SEEK_CLOSEST)
                        } else {
                            player.seekTo(seekPosMs)
                        }
                    }
                    player.start()
                    val dur = player.duration.coerceAtLeast(0)
                    listener?.onPrepared(dur)
                    listener?.onPlaybackStateChanged(true)
                    updateNotificationAndSession()
                }
                setOnCompletionListener { onTrackCompleted() }
                setOnErrorListener { _, _, _ ->
                    isPrepared = false
                    listener?.onError()
                    true
                }
                prepareAsync()
            }
            mediaPlayer = mp
            updateNotificationAndSession()
        } catch (_: Exception) {
            isPrepared = false
            listener?.onError()
        }
    }

    private fun onTrackCompleted() {
        when (repeatMode) {
            RepeatMode.NO_REPEAT -> {
                // Playback is done: release the player and remove the foreground service and its
                // persistent notification instead of leaving them behind.
                stopPlaybackAndService()
            }
            RepeatMode.REPEAT_ONE -> {
                seekTo(0)
                startPlayback()
            }
            RepeatMode.REPEAT_ALL -> {
                if (playlist.size > 1) {
                    playTrackAt((currentIndex + 1) % playlist.size)
                } else {
                    seekTo(0)
                    startPlayback()
                }
            }
        }
    }

    fun startPlayback() {
        if (!isPrepared) return
        try {
            mediaPlayer?.start()
            listener?.onPlaybackStateChanged(true)
            updateNotificationAndSession()
        } catch (_: IllegalStateException) {}
    }

    fun pausePlayback() {
        if (!isPrepared) return
        try {
            if (mediaPlayer?.isPlaying == true) {
                mediaPlayer?.pause()
            }
            listener?.onPlaybackStateChanged(false)
            updateNotificationAndSession()
        } catch (_: IllegalStateException) {}
    }

    fun seekTo(posMs: Int) {
        if (!isPrepared) return
        try {
            mediaPlayer?.seekTo(posMs.coerceAtLeast(0))
            updateNotificationAndSession()
        } catch (_: IllegalStateException) {}
    }

    fun skipToNext() {
        if (playlist.size > 1) {
            playTrackAt((currentIndex + 1) % playlist.size)
        }
    }

    fun skipToPrevious() {
        if (playlist.size > 1) {
            val prev = if (currentIndex > 0) currentIndex - 1 else playlist.lastIndex
            playTrackAt(prev)
        } else if (isPrepared) {
            seekTo(0)
        }
    }

    fun isPlaying(): Boolean = try {
        isPrepared && mediaPlayer?.isPlaying == true
    } catch (_: IllegalStateException) {
        false
    }

    fun currentPosition(): Int = try {
        if (isPrepared) mediaPlayer?.currentPosition ?: 0 else 0
    } catch (_: IllegalStateException) {
        0
    }

    fun duration(): Int = try {
        if (isPrepared) mediaPlayer?.duration?.coerceAtLeast(0) ?: 0 else 0
    } catch (_: IllegalStateException) {
        0
    }

    fun stopPlaybackAndService() {
        clearExternalSession()
        releasePlayer()
        isPrepared = false
        listener?.onPlaybackStateChanged(false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    private fun releasePlayer() {
        try {
            mediaPlayer?.release()
        } catch (_: Exception) {}
        mediaPlayer = null
    }

    private fun ensureChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.media_viewer_notification_channel),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            setShowBadge(false)
        }
        notificationManager.createNotificationChannel(channel)
    }

    private fun updateNotificationAndSession() {
        val extTrack = externalTrack
        val track = extTrack ?: playlist.getOrNull(currentIndex) ?: return
        val playing = if (extTrack != null) externalPlaying else isPlaying()
        val pos = (if (extTrack != null) externalPosMs else currentPosition()).toLong()
        val dur = (if (extTrack != null) externalDurMs else duration()).toLong()

        mediaSession.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, track.name)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, getString(R.string.app_name))
                .putLong(MediaMetadata.METADATA_KEY_DURATION, dur)
                .build()
        )
        val actions = PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_SKIP_TO_PREVIOUS or
            PlaybackState.ACTION_SKIP_TO_NEXT or
            PlaybackState.ACTION_SEEK_TO or
            PlaybackState.ACTION_STOP
        mediaSession.setPlaybackState(
            PlaybackState.Builder()
                .setActions(actions)
                .setState(
                    if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    pos,
                    if (playing) 1f else 0f
                )
                .build()
        )

        val openIntent = Intent(this, MediaViewerActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            data = track.uri
            type = track.mime
            putExtra(MediaViewerActivity.EXTRA_FROM_NOTIFICATION, true)
            if (playlist.isNotEmpty()) {
                putParcelableArrayListExtra(
                    MediaViewerActivity.EXTRA_PLAYLIST_URIS,
                    ArrayList(playlist.map { it.uri })
                )
                putStringArrayListExtra(
                    MediaViewerActivity.EXTRA_PLAYLIST_NAMES,
                    ArrayList(playlist.map { it.name })
                )
                putStringArrayListExtra(
                    MediaViewerActivity.EXTRA_PLAYLIST_MIMES,
                    ArrayList(playlist.map { it.mime })
                )
                putExtra(MediaViewerActivity.EXTRA_PLAYLIST_INDEX, currentIndex)
            }
        }
        val contentPi = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        fun actionPi(action: String, req: Int): PendingIntent =
            PendingIntent.getService(
                this, req,
                Intent(this, MediaPlaybackService::class.java).setAction(action),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

        val playPauseIcon = if (playing) {
            android.R.drawable.ic_media_pause
        } else {
            android.R.drawable.ic_media_play
        }
        val playPauseTitle = getString(
            if (playing) R.string.media_viewer_pause else R.string.media_viewer_play
        )

        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.file_audio_icon)
            .setContentTitle(track.name)
            .setContentText(getString(R.string.app_name))
            .setContentIntent(contentPi)
            .setOngoing(playing)
            .setOnlyAlertOnce(true)
            .addAction(
                Notification.Action.Builder(
                    android.R.drawable.ic_media_previous,
                    getString(R.string.media_viewer_previous),
                    actionPi(ACTION_PREV, 1)
                ).build()
            )
            .addAction(
                Notification.Action.Builder(
                    playPauseIcon,
                    playPauseTitle,
                    actionPi(ACTION_PLAY_PAUSE, 2)
                ).build()
            )
            .addAction(
                Notification.Action.Builder(
                    android.R.drawable.ic_media_next,
                    getString(R.string.media_viewer_next),
                    actionPi(ACTION_NEXT, 3)
                ).build()
            )
            .addAction(
                Notification.Action.Builder(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    getString(R.string.stop),
                    actionPi(ACTION_STOP, 4)
                ).build()
            )
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(mediaSession.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }
}
