/*
 * Copyright (c) 2026 ferhadnecef
 * All Rights Reserved.
 */

package me.zhanghai.android.files.documents

import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.DocumentsProvider
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import me.zhanghai.android.files.R
import me.zhanghai.android.files.compat.directoryCompat
import me.zhanghai.android.files.compat.getDescriptionCompat
import me.zhanghai.android.files.compat.isPrimaryCompat
import me.zhanghai.android.files.compat.storageVolumesCompat
import me.zhanghai.android.files.compat.uuidCompat
import me.zhanghai.android.files.file.MimeType
import me.zhanghai.android.files.file.guessFromPath
import java.io.File
import java.io.FileNotFoundException

/**
 * Minimal read-only Storage Access Framework provider exposing internal storage and removable
 * volumes to the system file picker.
 */
class LocalDocumentsProvider : DocumentsProvider() {

    private data class StorageRoot(
        val rootId: String,
        val directory: File,
        val title: String,
    )

    override fun onCreate(): Boolean = true

    override fun queryRoots(projection: Array<out String>?): Cursor {
        val columns = (projection ?: DEFAULT_ROOT_PROJECTION).toList()
        val cursor = MatrixCursor(columns.toTypedArray())
        val context = getContext() ?: return cursor
        for (root in getRoots(context)) {
            cursor.addRow(
                columns.map { column ->
                    when (column) {
                        Root.COLUMN_ROOT_ID -> root.rootId
                        Root.COLUMN_DOCUMENT_ID -> root.rootId
                        Root.COLUMN_TITLE -> root.title
                        Root.COLUMN_ICON -> R.mipmap.launcher_icon
                        Root.COLUMN_FLAGS -> Root.FLAG_LOCAL_ONLY
                        Root.COLUMN_AVAILABLE_BYTES -> root.directory.usableSpace
                        else -> null
                    }
                }
            )
        }
        return cursor
    }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
        val columns = (projection ?: DEFAULT_DOCUMENT_PROJECTION).toList()
        val cursor = MatrixCursor(columns.toTypedArray())
        val (root, file) = resolveDocument(documentId) ?: throw FileNotFoundException(documentId)
        val row = documentRow(columns, root, file) ?: throw FileNotFoundException(documentId)
        cursor.addRow(row)
        return cursor
    }

    override fun queryChildDocuments(
        parentDocumentId: String,
        projection: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val columns = (projection ?: DEFAULT_DOCUMENT_PROJECTION).toList()
        val cursor = MatrixCursor(columns.toTypedArray())
        val (root, parent) = resolveDocument(parentDocumentId)
            ?: throw FileNotFoundException(parentDocumentId)
        if (!parent.isDirectory) {
            throw FileNotFoundException(parentDocumentId)
        }
        val children = parent.listFiles()?.mapNotNull { child ->
            val canonicalChild = try {
                child.canonicalFile
            } catch (_: Exception) {
                return@mapNotNull null
            }
            // Do not follow symlinks or otherwise escape the parent directory.
            if (canonicalChild.parentFile != parent) {
                return@mapNotNull null
            }
            canonicalChild
        }?.sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
            ?: emptyList()
        for (child in children) {
            val row = documentRow(columns, root, child) ?: continue
            cursor.addRow(row)
        }
        return cursor
    }

    override fun openDocument(
        documentId: String,
        mode: String,
        cancellationSignal: CancellationSignal?
    ): ParcelFileDescriptor {
        val modeBits = ParcelFileDescriptor.parseMode(mode)
        val writeMask = ParcelFileDescriptor.MODE_WRITE_ONLY or
            ParcelFileDescriptor.MODE_READ_WRITE or
            ParcelFileDescriptor.MODE_CREATE or
            ParcelFileDescriptor.MODE_TRUNCATE or
            ParcelFileDescriptor.MODE_APPEND
        if (modeBits and writeMask != 0) {
            throw SecurityException("LocalDocumentsProvider is read-only")
        }
        val (_, file) = resolveDocument(documentId) ?: throw FileNotFoundException(documentId)
        android.util.Log.e("FileProviderDebug", "LocalDocs openDocument id=$documentId mode=$mode file=${file.absolutePath}")
        if (file.isDirectory) {
            throw FileNotFoundException(documentId)
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    private fun getRoots(context: android.content.Context): List<StorageRoot> {
        val storageManager = context.getSystemService(StorageManager::class.java) ?: return emptyList()
        val roots = mutableListOf<StorageRoot>()
        for (volume in storageManager.storageVolumesCompat) {
            val directory = volume.directoryCompat ?: continue
            val canonicalDirectory = try {
                directory.canonicalFile
            } catch (_: Exception) {
                continue
            }
            if (!canonicalDirectory.isDirectory || !canonicalDirectory.canRead()) {
                continue
            }
            val rootId = if (volume.isPrimaryCompat) {
                PRIMARY_ROOT_ID
            } else {
                val volumeId = volume.uuidCompat ?: canonicalDirectory.absolutePath.hashCode().toString(16)
                "volume-$volumeId"
            }
            val title = if (volume.isPrimaryCompat) {
                context.getString(R.string.storage_primary_name)
            } else {
                volume.getDescriptionCompat(context).ifBlank { canonicalDirectory.name }
            }
            roots += StorageRoot(rootId, canonicalDirectory, title)
        }
        return roots.sortedBy { if (it.rootId == PRIMARY_ROOT_ID) 0 else 1 }
    }

    private fun resolveRoot(documentId: String): StorageRoot? {
        val context = getContext() ?: return null
        val rootId = documentId.substringBefore(':', missingDelimiterValue = documentId)
        return getRoots(context).firstOrNull { it.rootId == rootId }
    }

    private fun resolveDocument(documentId: String): Pair<StorageRoot, File>? {
        val root = resolveRoot(documentId) ?: return null
        val relativePath = documentId.substringAfter(':', missingDelimiterValue = "")
        val file = if (relativePath.isEmpty()) {
            root.directory
        } else {
            if (relativePath.startsWith('/') || '\u0000' in relativePath) {
                return null
            }
            val segments = relativePath.split('/')
            if (segments.any { it.isEmpty() || it == "." || it == ".." }) {
                return null
            }
            val candidate = File(root.directory, relativePath)
            try {
                candidate.canonicalFile
            } catch (_: Exception) {
                return null
            }
        }
        val canonicalFile = try {
            file.canonicalFile
        } catch (_: Exception) {
            return null
        }
        if (!canonicalFile.isWithin(root.directory)) {
            return null
        }
        return root to canonicalFile
    }

    private fun buildDocumentId(root: StorageRoot, file: File): String? {
        val canonicalFile = try {
            file.canonicalFile
        } catch (_: Exception) {
            return null
        }
        if (!canonicalFile.isWithin(root.directory)) {
            return null
        }
        val relativePath = canonicalFile.relativeTo(root.directory).path
            .replace(File.separatorChar, '/')
        return if (relativePath.isEmpty()) root.rootId else "${root.rootId}:$relativePath"
    }

    private fun documentRow(
        columns: List<String>,
        root: StorageRoot,
        file: File,
    ): List<Any?>? {
        val documentId = buildDocumentId(root, file) ?: return null
        return columns.map { column ->
            when (column) {
                Document.COLUMN_DOCUMENT_ID -> documentId
                Document.COLUMN_DISPLAY_NAME -> file.name
                Document.COLUMN_MIME_TYPE ->
                    if (file.isDirectory) {
                        Document.MIME_TYPE_DIR
                    } else {
                        MimeType.guessFromPath(file.path).value
                    }
                Document.COLUMN_SIZE -> if (file.isDirectory) 0L else file.length()
                Document.COLUMN_LAST_MODIFIED -> file.lastModified()
                Document.COLUMN_FLAGS -> 0
                else -> null
            }
        }
    }

    private fun File.isWithin(root: File): Boolean {
        val rootPath = root.path
        val path = this.path
        return path == rootPath || path.startsWith(rootPath + File.separator)
    }

    companion object {
        private const val PRIMARY_ROOT_ID = "primary"

        private val DEFAULT_ROOT_PROJECTION = arrayOf(
            Root.COLUMN_ROOT_ID,
            Root.COLUMN_DOCUMENT_ID,
            Root.COLUMN_TITLE,
            Root.COLUMN_ICON,
            Root.COLUMN_FLAGS,
            Root.COLUMN_AVAILABLE_BYTES,
        )

        private val DEFAULT_DOCUMENT_PROJECTION = arrayOf(
            Document.COLUMN_DOCUMENT_ID,
            Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE,
            Document.COLUMN_LAST_MODIFIED,
            Document.COLUMN_FLAGS,
        )
    }
}
