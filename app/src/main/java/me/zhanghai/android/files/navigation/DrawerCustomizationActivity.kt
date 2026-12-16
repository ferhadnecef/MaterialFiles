package me.zhanghai.android.files.navigation

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import androidx.fragment.app.add
import androidx.fragment.app.commit
import me.zhanghai.android.files.R
import me.zhanghai.android.files.app.AppActivity
import me.zhanghai.android.files.databinding.DrawerEditorFragmentBinding
import me.zhanghai.android.files.ui.PreferenceFragmentCompat

class DrawerCustomizationActivity : AppActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        findViewById<View>(android.R.id.content)
        if (savedInstanceState == null) {
            supportFragmentManager.commit {
                add<DrawerCustomizationFragment>(android.R.id.content)
            }
        }
    }
}

class DrawerCustomizationFragment : Fragment() {
    private lateinit var binding: DrawerEditorFragmentBinding

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = DrawerEditorFragmentBinding.inflate(inflater, container, false)
        .also { binding = it }
        .root

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val activity = requireActivity() as AppCompatActivity
        activity.setSupportActionBar(binding.toolbar)
        activity.supportActionBar?.apply {
            setDisplayHomeAsUpEnabled(true)
            setTitle(R.string.drawer_editor_title)
        }

        if (childFragmentManager.findFragmentById(R.id.preferenceFragment) == null) {
            childFragmentManager.commit {
                replace(R.id.preferenceFragment, DrawerEditorPreferenceFragment())
            }
        }
    }
}

class DrawerEditorPreferenceFragment : PreferenceFragmentCompat() {
    override fun onCreatePreferencesFix(savedInstanceState: Bundle?, rootKey: String?) {
        addPreferencesFromResource(R.xml.drawer_editor)
        findPreference<androidx.preference.Preference>("drawer_section_order_btn")
            ?.setOnPreferenceClickListener {
                showSectionOrderDialog()
                true
            }
    }

    private fun showSectionOrderDialog() {
        val ctx = requireContext()
        val defaultOrder = listOf("storages", "standard", "bookmarks", "menu")
        val saved = me.zhanghai.android.files.settings.Settings.DRAWER_SECTION_ORDER.value
            ?.split(',')?.map { it.trim() }?.filter { it in defaultOrder }.orEmpty()
        val order = (saved + defaultOrder).distinct().toMutableList()
        val labels = mapOf(
            "storages" to getString(R.string.drawer_section_storages),
            "standard" to getString(R.string.drawer_section_standard),
            "bookmarks" to getString(R.string.drawer_section_bookmarks),
            "menu" to getString(R.string.drawer_section_menu)
        )
        val listLayout = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, pad / 2)
        }
        lateinit var rebuildRows: () -> Unit
        rebuildRows = {
            listLayout.removeAllViews()
            order.forEachIndexed { idx, key ->
                val row = android.widget.LinearLayout(ctx).apply {
                    orientation = android.widget.LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    val vp = (8 * resources.displayMetrics.density).toInt()
                    setPadding(0, vp, 0, vp)
                }
                val titleView = android.widget.TextView(ctx).apply {
                    text = "${idx + 1}. ${labels[key] ?: key}"
                    textSize = 15f
                    layoutParams = android.widget.LinearLayout.LayoutParams(
                        0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                    )
                }
                val upBtn = android.widget.Button(ctx).apply {
                    text = "↑"
                    isEnabled = idx > 0
                    setOnClickListener {
                        if (idx > 0) {
                            java.util.Collections.swap(order, idx, idx - 1)
                            rebuildRows()
                        }
                    }
                }
                val downBtn = android.widget.Button(ctx).apply {
                    text = "↓"
                    isEnabled = idx < order.lastIndex
                    setOnClickListener {
                        if (idx < order.lastIndex) {
                            java.util.Collections.swap(order, idx, idx + 1)
                            rebuildRows()
                        }
                    }
                }
                row.addView(titleView)
                row.addView(upBtn)
                row.addView(downBtn)
                listLayout.addView(row)
            }
        }
        rebuildRows()
        com.google.android.material.dialog.MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.drawer_editor_section_order)
            .setView(listLayout)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                me.zhanghai.android.files.settings.Settings.DRAWER_SECTION_ORDER.putValue(
                    order.joinToString(",")
                )
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
