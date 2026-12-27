package me.zhanghai.android.files.viewer.document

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
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.SearchView
import androidx.core.view.isVisible
import java8.nio.file.Path
import me.zhanghai.android.files.R
import me.zhanghai.android.files.app.AppActivity
import me.zhanghai.android.files.databinding.DocumentViewerActivityBinding
import me.zhanghai.android.files.file.MimeType
import me.zhanghai.android.files.file.guessFromPath
import me.zhanghai.android.files.filelist.fileProviderUri
import me.zhanghai.android.files.provider.common.newInputStream
import me.zhanghai.android.files.provider.linux.isLinuxPath
import me.zhanghai.android.files.util.createViewIntent
import me.zhanghai.android.files.util.extraPath
import me.zhanghai.android.files.util.startActivitySafe
import java.io.File
import java.util.concurrent.Executors

class DocumentViewerActivity : AppActivity() {
    private lateinit var binding: DocumentViewerActivityBinding
    private val executor = Executors.newSingleThreadExecutor()
    private var docUri: Uri? = null
    private var docPath: Path? = null
    private var workDir: File? = null
    private var parsed: ParsedDocument? = null
    private var fontSizeSp = 17
    private var themeMode = 0 // 0 = dark emerald, 1 = light, 2 = sepia

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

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

        binding = DocumentViewerActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        docUri = intent.data
        docPath = intent.extraPath
        val fileName = docPath?.fileName?.toString()
            ?: docUri?.lastPathSegment
            ?: getString(R.string.document_viewer_title)
        supportActionBar?.title = fileName

        binding.webView.setBackgroundColor(Color.parseColor("#0A0F0D"))
        binding.webView.webViewClient = WebViewClient()
        binding.webView.webChromeClient = WebChromeClient()
        binding.webView.settings.apply {
            javaScriptEnabled = true
            allowFileAccess = true
            allowContentAccess = true
            builtInZoomControls = true
            displayZoomControls = false
        }

        loadDocument(fileName)
    }

    private fun loadDocument(fileName: String) {
        executor.execute {
            try {
                val dir = File(cacheDir, "doc_view_${System.currentTimeMillis()}").apply { mkdirs() }
                workDir = dir
                val ext = fileName.substringAfterLast('.', "").lowercase()
                val sourceFile = if (docPath != null && docPath!!.isLinuxPath) {
                    docPath!!.toFile()
                } else {
                    val tmp = File(dir, "input.$ext")
                    when {
                        docPath != null -> docPath!!.newInputStream().use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
                        docUri != null -> contentResolver.openInputStream(docUri!!)?.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
                        else -> throw IllegalArgumentException("No document source")
                    }
                    tmp
                }
                val doc = DocumentParsers.parse(sourceFile, ext, dir)
                parsed = doc
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    binding.progress.isVisible = false
                    if (doc.title.isNotBlank()) supportActionBar?.title = doc.title
                    renderDocument()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    binding.progress.isVisible = false
                    binding.errorText.isVisible = true
                    binding.errorText.text = e.message ?: e.toString()
                }
            }
        }
    }

    private fun renderDocument() {
        val doc = parsed ?: return
        val (bg, fg, ac, tblBg) = when (themeMode) {
            1 -> listOf("#FAFCFB", "#111C16", "#059669", "#EEF4F1")
            2 -> listOf("#F5EFE6", "#3A2E21", "#8B5E34", "#EADFD0")
            else -> listOf("#0A0F0D", "#E6F2EC", "#34D399", "#13201A")
        }
        val html = """
            <!DOCTYPE html>
            <html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
            <style>
            body{margin:0;padding:18px 16px 48px;background:$bg;color:$fg;font-family:system-ui,-apple-system,sans-serif;font-size:${fontSizeSp}px;line-height:1.65;word-wrap:break-word}
            h1,h2,h3,h4,h5,h6{color:$ac;line-height:1.3;margin:1.1em 0 .45em}
            p{margin:.55em 0}
            img{max-width:100%;height:auto;border-radius:8px;margin:8px 0}
            table{width:100%;border-collapse:collapse;margin:12px 0;font-size:.9em}
            td,th{border:1px solid rgba(128,128,128,.28);padding:6px 8px;background:$tblBg}
            hr{border:0;border-top:1px solid rgba(128,128,128,.25);margin:20px 0}
            a{color:$ac}
            </style></head><body>${doc.htmlBody}</body></html>
        """.trimIndent()
        binding.webView.loadDataWithBaseURL(doc.baseUrl, html, "text/html", "utf-8", null)
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.document_viewer, menu)
        val searchItem = menu.findItem(R.id.action_search)
        val searchView = searchItem?.actionView as? SearchView
        searchView?.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(query: String?): Boolean {
                binding.webView.findNext(true)
                return true
            }

            override fun onQueryTextChange(newText: String?): Boolean {
                if (newText.isNullOrEmpty()) {
                    binding.webView.clearMatches()
                } else {
                    binding.webView.findAllAsync(newText)
                }
                return true
            }
        })
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        menu.findItem(R.id.action_toc)?.isVisible = !parsed?.toc.isNullOrEmpty()
        return super.onPrepareOptionsMenu(menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            android.R.id.home -> {
                finish()
                return true
            }
            R.id.action_toc -> {
                val toc = parsed?.toc ?: return true
                val titles = toc.map { it.first }.toTypedArray()
                AlertDialog.Builder(this)
                    .setTitle(R.string.document_viewer_toc)
                    .setItems(titles) { _, which ->
                        val anchor = toc[which].second
                        binding.webView.evaluateJavascript(
                            "document.getElementById('$anchor')?.scrollIntoView({behavior:'smooth'})",
                            null
                        )
                    }
                    .show()
                return true
            }
            R.id.action_font_smaller -> {
                fontSizeSp = (fontSizeSp - 2).coerceAtLeast(12)
                renderDocument()
                return true
            }
            R.id.action_font_larger -> {
                fontSizeSp = (fontSizeSp + 2).coerceAtMost(32)
                renderDocument()
                return true
            }
            R.id.action_toggle_theme -> {
                themeMode = (themeMode + 1) % 3
                renderDocument()
                return true
            }
            R.id.action_open_external -> {
                val targetUri = docPath?.fileProviderUri ?: docUri
                if (targetUri != null) {
                    val mime = docPath?.let { MimeType.guessFromPath(it.toString()) } ?: MimeType.ANY
                    val viewIntent = targetUri.createViewIntent(mime)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    startActivitySafe(Intent.createChooser(viewIntent, getString(R.string.file_item_action_open_with)))
                }
                return true
            }
        }
        return super.onOptionsItemSelected(item)
    }

    override fun onDestroy() {
        executor.shutdownNow()
        workDir?.deleteRecursively()
        super.onDestroy()
    }
}
