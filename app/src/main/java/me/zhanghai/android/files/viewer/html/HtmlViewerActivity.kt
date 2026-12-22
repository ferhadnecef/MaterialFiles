package me.zhanghai.android.files.viewer.html

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebViewClient
import androidx.core.view.isVisible
import java8.nio.file.Path
import me.zhanghai.android.files.R
import me.zhanghai.android.files.app.AppActivity
import me.zhanghai.android.files.databinding.HtmlViewerActivityBinding
import me.zhanghai.android.files.provider.linux.isLinuxPath
import me.zhanghai.android.files.util.extraPath
import me.zhanghai.android.files.util.startActivitySafe
import java.util.concurrent.Executors

class HtmlViewerActivity : AppActivity() {
    private lateinit var binding: HtmlViewerActivityBinding
    private val executor = Executors.newSingleThreadExecutor()
    private var htmlUri: Uri? = null
    private var htmlPath: Path? = null
    private var isSourceMode = false
    private var sourceLoaded = false

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // WebView does not render reliably on translucent/blurred wallpaper windows.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                setTranslucent(false)
            } catch (_: Throwable) {}
        }
        window?.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            window?.setBackgroundBlurRadius(0)
        }

        binding = HtmlViewerActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        htmlUri = intent.data
        htmlPath = intent.extraPath
        val title = htmlPath?.fileName?.toString()
            ?: htmlUri?.lastPathSegment
            ?: getString(R.string.html_viewer_title)
        supportActionBar?.title = title

        binding.webView.setBackgroundColor(Color.WHITE)
        binding.webView.webViewClient = WebViewClient()
        binding.webView.webChromeClient = WebChromeClient()
        binding.webView.settings.apply {
            // Scripting is enabled so JS-rendered local documents display their content, but
            // cross-origin file access stays disabled so a page cannot read or exfiltrate other
            // files. File access itself must stay enabled for loading a local file:// page;
            // content:// URIs are read by us and rendered as data because WebView fails to load
            // them directly.
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = true
            allowContentAccess = true
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            builtInZoomControls = true
            displayZoomControls = false
        }

        val path = htmlPath
        if (path != null && path.isLinuxPath) {
            binding.webView.loadUrl(Uri.fromFile(path.toFile()).toString())
            return
        }
        val uri = htmlUri ?: path?.let { if (it.isLinuxPath) Uri.fromFile(it.toFile()) else null }
        if (uri == null) {
            return
        }
        if (uri.scheme == "file") {
            binding.webView.loadUrl(uri.toString())
        } else {
            // WebView cannot reliably load content:// URIs (ERR_FILE_NOT_FOUND), so read the
            // document ourselves and render it as data.
            executor.execute {
                val content = readHtmlSource()
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    binding.webView.loadDataWithBaseURL(
                        null, content, "text/html", "utf-8", null
                    )
                }
            }
        }
    }

    private fun loadSourceLazily() {
        if (sourceLoaded) return
        sourceLoaded = true
        if (htmlUri == null && htmlPath == null) return
        executor.execute {
            val content = readHtmlSource()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                binding.sourceTextView.text = content
            }
        }
    }

    private fun readHtmlSource(): String {
        val input = try {
            val path = htmlPath
            if (path != null && path.isLinuxPath) {
                path.toFile().inputStream()
            } else {
                htmlUri?.let { contentResolver.openInputStream(it) }
            }
        } catch (_: Exception) {
            null
        } ?: return ""
        return input.use { stream ->
            val reader = stream.bufferedReader(Charsets.UTF_8)
            val out = StringBuilder()
            val buffer = CharArray(64 * 1024)
            var total = 0
            var truncated = false
            while (true) {
                val read = reader.read(buffer)
                if (read < 0) break
                if (total + read > MAX_HTML_SOURCE_SIZE) {
                    out.append(buffer, 0, MAX_HTML_SOURCE_SIZE - total)
                    truncated = true
                    break
                }
                out.append(buffer, 0, read)
                total += read
            }
            val content = out.toString()
            if (truncated) "$content\n\n[source truncated]" else content
        }
    }

    companion object {
        // Source view size cap, in chars, to bound memory usage when inspecting a file.
        private const val MAX_HTML_SOURCE_SIZE = 5 * 1024 * 1024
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
                if (isSourceMode) {
                    loadSourceLazily()
                }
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

    override fun onDestroy() {
        executor.shutdownNow()
        binding.webView.destroy()
        super.onDestroy()
    }
}
