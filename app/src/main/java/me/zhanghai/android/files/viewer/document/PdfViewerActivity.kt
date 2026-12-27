package me.zhanghai.android.files.viewer.document

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.text.InputType
import android.util.LruCache
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java8.nio.file.Path
import me.zhanghai.android.files.R
import me.zhanghai.android.files.app.AppActivity
import me.zhanghai.android.files.databinding.PdfViewerActivityBinding
import me.zhanghai.android.files.databinding.PdfViewerPageItemBinding
import me.zhanghai.android.files.file.MimeType
import me.zhanghai.android.files.filelist.fileProviderUri
import me.zhanghai.android.files.provider.common.newInputStream
import me.zhanghai.android.files.provider.linux.isLinuxPath
import me.zhanghai.android.files.util.createViewIntent
import me.zhanghai.android.files.util.extraPath
import me.zhanghai.android.files.util.startActivitySafe
import java.io.File
import java.util.concurrent.Executors

class PdfViewerActivity : AppActivity() {
    private lateinit var binding: PdfViewerActivityBinding
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val renderExecutor = Executors.newSingleThreadExecutor()
    private var pdfUri: Uri? = null
    private var pdfPath: Path? = null
    private var tempFile: File? = null
    private var pfd: ParcelFileDescriptor? = null
    private var renderer: PdfRenderer? = null
    private val renderLock = Any()
    private var invertColors = false
    private lateinit var adapter: PdfPageAdapter
    private lateinit var layoutManager: LinearLayoutManager

    private val bitmapCache = object : LruCache<Int, Bitmap>(
        ((Runtime.getRuntime().maxMemory() / 1024L) / 6L).toInt().coerceAtLeast(8192)
    ) {
        override fun sizeOf(key: Int, value: Bitmap): Int = value.byteCount / 1024
    }

    private val invertFilter = ColorMatrixColorFilter(
        ColorMatrix(
            floatArrayOf(
                -1f, 0f, 0f, 0f, 255f,
                0f, -1f, 0f, 0f, 255f,
                0f, 0f, -1f, 0f, 255f,
                0f, 0f, 0f, 1f, 0f
            )
        )
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = PdfViewerActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        pdfUri = intent.data
        pdfPath = intent.extraPath
        val title = pdfPath?.fileName?.toString()
            ?: pdfUri?.lastPathSegment
            ?: getString(R.string.pdf_viewer_title)
        supportActionBar?.title = title

        layoutManager = LinearLayoutManager(this)
        adapter = PdfPageAdapter()
        binding.recyclerView.layoutManager = layoutManager
        binding.recyclerView.adapter = adapter
        binding.recyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                updatePageSubtitle()
            }
        })

        openPdf()
    }

    private fun openPdf() {
        ioExecutor.execute {
            try {
                val path = pdfPath
                val uri = pdfUri
                val descriptor = when {
                    path != null && path.isLinuxPath -> {
                        ParcelFileDescriptor.open(path.toFile(), ParcelFileDescriptor.MODE_READ_ONLY)
                    }
                    path != null -> {
                        val tmp = File.createTempFile("pdf_view_", ".pdf", cacheDir)
                        tempFile = tmp
                        path.newInputStream().use { input ->
                            tmp.outputStream().use { output -> input.copyTo(output) }
                        }
                        ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY)
                    }
                    uri != null -> {
                        contentResolver.openFileDescriptor(uri, "r")
                            ?: run {
                                val tmp = File.createTempFile("pdf_view_", ".pdf", cacheDir)
                                tempFile = tmp
                                contentResolver.openInputStream(uri)?.use { input ->
                                    tmp.outputStream().use { output -> input.copyTo(output) }
                                }
                                ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY)
                            }
                    }
                    else -> throw IllegalArgumentException("No PDF source")
                }
                pfd = descriptor
                val pdfRenderer = PdfRenderer(descriptor)
                renderer = pdfRenderer
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    binding.progress.isVisible = false
                    adapter.notifyDataSetChanged()
                    updatePageSubtitle()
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

    private fun updatePageSubtitle() {
        val count = renderer?.pageCount ?: 0
        if (count <= 0) return
        val pos = layoutManager.findFirstVisibleItemPosition().coerceIn(0, count - 1)
        supportActionBar?.subtitle = "${pos + 1} / $count"
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.pdf_viewer, menu)
        menu.findItem(R.id.action_invert_colors)?.isChecked = invertColors
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            android.R.id.home -> {
                finish()
                return true
            }
            R.id.action_go_to_page -> {
                showGoToPageDialog()
                return true
            }
            R.id.action_invert_colors -> {
                invertColors = !invertColors
                item.isChecked = invertColors
                adapter.notifyDataSetChanged()
                return true
            }
            R.id.action_open_external -> {
                val targetUri = pdfPath?.fileProviderUri ?: pdfUri
                if (targetUri != null) {
                    val viewIntent = targetUri.createViewIntent(MimeType.PDF)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    startActivitySafe(Intent.createChooser(viewIntent, getString(R.string.file_item_action_open_with)))
                }
                return true
            }
        }
        return super.onOptionsItemSelected(item)
    }

    private fun showGoToPageDialog() {
        val count = renderer?.pageCount ?: return
        if (count <= 0) return
        val edit = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = getString(R.string.pdf_viewer_page_number_hint, count)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.pdf_viewer_go_to_page)
            .setView(edit)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val page = edit.text.toString().toIntOrNull()
                if (page != null && page in 1..count) {
                    layoutManager.scrollToPositionWithOffset(page - 1, 0)
                    updatePageSubtitle()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    override fun onDestroy() {
        ioExecutor.shutdownNow()
        renderExecutor.shutdownNow()
        synchronized(renderLock) {
            try {
                renderer?.close()
            } catch (_: Exception) {}
            try {
                pfd?.close()
            } catch (_: Exception) {}
        }
        bitmapCache.evictAll()
        tempFile?.delete()
        super.onDestroy()
    }

    private inner class PdfPageAdapter : RecyclerView.Adapter<PdfPageAdapter.Holder>() {
        override fun getItemCount(): Int = renderer?.pageCount ?: 0

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val itemBinding = PdfViewerPageItemBinding.inflate(
                LayoutInflater.from(parent.context), parent, false
            )
            return Holder(itemBinding)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val imageView: ImageView = holder.binding.pageImage
            imageView.colorFilter = if (invertColors) invertFilter else null
            holder.boundPosition = position
            val cached = bitmapCache.get(position)
            if (cached != null && !cached.isRecycled) {
                imageView.setImageBitmap(cached)
                return
            }
            imageView.setImageDrawable(null)
            imageView.minimumHeight = (resources.displayMetrics.widthPixels * 1.35f).toInt()
            renderExecutor.execute {
                val bmp = renderPage(position) ?: return@execute
                runOnUiThread {
                    if (holder.boundPosition == position && !isFinishing && !isDestroyed) {
                        imageView.minimumHeight = 0
                        imageView.setImageBitmap(bmp)
                    }
                }
            }
        }

        private fun renderPage(index: Int): Bitmap? {
            bitmapCache.get(index)?.let { if (!it.isRecycled) return it }
            synchronized(renderLock) {
                val r = renderer ?: return null
                if (isFinishing || isDestroyed || index < 0 || index >= r.pageCount) return null
                return r.openPage(index).use { page ->
                    val targetW = (resources.displayMetrics.widthPixels * 1.5f)
                        .toInt()
                        .coerceIn(720, 2200)
                    val targetH = (targetW.toFloat() * page.height / page.width.coerceAtLeast(1))
                        .toInt()
                        .coerceAtLeast(1)
                    val bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(bmp)
                    canvas.drawColor(Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bitmapCache.put(index, bmp)
                    bmp
                }
            }
        }

        inner class Holder(val binding: PdfViewerPageItemBinding) :
            RecyclerView.ViewHolder(binding.root) {
            var boundPosition: Int = -1
        }
    }
}
