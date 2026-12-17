package me.zhanghai.android.files.settings

import android.content.Context
import android.net.Uri
import androidx.preference.PreferenceManager
import me.zhanghai.android.files.R
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

object SettingsBackupHelper {
    // Upper bound on the size of an imported backup, to guard against resource exhaustion from a
    // maliciously large file.
    private const val MAX_IMPORT_BYTES = 10 * 1024 * 1024

    // Keys that are safe to back up and restore. Secrets (the FTP server password and the
    // "storages" value, which embeds server credentials) and Parcel-serialized values (untrusted
    // Parcel input is unsafe to unmarshal) are intentionally excluded.
    private val ALLOWED_KEY_RES = setOf(
        R.string.pref_key_file_list_persistent_drawer_open,
        R.string.pref_key_file_list_show_hidden_files,
        R.string.pref_key_file_list_view_type,
        R.string.pref_key_create_archive_type,
        R.string.pref_key_ftp_server_anonymous_login,
        R.string.pref_key_ftp_server_username,
        R.string.pref_key_ftp_server_port,
        R.string.pref_key_ftp_server_writable,
        R.string.pref_key_theme_color,
        R.string.pref_key_material_design_3,
        R.string.pref_key_night_mode,
        R.string.pref_key_black_night_mode,
        R.string.pref_key_file_list_animation,
        R.string.pref_key_file_name_ellipsize,
        R.string.pref_key_root_strategy,
        R.string.pref_key_archive_file_name_encoding,
        R.string.pref_key_open_apk_default_action,
        R.string.pref_key_show_pdf_thumbnail_pre_28,
        R.string.pref_key_read_remote_files_for_thumbnail,
        R.string.pref_key_glass_theme,
        R.string.pref_key_glass_style,
        R.string.pref_key_glass_alpha,
        R.string.pref_key_pinned_paths,
        R.string.pref_key_drawer_section_order,
        R.string.pref_key_file_list_dividers,
        R.string.pref_key_drawer_show_installed_apps,
        R.string.pref_key_drawer_show_ftp_server,
        R.string.pref_key_drawer_show_add_storage,
        R.string.pref_key_drawer_show_standard_directories,
        R.string.pref_key_drawer_show_bookmarks,
        R.string.pref_key_text_editor_font_size,
        R.string.pref_key_drawer_dividers,
        R.string.pref_key_font_scale_pct,
        R.string.pref_key_drawer_item_order,
        R.string.pref_key_drawer_hidden_keys,
    )

    // Additional non-secret, non-Parcel keys written directly to the default preferences.
    private val EXTRA_ALLOWED_KEYS = setOf(
        "media_player_volume",
        "media_player_brightness",
        "pinned_tabs_v1",
        "installed_apps_view_grid",
        "installed_apps_sort_by",
        "installed_apps_sort_asc",
    )

    private fun allowedKeys(context: Context): Set<String> =
        ALLOWED_KEY_RES.mapTo(mutableSetOf()) { context.getString(it) } + EXTRA_ALLOWED_KEYS

    fun exportToUri(context: Context, uri: Uri) {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val allowedKeys = allowedKeys(context)
        val root = JSONObject()
        for ((key, value) in prefs.all) {
            if (value == null || key !in allowedKeys) continue
            val entry = JSONObject()
            when (value) {
                is Boolean -> {
                    entry.put("t", "b")
                    entry.put("v", value)
                }
                is Int -> {
                    entry.put("t", "i")
                    entry.put("v", value)
                }
                is Long -> {
                    entry.put("t", "l")
                    entry.put("v", value)
                }
                is Float -> {
                    entry.put("t", "f")
                    entry.put("v", value.toDouble())
                }
                is String -> {
                    entry.put("t", "s")
                    entry.put("v", value)
                }
                is Set<*> -> {
                    entry.put("t", "set")
                    val arr = JSONArray()
                    value.filterIsInstance<String>().forEach { arr.put(it) }
                    entry.put("v", arr)
                }
                else -> continue
            }
            root.put(key, entry)
        }
        context.contentResolver.openOutputStream(uri)?.use { out ->
            out.write(root.toString(2).toByteArray(Charsets.UTF_8))
        } ?: error("Cannot open output stream")
    }

    fun importFromUri(context: Context, uri: Uri) {
        val raw = readBounded(context, uri, MAX_IMPORT_BYTES)
        val root = JSONObject(raw)
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val allowedKeys = allowedKeys(context)
        val editor = prefs.edit()
        val keys = root.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (key !in allowedKeys) continue
            val entry = root.optJSONObject(key) ?: continue
            // Only accept known types; anything else is ignored, so a crafted payload cannot
            // inject an arbitrary value.
            when (entry.optString("t")) {
                "b" -> editor.putBoolean(key, entry.optBoolean("v"))
                "i" -> editor.putInt(key, entry.optInt("v"))
                "l" -> editor.putLong(key, entry.optLong("v"))
                "f" -> editor.putFloat(key, entry.optDouble("v").toFloat())
                "s" -> editor.putString(key, entry.optString("v"))
                "set" -> {
                    val arr = entry.optJSONArray("v") ?: JSONArray()
                    val set = mutableSetOf<String>()
                    for (idx in 0 until arr.length()) {
                        set.add(arr.optString(idx))
                    }
                    editor.putStringSet(key, set)
                }
            }
        }
        editor.apply()
    }

    private fun readBounded(context: Context, uri: Uri, maxBytes: Int): String {
        val input = context.contentResolver.openInputStream(uri) ?: error("Cannot open input stream")
        return input.use { stream ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            var total = 0
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                if (total + read > maxBytes) error("Backup file is too large")
                out.write(buffer, 0, read)
                total += read
            }
            String(out.toByteArray(), Charsets.UTF_8)
        }
    }
}
