/*
 * Copyright (c) 2019 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.text

import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.SubMenu
import android.view.View
import android.view.ViewGroup
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.children
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import io.github.rosemoe.sora.event.ContentChangeEvent
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme
import java8.nio.file.Path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.parcelize.Parcelize
import me.zhanghai.android.files.R
import me.zhanghai.android.files.databinding.TextEditorFragmentBinding
import me.zhanghai.android.files.settings.Settings
import me.zhanghai.android.files.util.ActionState
import me.zhanghai.android.files.util.DataState
import me.zhanghai.android.files.util.ParcelableArgs
import me.zhanghai.android.files.util.addOnBackPressedCallback
import me.zhanghai.android.files.util.args
import me.zhanghai.android.files.util.extraPath
import me.zhanghai.android.files.util.fadeInUnsafe
import me.zhanghai.android.files.util.fadeOutUnsafe
import me.zhanghai.android.files.util.isReady
import me.zhanghai.android.files.util.showToast
import me.zhanghai.android.files.util.valueCompat
import me.zhanghai.android.files.util.viewModels
import java.nio.charset.Charset

class TextEditorFragment : Fragment(), ConfirmReloadDialogFragment.Listener,
    ConfirmCloseDialogFragment.Listener {
    private val args by args<Args>()
    private lateinit var argsFile: Path

    private lateinit var binding: TextEditorFragmentBinding

    private lateinit var menuBinding: MenuBinding

    private val viewModel by viewModels { { TextEditorViewModel(argsFile) } }

    private lateinit var onBackPressedCallback: OnBackPressedCallback

    private var isSettingText = false
    private var lastAppliedText: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setHasOptionsMenu(true)

        lifecycleScope.launchWhenStarted {
            onBackPressedCallback = object : OnBackPressedCallback(false) {
                override fun handleOnBackPressed() {
                    ConfirmCloseDialogFragment.show(this@TextEditorFragment)
                }
            }
            addOnBackPressedCallback(onBackPressedCallback)

            launch { viewModel.encoding.collect { onEncodingChanged(it) } }
            launch { viewModel.textState.collect { onTextStateChanged(it) } }
            launch {
                viewModel.isTextChanged.collect { changed ->
                    onBackPressedCallback.isEnabled = changed
                    onIsTextChangedChanged(changed)
                }
            }
            launch { viewModel.writeFileState.collect { onWriteFileStateChanged(it) } }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View =
        TextEditorFragmentBinding.inflate(inflater, container, false)
            .also { binding = it }
            .root

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val argsFile = args.intent.extraPath
        if (argsFile == null) {
            finish()
            return
        }
        this.argsFile = argsFile

        val activity = requireActivity() as AppCompatActivity
        activity.lifecycleScope.launchWhenCreated {
            activity.setSupportActionBar(binding.toolbar)
            activity.supportActionBar!!.setDisplayHomeAsUpEnabled(true)
        }

        val fontSize = Settings.TEXT_EDITOR_FONT_SIZE.valueCompat.coerceIn(10, 32).toFloat()
        binding.codeEditor.apply {
            isWordwrap = true
            isLineNumberEnabled = false
            setTextSize(fontSize)
            colorScheme = createThemedColorScheme()
            subscribeEvent(ContentChangeEvent::class.java) { _, _ ->
                if (isSettingText) return@subscribeEvent
                if (viewModel.textState.value !is DataState.Success) return@subscribeEvent
                viewModel.isTextChanged.value = true
            }
        }
    }

    private fun resolveThemeColor(attr: Int, fallback: Int): Int {
        val ctx = requireContext()
        val tv = TypedValue()
        if (!ctx.theme.resolveAttribute(attr, tv, true)) return fallback
        if (tv.type in TypedValue.TYPE_FIRST_COLOR_INT..TypedValue.TYPE_LAST_COLOR_INT) {
            return tv.data
        }
        if (tv.resourceId != 0) {
            ContextCompat.getColorStateList(ctx, tv.resourceId)?.let { return it.defaultColor }
            runCatching { return ContextCompat.getColor(ctx, tv.resourceId) }
        }
        return fallback
    }

    private fun createThemedColorScheme(): EditorColorScheme {
        val bg = resolveThemeColor(android.R.attr.windowBackground, Color.TRANSPARENT)
        val isDark = if (Color.alpha(bg) == 0) {
            (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        } else {
            (Color.red(bg) * 0.299 + Color.green(bg) * 0.587 + Color.blue(bg) * 0.114) < 128
        }
        val fg = resolveThemeColor(
            android.R.attr.textColorPrimary,
            if (isDark) Color.WHITE else Color.BLACK
        )
        val accent = resolveThemeColor(androidx.appcompat.R.attr.colorAccent, 0xFF52B79C.toInt())
        return EditorColorScheme().apply {
            setColor(EditorColorScheme.WHOLE_BACKGROUND, if (Settings.GLASS_THEME.valueCompat) Color.TRANSPARENT else bg)
            setColor(EditorColorScheme.TEXT_NORMAL, fg)
            setColor(EditorColorScheme.LINE_NUMBER_BACKGROUND, Color.TRANSPARENT)
            setColor(EditorColorScheme.CURRENT_LINE, if (isDark) 0x14FFFFFF else 0x0C000000)
            setColor(EditorColorScheme.SELECTION_INSERT, accent)
            setColor(EditorColorScheme.SELECTION_HANDLE, accent)
            setColor(EditorColorScheme.SELECTED_TEXT_BACKGROUND, (accent and 0x00FFFFFF) or 0x44000000)
        }
    }

    override fun onDestroyView() {
        binding.codeEditor.release()
        super.onDestroyView()
    }

    override fun onCreateOptionsMenu(menu: Menu, inflater: MenuInflater) {
        super.onCreateOptionsMenu(menu, inflater)

        menuBinding = MenuBinding.inflate(menu, inflater)
    }

    override fun onPrepareOptionsMenu(menu: Menu) {
        super.onPrepareOptionsMenu(menu)

        updateSaveMenuItem()
        updateEncodingMenuItems()
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean =
        when (item.itemId) {
            R.id.action_save -> {
                save()
                true
            }
            R.id.action_reload -> {
                onReload()
                true
            }
            R.id.action_format_json -> {
                formatJson()
                true
            }
            R.id.action_font_size_increase -> {
                changeFontSize(2)
                true
            }
            R.id.action_font_size_decrease -> {
                changeFontSize(-2)
                true
            }
            Menu.FIRST -> {
                lastAppliedText = null
                viewModel.isTextChanged.value = false
                viewModel.encoding.value = Charset.forName(item.titleCondensed!!.toString())
                true
            }
            else -> super.onOptionsItemSelected(item)
        }

    fun onSupportNavigateUp(): Boolean {
        if (onBackPressedCallback.isEnabled) {
            onBackPressedCallback.handleOnBackPressed()
            return true
        }
        return false
    }

    override fun finish() {
        requireActivity().finish()
    }

    private fun onEncodingChanged(encoding: Charset) {
        updateEncodingMenuItems()
    }

    private fun updateEncodingMenuItems() {
        if (!this::menuBinding.isInitialized) {
            return
        }
        val charsetName = viewModel.encoding.value.name()
        val charsetItem = menuBinding.encodingSubMenu.children
            .find { it.titleCondensed == charsetName }!!
        charsetItem.isChecked = true
    }

    private fun onTextStateChanged(state: DataState<String>) {
        updateTitle()
        when (state) {
            is DataState.Loading -> {
                binding.progress.fadeInUnsafe()
                binding.errorText.fadeOutUnsafe()
                binding.codeEditor.fadeOutUnsafe()
            }
            is DataState.Success -> {
                binding.progress.fadeOutUnsafe()
                binding.errorText.fadeOutUnsafe()
                binding.codeEditor.fadeInUnsafe()
                if (!viewModel.isTextChanged.value) {
                    setText(state.data)
                }
            }
            is DataState.Error -> {
                state.throwable.printStackTrace()
                binding.progress.fadeOutUnsafe()
                binding.errorText.fadeInUnsafe()
                binding.errorText.text = state.throwable.toString()
                binding.codeEditor.fadeOutUnsafe()
            }
        }
    }

    private fun setText(text: String?) {
        val next = text ?: ""
        if (lastAppliedText !== next) {
            lastAppliedText = next
            isSettingText = true
            binding.codeEditor.setText(next)
            isSettingText = false
        }
        viewModel.isTextChanged.value = false
    }

    private fun onIsTextChangedChanged(changed: Boolean) {
        updateTitle()
    }

    private fun updateTitle() {
        val fileName = viewModel.file.value.fileName.toString()
        val changed = viewModel.isTextChanged.value
        requireActivity().title = getString(
            if (changed) {
                R.string.text_editor_title_changed_format
            } else {
                R.string.text_editor_title_format
            }, fileName
        )
    }

    private fun formatJson() {
        val raw = binding.codeEditor.text.toString().trim()
        if (raw.isEmpty()) return
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val formatted = withContext(Dispatchers.Default) {
                    if (raw.startsWith("[")) {
                        org.json.JSONArray(raw).toString(2)
                    } else {
                        org.json.JSONObject(raw).toString(2)
                    }
                }
                if (!isAdded) return@launch
                binding.codeEditor.setText(formatted)
                showToast(R.string.text_editor_json_formatted)
            } catch (e: Exception) {
                if (!isAdded) return@launch
                showToast(getString(R.string.text_editor_json_invalid, e.localizedMessage ?: ""))
            }
        }
    }

    private fun onReload() {
        if (viewModel.isTextChanged.value) {
            ConfirmReloadDialogFragment.show(this)
        } else {
            reload()
        }
    }

    override fun reload() {
        lastAppliedText = null
        viewModel.isTextChanged.value = false
        viewModel.reload()
    }

    private fun save() {
        val text = binding.codeEditor.text.toString()
        viewModel.writeFile(argsFile, text, requireContext())
    }

    private fun onWriteFileStateChanged(state: ActionState<Pair<Path, String>, Unit>) {
        when (state) {
            is ActionState.Ready, is ActionState.Running -> updateSaveMenuItem()
            is ActionState.Success -> {
                showToast(R.string.text_editor_save_success)
                viewModel.finishWritingFile()
                viewModel.isTextChanged.value = false
            }
            is ActionState.Error -> viewModel.finishWritingFile()
        }
    }

    private fun changeFontSize(delta: Int) {
        val next = (Settings.TEXT_EDITOR_FONT_SIZE.valueCompat + delta).coerceIn(10, 32)
        Settings.TEXT_EDITOR_FONT_SIZE.putValue(next)
        binding.codeEditor.setTextSize(next.toFloat())
        showToast("${next} sp")
    }

    private fun updateSaveMenuItem() {
        if (!this::menuBinding.isInitialized) {
            return
        }
        menuBinding.saveItem.isEnabled = viewModel.writeFileState.value.isReady
    }

    @Parcelize
    class Args(val intent: Intent) : ParcelableArgs

    private class MenuBinding private constructor(
        val menu: Menu,
        val saveItem: MenuItem,
        val encodingSubMenu: SubMenu
    ) {
        companion object {
            fun inflate(menu: Menu, inflater: MenuInflater): MenuBinding {
                inflater.inflate(R.menu.text_editor, menu)
                val encodingSubMenu = menu.findItem(R.id.action_encoding).subMenu!!
                for ((charsetName, charset) in Charset.availableCharsets()) {
                    // HACK: Use titleCondensed to store charset name.
                    encodingSubMenu.add(Menu.NONE, Menu.FIRST, Menu.NONE, charset.displayName())
                        .titleCondensed = charsetName
                }
                encodingSubMenu.setGroupCheckable(Menu.NONE, true, true)
                return MenuBinding(menu, menu.findItem(R.id.action_save), encodingSubMenu)
            }
        }
    }
}
