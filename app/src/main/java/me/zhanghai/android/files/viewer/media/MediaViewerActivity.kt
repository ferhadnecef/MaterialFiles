package me.zhanghai.android.files.viewer.media

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.ComponentName
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.res.Configuration
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.GestureDetector
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.SeekBar
import android.widget.Toast
import kotlin.math.abs
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.preference.PreferenceManager
import me.zhanghai.android.files.R
import me.zhanghai.android.files.app.AppActivity
import me.zhanghai.android.files.databinding.MediaViewerActivityBinding
import me.zhanghai.android.files.util.extraPath
import me.zhanghai.android.files.util.getColorByAttr
import me.zhanghai.android.files.util.startActivitySafe
import java.util.Locale

class MediaViewerActivity : AppActivity() {
    companion object {
        const val EXTRA_PLAYLIST_URIS = "extra_playlist_uris"
        const val EXTRA_PLAYLIST_NAMES = "extra_playlist_names"
        const val EXTRA_PLAYLIST_MIMES = "extra_playlist_mimes"
        const val EXTRA_PLAYLIST_INDEX = "extra_playlist_index"
        const val EXTRA_FROM_NOTIFICATION = "extra_from_notification"
        private const val STATE_CURRENT_INDEX = "state_current_index"
        private const val STATE_VIDEO_POSITION = "state_video_position"
        private const val STATE_REPEAT_MODE = "state_repeat_mode"
    }

    private enum class RepeatMode { NO_REPEAT, REPEAT_ONE, REPEAT_ALL }

    private data class PlaylistItem(val uri: Uri, val name: String, val mime: String)

    private lateinit var binding: MediaViewerActivityBinding
    private val handler = Handler(Looper.getMainLooper())

    private var playlist: List<PlaylistItem> = emptyList()
    private var currentIndex = 0
    private var repeatMode = RepeatMode.NO_REPEAT

    private var mediaService: MediaPlaybackService? = null
    private var serviceBound = false
    private var pendingAudioStartIndex: Int? = null
    private var videoMediaPlayer: MediaPlayer? = null
    private var currentVideoUri: Uri? = null
    private var isAudio = false
    private var isUserSeeking = false
    private var isPrepared = false
    private var controlsVisible = true
    private var handedOffVideoToService = false
    private var userWantsVideoPlaying = false
    private var videoLastPos = 0
    private var pendingVideoSeekMs = 0
    private var inPictureInPicture = false
    private var lastPiPPlaying = false
    private var appVolume = 1.0f
    private var appBrightness = -1.0f

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val s = (service as MediaPlaybackService.LocalBinder).getService()
            mediaService = s
            s.appVolume = appVolume
            s.repeatMode = when (repeatMode) {
                RepeatMode.NO_REPEAT -> MediaPlaybackService.RepeatMode.NO_REPEAT
                RepeatMode.REPEAT_ONE -> MediaPlaybackService.RepeatMode.REPEAT_ONE
                RepeatMode.REPEAT_ALL -> MediaPlaybackService.RepeatMode.REPEAT_ALL
            }
            s.listener = serviceListener
            if (!isAudio) {
                s.externalController = videoExternalController
                val cur = playlist.getOrNull(currentIndex)
                if (cur != null && isPrepared) {
                    s.updateExternalSession(
                        MediaPlaybackService.Track(cur.uri, cur.name, cur.mime),
                        binding.videoView.isPlaying,
                        binding.videoView.currentPosition,
                        binding.videoView.duration.coerceAtLeast(0)
                    )
                }
            }
            serviceBound = true

            val pendingIdx = pendingAudioStartIndex
            if (pendingIdx != null && isAudio) {
                pendingAudioStartIndex = null
                val alreadyPlaying = s.isPrepared && s.playlist.isNotEmpty() &&
                    pendingIdx in s.playlist.indices &&
                    s.playlist[pendingIdx].uri == playlist[pendingIdx].uri
                if (alreadyPlaying) {
                    syncAudioUiFromService(s)
                } else {
                    s.playPlaylist(
                        playlist.map { MediaPlaybackService.Track(it.uri, it.name, it.mime) },
                        pendingIdx
                    )
                }
            } else if (s.isPrepared && s.playlist.isNotEmpty() && isAudio) {
                syncAudioUiFromService(s)
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            mediaService?.listener = null
            mediaService = null
            serviceBound = false
        }
    }

    private val serviceListener = object : MediaPlaybackService.Listener {
        override fun onTrackChanged(index: Int, track: MediaPlaybackService.Track) {
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                currentIndex = index
                supportActionBar?.title = track.name
                binding.audioTitleText.text = track.name
                binding.seekBar.progress = 0
                binding.positionText.text = "00:00"
                binding.durationText.text = "00:00"
            }
        }

        override fun onPrepared(durationMs: Int) {
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                isPrepared = true
                binding.seekBar.max = durationMs
                binding.durationText.text = formatTime(durationMs)
                updatePlayPauseIcon()
            }
        }

        override fun onPlaybackStateChanged(isPlaying: Boolean) {
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                updatePlayPauseIcon()
            }
        }

        override fun onError() {
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                Toast.makeText(this@MediaViewerActivity, R.string.media_viewer_error, Toast.LENGTH_LONG).show()
            }
        }
    }

    private val videoExternalController = object : MediaPlaybackService.ExternalController {
        override fun onPlay() {
            runOnUiThread {
                startPlayback()
                updatePlayPauseIcon()
            }
        }

        override fun onPause() {
            runOnUiThread {
                pausePlayback()
                updatePlayPauseIcon()
            }
        }

        override fun onSkipToNext() {
            runOnUiThread {
                if (playlist.size > 1) playItemAt((currentIndex + 1) % playlist.size)
            }
        }

        override fun onSkipToPrevious() {
            runOnUiThread {
                if (playlist.size > 1) {
                    val prev = if (currentIndex > 0) currentIndex - 1 else playlist.lastIndex
                    playItemAt(prev)
                } else if (isPrepared) {
                    seekToPos(0)
                }
            }
        }

        override fun onSeekTo(posMs: Int) {
            runOnUiThread { seekToPos(posMs) }
        }

        override fun onStop() {
            runOnUiThread {
                mediaService?.clearExternalSession()
                mediaService?.stopPlaybackAndService()
                finish()
            }
        }
    }

    private fun syncVideoCapsule() {
        if (isAudio || !isPrepared) return
        val cur = playlist.getOrNull(currentIndex) ?: return
        val s = mediaService ?: return
        s.externalController = videoExternalController
        s.updateExternalSession(
            MediaPlaybackService.Track(cur.uri, cur.name, cur.mime),
            binding.videoView.isPlaying,
            binding.videoView.currentPosition,
            binding.videoView.duration.coerceAtLeast(0)
        )
    }

    private val hideControlsRunnable = Runnable {
        if (controlsVisible && !isAudio && isLandscape()) {
            setControlsVisible(false)
        }
    }

    private val hideSeekOverlayRunnable = Runnable {
        binding.seekOverlayText.isVisible = false
    }

    private val progressUpdater = object : Runnable {
        override fun run() {
            if (isPrepared && !isUserSeeking) {
                val pos = currentPos()
                val dur = currentDur()
                if (!isAudio && isPlayingNow() && pos > 0) {
                    videoLastPos = pos
                }
                if (dur > 0) {
                    binding.seekBar.max = dur
                    binding.seekBar.progress = pos
                    binding.positionText.text = formatTime(pos)
                    binding.durationText.text = formatTime(dur)
                }
                updatePlayPauseIcon()
            }
            handler.postDelayed(this, 300)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = MediaViewerActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        buildPlaylistFromIntent()
        if (playlist.isEmpty()) {
            Toast.makeText(this, R.string.media_viewer_error, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        var restoredVideoPosition = 0
        if (savedInstanceState != null) {
            val savedIndex = savedInstanceState.getInt(STATE_CURRENT_INDEX, currentIndex)
            currentIndex = savedIndex.coerceIn(0, playlist.lastIndex)
            restoredVideoPosition = savedInstanceState
                .getInt(STATE_VIDEO_POSITION, 0)
                .coerceAtLeast(0)
            val savedRepeatMode = savedInstanceState.getString(STATE_REPEAT_MODE)
            repeatMode = RepeatMode.values().firstOrNull { it.name == savedRepeatMode }
                ?: repeatMode
        }

        val prefs = PreferenceManager.getDefaultSharedPreferences(this)
        appVolume = prefs.getFloat("media_player_volume", 1.0f).coerceIn(0f, 1f)
        appBrightness = prefs.getFloat("media_player_brightness", -1.0f)
        if (appBrightness in 0.05f..1.0f) {
            applyAppBrightness()
        }

        val serviceIntent = Intent(this, MediaPlaybackService::class.java)
        startService(serviceIntent)
        bindService(serviceIntent, serviceConnection, Context.BIND_AUTO_CREATE)

        val gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (!isAudio) {
                    setControlsVisible(!controlsVisible)
                }
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (!isPrepared) return true
                val forward = e.x > binding.rootContainer.width / 2f
                seekBy(if (forward) 10_000 else -10_000)
                return true
            }
        })

        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var isVerticalDrag = false
        var dragRightSide = false
        var startVolume = appVolume
        var startBrightness = 0.5f

        binding.rootContainer.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    isVerticalDrag = false
                    startVolume = appVolume
                    startBrightness = if (appBrightness in 0.05f..1.0f) appBrightness else 0.5f
                    gestureDetector.onTouchEvent(event)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!isVerticalDrag) {
                        val dx = abs(event.x - downX)
                        val dy = abs(event.y - downY)
                        if (dy > touchSlop && dy > dx * 1.3f) {
                            isVerticalDrag = true
                            dragRightSide = downX >= binding.rootContainer.width / 2f
                        }
                    }
                    if (isVerticalDrag) {
                        val h = binding.rootContainer.height.coerceAtLeast(1)
                        val delta = (downY - event.y) / (h * 0.6f)
                        if (dragRightSide) {
                            appVolume = (startVolume + delta).coerceIn(0f, 1f)
                            applyAppVolume()
                            showOverlay("${(appVolume * 100).toInt()}% 🔊")
                        } else if (!isAudio) {
                            appBrightness = (startBrightness + delta).coerceIn(0.05f, 1f)
                            applyAppBrightness()
                            showOverlay("${(appBrightness * 100).toInt()}% ☀")
                        }
                        return@setOnTouchListener true
                    }
                    gestureDetector.onTouchEvent(event)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (isVerticalDrag) {
                        isVerticalDrag = false
                        PreferenceManager.getDefaultSharedPreferences(this).edit()
                            .putFloat("media_player_volume", appVolume)
                            .putFloat("media_player_brightness", appBrightness)
                            .apply()
                        scheduleOverlayHide()
                        return@setOnTouchListener true
                    }
                    gestureDetector.onTouchEvent(event)
                }
                else -> gestureDetector.onTouchEvent(event)
            }
            true
        }

        binding.playPauseButton.setOnClickListener {
            if (!isPrepared) return@setOnClickListener
            if (isPlayingNow()) {
                pausePlayback()
            } else {
                startPlayback()
            }
            updatePlayPauseIcon()
            scheduleAutoHideIfNeeded()
        }

        binding.prevButton.setOnClickListener {
            if (playlist.size > 1) {
                val prev = if (currentIndex > 0) currentIndex - 1 else playlist.lastIndex
                playItemAt(prev)
            } else if (isPrepared) {
                seekToPos(0)
            }
        }

        binding.nextButton.setOnClickListener {
            if (playlist.size > 1) {
                val next = (currentIndex + 1) % playlist.size
                playItemAt(next)
            }
        }

        binding.repeatButton.setOnClickListener {
            repeatMode = when (repeatMode) {
                RepeatMode.NO_REPEAT -> RepeatMode.REPEAT_ALL
                RepeatMode.REPEAT_ALL -> RepeatMode.REPEAT_ONE
                RepeatMode.REPEAT_ONE -> RepeatMode.NO_REPEAT
            }
            updateRepeatButton()
            mediaService?.repeatMode = when (repeatMode) {
                RepeatMode.NO_REPEAT -> MediaPlaybackService.RepeatMode.NO_REPEAT
                RepeatMode.REPEAT_ONE -> MediaPlaybackService.RepeatMode.REPEAT_ONE
                RepeatMode.REPEAT_ALL -> MediaPlaybackService.RepeatMode.REPEAT_ALL
            }
            val msgRes = when (repeatMode) {
                RepeatMode.NO_REPEAT -> R.string.media_viewer_repeat_none
                RepeatMode.REPEAT_ONE -> R.string.media_viewer_repeat_one
                RepeatMode.REPEAT_ALL -> R.string.media_viewer_repeat_all
            }
            Toast.makeText(this, msgRes, Toast.LENGTH_SHORT).show()
        }

        binding.seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    binding.positionText.text = formatTime(progress)
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                isUserSeeking = true
                handler.removeCallbacks(hideControlsRunnable)
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                isUserSeeking = false
                if (isPrepared) {
                    seekToPos(seekBar?.progress ?: 0)
                }
                scheduleAutoHideIfNeeded()
            }
        })

        updateRepeatButton()
        playItemAt(currentIndex, restoredVideoPosition)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        buildPlaylistFromIntent()
        if (playlist.isEmpty()) {
            Toast.makeText(this, R.string.media_viewer_error, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        val s = mediaService
        val target = playlist[currentIndex]
        val isVideo = !target.mime.startsWith("audio/")
        if (isVideo) {
            if (currentVideoUri == target.uri) {
                // Already playing/restoring this video (including a service handoff); don't
                // restart it from the beginning.
                return
            }
            if (handedOffVideoToService) {
                handedOffVideoToService = false
                s?.stopPlaybackAndService()
            }
            playItemAt(currentIndex)
            return
        }
        if (s != null && s.isPrepared && s.playlist.isNotEmpty() &&
            s.currentIndex in s.playlist.indices &&
            s.playlist[s.currentIndex].uri == target.uri
        ) {
            syncAudioUiFromService(s)
            return
        }
        playItemAt(currentIndex)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (inPictureInPicture) return
        if (!isAudio && newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            scheduleAutoHideIfNeeded()
        } else {
            setControlsVisible(true)
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (shouldEnterPictureInPicture()) {
            // Hide the overlay controls so only the video shows in the PiP window.
            setControlsVisible(false)
            enterPictureInPictureMode(PictureInPictureParams.Builder().build())
        }
    }

    private fun shouldEnterPictureInPicture(): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) &&
            !isAudio && isPrepared && userWantsVideoPlaying && !inPictureInPicture
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPictureInPicture = isInPictureInPictureMode
        if (isInPictureInPictureMode) {
            lastPiPPlaying = false
            setControlsVisible(false)
            updatePictureInPictureActions()
        } else if (isPrepared && !isAudio) {
            setControlsVisible(true)
        }
    }

    private fun updatePictureInPictureActions() {
        if (!inPictureInPicture) return
        val playing = isPlayingNow()
        if (playing == lastPiPPlaying) return
        lastPiPPlaying = playing
        val iconRes = if (playing) R.drawable.media_pause_24dp else R.drawable.media_play_24dp
        val label = getString(if (playing) R.string.media_viewer_pause else R.string.media_viewer_play)
        val action = RemoteAction(
            Icon.createWithResource(this, iconRes),
            label,
            label,
            PendingIntent.getService(
                this, 100,
                Intent(this, MediaPlaybackService::class.java)
                    .setAction(MediaPlaybackService.ACTION_PLAY_PAUSE),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        )
        setPictureInPictureParams(PictureInPictureParams.Builder().setActions(listOf(action)).build())
    }

    private fun buildPlaylistFromIntent() {
        @Suppress("DEPRECATION")
        val uris = intent.getParcelableArrayListExtra<Uri>(EXTRA_PLAYLIST_URIS)
        val names = intent.getStringArrayListExtra(EXTRA_PLAYLIST_NAMES)
        val mimes = intent.getStringArrayListExtra(EXTRA_PLAYLIST_MIMES)
        val idx = intent.getIntExtra(EXTRA_PLAYLIST_INDEX, 0)

        if (!uris.isNullOrEmpty() && names != null && mimes != null &&
            uris.size == names.size && uris.size == mimes.size
        ) {
            val items = ArrayList<PlaylistItem>(uris.size)
            for (i in uris.indices) {
                val uri = uris[i]
                if (!isSupportedMediaUri(uri)) continue
                items.add(PlaylistItem(uri, names[i], mimes[i]))
            }
            if (items.isNotEmpty()) {
                playlist = items
                currentIndex = idx.coerceIn(0, playlist.lastIndex)
                return
            }
        }

        val singleUri = intent.data
        if (singleUri == null || !isSupportedMediaUri(singleUri)) {
            playlist = emptyList()
            currentIndex = 0
            return
        }
        val mime = intent.type ?: "*/*"
        val name = intent.extraPath?.fileName?.toString()
            ?: singleUri.lastPathSegment
            ?: getString(R.string.media_viewer_title)
        playlist = listOf(PlaylistItem(singleUri, name, mime))
        currentIndex = 0
    }

    private fun isSupportedMediaUri(uri: Uri?): Boolean {
        val scheme = uri?.scheme ?: return false
        return scheme == ContentResolver.SCHEME_CONTENT ||
            scheme == ContentResolver.SCHEME_FILE ||
            scheme == "http" ||
            scheme == "https"
    }

    private fun syncAudioUiFromService(s: MediaPlaybackService) {
        if (playlist.isEmpty()) return
        val idx = s.currentIndex.coerceIn(0, playlist.lastIndex)
        currentIndex = idx
        isAudio = true
        isPrepared = true
        val name = s.playlist.getOrNull(idx)?.name ?: playlist[idx].name
        supportActionBar?.title = name
        binding.audioTitleText.text = name
        binding.audioPlaceholder.isVisible = true
        binding.videoView.isVisible = false
        videoMediaPlayer = null
        currentVideoUri = null
        binding.videoView.stopPlayback()
        setControlsVisible(true)
        val dur = s.duration()
        binding.seekBar.max = dur
        binding.durationText.text = formatTime(dur)
        val pos = s.currentPosition()
        binding.seekBar.progress = pos
        binding.positionText.text = formatTime(pos)
        updatePlayPauseIcon()
    }

    private fun playItemAt(index: Int, startPositionMs: Int = 0) {
        currentIndex = index.coerceIn(0, playlist.lastIndex)
        val item = playlist[currentIndex]
        isPrepared = false
        videoLastPos = 0
        isAudio = item.mime.startsWith("audio/")
        pendingVideoSeekMs = if (isAudio) 0 else startPositionMs.coerceAtLeast(0)
        currentVideoUri = if (isAudio) null else item.uri

        supportActionBar?.title = item.name
        binding.audioTitleText.text = item.name
        binding.audioPlaceholder.isVisible = isAudio
        binding.videoView.isVisible = !isAudio
        binding.seekBar.progress = 0
        binding.positionText.text = "00:00"
        binding.durationText.text = "00:00"

        videoMediaPlayer = null
        binding.videoView.stopPlayback()

        if (isAudio) {
            setControlsVisible(true)
            startAudioPlayback(index)
        } else {
            startVideoPlayback(item.uri)
            scheduleAutoHideIfNeeded()
        }
    }

    private fun startAudioPlayback(index: Int) {
        val s = mediaService
        if (s != null) {
            s.playPlaylist(
                playlist.map { MediaPlaybackService.Track(it.uri, it.name, it.mime) },
                index
            )
        } else {
            pendingAudioStartIndex = index
        }
    }

    private fun startVideoPlayback(uri: Uri) {
        binding.videoView.setOnPreparedListener { mp ->
            isPrepared = true
            videoMediaPlayer = mp
            try {
                mp.setVolume(appVolume, appVolume)
            } catch (_: IllegalStateException) {}
            val dur = mp.duration.coerceAtLeast(0)
            binding.seekBar.max = dur
            binding.durationText.text = formatTime(dur)
            if (pendingVideoSeekMs > 0) {
                binding.videoView.seekTo(pendingVideoSeekMs)
                pendingVideoSeekMs = 0
            }
            userWantsVideoPlaying = true
            binding.videoView.start()
            updatePlayPauseIcon()
            syncVideoCapsule()
        }
        binding.videoView.setOnCompletionListener { onMediaCompleted() }
        binding.videoView.setOnErrorListener { _, _, _ ->
            Toast.makeText(this, R.string.media_viewer_error, Toast.LENGTH_LONG).show()
            true
        }
        binding.videoView.setVideoURI(uri)
    }

    private fun onMediaCompleted() {
        when (repeatMode) {
            RepeatMode.NO_REPEAT -> {
                userWantsVideoPlaying = false
                currentVideoUri = null
                updatePlayPauseIcon()
                setControlsVisible(true)
            }
            RepeatMode.REPEAT_ONE -> {
                seekToPos(0)
                startPlayback()
                updatePlayPauseIcon()
            }
            RepeatMode.REPEAT_ALL -> {
                if (playlist.size > 1) {
                    playItemAt((currentIndex + 1) % playlist.size)
                } else {
                    seekToPos(0)
                    startPlayback()
                    updatePlayPauseIcon()
                }
            }
        }
    }

    private fun applyAppVolume() {
        mediaService?.appVolume = appVolume
        try {
            videoMediaPlayer?.setVolume(appVolume, appVolume)
        } catch (_: IllegalStateException) {}
    }

    private fun applyAppBrightness() {
        val lp = window.attributes
        lp.screenBrightness = appBrightness
        window.attributes = lp
    }

    private fun showOverlay(text: String) {
        binding.seekOverlayText.text = text
        binding.seekOverlayText.isVisible = true
        handler.removeCallbacks(hideSeekOverlayRunnable)
    }

    private fun scheduleOverlayHide() {
        handler.removeCallbacks(hideSeekOverlayRunnable)
        handler.postDelayed(hideSeekOverlayRunnable, 700)
    }

    private fun seekBy(deltaMs: Int) {
        val dur = currentDur()
        val target = (currentPos() + deltaMs).coerceIn(0, dur.coerceAtLeast(0))
        seekToPos(target)
        binding.seekBar.progress = target
        binding.positionText.text = formatTime(target)
        binding.seekOverlayText.setText(
            if (deltaMs > 0) R.string.media_viewer_seek_forward else R.string.media_viewer_seek_backward
        )
        binding.seekOverlayText.isVisible = true
        handler.removeCallbacks(hideSeekOverlayRunnable)
        handler.postDelayed(hideSeekOverlayRunnable, 700)
        scheduleAutoHideIfNeeded()
    }

    private fun isLandscape(): Boolean =
        resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    private fun scheduleAutoHideIfNeeded() {
        handler.removeCallbacks(hideControlsRunnable)
        if (!isAudio && isLandscape() && controlsVisible) {
            handler.postDelayed(hideControlsRunnable, 2800)
        }
    }

    private fun setControlsVisible(visible: Boolean) {
        controlsVisible = visible
        binding.toolbar.animate().cancel()
        binding.controlsLayout.animate().cancel()
        if (visible) {
            binding.toolbar.isVisible = true
            binding.controlsLayout.isVisible = true
            binding.toolbar.animate().alpha(1f).setDuration(180).start()
            binding.controlsLayout.animate().alpha(1f).setDuration(180).start()
            showSystemBars(true)
            scheduleAutoHideIfNeeded()
        } else {
            binding.toolbar.animate().alpha(0f).setDuration(180).withEndAction {
                if (!controlsVisible) binding.toolbar.isVisible = false
            }.start()
            binding.controlsLayout.animate().alpha(0f).setDuration(180).withEndAction {
                if (!controlsVisible) binding.controlsLayout.isVisible = false
            }.start()
            showSystemBars(false)
        }
    }

    private fun showSystemBars(show: Boolean) {
        val controller = WindowCompat.getInsetsController(window, binding.rootContainer)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (show) {
            controller.show(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun currentPos(): Int = if (isAudio) {
        mediaService?.currentPosition() ?: 0
    } else {
        binding.videoView.currentPosition
    }

    private fun currentDur(): Int = if (isAudio) {
        mediaService?.duration() ?: 0
    } else {
        binding.videoView.duration.coerceAtLeast(0)
    }

    private fun isPlayingNow(): Boolean = if (isAudio) {
        mediaService?.isPlaying() == true
    } else {
        binding.videoView.isPlaying
    }

    private fun startPlayback() {
        if (isAudio) {
            mediaService?.startPlayback()
        } else {
            userWantsVideoPlaying = true
            binding.videoView.start()
            syncVideoCapsule()
            updatePictureInPictureActions()
        }
    }

    private fun pausePlayback() {
        if (isAudio) {
            mediaService?.pausePlayback()
        } else {
            userWantsVideoPlaying = false
            binding.videoView.pause()
            syncVideoCapsule()
            updatePictureInPictureActions()
        }
    }

    private fun seekToPos(ms: Int) {
        if (isAudio) {
            mediaService?.seekTo(ms)
        } else {
            binding.videoView.seekTo(ms)
            syncVideoCapsule()
        }
    }

    private fun updateRepeatButton() {
        val accentColor = getColorByAttr(androidx.appcompat.R.attr.colorPrimary)
        when (repeatMode) {
            RepeatMode.NO_REPEAT -> {
                binding.repeatButton.setImageResource(R.drawable.media_repeat_24dp)
                binding.repeatButton.setColorFilter(0x77FFFFFF)
            }
            RepeatMode.REPEAT_ALL -> {
                binding.repeatButton.setImageResource(R.drawable.media_repeat_24dp)
                binding.repeatButton.setColorFilter(accentColor)
            }
            RepeatMode.REPEAT_ONE -> {
                binding.repeatButton.setImageResource(R.drawable.media_repeat_one_24dp)
                binding.repeatButton.setColorFilter(accentColor)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        handler.removeCallbacks(progressUpdater)
        handler.post(progressUpdater)
    }

    override fun onResume() {
        super.onResume()
        if (!isAudio && handedOffVideoToService) {
            handedOffVideoToService = false
            val s = mediaService
            val servicePos = s?.currentPosition() ?: 0
            val seekMs = if (servicePos > 0) servicePos else videoLastPos
            val idx = s?.currentIndex ?: currentIndex
            s?.stopPlaybackAndService()
            playItemAt(idx, seekMs)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_CURRENT_INDEX, currentIndex)
        outState.putString(STATE_REPEAT_MODE, repeatMode.name)
        val pos = if (!isAudio && isPrepared) {
            binding.videoView.currentPosition.takeIf { it > 0 } ?: videoLastPos
        } else {
            videoLastPos
        }
        outState.putInt(STATE_VIDEO_POSITION, pos)
    }

    override fun onPause() {
        super.onPause()
        if (!isAudio && !isFinishing && isPrepared) {
            val pos = binding.videoView.currentPosition
            if (pos > 0) {
                videoLastPos = pos
            }
        }
    }

    override fun onStop() {
        super.onStop()
        handler.removeCallbacks(progressUpdater)
        if (!isAudio && !isFinishing && userWantsVideoPlaying) {
            binding.videoView.pause()
            val s = mediaService
            if (s != null) {
                s.clearExternalSession()
                handedOffVideoToService = true
                s.playPlaylist(
                    playlist.map { MediaPlaybackService.Track(it.uri, it.name, it.mime) },
                    currentIndex,
                    videoLastPos
                )
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        if (isFinishing) {
            mediaService?.stopPlaybackAndService()
        }
        mediaService?.listener = null
        if (serviceBound) {
            unbindService(serviceConnection)
            serviceBound = false
        }
        videoMediaPlayer = null
        binding.videoView.stopPlayback()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.media_viewer, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            android.R.id.home -> {
                onBackPressedDispatcher.onBackPressed()
                true
            }
            R.id.action_open_external -> {
                val cur = playlist.getOrNull(currentIndex) ?: return true
                val extIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(cur.uri, cur.mime)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivitySafe(Intent.createChooser(extIntent, getString(R.string.media_viewer_open_external)))
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    private fun updatePlayPauseIcon() {
        val iconRes = if (isPlayingNow()) {
            R.drawable.media_pause_24dp
        } else {
            R.drawable.media_play_24dp
        }
        binding.playPauseButton.setImageResource(iconRes)
    }

    private fun formatTime(ms: Int): String {
        val totalSec = (ms / 1000).coerceAtLeast(0)
        val hrs = totalSec / 3600
        val mins = (totalSec % 3600) / 60
        val secs = totalSec % 60
        return if (hrs > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs)
        } else {
            String.format(Locale.US, "%02d:%02d", mins, secs)
        }
    }
}
