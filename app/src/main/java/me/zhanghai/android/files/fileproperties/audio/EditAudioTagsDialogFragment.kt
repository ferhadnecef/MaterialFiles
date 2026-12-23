package me.zhanghai.android.files.fileproperties.audio

import android.app.Dialog
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.app.AppCompatDialogFragment
import androidx.core.os.bundleOf
import androidx.exifinterface.media.ExifInterface
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import java8.nio.file.Path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.parcelize.Parcelize
import kotlinx.parcelize.WriteWith
import me.zhanghai.android.files.R
import me.zhanghai.android.files.compat.use
import me.zhanghai.android.files.file.MimeType
import me.zhanghai.android.files.file.guessFromPath
import me.zhanghai.android.files.file.isAudio
import me.zhanghai.android.files.file.isImage
import me.zhanghai.android.files.file.isPdf
import me.zhanghai.android.files.provider.linux.isLinuxPath
import me.zhanghai.android.files.util.ParcelableArgs
import me.zhanghai.android.files.util.ParcelableParceler
import me.zhanghai.android.files.util.args
import me.zhanghai.android.files.util.putArgs
import me.zhanghai.android.files.util.show
import me.zhanghai.android.files.util.showToast
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.TagOptionSingleton
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

class EditAudioTagsDialogFragment : AppCompatDialogFragment() {
    private val args by args<Args>()

    private enum class Kind { AUDIO, IMAGE, PDF, OOXML }

    private lateinit var kind: Kind
    private lateinit var field1: TextInputEditText
    private lateinit var field2: TextInputEditText
    private lateinit var field3: TextInputEditText
    private lateinit var field4: TextInputEditText

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val context = requireContext()
        kind = detectKind(args.path)
        val dp = { v: Int -> (v * resources.displayMetrics.density).toInt() }

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }

        fun addField(hintRes: Int): TextInputEditText {
            val edit = TextInputEditText(context).apply { isSingleLine = true }
            val til = TextInputLayout(
                context,
                null,
                com.google.android.material.R.attr.textInputOutlinedStyle
            ).apply {
                hint = getString(hintRes)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
                addView(edit)
            }
            container.addView(til)
            return edit
        }

        val hints = when (kind) {
            Kind.AUDIO -> listOf(
                R.string.file_properties_media_title,
                R.string.file_properties_audio_artist,
                R.string.file_properties_audio_album,
                R.string.file_properties_audio_year
            )
            Kind.IMAGE -> listOf(
                R.string.file_properties_image_description,
                R.string.file_properties_image_artist,
                R.string.file_properties_image_copyright,
                R.string.audio_tags_comment
            )
            Kind.PDF -> listOf(
                R.string.file_properties_media_title,
                R.string.file_properties_image_artist,
                R.string.file_properties_image_description,
                R.string.audio_tags_comment
            )
            Kind.OOXML -> listOf(
                R.string.file_properties_media_title,
                R.string.file_properties_image_artist,
                R.string.file_properties_image_description,
                R.string.audio_tags_comment
            )
        }
        field1 = addField(hints[0])
        field2 = addField(hints[1])
        field3 = addField(hints[2])
        field4 = addField(hints[3])

        val actionsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        }
        val clearBtn = MaterialButton(
            context,
            null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle
        ).apply {
            text = getString(R.string.audio_tags_clear_all)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(8) }
            setOnClickListener {
                field1.setText("")
                field2.setText("")
                field3.setText("")
                field4.setText("")
            }
        }
        val fromNameBtn = MaterialButton(
            context,
            null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle
        ).apply {
            text = getString(R.string.audio_tags_from_filename)
            setOnClickListener {
                val baseName = args.path.fileName.toString().substringBeforeLast('.')
                val sepIdx = if (kind == Kind.AUDIO) {
                    baseName.indexOf(" — ").takeIf { it > 0 }
                        ?: baseName.indexOf(" - ").takeIf { it > 0 }
                } else null
                if (sepIdx != null) {
                    val artistPart = baseName.substring(0, sepIdx).trim()
                    val titlePart = baseName.substring(sepIdx + 3).trim()
                    if (artistPart.isNotEmpty()) field2.setText(artistPart)
                    if (titlePart.isNotEmpty()) field1.setText(titlePart)
                } else {
                    field1.setText(baseName)
                }
            }
        }
        actionsRow.addView(clearBtn)
        actionsRow.addView(fromNameBtn)
        container.addView(actionsRow)

        val scrollView = ScrollView(context).apply { addView(container) }

        loadTags()

        return MaterialAlertDialogBuilder(context, theme)
            .setTitle(R.string.file_item_action_edit_tags)
            .setView(scrollView)
            .setPositiveButton(android.R.string.ok) { _, _ -> saveTags() }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
    }

    private fun loadTags() {
        val appContext = requireContext().applicationContext
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val file = args.path.toFile()
                when (kind) {
                    Kind.AUDIO -> readAudioTags(file)
                    Kind.IMAGE -> readImageTags(file)
                    Kind.PDF -> readPdfTags(appContext, file)
                    Kind.OOXML -> readOoxmlTags(file)
                }
            }
            if (isAdded) {
                field1.setText(loaded[0])
                field2.setText(loaded[1])
                field3.setText(loaded[2])
                field4.setText(loaded[3])
            }
        }
    }

    private fun saveTags() {
        val appContext = requireContext().applicationContext
        val fm = parentFragmentManager
        val v1 = field1.text?.toString()?.trim().orEmpty()
        val v2 = field2.text?.toString()?.trim().orEmpty()
        val v3 = field3.text?.toString()?.trim().orEmpty()
        val v4 = field4.text?.toString()?.trim().orEmpty()

        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val file = args.path.toFile()
                    when (kind) {
                        Kind.AUDIO -> writeAudioTags(file, v1, v2, v3, v4)
                        Kind.IMAGE -> writeImageTags(file, v1, v2, v3, v4)
                        Kind.PDF -> writePdfTags(appContext, file, v1, v2, v3, v4)
                        Kind.OOXML -> writeOoxmlTags(file, v1, v2, v3, v4)
                    }
                    MediaScannerConnection.scanFile(
                        appContext,
                        arrayOf(file.absolutePath),
                        null,
                        null
                    )
                }
            }
            result.onSuccess {
                appContext.showToast(R.string.audio_tags_saved)
                fm.setFragmentResult(REQUEST_KEY_SAVED, bundleOf())
            }.onFailure { e ->
                appContext.showToast(e.localizedMessage ?: e.toString())
            }
        }
    }

    private fun readAudioTags(file: File): List<String> =
        runCatching {
            TagOptionSingleton.getInstance().isAndroid = true
            val tag = AudioFileIO.read(file).tag
            listOf(
                tag?.getFirst(FieldKey.TITLE).orEmpty(),
                tag?.getFirst(FieldKey.ARTIST).orEmpty(),
                tag?.getFirst(FieldKey.ALBUM).orEmpty(),
                tag?.getFirst(FieldKey.YEAR).orEmpty()
            )
        }.getOrElse {
            runCatching {
                MediaMetadataRetriever().use { mmr ->
                    mmr.setDataSource(file.path)
                    listOf(
                        mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE).orEmpty(),
                        mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST).orEmpty(),
                        mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM).orEmpty(),
                        mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR).orEmpty()
                    )
                }
            }.getOrDefault(listOf("", "", "", ""))
        }

    private fun writeAudioTags(file: File, title: String, artist: String, album: String, year: String) {
        TagOptionSingleton.getInstance().isAndroid = true
        val audioFile = AudioFileIO.read(file)
        val tag = audioFile.tagOrCreateAndSetDefault
        fun setOrDelete(key: FieldKey, value: String) {
            if (value.isEmpty()) tag.deleteField(key) else tag.setField(key, value)
        }
        setOrDelete(FieldKey.TITLE, title)
        setOrDelete(FieldKey.ARTIST, artist)
        setOrDelete(FieldKey.ALBUM, album)
        setOrDelete(FieldKey.YEAR, year)
        audioFile.commit()
    }

    private fun readImageTags(file: File): List<String> =
        runCatching {
            val exif = ExifInterface(file)
            listOf(
                exif.getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION).orEmpty(),
                exif.getAttribute(ExifInterface.TAG_ARTIST).orEmpty(),
                exif.getAttribute(ExifInterface.TAG_COPYRIGHT).orEmpty(),
                exif.getAttribute(ExifInterface.TAG_USER_COMMENT).orEmpty()
            )
        }.getOrDefault(listOf("", "", "", ""))

    private fun writeImageTags(file: File, desc: String, artist: String, copyright: String, comment: String) {
        val exif = ExifInterface(file)
        val clearSensitive = desc.isEmpty() && artist.isEmpty() && copyright.isEmpty() && comment.isEmpty()
        if (clearSensitive) {
            for (tag in SENSITIVE_EXIF_TAGS) {
                exif.setAttribute(tag, null)
            }
        }
        exif.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, desc.ifEmpty { null })
        exif.setAttribute(ExifInterface.TAG_ARTIST, artist.ifEmpty { null })
        exif.setAttribute(ExifInterface.TAG_COPYRIGHT, copyright.ifEmpty { null })
        exif.setAttribute(ExifInterface.TAG_USER_COMMENT, comment.ifEmpty { null })
        exif.saveAttributes()
    }

    private fun readPdfTags(appContext: android.content.Context, file: File): List<String> =
        runCatching {
            ensurePdfBoxInit(appContext)
            PDDocument.load(file).use { doc ->
                val info = doc.documentInformation
                listOf(
                    info.title.orEmpty(),
                    info.author.orEmpty(),
                    info.subject.orEmpty(),
                    info.keywords.orEmpty()
                )
            }
        }.getOrDefault(listOf("", "", "", ""))

    private fun writePdfTags(
        appContext: android.content.Context,
        file: File,
        title: String,
        author: String,
        subject: String,
        keywords: String
    ) {
        ensurePdfBoxInit(appContext)
        val tmp = File(file.parentFile, "${file.name}.tmp")
        try {
            PDDocument.load(file).use { doc ->
                val info = doc.documentInformation
                info.title = title.ifEmpty { null }
                info.author = author.ifEmpty { null }
                info.subject = subject.ifEmpty { null }
                info.keywords = keywords.ifEmpty { null }
                doc.save(tmp)
            }
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    private fun readOoxmlTags(file: File): List<String> =
        runCatching {
            ZipInputStream(file.inputStream().buffered()).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (entry.name == "docProps/core.xml") {
                        val doc = DocumentBuilderFactory.newInstance().apply {
                            isNamespaceAware = true
                        }.newDocumentBuilder().parse(zis)
                        fun tagVal(local: String): String =
                            doc.getElementsByTagNameNS("*", local).item(0)?.textContent.orEmpty()
                        return@runCatching listOf(
                            tagVal("title"),
                            tagVal("creator"),
                            tagVal("subject"),
                            tagVal("description")
                        )
                    }
                    entry = zis.nextEntry
                }
            }
            listOf("", "", "", "")
        }.getOrDefault(listOf("", "", "", ""))

    private fun writeOoxmlTags(
        file: File,
        title: String,
        author: String,
        subject: String,
        description: String
    ) {
        val tmp = File(file.parentFile, "${file.name}.tmp")
        var wroteCore = false
        try {
            ZipInputStream(file.inputStream().buffered()).use { zis ->
                ZipOutputStream(tmp.outputStream().buffered()).use { zos ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        val outEntry = ZipEntry(entry.name)
                        zos.putNextEntry(outEntry)
                        if (entry.name == "docProps/core.xml") {
                            wroteCore = true
                            val bytes = zis.readBytes()
                            zos.write(updateCoreXml(bytes, title, author, subject, description))
                        } else if (!entry.isDirectory) {
                            zis.copyTo(zos)
                        }
                        zos.closeEntry()
                        entry = zis.nextEntry
                    }
                    if (!wroteCore) {
                        zos.putNextEntry(ZipEntry("docProps/core.xml"))
                        zos.write(updateCoreXml(DEFAULT_CORE_XML.toByteArray(), title, author, subject, description))
                        zos.closeEntry()
                    }
                }
            }
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    private fun updateCoreXml(
        raw: ByteArray,
        title: String,
        author: String,
        subject: String,
        description: String
    ): ByteArray {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val doc = factory.newDocumentBuilder().parse(ByteArrayInputStream(raw))
        val root = doc.documentElement
        fun setTag(ns: String, qName: String, local: String, value: String) {
            val existing = doc.getElementsByTagNameNS("*", local).item(0)
            if (value.isEmpty()) {
                existing?.parentNode?.removeChild(existing)
            } else {
                val el = (existing as? Element) ?: doc.createElementNS(ns, qName).also {
                    root.appendChild(it)
                }
                el.textContent = value
            }
        }
        val dcNs = "http://purl.org/dc/elements/1.1/"
        setTag(dcNs, "dc:title", "title", title)
        setTag(dcNs, "dc:creator", "creator", author)
        setTag(dcNs, "dc:subject", "subject", subject)
        setTag(dcNs, "dc:description", "description", description)
        val out = ByteArrayOutputStream()
        TransformerFactory.newInstance().newTransformer().transform(DOMSource(doc), StreamResult(out))
        return out.toByteArray()
    }

    companion object {
        const val REQUEST_KEY_SAVED = "edit_audio_tags_saved"

        @Volatile
        private var pdfBoxInitialized = false

        private fun ensurePdfBoxInit(appContext: android.content.Context) {
            if (!pdfBoxInitialized) {
                PDFBoxResourceLoader.init(appContext)
                pdfBoxInitialized = true
            }
        }

        private val OOXML_EXTENSIONS = setOf("docx", "xlsx", "pptx")

        private val SENSITIVE_EXIF_TAGS = arrayOf(
            ExifInterface.TAG_MAKE,
            ExifInterface.TAG_MODEL,
            ExifInterface.TAG_SOFTWARE,
            ExifInterface.TAG_DATETIME,
            ExifInterface.TAG_DATETIME_ORIGINAL,
            ExifInterface.TAG_DATETIME_DIGITIZED,
            ExifInterface.TAG_GPS_LATITUDE,
            ExifInterface.TAG_GPS_LATITUDE_REF,
            ExifInterface.TAG_GPS_LONGITUDE,
            ExifInterface.TAG_GPS_LONGITUDE_REF,
            ExifInterface.TAG_GPS_ALTITUDE,
            ExifInterface.TAG_GPS_ALTITUDE_REF,
            ExifInterface.TAG_GPS_TIMESTAMP,
            ExifInterface.TAG_GPS_DATESTAMP
        )

        private const val DEFAULT_CORE_XML =
            "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                "<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\" " +
                "xmlns:dc=\"http://purl.org/dc/elements/1.1/\"/>"

        private fun detectKind(path: Path): Kind {
            val mime = MimeType.guessFromPath(path.toString())
            return when {
                mime.isAudio -> Kind.AUDIO
                mime.isImage -> Kind.IMAGE
                mime.isPdf -> Kind.PDF
                else -> Kind.OOXML
            }
        }

        fun isSupported(mimeType: MimeType, path: Path): Boolean {
            if (!path.isLinuxPath) return false
            if (mimeType.isAudio || mimeType.isImage || mimeType.isPdf) return true
            val ext = path.fileName.toString().substringAfterLast('.', "").lowercase()
            return ext in OOXML_EXTENSIONS
        }

        fun show(path: Path, fragment: Fragment) {
            EditAudioTagsDialogFragment().putArgs(Args(path)).show(fragment)
        }
    }

    @Parcelize
    class Args(val path: @WriteWith<ParcelableParceler> Path) : ParcelableArgs
}
