package me.zhanghai.android.files.filelist

import java8.nio.file.Path
import me.zhanghai.android.files.settings.Settings
import me.zhanghai.android.files.util.valueCompat

object PinnedPathsHelper {
    private fun keyFor(path: Path): String = path.toUri().toString()

    fun getPinnedKeys(): Set<String> {
        val raw = Settings.PINNED_PATHS.valueCompat
        if (raw.isBlank()) return emptySet()
        return raw.split('\n').filter { it.isNotBlank() }.toSet()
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
        Settings.PINNED_PATHS.putValue(current.joinToString("\n"))
        return nowPinned
    }
}
