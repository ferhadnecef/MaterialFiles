package me.zhanghai.android.files.filelist

import java8.nio.file.Path
import me.zhanghai.android.files.settings.Settings
import me.zhanghai.android.files.util.valueCompat

object PinnedPathsHelper {
    @Volatile
    private var cachedRaw: String? = null
    @Volatile
    private var cachedSet: Set<String> = emptySet()

    private fun keyFor(path: Path): String = path.toUri().toString()

    fun getPinnedKeys(): Set<String> {
        val raw = Settings.PINNED_PATHS.valueCompat
        if (raw == cachedRaw) return cachedSet
        val parsed = if (raw.isBlank()) {
            emptySet()
        } else {
            raw.split('\n').filter { it.isNotBlank() }.toSet()
        }
        cachedRaw = raw
        cachedSet = parsed
        return parsed
    }

    fun isPinned(path: Path): Boolean = keyFor(path) in getPinnedKeys()

    fun togglePin(path: Path): Boolean {
        val key = keyFor(path)
        val current = getPinnedKeys().toMutableSet()
        val nowPinned = if (key in current) {
            current.remove(key)
            false
        } else {
            current.add(key)
            true
        }
        val newRaw = current.joinToString("\n")
        cachedRaw = newRaw
        cachedSet = current
        Settings.PINNED_PATHS.putValue(newRaw)
        return nowPinned
    }
}
