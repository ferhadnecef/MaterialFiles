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
    }
}
