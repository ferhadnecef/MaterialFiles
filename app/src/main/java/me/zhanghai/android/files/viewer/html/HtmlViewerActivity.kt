package me.zhanghai.android.files.viewer.html

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.webkit.WebViewClient
import androidx.core.view.isVisible
import me.zhanghai.android.files.R
import me.zhanghai.android.files.app.AppActivity
import me.zhanghai.android.files.databinding.HtmlViewerActivityBinding
import me.zhanghai.android.files.util.extraPath
import me.zhanghai.android.files.util.startActivitySafe
import java.util.concurrent.Executors

class HtmlViewerActivity : AppActivity() {
    private lateinit var binding: HtmlViewerActivityBinding
    private val executor = Executors.newSingleThreadExecutor()
    private var htmlUri: Uri? = null
    private var isSourceMode = false
    private var rawSource: String? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = HtmlViewerActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        htmlUri = intent.data
        val title = intent.extraPath?.fileName?.toString()
            ?: htmlUri?.lastPathSegment
            ?: getString(R.string.html_viewer_title)
        supportActionBar?.title = title

        binding.webView.webViewClient = WebViewClient()
        binding.webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = true
            allowContentAccess = true
            builtInZoomControls = true
            displayZoomControls = false
        }

        val uri = htmlUri ?: return
        loadHtmlContent(uri)
    }

    private fun loadHtmlContent(uri: Uri) {
        executor.execute {
            val content = try {
                contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
            } catch (_: Exception) {
                ""
            }
            rawSource = content
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                binding.sourceTextView.text = content
                binding.webView.loadDataWithBaseURL(uri.toString(), content, "text/html", "UTF-8", null)
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        executor.shutdownNow()
        binding.webView.destroy()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.html_viewer, menu)
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        menu.findItem(R.id.action_toggle_source)?.setTitle(
            if (isSourceMode) R.string.html_viewer_mode_render else R.string.html_viewer_mode_source
        )
        return super.onPrepareOptionsMenu(menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            android.R.id.home -> {
                onBackPressedDispatcher.onBackPressed()
                true
            }
            R.id.action_toggle_source -> {
                isSourceMode = !isSourceMode
                binding.webView.isVisible = !isSourceMode
                binding.sourceScrollView.isVisible = isSourceMode
                invalidateOptionsMenu()
                true
            }
            R.id.action_open_external -> {
                val uri = htmlUri ?: return true
                val extIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "text/html")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivitySafe(Intent.createChooser(extIntent, getString(R.string.html_viewer_open_external)))
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }
}
