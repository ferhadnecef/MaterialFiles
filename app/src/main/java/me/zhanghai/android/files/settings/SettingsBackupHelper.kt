package me.zhanghai.android.files.settings

import android.content.Context
import android.net.Uri
import android.os.Parcel
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.preference.PreferenceManager
import java.net.URI
import java8.nio.file.Path
import java8.nio.file.Paths
import me.zhanghai.android.files.R
import me.zhanghai.android.files.app.appClassLoader
import me.zhanghai.android.files.compat.PreferenceManagerCompat
import me.zhanghai.android.files.file.DocumentTreeUri
import me.zhanghai.android.files.file.ExternalStorageUri
import me.zhanghai.android.files.filelist.FileSortOptions
import me.zhanghai.android.files.filelist.FileViewType
import me.zhanghai.android.files.filelist.PinnedTabsManager
import me.zhanghai.android.files.navigation.BookmarkDirectory
import me.zhanghai.android.files.navigation.StandardDirectorySettings
import me.zhanghai.android.files.provider.ftp.client.Authority as FtpAuthority
import me.zhanghai.android.files.provider.ftp.client.Mode as FtpMode
import me.zhanghai.android.files.provider.ftp.client.Protocol as FtpProtocol
import me.zhanghai.android.files.provider.sftp.client.Authentication as SftpAuthentication
import me.zhanghai.android.files.provider.sftp.client.Authority as SftpAuthority
import me.zhanghai.android.files.provider.sftp.client.PasswordAuthentication as SftpPasswordAuthentication
import me.zhanghai.android.files.provider.sftp.client.PublicKeyAuthentication as SftpPublicKeyAuthentication
import me.zhanghai.android.files.provider.smb.client.Authority as SmbAuthority
import me.zhanghai.android.files.provider.webdav.client.AccessTokenAuthentication as WebDavAccessTokenAuthentication
import me.zhanghai.android.files.provider.webdav.client.Authentication as WebDavAuthentication
import me.zhanghai.android.files.provider.webdav.client.Authority as WebDavAuthority
import me.zhanghai.android.files.provider.webdav.client.NoneAuthentication as WebDavNoneAuthentication
import me.zhanghai.android.files.provider.webdav.client.PasswordAuthentication as WebDavPasswordAuthentication
import me.zhanghai.android.files.provider.webdav.client.Protocol as WebDavProtocol
import me.zhanghai.android.files.storage.DocumentTree
import me.zhanghai.android.files.storage.ExternalStorageShortcut
import me.zhanghai.android.files.storage.FileSystemRoot
import me.zhanghai.android.files.storage.FtpServer
import me.zhanghai.android.files.storage.PrimaryStorageVolume
import me.zhanghai.android.files.storage.SftpServer
import me.zhanghai.android.files.storage.SmbServer
import me.zhanghai.android.files.storage.Storage
import me.zhanghai.android.files.storage.WebDavServer
import me.zhanghai.android.files.util.asBase64
import me.zhanghai.android.files.util.toBase64
import me.zhanghai.android.files.util.toByteArray
import me.zhanghai.android.files.util.use
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

object SettingsBackupHelper {
    // Upper bound on the size of an imported backup, to guard against resource exhaustion from a
    // maliciously large file.
    private const val MAX_IMPORT_BYTES = 10 * 1024 * 1024

    private const val LOCALE_KEY = "__locale"
    private const val PATH_PREFS_KEY = "__path_prefs"

    // Keys stored as scalar values that are safe to back up and restore.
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
        R.string.pref_key_drawer_show_installed_apps,
        R.string.pref_key_drawer_show_ftp_server,
        R.string.pref_key_drawer_show_add_storage,
        R.string.pref_key_drawer_show_standard_directories,
        R.string.pref_key_drawer_show_bookmarks,
        R.string.pref_key_text_editor_font_size,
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

    private fun pathKeys(context: Context) = setOf(
        context.getString(R.string.pref_key_file_list_default_directory),
        context.getString(R.string.pref_key_ftp_server_home_directory),
    )

    private fun sortOptionsKey(context: Context) =
        context.getString(R.string.pref_key_file_list_sort_options)

    private fun standardDirectoriesKey(context: Context) =
        context.getString(R.string.pref_key_standard_directory_settings)

    private fun bookmarkDirectoriesKey(context: Context) =
        context.getString(R.string.pref_key_bookmark_directories)

    private fun storagesKey(context: Context) = context.getString(R.string.pref_key_storages)

    private fun pathPrefsName(context: Context): String =
        "${PreferenceManagerCompat.getDefaultSharedPreferencesName(context)}_path"

    fun exportToUri(context: Context, uri: Uri) {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val allowedKeys = allowedKeys(context)
        val pathKeys = pathKeys(context)
        val sortOptionsKey = sortOptionsKey(context)
        val standardDirectoriesKey = standardDirectoriesKey(context)
        val bookmarkDirectoriesKey = bookmarkDirectoriesKey(context)
        val storagesKey = storagesKey(context)
        val root = JSONObject()
        for ((key, value) in prefs.all) {
            if (value == null) continue
            val entry = when {
                key in allowedKeys && key !in pathKeys -> encodeScalar(value)
                key in pathKeys -> decodeParcelValue(value as? String)
                    ?.let { encodePath(it as? Path ?: return@let null) }
                key == sortOptionsKey -> decodeParcelValue(value as? String)
                    ?.let { encodeSortOptions(it as? FileSortOptions ?: return@let null) }
                key == standardDirectoriesKey -> decodeParcelValue(value as? String)
                    ?.let { encodeStandardDirectories(it as? List<*> ?: return@let null) }
                key == bookmarkDirectoriesKey -> decodeParcelValue(value as? String)
                    ?.let { encodeBookmarkDirectories(it as? List<*> ?: return@let null) }
                key == storagesKey -> decodeParcelValue(value as? String)
                    ?.let { encodeStorages(it as? List<*> ?: return@let null) }
                else -> null
            } ?: continue
            root.put(key, entry)
        }
        root.put(
            LOCALE_KEY,
            JSONObject()
                .put("t", "loc")
                .put("v", AppCompatDelegate.getApplicationLocales().toLanguageTags())
        )
        root.put(PATH_PREFS_KEY, encodePathPrefs(context))
        context.contentResolver.openOutputStream(uri)?.use { out ->
            out.write(root.toString(2).toByteArray(Charsets.UTF_8))
        } ?: error("Cannot open output stream")
    }

    private fun encodeScalar(value: Any): JSONObject? {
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
            else -> return null
        }
        return entry
    }

    private fun encodePathPrefs(context: Context): JSONObject {
        val prefs = context.getSharedPreferences(
            pathPrefsName(context), PreferenceManagerCompat.defaultSharedPreferencesMode
        )
        val viewTypePrefix = context.getString(R.string.pref_key_file_list_view_type) + "_"
        val sortPrefix = sortOptionsKey(context) + "_"
        val entries = JSONObject()
        for ((key, value) in prefs.all) {
            val stringValue = value as? String ?: continue
            val entry = when {
                key.startsWith(viewTypePrefix) -> encodeScalar(stringValue)
                key.startsWith(sortPrefix) -> decodeParcelValue(stringValue)
                    ?.let { encodeSortOptions(it as? FileSortOptions ?: return@let null) }
                else -> null
            } ?: continue
            entries.put(key, entry)
        }
        return JSONObject().put("t", "pathprefs").put("v", entries)
    }

    fun importFromUri(context: Context, uri: Uri) {
        val raw = readBounded(context, uri, MAX_IMPORT_BYTES)
        val root = JSONObject(raw)
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val allowedKeys = allowedKeys(context)
        val pathKeys = pathKeys(context)
        val sortOptionsKey = sortOptionsKey(context)
        val standardDirectoriesKey = standardDirectoriesKey(context)
        val bookmarkDirectoriesKey = bookmarkDirectoriesKey(context)
        val storagesKey = storagesKey(context)
        val editor = prefs.edit()
        var localeTags: String? = null
        val keys = root.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val entry = root.optJSONObject(key) ?: continue
            when {
                key == LOCALE_KEY -> localeTags = entry.optString("v")
                key == PATH_PREFS_KEY -> importPathPrefs(context, entry.optJSONObject("v"))
                key in pathKeys -> runCatching {
                    decodePath(entry)
                }.getOrNull()?.let { editor.putString(key, encodeParcelValue(it)) }
                key == sortOptionsKey -> runCatching {
                    decodeSortOptions(entry)
                }.getOrNull()?.let { editor.putString(key, encodeParcelValue(it)) }
                key == standardDirectoriesKey -> runCatching {
                    decodeStandardDirectories(entry)
                }.getOrNull()?.let { editor.putString(key, encodeParcelValue(it)) }
                key == bookmarkDirectoriesKey -> runCatching {
                    decodeBookmarkDirectories(entry)
                }.getOrNull()?.let { editor.putString(key, encodeParcelValue(it)) }
                key == storagesKey -> runCatching {
                    decodeStorages(entry)
                }.getOrNull()?.let { editor.putString(key, encodeParcelValue(it)) }
                key in allowedKeys -> when (entry.optString("t")) {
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
        }
        editor.apply()
        // Empty tags means system default; forLanguageTags("") returns an empty locale list.
        AppCompatDelegate.setApplicationLocales(
            LocaleListCompat.forLanguageTags(localeTags ?: "")
        )
        PinnedTabsManager.reload(context)
    }

    private fun importPathPrefs(context: Context, entries: JSONObject?) {
        if (entries == null) return
        val prefs = context.getSharedPreferences(
            pathPrefsName(context), PreferenceManagerCompat.defaultSharedPreferencesMode
        )
        val viewTypePrefix = context.getString(R.string.pref_key_file_list_view_type) + "_"
        val sortPrefix = sortOptionsKey(context) + "_"
        val validViewTypes = FileViewType.entries.indices
        val editor = prefs.edit()
        val keys = entries.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val entry = entries.optJSONObject(key) ?: continue
            when {
                key.startsWith(viewTypePrefix) -> {
                    val ordinal = entry.optString("v").toIntOrNull() ?: continue
                    if (ordinal !in validViewTypes) continue
                    editor.putString(key, ordinal.toString())
                }
                key.startsWith(sortPrefix) -> {
                    val sortOptions = runCatching { decodeSortOptions(entry) }.getOrNull() ?: continue
                    editor.putString(key, encodeParcelValue(sortOptions))
                }
            }
        }
        editor.apply()
    }

    private fun encodePath(path: Path): JSONObject? = try {
        JSONObject().put("t", "path").put("v", path.toUri().toString())
    } catch (_: Exception) {
        null
    }

    private fun decodePath(entry: JSONObject): Path? {
        if (entry.optString("t") != "path") return null
        val value = entry.optString("v")
        if (value.isEmpty()) return null
        return Paths.get(URI.create(value))
    }

    private fun encodeSortOptions(options: FileSortOptions): JSONObject =
        JSONObject()
            .put("t", "sort")
            .put("by", options.by.name)
            .put("order", options.order.name)
            .put("dirs", options.isDirectoriesFirst)

    private fun decodeSortOptions(entry: JSONObject): FileSortOptions? {
        if (entry.optString("t") != "sort") return null
        return FileSortOptions(
            FileSortOptions.By.valueOf(entry.getString("by")),
            FileSortOptions.Order.valueOf(entry.getString("order")),
            entry.optBoolean("dirs")
        )
    }

    private fun encodeStandardDirectories(list: List<*>): JSONObject {
        val arr = JSONArray()
        for (item in list) {
            val setting = item as? StandardDirectorySettings ?: continue
            arr.put(
                JSONObject()
                    .put("id", setting.id)
                    .put("title", setting.customTitle ?: JSONObject.NULL)
                    .put("enabled", setting.isEnabled)
            )
        }
        return JSONObject().put("t", "stds").put("v", arr)
    }

    private fun decodeStandardDirectories(entry: JSONObject): List<StandardDirectorySettings>? {
        if (entry.optString("t") != "stds") return null
        val arr = entry.optJSONArray("v") ?: return null
        val list = mutableListOf<StandardDirectorySettings>()
        for (idx in 0 until arr.length()) {
            val item = arr.optJSONObject(idx) ?: continue
            val id = item.optString("id")
            if (id.isEmpty()) continue
            list += StandardDirectorySettings(
                id, item.optStringOrNull("title"), item.optBoolean("enabled", true)
            )
        }
        return list
    }

    private fun encodeBookmarkDirectories(list: List<*>): JSONObject {
        val arr = JSONArray()
        for (item in list) {
            val bookmark = item as? BookmarkDirectory ?: continue
            val path = try {
                bookmark.path.toUri().toString()
            } catch (_: Exception) {
                continue
            }
            arr.put(
                JSONObject()
                    .put("id", bookmark.id)
                    .put("name", bookmark.customName ?: JSONObject.NULL)
                    .put("path", path)
            )
        }
        return JSONObject().put("t", "bms").put("v", arr)
    }

    private fun decodeBookmarkDirectories(entry: JSONObject): List<BookmarkDirectory>? {
        if (entry.optString("t") != "bms") return null
        val arr = entry.optJSONArray("v") ?: return null
        val list = mutableListOf<BookmarkDirectory>()
        for (idx in 0 until arr.length()) {
            val item = arr.optJSONObject(idx) ?: continue
            val pathString = item.optString("path")
            if (pathString.isEmpty()) continue
            val path = runCatching { Paths.get(URI.create(pathString)) }.getOrNull() ?: continue
            list += BookmarkDirectory(
                item.getLong("id"), item.optStringOrNull("name"), path
            )
        }
        return list
    }

    private fun encodeStorages(list: List<*>): JSONObject {
        val arr = JSONArray()
        for (item in list) {
            val storage = item as? Storage ?: continue
            runCatching { encodeStorage(storage) }.getOrNull()?.let { arr.put(it) }
        }
        return JSONObject().put("t", "storages").put("v", arr)
    }

    private fun encodeStorage(storage: Storage): JSONObject = when (storage) {
        is FileSystemRoot -> JSONObject()
            .put("type", "root")
            .put("name", storage.customName ?: JSONObject.NULL)
            .put("visible", storage.isVisible)
        is PrimaryStorageVolume -> JSONObject()
            .put("type", "primary")
            .put("name", storage.customName ?: JSONObject.NULL)
            .put("visible", storage.isVisible)
        is DocumentTree -> JSONObject()
            .put("type", "document")
            .put("id", storage.id)
            .put("name", storage.customName ?: JSONObject.NULL)
            .put("uri", storage.uri.value.toString())
        is ExternalStorageShortcut -> JSONObject()
            .put("type", "external")
            .put("id", storage.id)
            .put("name", storage.customName ?: JSONObject.NULL)
            .put("uri", storage.uri.value.toString())
        is FtpServer -> JSONObject()
            .put("type", "ftp")
            .put("id", storage.id)
            .put("name", storage.customName ?: JSONObject.NULL)
            .put("protocol", storage.authority.protocol.name)
            .put("host", storage.authority.host)
            .put("port", storage.authority.port)
            .put("username", storage.authority.username)
            .put("mode", storage.authority.mode.name)
            .put("encoding", storage.authority.encoding)
            .put("password", storage.password)
            .put("path", storage.relativePath)
        is SftpServer -> JSONObject()
            .put("type", "sftp")
            .put("id", storage.id)
            .put("name", storage.customName ?: JSONObject.NULL)
            .put("host", storage.authority.host)
            .put("port", storage.authority.port)
            .put("username", storage.authority.username)
            .put("auth", encodeSftpAuthentication(storage.authentication))
            .put("path", storage.relativePath)
        is SmbServer -> JSONObject()
            .put("type", "smb")
            .put("id", storage.id)
            .put("name", storage.customName ?: JSONObject.NULL)
            .put("host", storage.authority.host)
            .put("port", storage.authority.port)
            .put("username", storage.authority.username)
            .put("domain", storage.authority.domain ?: JSONObject.NULL)
            .put("password", storage.password)
            .put("path", storage.relativePath)
        is WebDavServer -> JSONObject()
            .put("type", "webdav")
            .put("id", storage.id)
            .put("name", storage.customName ?: JSONObject.NULL)
            .put("protocol", storage.authority.protocol.name)
            .put("host", storage.authority.host)
            .put("port", storage.authority.port)
            .put("username", storage.authority.username)
            .put("auth", encodeWebDavAuthentication(storage.authentication))
            .put("path", storage.relativePath)
        else -> error("Unsupported storage")
    }

    private fun encodeSftpAuthentication(auth: SftpAuthentication): JSONObject = when (auth) {
        is SftpPasswordAuthentication -> JSONObject()
            .put("type", "password")
            .put("password", auth.password)
        is SftpPublicKeyAuthentication -> JSONObject()
            .put("type", "publickey")
            .put("key", auth.privateKey)
            .put("keyPassword", auth.privateKeyPassword ?: JSONObject.NULL)
        else -> error("Unsupported authentication")
    }

    private fun encodeWebDavAuthentication(auth: WebDavAuthentication): JSONObject = when (auth) {
        is WebDavNoneAuthentication -> JSONObject().put("type", "none")
        is WebDavPasswordAuthentication -> JSONObject()
            .put("type", "password")
            .put("password", auth.password)
        is WebDavAccessTokenAuthentication -> JSONObject()
            .put("type", "token")
            .put("token", auth.accessToken)
        else -> error("Unsupported authentication")
    }

    private fun decodeStorages(entry: JSONObject): List<Storage>? {
        if (entry.optString("t") != "storages") return null
        val arr = entry.optJSONArray("v") ?: return null
        val list = mutableListOf<Storage>()
        for (idx in 0 until arr.length()) {
            val item = arr.optJSONObject(idx) ?: continue
            runCatching { decodeStorage(item) }.getOrNull()?.let { list += it }
        }
        return list
    }

    private fun decodeStorage(o: JSONObject): Storage = when (o.getString("type")) {
        "root" -> FileSystemRoot(o.optStringOrNull("name"), o.optBoolean("visible", true))
        "primary" -> PrimaryStorageVolume(
            o.optStringOrNull("name"), o.optBoolean("visible", true)
        )
        "document" -> DocumentTree(
            o.getLong("id"), o.optStringOrNull("name"),
            DocumentTreeUri(Uri.parse(o.getString("uri")))
        )
        "external" -> ExternalStorageShortcut(
            o.getLong("id"), o.optStringOrNull("name"),
            ExternalStorageUri(Uri.parse(o.getString("uri")))
        )
        "ftp" -> FtpServer(
            o.getLong("id"), o.optStringOrNull("name"),
            FtpAuthority(
                FtpProtocol.valueOf(o.getString("protocol")),
                o.getString("host"), o.getInt("port"), o.getString("username"),
                FtpMode.valueOf(o.getString("mode")), o.getString("encoding")
            ),
            o.getString("password"), o.optString("path")
        )
        "sftp" -> SftpServer(
            o.getLong("id"), o.optStringOrNull("name"),
            SftpAuthority(o.getString("host"), o.getInt("port"), o.getString("username")),
            decodeSftpAuthentication(o.getJSONObject("auth")), o.optString("path")
        )
        "smb" -> SmbServer(
            o.getLong("id"), o.optStringOrNull("name"),
            SmbAuthority(
                o.getString("host"), o.getInt("port"), o.getString("username"),
                o.optStringOrNull("domain")
            ),
            o.getString("password"), o.optString("path")
        )
        "webdav" -> WebDavServer(
            o.getLong("id"), o.optStringOrNull("name"),
            WebDavAuthority(
                WebDavProtocol.valueOf(o.getString("protocol")),
                o.getString("host"), o.getInt("port"), o.getString("username")
            ),
            decodeWebDavAuthentication(o.getJSONObject("auth")), o.optString("path")
        )
        else -> error("Unsupported storage")
    }

    private fun decodeSftpAuthentication(o: JSONObject): SftpAuthentication =
        when (o.getString("type")) {
            "password" -> SftpPasswordAuthentication(o.getString("password"))
            "publickey" -> SftpPublicKeyAuthentication(
                o.getString("key"), o.optStringOrNull("keyPassword")
            )
            else -> error("Unsupported authentication")
        }

    private fun decodeWebDavAuthentication(o: JSONObject): WebDavAuthentication =
        when (o.getString("type")) {
            "none" -> WebDavNoneAuthentication
            "password" -> WebDavPasswordAuthentication(o.getString("password"))
            "token" -> WebDavAccessTokenAuthentication(o.getString("token"))
            else -> error("Unsupported authentication")
        }

    private fun decodeParcelValue(value: String?): Any? {
        if (value == null) return null
        val bytes = value.asBase64().toByteArray()
        return Parcel.obtain().use { parcel ->
            parcel.unmarshall(bytes, 0, bytes.size)
            parcel.setDataPosition(0)
            parcel.readValue(appClassLoader)
        }
    }

    private fun encodeParcelValue(value: Any?): String {
        val bytes = Parcel.obtain().use { parcel ->
            parcel.writeValue(value)
            parcel.marshall()
        }
        return bytes.toBase64().value
    }

    private fun JSONObject.optStringOrNull(name: String): String? =
        if (!has(name) || isNull(name)) null else optString(name)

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
