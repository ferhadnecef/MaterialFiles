package me.zhanghai.android.files.provider.archive.archiver

import android.os.ParcelFileDescriptor
import me.zhanghai.android.files.provider.common.PosixFileMode
import me.zhanghai.android.files.provider.common.PosixFileType
import java8.nio.file.attribute.FileTime
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap

object UnrarNative {
    private val workingPasswords = ConcurrentHashMap<String, String>()

    init {
        System.loadLibrary("unrar_jni")
    }

    @Throws(IOException::class)
    fun readEntries(archivePath: String, passwords: List<String>): List<ReadArchive.Entry> {
        val candidates = if (passwords.isEmpty()) listOf<String?>(null) else passwords + listOf(null)
        var lastError = 0
        for (pwd in candidates) {
            val names = ArrayList<String>()
            val sizes = ArrayList<Long>()
            val isDirs = ArrayList<Boolean>()
            val mtimes = ArrayList<Long>()
            val code = nativeListEntries(archivePath, pwd, names, sizes, isDirs, mtimes)
            if (code == 0) {
                if (pwd != null) {
                    workingPasswords[archivePath] = pwd
                } else {
                    workingPasswords.remove(archivePath)
                }
                return List(names.size) { i ->
                    val rawName = names[i].trimEnd('/')
                    val isDir = isDirs[i]
                    val mtime = mtimes[i].takeIf { it > 0L }?.let { FileTime.fromMillis(it * 1000L) }
                    ReadArchive.Entry(
                        rawName,
                        false,
                        null,
                        null,
                        mtime,
                        if (isDir) PosixFileType.DIRECTORY else PosixFileType.REGULAR_FILE,
                        if (isDir) 0L else sizes[i],
                        null,
                        null,
                        if (isDir) PosixFileMode.DIRECTORY_DEFAULT else PosixFileMode.FILE_DEFAULT,
                        null
                    )
                }
            }
            lastError = code
            // 22 = ERAR_MISSING_PASSWORD, 24 = ERAR_BAD_PASSWORD
            if (code != 22 && code != 24) break
        }
        throw IOException("Unrar failed with code $lastError")
    }

    @Throws(IOException::class)
    fun newInputStream(
        archivePath: String,
        passwords: List<String>,
        entryName: String
    ): InputStream {
        val pipe = ParcelFileDescriptor.createPipe()
        val readEnd = pipe[0]
        val writeEnd = pipe[1]
        val pwd = workingPasswords[archivePath] ?: passwords.lastOrNull()
        Thread {
            val fd = writeEnd.detachFd()
            try {
                nativeExtractEntryToFd(archivePath, pwd, entryName, fd)
            } finally {
                try {
                    ParcelFileDescriptor.adoptFd(fd).close()
                } catch (_: Exception) {
                }
            }
        }.start()
        return ParcelFileDescriptor.AutoCloseInputStream(readEnd)
    }

    private external fun nativeListEntries(
        archivePath: String,
        password: String?,
        outNames: MutableList<String>,
        outSizes: MutableList<Long>,
        outIsDirs: MutableList<Boolean>,
        outMtimeSeconds: MutableList<Long>
    ): Int

    private external fun nativeExtractEntryToFd(
        archivePath: String,
        password: String?,
        targetName: String,
        writeFd: Int
    ): Int
}
