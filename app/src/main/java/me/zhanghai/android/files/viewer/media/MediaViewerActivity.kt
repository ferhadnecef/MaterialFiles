package me.zhanghai.android.files.viewer.media

import android.content.Intent
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Menu
import android.view.MenuItem
import android.widget.SeekBar
import android.widget.Toast
import androidx.core.view.isVisible
import me.zhanghai.android.files.R
import me.zhanghai.android.files.app.AppActivity
import me.zhanghai.android.files.databinding.MediaViewerActivityBinding
import me.zhanghai.android.files.util.extraPath
import me.zhanghai.android.files.util.startActivitySafe
import java.util.Locale

class MediaViewerActivity : AppActivity() {
    private lateinit var binding: MediaViewerActivityBinding
    private val handler = Handler(Looper.getMainLooper())
    private var mediaUri: Uri? = null
    private var mediaMime: String? = null
    private var isAudio = false
    private var isUserSeeking = false
    private var isPrepared = false

    private val progressUpdater = object : Runnable {
        override fun run() {
            if (isPrepared && !isUserSeeking) {
                val pos = binding.videoView.currentPosition
                val dur = binding.videoView.duration.coerceAtLeast(0)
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = MediaViewerActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        mediaUri = intent.data
        mediaMime = intent.type
        val title = intent.extraPath?.fileName?.toString()
            ?: mediaUri?.lastPathSegment
            ?: getString(R.string.media_viewer_title)
        supportActionBar?.title = title
        binding.audioTitleText.text = title

        isAudio = mediaMime?.startsWith("audio/") == true
        binding.audioPlaceholder.isVisible = isAudio
        binding.videoView.isVisible = !isAudio

        if (mediaUri == null) {
            Toast.makeText(this, R.string.media_viewer_error, Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        binding.videoView.setOnPreparedListener { mp: MediaPlayer ->
            isPrepared = true
            val dur = mp.duration.coerceAtLeast(0)
            binding.seekBar.max = dur
            binding.durationText.text = formatTime(dur)
            binding.videoView.start()
            updatePlayPauseIcon()
        }
        binding.videoView.setOnCompletionListener {
            updatePlayPauseIcon()
        }
        binding.videoView.setOnErrorListener { _, _, _ ->
            Toast.makeText(this, R.string.media_viewer_error, Toast.LENGTH_LONG).show()
            true
        }
        binding.videoView.setVideoURI(mediaUri)

        binding.playPauseButton.setOnClickListener {
            if (!isPrepared) return@setOnClickListener
            if (binding.videoView.isPlaying) {
                binding.videoView.pause()
            } else {
                binding.videoView.start()
            }
            updatePlayPauseIcon()
        }

        binding.seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    binding.positionText.text = formatTime(progress)
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                isUserSeeking = true
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                isUserSeeking = false
                if (isPrepared) {
                    binding.videoView.seekTo(seekBar?.progress ?: 0)
                }
            }
        })

        handler.post(progressUpdater)
    }

    override fun onPause() {
        super.onPause()
        if (binding.videoView.isPlaying) {
            binding.videoView.pause()
            updatePlayPauseIcon()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(progressUpdater)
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
                val uri = mediaUri ?: return true
                val extIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, mediaMime ?: "*/*")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivitySafe(Intent.createChooser(extIntent, getString(R.string.media_viewer_open_external)))
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    private fun updatePlayPauseIcon() {
        val iconRes = if (binding.videoView.isPlaying) {
            android.R.drawable.ic_media_pause
        } else {
            android.R.drawable.ic_media_play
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
