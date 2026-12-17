/*
 * Copyright (c) 2018 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.result.contract.ActivityResultContract
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.viewpager2.adapter.FragmentStateAdapter
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.tabs.TabLayoutMediator
import java8.nio.file.Path
import me.zhanghai.android.files.R
import me.zhanghai.android.files.app.AppActivity
import me.zhanghai.android.files.apps.InstalledAppsFragment
import me.zhanghai.android.files.databinding.FileListActivityBinding
import me.zhanghai.android.files.file.MimeType
import me.zhanghai.android.files.util.createIntent
import me.zhanghai.android.files.util.extraPath
import me.zhanghai.android.files.util.putArgs

class FileListActivity : AppActivity() {
    private lateinit var binding: FileListActivityBinding
    private lateinit var pagerAdapter: TabsPagerAdapter
    private var tabMediator: TabLayoutMediator? = null
    private var currentPinnedTabs: List<PinnedTabsManager.PinnedTab> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = FileListActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.tabLayout) { view, insets ->
            val top = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
            view.updatePadding(top = top)
            insets
        }

        PinnedTabsManager.ensureLoaded(this)
        pagerAdapter = TabsPagerAdapter()
        binding.viewPager.adapter = pagerAdapter
        binding.viewPager.offscreenPageLimit = 3

        PinnedTabsManager.tabsLiveData.observe(this) { tabs ->
            currentPinnedTabs = tabs
            pagerAdapter.notifyDataSetChanged()
            val showTabs = tabs.isNotEmpty()
            binding.tabLayout.isVisible = showTabs
            binding.viewPager.isUserInputEnabled = showTabs
            tabMediator?.detach()
            if (showTabs) {
                tabMediator = TabLayoutMediator(binding.tabLayout, binding.viewPager) { tab, pos ->
                    if (pos == 0) {
                        tab.text = getString(R.string.storage_primary_name)
                    } else {
                        val pt = tabs.getOrNull(pos - 1)
                        tab.text = pt?.title ?: ""
                        tab.view.setOnLongClickListener {
                            if (pt != null) {
                                MaterialAlertDialogBuilder(this)
                                    .setTitle(R.string.unpin_tab)
                                    .setMessage(pt.title)
                                    .setPositiveButton(android.R.string.ok) { _, _ ->
                                        PinnedTabsManager.removeTab(this, pt.id)
                                    }
                                    .setNegativeButton(android.R.string.cancel, null)
                                    .show()
                            }
                            true
                        }
                    }
                }.also { it.attach() }
            }
        }
    }

    override fun onKeyShortcut(keyCode: Int, event: KeyEvent): Boolean {
        val currentTag = "f${pagerAdapter.getItemId(binding.viewPager.currentItem)}"
        val currentFrag = supportFragmentManager.findFragmentByTag(currentTag) as? FileListFragment
        if (currentFrag != null && currentFrag.onKeyShortcut(keyCode, event)) {
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    private inner class TabsPagerAdapter : FragmentStateAdapter(this) {
        override fun getItemCount(): Int = 1 + currentPinnedTabs.size

        override fun getItemId(position: Int): Long =
            if (position == 0) 0L else currentPinnedTabs[position - 1].id.hashCode().toLong()

        override fun containsItem(itemId: Long): Boolean =
            itemId == 0L || currentPinnedTabs.any { it.id.hashCode().toLong() == itemId }

        override fun createFragment(position: Int): Fragment {
            if (position == 0) {
                return FileListFragment().putArgs(FileListFragment.Args(intent))
            }
            val tab = currentPinnedTabs[position - 1]
            return when (tab.type) {
                PinnedTabsManager.TabType.APPS -> InstalledAppsFragment.newEmbeddedInstance()
                PinnedTabsManager.TabType.FOLDER -> {
                    val p = tab.toPathOrNull()
                    val tabIntent = if (p != null) createViewIntent(p) else intent
                    FileListFragment().putArgs(FileListFragment.Args(tabIntent))
                }
            }
        }
    }

    companion object {
        fun createViewIntent(path: Path): Intent =
            FileListActivity::class.createIntent()
                .setAction(Intent.ACTION_VIEW)
                .apply { extraPath = path }
    }

    class OpenFileContract : ActivityResultContract<List<MimeType>, Path?>() {
        override fun createIntent(context: Context, input: List<MimeType>): Intent =
            FileListActivity::class.createIntent()
                .setAction(Intent.ACTION_OPEN_DOCUMENT)
                .setType(MimeType.ANY.value)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_MIME_TYPES, input.map { it.value }.toTypedArray())

        override fun parseResult(resultCode: Int, intent: Intent?): Path? =
            if (resultCode == RESULT_OK) intent?.extraPath else null
    }

    class CreateFileContract : ActivityResultContract<Triple<MimeType, String?, Path?>, Path?>() {
        override fun createIntent(
            context: Context,
            input: Triple<MimeType, String?, Path?>
        ): Intent =
            FileListActivity::class.createIntent()
                .setAction(Intent.ACTION_CREATE_DOCUMENT)
                .setType(input.first.value)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .apply {
                    input.second?.let { putExtra(Intent.EXTRA_TITLE, it) }
                    input.third?.let { extraPath = it }
                }

        override fun parseResult(resultCode: Int, intent: Intent?): Path? =
            if (resultCode == RESULT_OK) intent?.extraPath else null
    }

    class OpenDirectoryContract : ActivityResultContract<Path?, Path?>() {
        override fun createIntent(context: Context, input: Path?): Intent =
            FileListActivity::class.createIntent()
                .setAction(Intent.ACTION_OPEN_DOCUMENT_TREE)
                .apply { input?.let { extraPath = it } }

        override fun parseResult(resultCode: Int, intent: Intent?): Path? =
            if (resultCode == RESULT_OK) intent?.extraPath else null
    }
}
