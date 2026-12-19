package me.zhanghai.android.files.apps

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.format.DateUtils
import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.PopupMenu
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SearchView
import androidx.core.content.ContextCompat
import androidx.core.view.MenuProvider
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.dispose
import coil.load
import java8.nio.file.Paths
import me.zhanghai.android.files.R
import me.zhanghai.android.files.coil.AppIconLargePackageName
import me.zhanghai.android.files.compat.registerReceiverCompat
import me.zhanghai.android.files.databinding.InstalledAppGridItemBinding
import me.zhanghai.android.files.databinding.InstalledAppItemBinding
import me.zhanghai.android.files.databinding.InstalledAppsFragmentBinding
import me.zhanghai.android.files.file.fileProviderUri
import me.zhanghai.android.files.file.loadFileItem
import me.zhanghai.android.files.filelist.FileListActivity
import me.zhanghai.android.files.filelist.FileListViewModel
import me.zhanghai.android.files.provider.archive.createArchiveRootPath
import me.zhanghai.android.files.filelist.PinnedTabsManager
import me.zhanghai.android.files.filelist.fileItemSetOf
import me.zhanghai.android.files.ui.CapsuleItemHelper
import me.zhanghai.android.files.util.addOnBackPressedCallback
import me.zhanghai.android.files.util.startActivitySafe
import java.io.File
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Calendar
import java.util.Date
import java.util.concurrent.Executors

class InstalledAppsFragment : Fragment() {
    data class AppEntry(
        val label: String,
        val packageName: String,
        val versionName: String,
        val sourcePath: String,
        val apkSize: Long,
        val lastUpdateTime: Long,
        val metaText: String,
        val isSystem: Boolean,
        val hasSplits: Boolean
    )

    private enum class SortBy { NAME, SIZE, INSTALL_TIME }

    companion object {
        private const val ARG_EMBEDDED_TAB = "arg_embedded_tab"
        private const val PREF_GRID = "installed_apps_view_grid"
        private const val PREF_SORT_BY = "installed_apps_sort_by"
        private const val PREF_SORT_ASC = "installed_apps_sort_asc"

        @Volatile
        private var cachedApps: List<AppEntry>? = null

        fun newEmbeddedInstance(): InstalledAppsFragment = InstalledAppsFragment().apply {
            arguments = Bundle().apply { putBoolean(ARG_EMBEDDED_TAB, true) }
        }
    }

    private lateinit var binding: InstalledAppsFragmentBinding
    private val executor = Executors.newSingleThreadExecutor()
    private val reloadHandler = Handler(Looper.getMainLooper())
    private val reloadRunnable = Runnable { loadApps() }
    private var packageChangedReceiver: BroadcastReceiver? = null
    private val packageChangedFilter = IntentFilter().apply {
        addAction(Intent.ACTION_PACKAGE_ADDED)
        addAction(Intent.ACTION_PACKAGE_REPLACED)
        addAction(Intent.ACTION_PACKAGE_REMOVED)
        addAction(Intent.ACTION_PACKAGE_CHANGED)
        addDataScheme("package")
    }
    private val allApps = mutableListOf<AppEntry>()
    private val filteredApps = mutableListOf<AppEntry>()
    private val selectedPackages = linkedSetOf<String>()
    private val pendingUninstalls = ArrayDeque<String>()
    private val uninstallLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        launchNextUninstall()
    }
    private lateinit var adapter: AppsAdapter
    private var showSystem = false
    private var isGridView = false
    private var sortBy = SortBy.NAME
    private var sortAsc = true
    private var searchQuery = ""
    private var currentMenu: Menu? = null
    private var searchMenuItem: MenuItem? = null
    private var searchView: SearchView? = null
    private var isSearchExpanded = false
    private lateinit var onBackPressedCallback: OnBackPressedCallback
    private val isEmbeddedTab: Boolean
        get() = arguments?.getBoolean(ARG_EMBEDDED_TAB, false) == true

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = InstalledAppsFragmentBinding.inflate(inflater, container, false)
        .also { binding = it }
        .root

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        onBackPressedCallback = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                if (selectedPackages.isNotEmpty()) {
                    clearSelection()
                } else {
                    collapseSearch()
                }
            }
        }
        addOnBackPressedCallback(onBackPressedCallback)

        val prefs = PreferenceManager.getDefaultSharedPreferences(requireContext())
        isGridView = prefs.getBoolean(PREF_GRID, false)
        sortBy = try {
            SortBy.valueOf(prefs.getString(PREF_SORT_BY, SortBy.NAME.name) ?: SortBy.NAME.name)
        } catch (_: Exception) {
            SortBy.NAME
        }
        sortAsc = prefs.getBoolean(PREF_SORT_ASC, true)

        adapter = AppsAdapter()
        binding.recyclerView.setHasFixedSize(true)
        binding.recyclerView.setItemViewCacheSize(24)
        updateLayoutManager()
        binding.recyclerView.adapter = adapter
        if (isEmbeddedTab) {
            CapsuleItemHelper.applyTabListTopPadding(binding.recyclerView)
        }
        binding.swipeRefreshLayout.setOnRefreshListener { loadApps() }
        if (me.zhanghai.android.files.theme.custom.GlassThemeHelper.isGlassEnabled()) {
            binding.appBarLayout.setBackgroundColor(android.graphics.Color.TRANSPARENT)
            binding.appBarLayout.outlineProvider = null
        }

        if (isEmbeddedTab) {
            binding.toolbar.setTitle(R.string.installed_apps_title)
            binding.toolbar.setNavigationIcon(R.drawable.menu_icon_control_normal_24dp)
            binding.toolbar.inflateMenu(R.menu.installed_apps)
            setupMenu(binding.toolbar.menu)
            binding.toolbar.setOnMenuItemClickListener { onMenuSelected(it) }
            binding.toolbar.setNavigationOnClickListener {
                if (selectedPackages.isNotEmpty()) {
                    clearSelection()
                } else if (isSearchActive) {
                    collapseSearch()
                } else {
                    (activity as? FileListActivity)?.openDrawer()
                }
            }
        } else {
            val activity = requireActivity() as AppCompatActivity
            activity.setSupportActionBar(binding.toolbar)
            activity.supportActionBar?.apply {
                setDisplayHomeAsUpEnabled(true)
                setTitle(R.string.installed_apps_title)
            }
            activity.addMenuProvider(object : MenuProvider {
                override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
                    menuInflater.inflate(R.menu.installed_apps, menu)
                    setupMenu(menu)
                }

                override fun onMenuItemSelected(menuItem: MenuItem): Boolean =
                    onMenuSelected(menuItem)
            }, viewLifecycleOwner, Lifecycle.State.RESUMED)
        }

        cachedApps?.let { cached ->
            allApps.addAll(cached)
            applyFilter()
        }
        loadApps()
    }

    override fun onStart() {
        super.onStart()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                // Debounce: package events often arrive in bursts (install/update/remove), so
                // coalesce them into a single reload.
                reloadHandler.removeCallbacks(reloadRunnable)
                reloadHandler.postDelayed(reloadRunnable, 700)
            }
        }
        packageChangedReceiver = receiver
        requireContext().registerReceiverCompat(receiver, packageChangedFilter, ContextCompat.RECEIVER_EXPORTED)
    }

    override fun onStop() {
        super.onStop()
        packageChangedReceiver?.let { requireContext().unregisterReceiver(it) }
        packageChangedReceiver = null
    }

    override fun onDestroy() {
        super.onDestroy()
        reloadHandler.removeCallbacks(reloadRunnable)
        executor.shutdownNow()
    }

    private fun loadApps() {
        val ctx = context?.applicationContext ?: return
        binding.progressBar.isVisible = allApps.isEmpty()
        executor.execute {
            val pm = ctx.packageManager
            val packages = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledPackages(0)
            }

            val nowMs = System.currentTimeMillis()
            val locale = ctx.resources.configuration.locales[0]
            val timeFmt = SimpleDateFormat("HH:mm", locale)
            val weekdayFmt = SimpleDateFormat("EEEE, HH:mm", locale)
            val dateFmt = SimpleDateFormat("MMM d, HH:mm", locale)
            val dateFmtYear = SimpleDateFormat("MMM d, yyyy", locale)

            fun sameYear(t1: Long, t2: Long): Boolean =
                Calendar.getInstance().apply { timeInMillis = t1 }.get(Calendar.YEAR) ==
                    Calendar.getInstance().apply { timeInMillis = t2 }.get(Calendar.YEAR)

            fun formatInstallTime(timeMs: Long): String {
                if (timeMs <= 0L) return ""
                val diffMs = (nowMs - timeMs).coerceAtLeast(0L)
                return when {
                    diffMs < 3_600_000L -> DateUtils.getRelativeTimeSpanString(
                        timeMs, nowMs, DateUtils.MINUTE_IN_MILLIS
                    ).toString()
                    diffMs < 24L * 3_600_000L -> {
                        val rel = DateUtils.getRelativeTimeSpanString(
                            timeMs, nowMs, DateUtils.HOUR_IN_MILLIS
                        ).toString()
                        "$rel, ${timeFmt.format(Date(timeMs))}"
                    }
                    diffMs < 7L * 24L * 3_600_000L -> weekdayFmt.format(Date(timeMs))
                    else -> (if (sameYear(timeMs, nowMs)) dateFmt else dateFmtYear)
                        .format(Date(timeMs))
                }
            }

            fun toEntry(pkgInfo: android.content.pm.PackageInfo): AppEntry? {
                val info = pkgInfo.applicationInfo ?: return null
                val src = info.sourceDir ?: return null
                val label = info.loadLabel(pm).toString().ifBlank { pkgInfo.packageName }
                val ver = pkgInfo.versionName ?: ""
                val size = try { File(src).length() } catch (_: Exception) { 0L }
                val sizeStr = Formatter.formatShortFileSize(ctx, size)
                val timeStr = formatInstallTime(pkgInfo.lastUpdateTime)
                val verText = if (ver.isNotBlank()) {
                    if (ver.startsWith("v", ignoreCase = true)) ver else "v$ver"
                } else ""
                val parts = buildList {
                    if (verText.isNotEmpty()) add(verText)
                    add(sizeStr)
                    if (timeStr.isNotEmpty()) add(timeStr)
                }
                val meta = parts.joinToString(" · ")
                val isSys = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                val hasSplits = !info.splitSourceDirs.isNullOrEmpty()
                return AppEntry(
                    label, pkgInfo.packageName, ver, src, size, pkgInfo.lastUpdateTime, meta, isSys,
                    hasSplits
                )
            }

            val list = packages.mapNotNull { toEntry(it) }.sortedBy { it.label.lowercase() }
            cachedApps = list

            if (allApps.isEmpty() && !showSystem) {
                val userList = list.filter { !it.isSystem }
                activity?.runOnUiThread {
                    if (!isAdded) return@runOnUiThread
                    binding.progressBar.isVisible = false
                    binding.swipeRefreshLayout.isRefreshing = false
                    allApps.clear()
                    allApps.addAll(userList)
                    applyFilter()
                }
            }

            activity?.runOnUiThread {
                if (!isAdded) return@runOnUiThread
                // Preserve the current scroll position across the refresh so the list does not
                // jump back to the top after an app is installed, updated or removed.
                val layoutManager = binding.recyclerView.layoutManager as? LinearLayoutManager
                val firstVisible = layoutManager?.findFirstVisibleItemPosition()
                    ?: RecyclerView.NO_POSITION
                val topView = if (firstVisible >= 0) layoutManager?.findViewByPosition(firstVisible) else null
                val offset = topView?.top ?: 0
                binding.progressBar.isVisible = false
                binding.swipeRefreshLayout.isRefreshing = false
                allApps.clear()
                allApps.addAll(list)
                applyFilter()
                if (firstVisible != RecyclerView.NO_POSITION) {
                    layoutManager?.scrollToPositionWithOffset(firstVisible, offset)
                }
            }
        }
    }

    private fun setupMenu(menu: Menu) {
        currentMenu = menu
        val searchItem = menu.findItem(R.id.action_search)
        searchMenuItem = searchItem
        val searchView = searchItem.actionView as SearchView
        this.searchView = searchView
        searchView.queryHint = getString(R.string.installed_apps_search_hint)
        searchView.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(query: String?): Boolean = true
            override fun onQueryTextChange(newText: String?): Boolean {
                searchQuery = newText.orEmpty().trim()
                applyFilter()
                updateBackCallback()
                return true
            }
        })
        searchItem.setOnActionExpandListener(object : MenuItem.OnActionExpandListener {
            override fun onMenuItemActionExpand(item: MenuItem): Boolean {
                isSearchExpanded = true
                updateBackCallback()
                return true
            }

            override fun onMenuItemActionCollapse(item: MenuItem): Boolean {
                isSearchExpanded = false
                clearSearch()
                return true
            }
        })
        searchView.setOnCloseListener {
            clearSearch()
            false
        }
        updateSortMenuChecks(menu)
        updateSelectionUi()
    }

    private val isSearchActive: Boolean
        get() = searchQuery.isNotEmpty() || isSearchExpanded

    private fun collapseSearch() {
        if (isSearchExpanded) {
            isSearchExpanded = false
            val item = searchMenuItem
            if (item != null && item.isActionViewExpanded) {
                item.collapseActionView()
            }
        }
        clearSearch()
    }

    private fun clearSearch() {
        if (searchQuery.isNotEmpty()) {
            searchQuery = ""
            searchView?.setQuery("", false)
            applyFilter()
        }
        updateBackCallback()
    }

    private fun updateBackCallback() {
        if (::onBackPressedCallback.isInitialized) {
            onBackPressedCallback.isEnabled = selectedPackages.isNotEmpty() || isSearchActive
        }
    }

    private fun updateSortMenuChecks(menu: Menu) {
        menu.findItem(if (isGridView) R.id.action_view_grid else R.id.action_view_list)?.isChecked = true
        val sortItemId = when (sortBy) {
            SortBy.NAME -> R.id.action_sort_by_name
            SortBy.SIZE -> R.id.action_sort_by_size
            SortBy.INSTALL_TIME -> R.id.action_sort_by_install_time
        }
        menu.findItem(sortItemId)?.isChecked = true
        menu.findItem(R.id.action_sort_order_ascending)?.isChecked = sortAsc
        menu.findItem(R.id.action_show_system)?.isChecked = showSystem
        menu.findItem(R.id.action_pin_tab)?.setTitle(
            if (PinnedTabsManager.isAppsPinned(requireContext())) R.string.unpin_tab else R.string.pin_tab
        )
    }

    private fun saveSortPrefs() {
        PreferenceManager.getDefaultSharedPreferences(requireContext())
            .edit()
            .putBoolean(PREF_GRID, isGridView)
            .putString(PREF_SORT_BY, sortBy.name)
            .putBoolean(PREF_SORT_ASC, sortAsc)
            .apply()
    }

    private fun updateLayoutManager() {
        binding.recyclerView.layoutManager = if (isGridView) {
            GridLayoutManager(requireContext(), 3)
        } else {
            LinearLayoutManager(requireContext())
        }
        binding.recyclerView.adapter = adapter
    }

    private fun onMenuSelected(menuItem: MenuItem): Boolean {
        return when (menuItem.itemId) {
            android.R.id.home -> {
                if (selectedPackages.isNotEmpty()) {
                    clearSelection()
                } else if (isSearchActive) {
                    collapseSearch()
                } else if (!isEmbeddedTab) {
                    requireActivity().onBackPressedDispatcher.onBackPressed()
                }
                true
            }
            R.id.action_view_list -> {
                if (isGridView) {
                    isGridView = false
                    saveSortPrefs()
                    updateLayoutManager()
                    currentMenu?.let { updateSortMenuChecks(it) }
                }
                true
            }
            R.id.action_view_grid -> {
                if (!isGridView) {
                    isGridView = true
                    saveSortPrefs()
                    updateLayoutManager()
                    currentMenu?.let { updateSortMenuChecks(it) }
                }
                true
            }
            R.id.action_sort_by_name -> {
                sortBy = SortBy.NAME
                saveSortPrefs()
                applyFilter()
                currentMenu?.let { updateSortMenuChecks(it) }
                true
            }
            R.id.action_sort_by_size -> {
                sortBy = SortBy.SIZE
                saveSortPrefs()
                applyFilter()
                currentMenu?.let { updateSortMenuChecks(it) }
                true
            }
            R.id.action_sort_by_install_time -> {
                sortBy = SortBy.INSTALL_TIME
                saveSortPrefs()
                applyFilter()
                currentMenu?.let { updateSortMenuChecks(it) }
                true
            }
            R.id.action_sort_order_ascending -> {
                sortAsc = !sortAsc
                saveSortPrefs()
                applyFilter()
                currentMenu?.let { updateSortMenuChecks(it) }
                true
            }
            R.id.action_show_system -> {
                showSystem = !menuItem.isChecked
                menuItem.isChecked = showSystem
                applyFilter()
                true
            }
            R.id.action_pin_tab -> {
                val added = PinnedTabsManager.toggleAppsTab(requireContext())
                currentMenu?.let { updateSortMenuChecks(it) }
                Toast.makeText(
                    requireContext(),
                    if (added) R.string.tab_pinned else R.string.tab_unpinned,
                    Toast.LENGTH_SHORT
                ).show()
                true
            }
            R.id.action_copy_to_clipboard -> {
                val selected = filteredApps.filter { it.packageName in selectedPackages }
                if (selected.isNotEmpty()) {
                    copyAppsToPasteClipboard(selected)
                }
                clearSelection()
                true
            }
            R.id.action_share_selected -> {
                val selected = filteredApps.filter { it.packageName in selectedPackages }
                clearSelection()
                shareApps(selected)
                true
            }
            R.id.action_delete_selected -> {
                val selected = filteredApps.filter { it.packageName in selectedPackages && !it.isSystem }
                clearSelection()
                uninstallApps(selected)
                true
            }
            R.id.action_select_all -> {
                selectedPackages.clear()
                selectedPackages.addAll(filteredApps.map { it.packageName })
                adapter.notifyDataSetChanged()
                updateSelectionUi()
                true
            }
            else -> false
        }
    }

    private fun applyFilter() {
        val q = searchQuery.lowercase()
        filteredApps.clear()
        for (app in allApps) {
            if (!showSystem && app.isSystem) continue
            if (q.isNotEmpty() &&
                !app.label.lowercase().contains(q) &&
                !app.packageName.lowercase().contains(q)
            ) {
                continue
            }
            filteredApps.add(app)
        }
        val comparator = when (sortBy) {
            SortBy.NAME -> compareBy<AppEntry> { it.label.lowercase() }
            SortBy.SIZE -> compareBy<AppEntry> { it.apkSize }.thenBy { it.label.lowercase() }
            SortBy.INSTALL_TIME -> compareBy<AppEntry> { it.lastUpdateTime }.thenBy { it.label.lowercase() }
        }
        filteredApps.sortWith(if (sortAsc) comparator else comparator.reversed())
        adapter.notifyDataSetChanged()
        binding.emptyText.isVisible = filteredApps.isEmpty() && !binding.progressBar.isVisible
        if (selectedPackages.isEmpty()) {
            val sub = if (filteredApps.isNotEmpty()) "${filteredApps.size}" else null
            if (isEmbeddedTab) {
                binding.toolbar.subtitle = sub
            } else {
                (activity as? AppCompatActivity)?.supportActionBar?.subtitle = sub
            }
        }
    }

    private fun showAppMenu(anchor: View, app: AppEntry) {
        val popup = PopupMenu(requireContext(), anchor)
        popup.menu.add(0, 0, 0, R.string.installed_apps_launch)
        popup.menu.add(0, 1, 1, R.string.installed_apps_copy_apk)
        popup.menu.add(0, 2, 2, R.string.share)
        popup.menu.add(0, 3, 3, R.string.installed_apps_open)
        if (!app.isSystem) {
            popup.menu.add(0, 4, 4, R.string.installed_apps_uninstall)
        }
        popup.menu.add(0, 5, 5, R.string.installed_apps_app_info)
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                0 -> launchApp(app)
                1 -> copyApkToDownloads(app)
                2 -> shareApps(listOf(app))
                3 -> openApkInArchive(app)
                4 -> uninstallApps(listOf(app))
                5 -> openAppInfo(app)
            }
            true
        }
        popup.show()
    }

    private fun openApkInArchive(app: AppEntry) {
        warnIfSplitApk(app)
        try {
            val archiveRoot = Paths.get(app.sourcePath).createArchiveRootPath()
            startActivitySafe(FileListActivity.createViewIntent(archiveRoot))
        } catch (e: Exception) {
            Toast.makeText(
                requireContext(),
                getString(R.string.installed_apps_open_failed, e.localizedMessage ?: ""),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun launchApp(app: AppEntry) {
        val launchIntent = requireContext().packageManager.getLaunchIntentForPackage(app.packageName)
        if (launchIntent != null) {
            startActivitySafe(launchIntent)
        } else {
            Toast.makeText(requireContext(), R.string.activity_not_found, Toast.LENGTH_SHORT).show()
        }
    }

    private fun toggleSelection(packageName: String) {
        if (!selectedPackages.add(packageName)) {
            selectedPackages.remove(packageName)
        }
        adapter.notifyDataSetChanged()
        updateSelectionUi()
    }

    private fun clearSelection() {
        selectedPackages.clear()
        adapter.notifyDataSetChanged()
        updateSelectionUi()
    }

    private fun updateSelectionUi() {
        val inSelection = selectedPackages.isNotEmpty()
        updateBackCallback()
        if (isEmbeddedTab) {
            if (inSelection) {
                binding.toolbar.title = selectedPackages.size.toString()
                binding.toolbar.subtitle = null
                binding.toolbar.setNavigationIcon(R.drawable.close_icon_control_normal_24dp)
            } else {
                binding.toolbar.setTitle(R.string.installed_apps_title)
                binding.toolbar.setNavigationIcon(R.drawable.menu_icon_control_normal_24dp)
            }
        } else {
            val activity = activity as? AppCompatActivity ?: return
            activity.supportActionBar?.apply {
                if (inSelection) {
                    title = selectedPackages.size.toString()
                    subtitle = null
                    setHomeAsUpIndicator(R.drawable.close_icon_control_normal_24dp)
                } else {
                    setTitle(R.string.installed_apps_title)
                    setHomeAsUpIndicator(0)
                }
            }
        }
        currentMenu?.let { menu ->
            menu.findItem(R.id.action_search)?.isVisible = !inSelection
            menu.findItem(R.id.action_view_sort)?.isVisible = !inSelection
            menu.findItem(R.id.action_show_system)?.isVisible = !inSelection
            menu.findItem(R.id.action_pin_tab)?.isVisible = !inSelection
            menu.findItem(R.id.action_copy_to_clipboard)?.isVisible = inSelection
            menu.findItem(R.id.action_share_selected)?.isVisible = inSelection
            menu.findItem(R.id.action_delete_selected)?.isVisible = inSelection
            menu.findItem(R.id.action_select_all)?.isVisible = inSelection
        }
    }

    private fun copyAppsToPasteClipboard(apps: List<AppEntry>) {
        if (apps.any { it.hasSplits }) {
            Toast.makeText(
                requireContext(),
                R.string.installed_apps_split_apk_warning,
                Toast.LENGTH_LONG
            ).show()
        }
        // The custom Linux syscall provider cannot access the internal app data directory
        // (/data/user/0/...), so stage the APK on external storage instead, which the provider
        // can read when pasting.
        val cacheDir = requireContext().getExternalCacheDir() ?: requireContext().cacheDir
        executor.execute {
            try {
                val items = fileItemSetOf()
                for (app in apps) {
                    val stagedPath = Paths.get(stageApkToCache(app, cacheDir).absolutePath)
                    // Load attributes from the source APK and only replace the path, so pasting
                    // uses the Имя_версия.apk file name without lstat on the staged file.
                    items.add(Paths.get(app.sourcePath).loadFileItem().copy(path = stagedPath))
                }
                FileListViewModel.addToPasteStateGlobal(true, items)
                activity?.runOnUiThread {
                    if (isAdded) {
                        Toast.makeText(
                            requireContext(),
                            getString(R.string.installed_apps_copied_to_clipboard, items.size),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            } catch (e: Exception) {
                activity?.runOnUiThread {
                    if (isAdded) {
                        Toast.makeText(
                            requireContext(),
                            getString(R.string.installed_apps_copy_failed, e.localizedMessage ?: ""),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        }
    }

    private fun sanitizeFileName(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifEmpty { "app" }

    private fun uniqueApkFile(dir: File, baseName: String): File {
        val first = File(dir, "$baseName.apk")
        if (!first.exists()) return first
        var index = 2
        while (true) {
            val candidate = File(dir, "${baseName}_$index.apk")
            if (!candidate.exists()) return candidate
            index++
        }
    }

    private fun stageApkToCache(app: AppEntry, cacheDir: File): File {
        val verPart = if (app.versionName.isNotBlank()) "_${sanitizeFileName(app.versionName)}" else ""
        val dest = uniqueApkFile(cacheDir, "${sanitizeFileName(app.label)}$verPart")
        File(app.sourcePath).copyTo(dest, overwrite = false)
        return dest
    }

    private fun warnIfSplitApk(app: AppEntry) {
        if (app.hasSplits) {
            Toast.makeText(
                requireContext(),
                R.string.installed_apps_split_apk_warning,
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun copyApkToDownloads(app: AppEntry) {
        warnIfSplitApk(app)
        executor.execute {
            try {
                @Suppress("DEPRECATION")
                val dlDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "Apps"
                )
                if (!dlDir.exists()) dlDir.mkdirs()
                val verPart = if (app.versionName.isNotBlank()) "_${sanitizeFileName(app.versionName)}" else ""
                val dest = uniqueApkFile(dlDir, "${sanitizeFileName(app.label)}$verPart")
                File(app.sourcePath).copyTo(dest, overwrite = false)
                activity?.runOnUiThread {
                    if (isAdded) {
                        Toast.makeText(
                            requireContext(),
                            getString(R.string.installed_apps_copied_to, dest.absolutePath),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            } catch (e: Exception) {
                activity?.runOnUiThread {
                    if (isAdded) {
                        Toast.makeText(
                            requireContext(),
                            getString(R.string.installed_apps_copy_failed, e.localizedMessage ?: ""),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        }
    }

    private fun shareApps(apps: List<AppEntry>) {
        if (apps.isEmpty()) return
        if (apps.any { it.hasSplits }) {
            Toast.makeText(
                requireContext(),
                R.string.installed_apps_split_apk_warning,
                Toast.LENGTH_LONG
            ).show()
        }
        val chooserTitle = if (apps.size == 1) apps[0].label else getString(R.string.share)
        val cacheDir = requireContext().cacheDir
        executor.execute {
            try {
                val uris = ArrayList<Uri>(apps.size)
                for (app in apps) {
                    uris.add(Paths.get(stageApkToCache(app, cacheDir).absolutePath).fileProviderUri)
                }
                val sendIntent = if (uris.size == 1) {
                    Intent(Intent.ACTION_SEND).apply {
                        type = "application/vnd.android.package-archive"
                        putExtra(Intent.EXTRA_STREAM, uris[0])
                    }
                } else {
                    Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                        type = "application/vnd.android.package-archive"
                        putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                    }
                }
                sendIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                activity?.runOnUiThread {
                    if (isAdded) {
                        startActivitySafe(Intent.createChooser(sendIntent, chooserTitle))
                    }
                }
            } catch (e: Exception) {
                activity?.runOnUiThread {
                    if (isAdded) {
                        Toast.makeText(
                            requireContext(),
                            getString(R.string.installed_apps_copy_failed, e.localizedMessage ?: ""),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        }
    }

    private fun uninstallApps(apps: List<AppEntry>) {
        pendingUninstalls.clear()
        for (app in apps) {
            pendingUninstalls.add(app.packageName)
        }
        launchNextUninstall()
    }

    private fun launchNextUninstall() {
        val packageName = pendingUninstalls.poll()
        if (packageName == null) {
            // All requested uninstalls have been handled; rescan so the list reflects the result.
            loadApps()
            return
        }
        val intent = Intent(Intent.ACTION_DELETE, Uri.parse("package:$packageName"))
        uninstallLauncher.launch(intent)
    }

    private fun openAppInfo(app: AppEntry) {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${app.packageName}")
        )
        startActivitySafe(intent)
    }

    private inner class AppsAdapter : RecyclerView.Adapter<AppsAdapter.ViewHolder>() {
        inner class ViewHolder(
            val listBinding: InstalledAppItemBinding?,
            val gridBinding: InstalledAppGridItemBinding?
        ) : RecyclerView.ViewHolder(listBinding?.root ?: gridBinding!!.root)

        override fun getItemViewType(position: Int): Int = if (isGridView) 1 else 0

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            val holder = if (viewType == 1) {
                ViewHolder(null, InstalledAppGridItemBinding.inflate(inflater, parent, false))
            } else {
                ViewHolder(InstalledAppItemBinding.inflate(inflater, parent, false), null)
            }
            CapsuleItemHelper.applyMargins(holder.itemView)
            if (viewType == 0) {
                CapsuleItemHelper.applyHeight(holder.itemView)
            }
            return holder
        }

        override fun getItemCount(): Int = filteredApps.size

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val app = filteredApps[position]
            val isSelected = app.packageName in selectedPackages
            val root = holder.itemView
            me.zhanghai.android.files.theme.custom.GlassThemeHelper.applyItemGlass(root)
            root.alpha = if (isSelected) 0.7f else 1.0f
            val iconView = holder.listBinding?.iconImage ?: holder.gridBinding!!.iconImage
            iconView.dispose()
            iconView.load(AppIconLargePackageName(app.packageName))
            iconView.setOnClickListener { toggleSelection(app.packageName) }

            holder.listBinding?.let { b ->
                b.nameText.text = app.label
                b.packageText.text = app.packageName
                b.metaText.text = app.metaText
                b.systemBadgeText.isVisible = app.isSystem
                b.splitBadgeImage.isVisible = app.hasSplits
                b.moreButton.setOnClickListener { showAppMenu(b.moreButton, app) }
            }
            holder.gridBinding?.let { b ->
                b.nameText.text = app.label
                b.metaText.text = app.metaText
                b.splitBadgeImage.isVisible = app.hasSplits
            }

            root.setOnClickListener {
                if (selectedPackages.isNotEmpty()) {
                    toggleSelection(app.packageName)
                } else {
                    showAppMenu(holder.listBinding?.moreButton ?: root, app)
                }
            }
            root.setOnLongClickListener {
                toggleSelection(app.packageName)
                true
            }
        }
    }
}
