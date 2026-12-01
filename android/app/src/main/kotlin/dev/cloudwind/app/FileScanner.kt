package dev.cloudwind.app

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.Settings as AndroidSettings
import dev.cloudwind.core.WorkerClient
import java.io.File
import java.nio.file.Files

object FileAccess {
    fun hasAllFilesAccess(): Boolean = Environment.isExternalStorageManager()

    /** Opens All Files Access settings safely across OEM Android ROMs without crashing on ActivityNotFoundException. */
    fun openSettings(context: Context) {
        val candidates = listOf(
            Intent(
                AndroidSettings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:${context.packageName}"),
            ),
            Intent(AndroidSettings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
            Intent(
                AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}"),
            ),
        )
        for (intent in candidates) {
            try {
                context.startActivity(intent)
                return
            } catch (_: Exception) {
                // Try next fallback screen.
            }
        }
    }
}

/**
 * Discovers and scans non-media folders (Documents, Downloads, Audio, Recordings, WhatsApp Documents,
 * custom SAF folders) for Cloudwind's Files Backup.
 */
object FileScanner {
    private const val MAX_WALK_DEPTH = 12
    private const val MAX_DISCOVER_COUNT = 25_000

    private val MEDIA_ONLY_TOP_DIRS = setOf(
        "android", "dcim", "pictures", "movies", "notifications", "lost.dir",
    )

    private val KNOWN_APP_FILE_DIRS = listOf(
        "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Documents",
        "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Audio",
        "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Voice Notes",
        "Android/media/org.telegram.messenger/Telegram/Telegram Documents",
        "Android/media/org.telegram.messenger/Telegram/Telegram Audio",
    )

    private val ALWAYS_SHOW_TOP_DIRS = setOf(
        "documents", "download", "music", "recordings", "audiobooks", "podcasts",
    )

    private fun isPrimaryVolumeTree(treeUriStr: String): Boolean = try {
        val docId = DocumentsContract.getTreeDocumentId(Uri.parse(treeUriStr))
        docId != null && docId.startsWith("primary:", ignoreCase = true)
    } catch (_: Exception) {
        false
    }

    private fun isSymlink(f: File): Boolean = try {
        Files.isSymbolicLink(f.toPath())
    } catch (_: Exception) {
        false
    }

    fun exists(resolver: ContentResolver, p: Photo): Boolean = when {
        p.filePath != null -> File(p.filePath).isFile
        p.docUri != null -> MediaScanner.exists(resolver, p)
        else -> false
    }

    /**
     * Automatically discovers non-media folders on the phone when All Files Access is granted,
     * plus any manually added SAF file folders.
     */
    fun discoverFileFolders(context: Context, settings: Settings): List<DeviceFolder> {
        val found = LinkedHashMap<String, DeviceFolder>()
        val safMap = settings.safFileFolders()

        if (FileAccess.hasAllFilesAccess()) {
            val root = Environment.getExternalStorageDirectory()
            if (root.isDirectory) {
                // 1. Top-level user directories (Documents, Download, Music, Recordings, custom folders).
                val children = root.listFiles().orEmpty()
                for (dir in children) {
                    if (!dir.isDirectory || dir.name.startsWith(".") || isSymlink(dir)) continue
                    val lower = dir.name.lowercase()
                    if (lower in MEDIA_ONLY_TOP_DIRS) continue
                    val normPath = FolderSelection.norm(dir.name)
                    val safTree = safMap[normPath]
                    // If user picked a non-primary (SD card) SAF tree with this name, let step 3 count the SAF tree.
                    if (safTree != null && !isPrimaryVolumeTree(safTree)) continue
                    val nonMediaOnly = safTree == null
                    val (cnt, bytes) = countDirectFiles(dir, nonMediaOnly = nonMediaOnly)
                    if (cnt > 0 || lower in ALWAYS_SHOW_TOP_DIRS || normPath in settings.selectedFileFolders) {
                        found[normPath] = DeviceFolder(
                            relPath = normPath,
                            displayName = FolderSelection.displayName(normPath),
                            itemCount = cnt,
                            totalBytes = bytes,
                            isSaf = false,
                        )
                    }
                }

                // 2. Well-known messenger document/audio folders under Android/media.
                for (rel in KNOWN_APP_FILE_DIRS) {
                    val dir = File(root, rel)
                    if (!dir.isDirectory || isSymlink(dir)) continue
                    val normPath = FolderSelection.norm(rel)
                    val nonMediaOnly = normPath !in safMap
                    val (cnt, bytes) = countDirectFiles(dir, nonMediaOnly = nonMediaOnly)
                    if (cnt > 0 || normPath in settings.selectedFileFolders) {
                        found[normPath] = DeviceFolder(
                            relPath = normPath,
                            displayName = FolderSelection.displayName(normPath),
                            itemCount = cnt,
                            totalBytes = bytes,
                            isSaf = false,
                        )
                    }
                }
            }
        }

        // 3. Manually picked SAF folders added inside the Files tab.
        val resolver = context.contentResolver
        for ((normPath, treeUriStr) in safMap) {
            if (normPath in found) continue
            val (cnt, bytes) = countSafFiles(resolver, treeUriStr)
            found[normPath] = DeviceFolder(
                relPath = normPath,
                displayName = FolderSelection.displayName(normPath),
                itemCount = cnt,
                totalBytes = bytes,
                isSaf = true,
            )
        }

        return found.values.sortedWith(
            compareByDescending<DeviceFolder> { it.relPath.equals("Documents", ignoreCase = true) }
                .thenByDescending { it.relPath.equals("Download", ignoreCase = true) }
                .thenByDescending { it.itemCount }
                .thenBy { it.displayName.lowercase() },
        )
    }

    /**
     * Scans all selected Files folders and queues existing + new/edited files as `kind = "files"`.
     */
    fun scan(context: Context, db: PhotoDb, settings: Settings): Int {
        val selected = settings.selectedFileFolders
        if (selected.isEmpty()) return 0

        val safMap = settings.safFileFolders()
        val hasAll = FileAccess.hasAllFilesAccess()
        val root = if (hasAll) Environment.getExternalStorageDirectory() else null
        val resolver = context.contentResolver
        var changed = 0

        for (normPath in selected) {
            val safTree = safMap[normPath]
            val canUseDirect = hasAll && (safTree == null || isPrimaryVolumeTree(safTree))
            val directDir = if (canUseDirect) root?.let { File(it, normPath) } else null
            if (directDir != null && directDir.isDirectory && !isSymlink(directDir)) {
                val customSaf = safTree != null
                changed += scanDirectFolder(db, normPath, directDir, nonMediaOnly = !customSaf)
            } else if (safTree != null) {
                changed += scanSafFolder(resolver, db, normPath, safTree)
            }
        }
        return changed
    }

    private fun countDirectFiles(dir: File, nonMediaOnly: Boolean): Pair<Int, Long> {
        var count = 0
        var bytes = 0L
        fun walk(cur: File, depth: Int) {
            if (depth > MAX_WALK_DEPTH || count >= MAX_DISCOVER_COUNT) return
            val entries = cur.listFiles() ?: return
            for (f in entries) {
                if (f.name.startsWith(".") || isSymlink(f)) continue
                if (f.isDirectory) {
                    walk(f, depth + 1)
                } else if (f.isFile) {
                    val ok = if (nonMediaOnly) FolderSelection.isNonMediaBackupFile(f.name) else FolderSelection.isAnyBackupFile(f.name)
                    if (!ok) continue
                    val len = f.length()
                    if (len <= 0L) continue
                    count++
                    bytes += len
                    if (count >= MAX_DISCOVER_COUNT) return
                }
            }
        }
        walk(dir, 0)
        return count to bytes
    }

    private fun scanDirectFolder(db: PhotoDb, normPath: String, dir: File, nonMediaOnly: Boolean): Int {
        var changed = 0
        val files = ArrayList<Pair<File, String>>()
        fun walk(cur: File, subPath: String, depth: Int) {
            if (depth > MAX_WALK_DEPTH) return
            val entries = cur.listFiles() ?: return
            for (f in entries) {
                if (f.name.startsWith(".") || isSymlink(f)) continue
                if (f.isDirectory) {
                    val nextSub = if (subPath.isEmpty()) f.name else "$subPath/${f.name}"
                    walk(f, nextSub, depth + 1)
                } else if (f.isFile) {
                    val ok = if (nonMediaOnly) FolderSelection.isNonMediaBackupFile(f.name) else FolderSelection.isAnyBackupFile(f.name)
                    if (ok && f.length() > 0L) files += (f to subPath)
                }
            }
        }
        walk(dir, "", 0)
        if (files.isEmpty()) return 0

        db.inTransaction {
            for ((f, subPath) in files) {
                val id = FolderSelection.fileBackupId(FolderSelection.fileBackupKey(normPath, subPath, f.name))
                val size = f.length()
                val modSecs = (f.lastModified() / 1000L).coerceAtLeast(0L)
                if (
                    db.upsertScanned(
                        mediaId = id,
                        isVideo = false,
                        name = f.name,
                        size = size,
                        dateModified = modSecs,
                        newObjectId = WorkerClient.newObjectId(),
                        relPath = normPath,
                        docUri = null,
                        kind = Photo.KIND_FILES,
                        filePath = f.absolutePath,
                        subPath = subPath.ifEmpty { null },
                    )
                ) {
                    changed++
                }
            }
        }
        return changed
    }

    private fun countSafFiles(resolver: ContentResolver, treeUriStr: String): Pair<Int, Long> {
        var count = 0
        var bytes = 0L
        try {
            val treeUri = Uri.parse(treeUriStr)
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            fun walk(parentDocId: String, depth: Int) {
                if (depth > MAX_WALK_DEPTH || count >= MAX_DISCOVER_COUNT) return
                val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
                resolver.query(
                    childrenUri,
                    arrayOf(
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE,
                        DocumentsContract.Document.COLUMN_SIZE,
                    ),
                    null,
                    null,
                    null,
                )?.use { c ->
                    while (c.moveToNext()) {
                        val docId = c.getString(0) ?: continue
                        val name = c.getString(1) ?: continue
                        val mime = c.getString(2)
                        val size = c.getLong(3)
                        if (name.startsWith(".")) continue
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            walk(docId, depth + 1)
                        } else if (FolderSelection.isAnyBackupFile(name) && size > 0L) {
                            count++
                            bytes += size
                        }
                    }
                }
            }
            walk(rootDocId, 0)
        } catch (_: Exception) {
            // Permission revoked or folder removed.
        }
        return count to bytes
    }

    private fun scanSafFolder(
        resolver: ContentResolver,
        db: PhotoDb,
        normPath: String,
        treeUriStr: String,
    ): Int {
        var changed = 0
        try {
            val treeUri = Uri.parse(treeUriStr)
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            data class FoundDoc(val uri: String, val name: String, val size: Long, val modSecs: Long, val subPath: String)
            val docs = ArrayList<FoundDoc>()

            fun walk(parentDocId: String, subPath: String, depth: Int) {
                if (depth > MAX_WALK_DEPTH) return
                val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
                resolver.query(
                    childrenUri,
                    arrayOf(
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE,
                        DocumentsContract.Document.COLUMN_SIZE,
                        DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                    ),
                    null,
                    null,
                    null,
                )?.use { c ->
                    while (c.moveToNext()) {
                        val docId = c.getString(0) ?: continue
                        val name = c.getString(1) ?: continue
                        val mime = c.getString(2)
                        val size = c.getLong(3)
                        val lastModMs = c.getLong(4)
                        if (name.startsWith(".")) continue
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            val nextSub = if (subPath.isEmpty()) name else "$subPath/$name"
                            walk(docId, nextSub, depth + 1)
                        } else if (FolderSelection.isAnyBackupFile(name) && size > 0L) {
                            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId).toString()
                            docs += FoundDoc(docUri, name, size, (lastModMs / 1000L).coerceAtLeast(0L), subPath)
                        }
                    }
                }
            }
            walk(rootDocId, "", 0)
            if (docs.isEmpty()) return 0

            db.inTransaction {
                for (d in docs) {
                    if (
                        db.upsertScanned(
                            mediaId = FolderSelection.fileBackupId(FolderSelection.fileBackupKey(normPath, d.subPath, d.name)),
                            isVideo = false,
                            name = d.name,
                            size = d.size,
                            dateModified = d.modSecs,
                            newObjectId = WorkerClient.newObjectId(),
                            relPath = normPath,
                            docUri = d.uri,
                            kind = Photo.KIND_FILES,
                            filePath = null,
                            subPath = d.subPath.ifEmpty { null },
                        )
                    ) {
                        changed++
                    }
                }
            }
        } catch (_: Exception) {
            // Ignore SAF revocation; next refresh updates cleanly.
        }
        return changed
    }
}
