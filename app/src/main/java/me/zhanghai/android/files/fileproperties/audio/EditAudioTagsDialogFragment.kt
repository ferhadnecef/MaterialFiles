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
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import java8.nio.file.Path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.parcelize.Parcelize
import kotlinx.parcelize.WriteWith
import me.zhanghai.android.files.R
import me.zhanghai.android.files.compat.use
import me.zhanghai.android.files.util.ParcelableArgs
import me.zhanghai.android.files.util.ParcelableParceler
import me.zhanghai.android.files.util.args
import me.zhanghai.android.files.util.putArgs
import me.zhanghai.android.files.util.show
import me.zhanghai.android.files.util.showToast
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.TagOptionSingleton

class EditAudioTagsDialogFragment : AppCompatDialogFragment() {
    private val args by args<Args>()

    private lateinit var titleEdit: TextInputEditText
    private lateinit var artistEdit: TextInputEditText
    private lateinit var albumEdit: TextInputEditText
    private lateinit var yearEdit: TextInputEditText

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val context = requireContext()
        val dp = { v: Int -> (v * resources.displayMetrics.density).toInt() }

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }

        fun addField(hintRes: Int): TextInputEditText {
            val edit = TextInputEditText(context).apply {
                isSingleLine = true
            }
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

        titleEdit = addField(R.string.file_properties_media_title)
        artistEdit = addField(R.string.file_properties_audio_artist)
        albumEdit = addField(R.string.file_properties_audio_album)
        yearEdit = addField(R.string.file_properties_audio_year)

        val actionsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        }
        val fromNameBtn = MaterialButton(
            context,
            null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle
        ).apply {
            text = getString(R.string.audio_tags_from_filename)
            setOnClickListener {
                val baseName = args.path.fileName.toString().substringBeforeLast('.')
                val sepIdx = baseName.indexOf(" — ").takeIf { it > 0 }
                    ?: baseName.indexOf(" - ").takeIf { it > 0 }
                if (sepIdx != null) {
                    val artistPart = baseName.substring(0, sepIdx).trim()
                    val titlePart = baseName.substring(sepIdx + 3).trim()
                    if (artistPart.isNotEmpty()) artistEdit.setText(artistPart)
                    if (titlePart.isNotEmpty()) titleEdit.setText(titlePart)
                } else {
                    titleEdit.setText(baseName)
                }
            }
        }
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
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    val file = args.path.toFile()
                    TagOptionSingleton.getInstance().isAndroid = true
                    val audioFile = AudioFileIO.read(file)
                    val tag = audioFile.tag
                    listOf(
                        tag?.getFirst(FieldKey.TITLE).orEmpty(),
                        tag?.getFirst(FieldKey.ARTIST).orEmpty(),
                        tag?.getFirst(FieldKey.ALBUM).orEmpty(),
                        tag?.getFirst(FieldKey.YEAR).orEmpty()
                    )
                }.getOrElse {
                    runCatching {
                        MediaMetadataRetriever().use { mmr ->
                            mmr.setDataSource(args.path.toFile().path)
                            listOf(
                                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE).orEmpty(),
                                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST).orEmpty(),
                                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM).orEmpty(),
                                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR).orEmpty()
                            )
                        }
                    }.getOrDefault(listOf("", "", "", ""))
                }
            }
            if (isAdded) {
                titleEdit.setText(loaded[0])
                artistEdit.setText(loaded[1])
                albumEdit.setText(loaded[2])
                yearEdit.setText(loaded[3])
            }
        }
    }

    private fun saveTags() {
        val appContext = requireContext().applicationContext
        val fm = parentFragmentManager
        val titleVal = titleEdit.text?.toString()?.trim().orEmpty()
        val artistVal = artistEdit.text?.toString()?.trim().orEmpty()
        val albumVal = albumEdit.text?.toString()?.trim().orEmpty()
        val yearVal = yearEdit.text?.toString()?.trim().orEmpty()

        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val file = args.path.toFile()
                    TagOptionSingleton.getInstance().isAndroid = true
                    val audioFile = AudioFileIO.read(file)
                    val tag = audioFile.tagOrCreateAndSetDefault
                    fun setOrDelete(key: FieldKey, value: String) {
                        if (value.isEmpty()) tag.deleteField(key) else tag.setField(key, value)
                    }
                    setOrDelete(FieldKey.TITLE, titleVal)
                    setOrDelete(FieldKey.ARTIST, artistVal)
                    setOrDelete(FieldKey.ALBUM, albumVal)
                    setOrDelete(FieldKey.YEAR, yearVal)
                    audioFile.commit()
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

    companion object {
        const val REQUEST_KEY_SAVED = "edit_audio_tags_saved"

        fun show(path: Path, fragment: Fragment) {
            EditAudioTagsDialogFragment().putArgs(Args(path)).show(fragment)
        }
    }

    @Parcelize
    class Args(val path: @WriteWith<ParcelableParceler> Path) : ParcelableArgs
}
