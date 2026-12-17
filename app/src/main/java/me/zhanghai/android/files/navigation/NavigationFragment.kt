/*
 * Copyright (c) 2018 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.navigation

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.lifecycle.LifecycleOwner
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java8.nio.file.Path
import me.zhanghai.android.files.databinding.NavigationFragmentBinding
import me.zhanghai.android.files.filelist.FileListDividerItemDecoration
import me.zhanghai.android.files.settings.Settings
import me.zhanghai.android.files.util.startActivitySafe

class NavigationFragment : Fragment(), NavigationItem.Listener {
    private lateinit var binding: NavigationFragmentBinding

    private lateinit var adapter: NavigationListAdapter

    private var dividerDecoration: FileListDividerItemDecoration? = null

    lateinit var listener: Listener

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View =
        NavigationFragmentBinding.inflate(inflater, container, false)
            .also { binding = it }
            .root

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        super.onActivityCreated(savedInstanceState)

        binding.recyclerView.setHasFixedSize(true)
        // TODO: Needed?
        //binding.recyclerView.setItemAnimator(new NoChangeAnimationItemAnimator())
        val context = requireContext()
        binding.recyclerView.layoutManager = LinearLayoutManager(context)
        adapter = NavigationListAdapter(this, context)
        binding.recyclerView.adapter = adapter
        me.zhanghai.android.files.theme.custom.GlassThemeHelper.applyDrawerGlass(binding.root)

        val touchHelper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN,
            ItemTouchHelper.START or ItemTouchHelper.END
        ) {
            override fun isLongPressDragEnabled(): Boolean = false

            override fun getSwipeDirs(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder
            ): Int {
                val pos = viewHolder.bindingAdapterPosition
                val item = if (pos in 0 until adapter.itemCount) adapter.getItem(pos) else null
                if (item == null ||
                    item.stableKey == "menu:${me.zhanghai.android.files.R.string.navigation_settings}" ||
                    item.stableKey == "menu:${me.zhanghai.android.files.R.string.navigation_customize_drawer}"
                ) {
                    return 0
                }
                return super.getSwipeDirs(recyclerView, viewHolder)
            }

            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean {
                val from = viewHolder.bindingAdapterPosition
                val to = target.bindingAdapterPosition
                if (from == RecyclerView.NO_POSITION || to == RecyclerView.NO_POSITION) return false
                adapter.swapItems(from, to)
                return true
            }

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
                val pos = viewHolder.bindingAdapterPosition
                if (pos == RecyclerView.NO_POSITION) return
                val item = adapter.getItem(pos) ?: run {
                    adapter.notifyItemChanged(pos)
                    return
                }
                val title = item.getTitle(requireContext())
                com.google.android.material.dialog.MaterialAlertDialogBuilder(requireContext())
                    .setTitle(me.zhanghai.android.files.R.string.drawer_hide_confirm_title)
                    .setMessage(getString(me.zhanghai.android.files.R.string.drawer_hide_confirm_message, title))
                    .setPositiveButton(me.zhanghai.android.files.R.string.drawer_hide_action) { _, _ ->
                        DrawerHiddenHelper.hide(item.stableKey, title)
                    }
                    .setNegativeButton(android.R.string.cancel) { _, _ ->
                        adapter.notifyItemChanged(pos)
                    }
                    .setOnCancelListener {
                        adapter.notifyItemChanged(pos)
                    }
                    .show()
            }

            override fun clearView(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder
            ) {
                super.clearView(recyclerView, viewHolder)
                val keys = adapter.getOrderedKeys()
                if (keys.isNotEmpty()) {
                    Settings.DRAWER_ITEM_ORDER.putValue(keys.joinToString("\n"))
                }
            }
        })
        touchHelper.attachToRecyclerView(binding.recyclerView)
        adapter.onStartDrag = { vh -> touchHelper.startDrag(vh) }

        val viewLifecycleOwner = viewLifecycleOwner
        NavigationItemListLiveData.observe(viewLifecycleOwner) { onNavigationItemsChanged(it) }
        listener.observeCurrentPath(viewLifecycleOwner) { onCurrentPathChanged(it) }
        Settings.DRAWER_DIVIDERS.observe(viewLifecycleOwner) { onDrawerDividersChanged(it) }
    }

    private fun onDrawerDividersChanged(showDividers: Boolean) {
        val existing = dividerDecoration
        if (showDividers) {
            if (existing == null) {
                val deco = FileListDividerItemDecoration(requireContext())
                dividerDecoration = deco
                binding.recyclerView.addItemDecoration(deco)
            }
        } else if (existing != null) {
            binding.recyclerView.removeItemDecoration(existing)
            dividerDecoration = null
        }
    }

    private fun onNavigationItemsChanged(navigationItems: List<NavigationItem?>) {
        adapter.replace(navigationItems)
    }

    private fun onCurrentPathChanged(path: Path) {
        adapter.notifyCheckedChanged()
    }

    override val currentPath: Path
        get() = listener.currentPath

    override fun navigateTo(path: Path) {
        listener.navigateTo(path)
    }

    override fun navigateToRoot(path: Path) {
        listener.navigateToRoot(path)
    }

    override fun launchIntent(intent: Intent) {
        startActivitySafe(intent)
    }

    override fun closeNavigationDrawer() {
        listener.closeNavigationDrawer()
    }

    interface Listener {
        val currentPath: Path
        fun navigateTo(path: Path)
        fun navigateToRoot(path: Path)
        fun navigateToDefaultRoot()
        fun observeCurrentPath(owner: LifecycleOwner, observer: (Path) -> Unit)
        fun closeNavigationDrawer()
    }
}
