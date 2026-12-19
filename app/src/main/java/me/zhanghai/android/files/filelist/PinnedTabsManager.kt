package me.zhanghai.android.files.filelist

import android.content.Context
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.preference.PreferenceManager
import java8.nio.file.Path
import java8.nio.file.Paths
import me.zhanghai.android.files.R
import me.zhanghai.android.files.provider.linux.isLinuxPath
import org.json.JSONArray
import org.json.JSONObject

object PinnedTabsManager {
    private const val PREF_KEY = "pinned_tabs_v1"

    enum class TabType { FOLDER, APPS }

    data class PinnedTab(
        val id: String,
        val type: TabType,
        val pathString: String?,
        val title: String
    ) {
        fun toPathOrNull(): Path? = pathString?.let {
            try { Paths.get(it) } catch (_: Exception) { null }
        }
    }

    private val _tabsLiveData = MutableLiveData<List<PinnedTab>>(emptyList())
    val tabsLiveData: LiveData<List<PinnedTab>> = _tabsLiveData

    private var initialized = false

    fun ensureLoaded(context: Context) {
        if (initialized) return
        reload(context)
    }

    fun reload(context: Context) {
        initialized = true
        val prefs = PreferenceManager.getDefaultSharedPreferences(context.applicationContext)
        val raw = prefs.getString(PREF_KEY, null)
        _tabsLiveData.value = parse(raw)
    }

    fun getTabs(context: Context): List<PinnedTab> {
        ensureLoaded(context)
        return _tabsLiveData.value.orEmpty()
    }

    fun isFolderPinned(context: Context, path: Path): Boolean {
        if (!path.isLinuxPath) return false
        val pathStr = path.toString()
        return getTabs(context).any { it.type == TabType.FOLDER && it.pathString == pathStr }
    }

    fun isAppsPinned(context: Context): Boolean =
        getTabs(context).any { it.type == TabType.APPS }

    fun toggleFolderTab(context: Context, path: Path, title: String): Boolean {
        if (!path.isLinuxPath) return false
        ensureLoaded(context)
        val pathStr = path.toString()
        val list = _tabsLiveData.value.orEmpty().toMutableList()
        val existingIdx = list.indexOfFirst { it.type == TabType.FOLDER && it.pathString == pathStr }
        val added = if (existingIdx >= 0) {
            list.removeAt(existingIdx)
            false
        } else {
            list.add(
                PinnedTab(
                    id = "folder:$pathStr",
                    type = TabType.FOLDER,
                    pathString = pathStr,
                    title = title.ifBlank { path.fileName?.toString() ?: "/" }
                )
            )
            true
        }
        save(context, list)
        return added
    }

    fun toggleAppsTab(context: Context): Boolean {
        ensureLoaded(context)
        val list = _tabsLiveData.value.orEmpty().toMutableList()
        val existingIdx = list.indexOfFirst { it.type == TabType.APPS }
        val added = if (existingIdx >= 0) {
            list.removeAt(existingIdx)
            false
        } else {
            list.add(
                PinnedTab(
                    id = "apps",
                    type = TabType.APPS,
                    pathString = null,
                    title = context.getString(R.string.installed_apps_title)
                )
            )
            true
        }
        save(context, list)
        return added
    }

    fun removeTab(context: Context, id: String) {
        ensureLoaded(context)
        val list = _tabsLiveData.value.orEmpty().filterNot { it.id == id }
        save(context, list)
    }

    private fun save(context: Context, list: List<PinnedTab>) {
        val arr = JSONArray()
        for (t in list) {
            arr.put(JSONObject().apply {
                put("id", t.id)
                put("type", t.type.name)
                if (t.pathString != null) put("path", t.pathString)
                put("title", t.title)
            })
        }
        PreferenceManager.getDefaultSharedPreferences(context.applicationContext)
            .edit()
            .putString(PREF_KEY, arr.toString())
            .apply()
        _tabsLiveData.value = list
    }

    private fun parse(raw: String?): List<PinnedTab> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id")
                    val type = TabType.valueOf(o.optString("type", TabType.FOLDER.name))
                    val path = if (o.has("path")) o.optString("path") else null
                    val title = o.optString("title")
                    if (id.isNotBlank() && title.isNotBlank()) {
                        add(PinnedTab(id, type, path, title))
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
