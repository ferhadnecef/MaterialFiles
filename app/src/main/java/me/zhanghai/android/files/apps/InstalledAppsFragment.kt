package me.zhanghai.android.files.apps

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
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
import java8.nio.file.Paths
import me.zhanghai.android.files.R
import me.zhanghai.android.files.databinding.InstalledAppItemBinding
import me.zhanghai.android.files.databinding.InstalledAppsFragmentBinding
import me.zhanghai.android.files.file.fileProviderUri
import me.zhanghai.android.files.util.startActivitySafe
import java.io.File
import java.util.concurrent.Executors

class InstalledAppsFragment : Fragment() {
    data class AppEntry(
        val label: String,
        val packageName: String,
        val versionName: String,
        val sourcePath: String,
        val apkSize: Long,
        val isSystem: Boolean,
        val icon: Drawable
    )

    private lateinit var binding: InstalledAppsFragmentBinding
    private val executor = Executors.newSingleThreadExecutor()
    private val allApps = mutableListOf<AppEntry>()
    private val filteredApps = mutableListOf<AppEntry>()
    private lateinit var adapter: AppsAdapter
    private var showSystem = false
    private var searchQuery = ""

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
        binding.recyclerView.layoutManager = LinearLayoutManager(activity)
        binding.recyclerView.adapter = adapter

        activity.addMenuProvider(object : MenuProvider {
            override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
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
            }

            override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
                return when (menuItem.itemId) {
                    android.R.id.home -> {
                        activity.onBackPressedDispatcher.onBackPressed()
                        true
                    }
                    R.id.action_show_system -> {
                        showSystem = !menuItem.isChecked
                        menuItem.isChecked = showSystem
                        applyFilter()
                        true
                    }
                    else -> false
                }
            }
        }, viewLifecycleOwner, Lifecycle.State.RESUMED)

        loadApps()
    }

    override fun onResume() {
        super.onResume()
        if (allApps.isNotEmpty()) {
            loadApps()
        }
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
            val apps = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledApplications(0)
            }
            val list = apps.mapNotNull { info ->
                val src = info.sourceDir ?: return@mapNotNull null
                val label = info.loadLabel(pm).toString().ifBlank { info.packageName }
                val pkgInfo = try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        pm.getPackageInfo(info.packageName, PackageManager.PackageInfoFlags.of(0))
                    } else {
                        @Suppress("DEPRECATION")
                        pm.getPackageInfo(info.packageName, 0)
                    }
                } catch (_: Exception) {
                    null
                }
                val ver = pkgInfo?.versionName ?: ""
                val size = try { File(src).length() } catch (_: Exception) { 0L }
                val isSys = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                val icon = try { info.loadIcon(pm) } catch (_: Exception) { pm.defaultActivityIcon }
                AppEntry(label, info.packageName, ver, src, size, isSys, icon)
            }.sortedBy { it.label.lowercase() }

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
        popup.menu.add(0, 1, 0, R.string.installed_apps_copy_apk)
        popup.menu.add(0, 2, 1, R.string.installed_apps_share_apk)
        if (!app.isSystem) {
            popup.menu.add(0, 3, 2, R.string.installed_apps_uninstall)
        }
        popup.menu.add(0, 4, 3, R.string.installed_apps_app_info)
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> copyApkToDownloads(app)
                2 -> shareApk(app)
                3 -> uninstallApp(app)
                4 -> openAppInfo(app)
            }
            true
        }
        popup.show()
    }

    private fun sanitizeFileName(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifEmpty { "app" }

    private fun copyApkToDownloads(app: AppEntry) {
        val ctx = requireContext().applicationContext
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
            b.iconImage.setImageDrawable(app.icon)
            b.nameText.text = app.label
            b.packageText.text = app.packageName
            val sizeStr = Formatter.formatShortFileSize(b.root.context, app.apkSize)
            b.metaText.text = if (app.versionName.isNotBlank()) {
                "v${app.versionName} · $sizeStr"
            } else {
                sizeStr
            }
            b.systemBadgeText.isVisible = app.isSystem
            b.root.setOnClickListener { showAppMenu(b.moreButton, app) }
            b.moreButton.setOnClickListener { showAppMenu(b.moreButton, app) }
        }
    }
}
