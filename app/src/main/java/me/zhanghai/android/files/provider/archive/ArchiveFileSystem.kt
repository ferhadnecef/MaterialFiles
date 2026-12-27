/*
 * Copyright (c) 2019 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.provider.archive

import android.os.Parcel
import android.os.Parcelable
import java8.nio.file.ClosedFileSystemException
import java8.nio.file.DirectoryNotEmptyException
import java8.nio.file.FileAlreadyExistsException
import java8.nio.file.FileStore
import java8.nio.file.FileSystem
import java8.nio.file.NoSuchFileException
import java8.nio.file.NotDirectoryException
import java8.nio.file.NotLinkException
import java8.nio.file.OpenOption
import java8.nio.file.Path
import java8.nio.file.PathMatcher
import java8.nio.file.StandardOpenOption
import java8.nio.file.WatchService
import java8.nio.file.attribute.UserPrincipalLookupService
import java8.nio.file.spi.FileSystemProvider
import me.zhanghai.android.files.provider.archive.archiver.ArchiveReader
import me.zhanghai.android.files.provider.archive.archiver.ReadArchive
import me.zhanghai.android.files.provider.common.AbstractPathObservable
import me.zhanghai.android.files.provider.common.ByteString
import me.zhanghai.android.files.provider.common.ByteStringBuilder
import me.zhanghai.android.files.provider.common.ByteStringListPathCreator
import me.zhanghai.android.files.provider.common.IsDirectoryException
import me.zhanghai.android.files.provider.common.PathObservable
import me.zhanghai.android.files.provider.common.newInputStream
import me.zhanghai.android.files.provider.common.newOutputStream
import me.zhanghai.android.files.provider.common.toByteString
import me.zhanghai.android.files.provider.linux.isLinuxPath
import me.zhanghai.android.libarchive.ArchiveException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

internal class ArchiveFileSystem(
    private val provider: ArchiveFileSystemProvider,
    val archiveFile: Path
) : FileSystem(), ByteStringListPathCreator, Parcelable {
    val rootDirectory = ArchivePath(this, SEPARATOR_BYTE_STRING)

    init {
        if (!rootDirectory.isAbsolute) {
            throw AssertionError("Root directory $rootDirectory must be absolute")
        }
        if (rootDirectory.nameCount != 0) {
            throw AssertionError("Root directory $rootDirectory must contain no names")
        }
    }

    val defaultDirectory: ArchivePath
        get() = rootDirectory

    private val lock = Any()

    private var isOpen = true

    private var passwords = listOf<String>()

    private var isRefreshNeeded = true

    private var entries: Map<Path, ReadArchive.Entry>? = null

    private var tree: Map<Path, List<Path>>? = null

    private val pathObservables = mutableSetOf<ArchivePathObservable>()

    private val isWritableZip: Boolean by lazy {
        try {
            if (archiveFile.fileSystem.isReadOnly) {
                return@lazy false
            }
            val header = ByteArray(4)
            archiveFile.newInputStream().use { input ->
                var read = 0
                while (read < 4) {
                    val count = input.read(header, read, 4 - read)
                    if (count < 0) break
                    read += count
                }
                if (read < 4) return@lazy false
            }
            header[0] == 0x50.toByte() && header[1] == 0x4B.toByte() &&
                ((header[2] == 0x03.toByte() && header[3] == 0x04.toByte()) ||
                    (header[2] == 0x05.toByte() && header[3] == 0x06.toByte()))
        } catch (_: Exception) {
            false
        }
    }

    @Throws(IOException::class)
    fun getEntry(path: Path): ReadArchive.Entry =
        synchronized(lock) {
            ensureEntriesLocked(path)
            getEntryLocked(path)
        }

    @Throws(IOException::class)
    private fun getEntryLocked(path: Path): ReadArchive.Entry =
        synchronized(lock) {
            entries!![path] ?: throw NoSuchFileException(path.toString())
        }

    @Throws(IOException::class)
    fun newInputStream(file: Path): InputStream =
        synchronized(lock) {
            ensureEntriesLocked(file)
            val entry = getEntryLocked(file)
            if (entry.isDirectory) {
                throw IsDirectoryException(file.toString())
            }
            val inputStream = try {
                ArchiveReader.newInputStream(archiveFile, passwords, entry)
            } catch (e: ArchiveException) {
                throw e.toFileSystemOrInterruptedIOException(file)
            } ?: throw NoSuchFileException(file.toString())
            ArchiveExceptionInputStream(inputStream, file)
        }

    @Throws(IOException::class)
    fun getDirectoryChildren(directory: Path): List<Path> =
        synchronized(lock) {
            ensureEntriesLocked(directory)
            val entry = getEntryLocked(directory)
            if (!entry.isDirectory) {
                throw NotDirectoryException(directory.toString())
            }
            tree!![directory]!!
        }

    @Throws(IOException::class)
    fun readSymbolicLink(link: Path): String =
        synchronized(lock) {
            ensureEntriesLocked(link)
            val entry = getEntryLocked(link)
            if (!entry.isSymbolicLink) {
                throw NotLinkException(link.toString())
            }
            entry.symbolicLinkTarget.orEmpty()
        }

    fun addPassword(password: String) {
        synchronized(lock) {
            if (!isOpen) {
                throw ClosedFileSystemException()
            }
            passwords += password
        }
    }

    fun refresh() {
        synchronized(lock) {
            if (!isOpen) {
                throw ClosedFileSystemException()
            }
            isRefreshNeeded = true
            notifyObserversLocked()
        }
    }

    fun observe(intervalMillis: Long): PathObservable =
        synchronized(lock) {
            if (!isOpen) {
                throw ClosedFileSystemException()
            }
            ArchivePathObservable(intervalMillis).also { pathObservables += it }
        }

    private fun notifyObserversLocked() {
        pathObservables.forEach { it.notifyChanged() }
    }

    @Throws(IOException::class)
    private fun requireWritableLocked() {
        if (!isOpen) {
            throw ClosedFileSystemException()
        }
        if (isReadOnly) {
            throw me.zhanghai.android.files.provider.common.ReadOnlyFileSystemException(
                archiveFile.toString()
            )
        }
    }

    private fun toZipEntryName(path: Path, isDirectory: Boolean = false): String {
        val normalized = path.normalize().toString().trimStart('/')
        if (normalized.isEmpty()) return ""
        return if (isDirectory && !normalized.endsWith('/')) "$normalized/" else normalized
    }

    private fun ensureParentDirectoryLocked(path: Path) {
        val parent = path.parent ?: return
        val parentEntry = getEntryLocked(parent)
        if (!parentEntry.isDirectory) {
            throw NotDirectoryException(parent.toString())
        }
    }

    @Throws(IOException::class)
    fun createDirectory(directory: Path) {
        synchronized(lock) {
            requireWritableLocked()
            val normalized = directory.normalize()
            ensureEntriesLocked(normalized)
            if (entries!!.containsKey(normalized)) {
                throw FileAlreadyExistsException(normalized.toString())
            }
            ensureParentDirectoryLocked(normalized)
            val dirEntryName = toZipEntryName(normalized, isDirectory = true)
            rewriteZipLocked { zipFile, zos ->
                copyAllZipEntries(zipFile, zos)
                val newEntry = ZipEntry(dirEntryName).apply {
                    time = System.currentTimeMillis()
                }
                zos.putNextEntry(newEntry)
                zos.closeEntry()
            }
            isRefreshNeeded = true
            notifyObserversLocked()
        }
    }

    @Throws(IOException::class)
    fun newOutputStream(file: Path, options: Set<OpenOption>): OutputStream {
        val normalized = file.normalize()
        val create = StandardOpenOption.CREATE in options
        val createNew = StandardOpenOption.CREATE_NEW in options
        synchronized(lock) {
            requireWritableLocked()
            ensureEntriesLocked(normalized)
            val existing = entries!![normalized]
            if (existing != null) {
                if (createNew) {
                    throw FileAlreadyExistsException(normalized.toString())
                }
                if (existing.isDirectory) {
                    throw IsDirectoryException(normalized.toString())
                }
            } else if (!create && !createNew) {
                throw NoSuchFileException(normalized.toString())
            }
            ensureParentDirectoryLocked(normalized)
        }
        val tempFile = File.createTempFile("archive_entry_", ".tmp")
        val fileOut = FileOutputStream(tempFile)
        val entryName = toZipEntryName(normalized, isDirectory = false)
        return object : OutputStream() {
            private var closed = false

            override fun write(b: Int) {
                fileOut.write(b)
            }

            override fun write(b: ByteArray, off: Int, len: Int) {
                fileOut.write(b, off, len)
            }

            override fun flush() {
                fileOut.flush()
            }

            override fun close() {
                if (closed) return
                closed = true
                try {
                    fileOut.close()
                    synchronized(lock) {
                        requireWritableLocked()
                        ensureEntriesLocked(normalized)
                        rewriteZipLocked { zipFile, zos ->
                            copyAllZipEntries(zipFile, zos) { entry ->
                                entry.name.trimEnd('/') != entryName
                            }
                            val newEntry = ZipEntry(entryName).apply {
                                time = System.currentTimeMillis()
                            }
                            zos.putNextEntry(newEntry)
                            tempFile.inputStream().use { it.copyTo(zos) }
                            zos.closeEntry()
                        }
                        isRefreshNeeded = true
                        notifyObserversLocked()
                    }
                } finally {
                    tempFile.delete()
                }
            }
        }
    }

    @Throws(IOException::class)
    fun delete(path: Path) {
        synchronized(lock) {
            requireWritableLocked()
            val normalized = path.normalize()
            ensureEntriesLocked(normalized)
            val entry = getEntryLocked(normalized)
            if (entry.isDirectory && tree!![normalized]!!.isNotEmpty()) {
                throw DirectoryNotEmptyException(normalized.toString())
            }
            val targetName = toZipEntryName(normalized, isDirectory = false)
            rewriteZipLocked { zipFile, zos ->
                copyAllZipEntries(zipFile, zos) { zipEntry ->
                    val name = zipEntry.name.trimEnd('/')
                    name != targetName
                }
            }
            isRefreshNeeded = true
            notifyObserversLocked()
        }
    }

    @Throws(IOException::class)
    fun move(source: Path, target: Path, replaceExisting: Boolean) {
        synchronized(lock) {
            requireWritableLocked()
            val srcNorm = source.normalize()
            val dstNorm = target.normalize()
            if (srcNorm == dstNorm) return
            ensureEntriesLocked(srcNorm)
            val srcEntry = getEntryLocked(srcNorm)
            ensureParentDirectoryLocked(dstNorm)
            val existingDst = entries!![dstNorm]
            if (existingDst != null) {
                if (!replaceExisting) {
                    throw FileAlreadyExistsException(dstNorm.toString())
                }
                if (existingDst.isDirectory && tree!![dstNorm]!!.isNotEmpty()) {
                    throw DirectoryNotEmptyException(dstNorm.toString())
                }
            }
            val srcName = toZipEntryName(srcNorm, isDirectory = false)
            val dstName = toZipEntryName(dstNorm, isDirectory = false)
            rewriteZipLocked { zipFile, zos ->
                var wroteDstDir = false
                val e = zipFile.entries()
                while (e.hasMoreElements()) {
                    val entry = e.nextElement()
                    val rawName = entry.name
                    val trimmed = rawName.trimEnd('/')
                    if (existingDst != null && trimmed == dstName) {
                        continue
                    }
                    val newName = when {
                        srcEntry.isDirectory && (trimmed == srcName || trimmed.startsWith("$srcName/")) -> {
                            val suffix = trimmed.removePrefix(srcName)
                            val renamed = "$dstName$suffix"
                            if (entry.isDirectory) {
                                if (trimmed == srcName) wroteDstDir = true
                                "$renamed/"
                            } else {
                                renamed
                            }
                        }
                        !srcEntry.isDirectory && trimmed == srcName -> dstName
                        else -> rawName
                    }
                    writeZipEntry(zipFile, entry, newName, zos)
                }
                if (srcEntry.isDirectory && !wroteDstDir && tree!![srcNorm].isNullOrEmpty()) {
                    zos.putNextEntry(ZipEntry("$dstName/").apply { time = System.currentTimeMillis() })
                    zos.closeEntry()
                }
            }
            isRefreshNeeded = true
            notifyObserversLocked()
        }
    }

    @Throws(IOException::class)
    fun copy(source: Path, target: Path, replaceExisting: Boolean) {
        synchronized(lock) {
            requireWritableLocked()
            val srcNorm = source.normalize()
            val dstNorm = target.normalize()
            if (srcNorm == dstNorm) return
            ensureEntriesLocked(srcNorm)
            val srcEntry = getEntryLocked(srcNorm)
            ensureParentDirectoryLocked(dstNorm)
            val existingDst = entries!![dstNorm]
            if (existingDst != null) {
                if (!replaceExisting) {
                    throw FileAlreadyExistsException(dstNorm.toString())
                }
                if (existingDst.isDirectory && tree!![dstNorm]!!.isNotEmpty()) {
                    throw DirectoryNotEmptyException(dstNorm.toString())
                }
            }
            val srcName = toZipEntryName(srcNorm, isDirectory = false)
            val dstName = toZipEntryName(dstNorm, isDirectory = false)
            rewriteZipLocked { zipFile, zos ->
                val copiedEntries = mutableListOf<Pair<ZipEntry, String>>()
                val e = zipFile.entries()
                while (e.hasMoreElements()) {
                    val entry = e.nextElement()
                    val rawName = entry.name
                    val trimmed = rawName.trimEnd('/')
                    if (existingDst != null && trimmed == dstName) {
                        continue
                    }
                    writeZipEntry(zipFile, entry, rawName, zos)
                    if (srcEntry.isDirectory && (trimmed == srcName || trimmed.startsWith("$srcName/"))) {
                        val suffix = trimmed.removePrefix(srcName)
                        val newName = if (entry.isDirectory) "$dstName$suffix/" else "$dstName$suffix"
                        copiedEntries += entry to newName
                    } else if (!srcEntry.isDirectory && trimmed == srcName) {
                        copiedEntries += entry to dstName
                    }
                }
                for ((entry, newName) in copiedEntries) {
                    writeZipEntry(zipFile, entry, newName, zos)
                }
                if (srcEntry.isDirectory && copiedEntries.none { it.second == "$dstName/" } &&
                    tree!![srcNorm].isNullOrEmpty()
                ) {
                    zos.putNextEntry(ZipEntry("$dstName/").apply { time = System.currentTimeMillis() })
                    zos.closeEntry()
                }
            }
            isRefreshNeeded = true
            notifyObserversLocked()
        }
    }

    private fun copyAllZipEntries(
        zipFile: ZipFile,
        zos: ZipOutputStream,
        predicate: (ZipEntry) -> Boolean = { true }
    ) {
        val e = zipFile.entries()
        while (e.hasMoreElements()) {
            val entry = e.nextElement()
            if (predicate(entry)) {
                writeZipEntry(zipFile, entry, entry.name, zos)
            }
        }
    }

    private fun writeZipEntry(
        zipFile: ZipFile,
        entry: ZipEntry,
        newName: String,
        zos: ZipOutputStream
    ) {
        val newEntry = ZipEntry(newName).apply {
            time = entry.time
            if (entry.comment != null) comment = entry.comment
            if (entry.extra != null) extra = entry.extra
        }
        zos.putNextEntry(newEntry)
        if (!newEntry.isDirectory) {
            zipFile.getInputStream(entry).use { it.copyTo(zos) }
        }
        zos.closeEntry()
    }

    @Throws(IOException::class)
    private fun rewriteZipLocked(block: (ZipFile, ZipOutputStream) -> Unit) {
        var tempInFile: File? = null
        val tempOutFile = File.createTempFile("archive_out_", ".zip")
        try {
            val sourceFile = if (archiveFile.isLinuxPath) {
                archiveFile.toFile()
            } else {
                File.createTempFile("archive_in_", ".zip").also { tmp ->
                    tempInFile = tmp
                    archiveFile.newInputStream().use { input ->
                        FileOutputStream(tmp).use { output ->
                            input.copyTo(output)
                        }
                    }
                }
            }
            ZipFile(sourceFile).use { zipFile ->
                ZipOutputStream(FileOutputStream(tempOutFile).buffered()).use { zos ->
                    block(zipFile, zos)
                }
            }
            tempOutFile.inputStream().use { input ->
                archiveFile.newOutputStream(
                    StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING,
                    StandardOpenOption.WRITE
                ).use { output ->
                    input.copyTo(output)
                }
            }
        } finally {
            tempInFile?.delete()
            tempOutFile.delete()
        }
    }

    private inner class ArchivePathObservable(
        intervalMillis: Long
    ) : AbstractPathObservable(intervalMillis) {
        fun notifyChanged() {
            notifyObservers()
        }

        override fun onCloseLocked() {
            synchronized(lock) {
                pathObservables -= this
            }
        }
    }

    @Throws(IOException::class)
    private fun ensureEntriesLocked(file: Path) {
        if (!isOpen) {
            throw ClosedFileSystemException()
        }
        if (isRefreshNeeded) {
            val entriesAndTree = try {
                ArchiveReader.readEntries(archiveFile, passwords, rootDirectory)
            } catch (e: ArchiveException) {
                throw e.toFileSystemOrInterruptedIOException(file)
            }
            entries = entriesAndTree.first
            tree = entriesAndTree.second
            isRefreshNeeded = false
        }
    }

    override fun provider(): FileSystemProvider = provider

    override fun close() {
        synchronized(lock) {
            if (!isOpen) {
                return
            }
            provider.removeFileSystem(this)
            isRefreshNeeded = false
            entries = null
            tree = null
            isOpen = false
        }
    }

    override fun isOpen(): Boolean = synchronized(lock) { isOpen }

    override fun isReadOnly(): Boolean = !isWritableZip

    override fun getSeparator(): String = SEPARATOR_STRING

    override fun getRootDirectories(): Iterable<Path> = listOf(rootDirectory)

    override fun getFileStores(): Iterable<FileStore> {
        // TODO
        throw UnsupportedOperationException()
    }

    override fun supportedFileAttributeViews(): Set<String> =
        ArchiveFileAttributeView.SUPPORTED_NAMES

    override fun getPath(first: String, vararg more: String): ArchivePath {
        val path = ByteStringBuilder(first.toByteString())
            .apply { more.forEach { append(SEPARATOR).append(it.toByteString()) } }
            .toByteString()
        return ArchivePath(this, path)
    }

    override fun getPath(first: ByteString, vararg more: ByteString): ArchivePath {
        val path = ByteStringBuilder(first)
            .apply { more.forEach { append(SEPARATOR).append(it) } }
            .toByteString()
        return ArchivePath(this, path)
    }

    override fun getPathMatcher(syntaxAndPattern: String): PathMatcher {
        throw UnsupportedOperationException()
    }

    override fun getUserPrincipalLookupService(): UserPrincipalLookupService {
        throw UnsupportedOperationException()
    }

    @Throws(IOException::class)
    override fun newWatchService(): WatchService {
        // TODO
        throw UnsupportedOperationException()
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) {
            return true
        }
        if (javaClass != other?.javaClass) {
            return false
        }
        other as ArchiveFileSystem
        return archiveFile == other.archiveFile
    }

    override fun hashCode(): Int = archiveFile.hashCode()

    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeParcelable(archiveFile as Parcelable, flags)
    }

    companion object {
        const val SEPARATOR = '/'.code.toByte()
        private val SEPARATOR_BYTE_STRING = SEPARATOR.toByteString()
        private const val SEPARATOR_STRING = SEPARATOR.toInt().toChar().toString()

        @JvmField
        val CREATOR = object : Parcelable.Creator<ArchiveFileSystem> {
            override fun createFromParcel(source: Parcel): ArchiveFileSystem {
                val archiveFile = source.readParcelable<Parcelable>(Path::class.java.classLoader)
                    as Path
                return ArchiveFileSystemProvider.getOrNewFileSystem(archiveFile)
            }

            override fun newArray(size: Int): Array<ArchiveFileSystem?> = arrayOfNulls(size)
        }
    }
}
