package me.zhanghai.android.files.apps

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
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
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SearchView
import androidx.core.view.MenuProvider
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.dispose
import coil.load
import java8.nio.file.Paths
import me.zhanghai.android.files.R
import me.zhanghai.android.files.coil.AppIconPackageName
import me.zhanghai.android.files.databinding.InstalledAppItemBinding
import me.zhanghai.android.files.databinding.InstalledAppsFragmentBinding
import me.zhanghai.android.files.file.fileProviderUri
import me.zhanghai.android.files.file.loadFileItem
import me.zhanghai.android.files.filelist.FileListViewModel
import me.zhanghai.android.files.filelist.fileItemSetOf
import me.zhanghai.android.files.util.startActivitySafe
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.concurrent.Executors

class InstalledAppsFragment : Fragment() {
    data class AppEntry(
        val label: String,
        val packageName: String,
        val versionName: String,
        val sourcePath: String,
        val metaText: String,
        val isSystem: Boolean
    )

    companion object {
        @Volatile
        private var cachedApps: List<AppEntry>? = null
    }

    private lateinit var binding: InstalledAppsFragmentBinding
    private val executor = Executors.newSingleThreadExecutor()
    private val allApps = mutableListOf<AppEntry>()
    private val filteredApps = mutableListOf<AppEntry>()
    private val selectedPackages = linkedSetOf<String>()
    private lateinit var adapter: AppsAdapter
    private var showSystem = false
    private var searchQuery = ""
    private var currentMenu: Menu? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = InstalledAppsFragmentBinding.inflate(inflater, container, false)
        .also { binding = it }
        .root

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val activity = requireActivity() as AppCompatActivity
        activity.setSupportActionBar(binding.toolbar)
        activity.supportActionBar?.apply {
            setDisplayHomeAsUpEnabled(true)
            setTitle(R.string.installed_apps_title)
        }

        adapter = AppsAdapter()
        binding.recyclerView.setHasFixedSize(true)
        binding.recyclerView.setItemViewCacheSize(24)
        binding.recyclerView.layoutManager = LinearLayoutManager(activity)
        binding.recyclerView.adapter = adapter

        activity.addMenuProvider(object : MenuProvider {
            override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
                currentMenu = menu
                menuInflater.inflate(R.menu.installed_apps, menu)
                val searchItem = menu.findItem(R.id.action_search)
                val searchView = searchItem.actionView as SearchView
                searchView.queryHint = getString(R.string.installed_apps_search_hint)
                searchView.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
                    override fun onQueryTextSubmit(query: String?): Boolean = true
                    override fun onQueryTextChange(newText: String?): Boolean {
                        searchQuery = newText.orEmpty().trim()
                        applyFilter()
                        return true
                    }
                })
                menu.findItem(R.id.action_show_system).isChecked = showSystem
                updateSelectionUi()
            }

            override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
                return when (menuItem.itemId) {
                    android.R.id.home -> {
                        if (selectedPackages.isNotEmpty()) {
                            clearSelection()
                        } else {
                            activity.onBackPressedDispatcher.onBackPressed()
                        }
                        true
                    }
                    R.id.action_show_system -> {
                        showSystem = !menuItem.isChecked
                        menuItem.isChecked = showSystem
                        applyFilter()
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
                    R.id.action_delete_selected -> {
                        val selected = filteredApps.filter { it.packageName in selectedPackages && !it.isSystem }
                        clearSelection()
                        selected.forEach { uninstallApp(it) }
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
        }, viewLifecycleOwner, Lifecycle.State.RESUMED)

        cachedApps?.let { cached ->
            allApps.addAll(cached)
            applyFilter()
        }
        loadApps()
    }

    override fun onDestroy() {
        super.onDestroy()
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
                    else -> dateFmt.format(Date(timeMs))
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
                val parts = buildList {
                    if (ver.isNotBlank()) add("v$ver")
                    add(sizeStr)
                    if (timeStr.isNotEmpty()) add(timeStr)
                }
                val meta = parts.joinToString(" · ")
                val isSys = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                return AppEntry(label, pkgInfo.packageName, ver, src, meta, isSys)
            }

            if (allApps.isEmpty() && !showSystem) {
                val userList = packages.mapNotNull { pkgInfo ->
                    val info = pkgInfo.applicationInfo ?: return@mapNotNull null
                    if ((info.flags and ApplicationInfo.FLAG_SYSTEM) != 0) return@mapNotNull null
                    toEntry(pkgInfo)
                }.sortedBy { it.label.lowercase() }
                activity?.runOnUiThread {
                    if (!isAdded) return@runOnUiThread
                    binding.progressBar.isVisible = false
                    allApps.clear()
                    allApps.addAll(userList)
                    applyFilter()
                }
            }

            val list = packages.mapNotNull { toEntry(it) }.sortedBy { it.label.lowercase() }

            cachedApps = list
            activity?.runOnUiThread {
                if (!isAdded) return@runOnUiThread
                binding.progressBar.isVisible = false
                allApps.clear()
                allApps.addAll(list)
                applyFilter()
            }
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
        adapter.notifyDataSetChanged()
        binding.emptyText.isVisible = filteredApps.isEmpty() && !binding.progressBar.isVisible
    }

    private fun showAppMenu(anchor: View, app: AppEntry) {
        val popup = PopupMenu(requireContext(), anchor)
        popup.menu.add(0, 0, 0, R.string.copy)
        popup.menu.add(0, 1, 1, R.string.installed_apps_copy_apk)
        popup.menu.add(0, 2, 2, R.string.installed_apps_share_apk)
        if (!app.isSystem) {
            popup.menu.add(0, 3, 3, R.string.installed_apps_uninstall)
        }
        popup.menu.add(0, 4, 4, R.string.installed_apps_app_info)
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                0 -> copyAppsToPasteClipboard(listOf(app))
                1 -> copyApkToDownloads(app)
                2 -> shareApk(app)
                3 -> uninstallApp(app)
                4 -> openAppInfo(app)
            }
            true
        }
        popup.show()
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
        val activity = activity as? AppCompatActivity ?: return
        val inSelection = selectedPackages.isNotEmpty()
        activity.supportActionBar?.apply {
            if (inSelection) {
                title = selectedPackages.size.toString()
                setHomeAsUpIndicator(R.drawable.close_icon_control_normal_24dp)
            } else {
                setTitle(R.string.installed_apps_title)
                setHomeAsUpIndicator(0)
            }
        }
        currentMenu?.let { menu ->
            menu.findItem(R.id.action_search)?.isVisible = !inSelection
            menu.findItem(R.id.action_show_system)?.isVisible = !inSelection
            menu.findItem(R.id.action_copy_to_clipboard)?.isVisible = inSelection
            menu.findItem(R.id.action_delete_selected)?.isVisible = inSelection
            menu.findItem(R.id.action_select_all)?.isVisible = inSelection
        }
    }

    private fun copyAppsToPasteClipboard(apps: List<AppEntry>) {
        val ctx = context?.applicationContext ?: return
        executor.execute {
            try {
                val stageDir = File(ctx.cacheDir, "paste_apks")
                if (stageDir.exists()) {
                    stageDir.listFiles()?.forEach { it.delete() }
                } else {
                    stageDir.mkdirs()
                }
                val items = fileItemSetOf()
                for (app in apps) {
                    val verPart = if (app.versionName.isNotBlank()) "_${sanitizeFileName(app.versionName)}" else ""
                    val staged = File(stageDir, "${sanitizeFileName(app.label)}$verPart.apk")
                    File(app.sourcePath).copyTo(staged, overwrite = true)
                    items.add(Paths.get(staged.absolutePath).loadFileItem())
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

    private fun copyApkToDownloads(app: AppEntry) {
        executor.execute {
            try {
                @Suppress("DEPRECATION")
                val dlDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "Apps"
                )
                if (!dlDir.exists()) dlDir.mkdirs()
                val verPart = if (app.versionName.isNotBlank()) "_${sanitizeFileName(app.versionName)}" else ""
                val dest = File(dlDir, "${sanitizeFileName(app.label)}$verPart.apk")
                File(app.sourcePath).copyTo(dest, overwrite = true)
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

    private fun shareApk(app: AppEntry) {
        val ctx = requireContext().applicationContext
        executor.execute {
            try {
                val cacheDir = File(ctx.cacheDir, "shared_apks")
                if (!cacheDir.exists()) cacheDir.mkdirs()
                val verPart = if (app.versionName.isNotBlank()) "_${sanitizeFileName(app.versionName)}" else ""
                val cached = File(cacheDir, "${sanitizeFileName(app.label)}$verPart.apk")
                File(app.sourcePath).copyTo(cached, overwrite = true)
                val uri = Paths.get(cached.absolutePath).fileProviderUri
                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "application/vnd.android.package-archive"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                activity?.runOnUiThread {
                    if (isAdded) {
                        startActivitySafe(Intent.createChooser(sendIntent, app.label))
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

    private fun uninstallApp(app: AppEntry) {
        val intent = Intent(Intent.ACTION_DELETE, Uri.parse("package:${app.packageName}"))
        startActivitySafe(intent)
    }

    private fun openAppInfo(app: AppEntry) {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${app.packageName}")
        )
        startActivitySafe(intent)
    }

    private inner class AppsAdapter : RecyclerView.Adapter<AppsAdapter.ViewHolder>() {
        inner class ViewHolder(val itemBinding: InstalledAppItemBinding) :
            RecyclerView.ViewHolder(itemBinding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val b = InstalledAppItemBinding.inflate(
                LayoutInflater.from(parent.context), parent, false
            )
            return ViewHolder(b)
        }

        override fun getItemCount(): Int = filteredApps.size

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val app = filteredApps[position]
            val b = holder.itemBinding
            b.iconImage.dispose()
            b.iconImage.load(AppIconPackageName(app.packageName))
            b.nameText.text = app.label
            b.packageText.text = app.packageName
            b.metaText.text = app.metaText
            b.systemBadgeText.isVisible = app.isSystem
            val isSelected = app.packageName in selectedPackages
            b.root.alpha = if (isSelected) 0.7f else 1.0f
            b.iconImage.setOnClickListener { toggleSelection(app.packageName) }
            b.root.setOnClickListener {
                if (selectedPackages.isNotEmpty()) {
                    toggleSelection(app.packageName)
                } else {
                    showAppMenu(b.moreButton, app)
                }
            }
            b.root.setOnLongClickListener {
                toggleSelection(app.packageName)
                true
            }
            b.moreButton.setOnClickListener { showAppMenu(b.moreButton, app) }
        }
    }
}
