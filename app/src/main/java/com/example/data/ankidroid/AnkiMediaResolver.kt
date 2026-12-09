package com.example.data.ankidroid

import android.content.ContentUris
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap

sealed interface ResolvedAnkiMedia {
    val mimeType: String

    data class LocalFile(
        val file: File,
        override val mimeType: String
    ) : ResolvedAnkiMedia

    data class ContentUri(
        val uri: Uri,
        override val mimeType: String
    ) : ResolvedAnkiMedia
}

data class MediaLookupDiagnostics(
    val resolved: ResolvedAnkiMedia?,
    val existsButUnreadable: Boolean,
    val checkedPaths: List<String>
)

class AnkiMediaResolver(context: Context) {
    private val appContext = context.applicationContext
    private val safUriCache = ConcurrentHashMap<String, Uri>()

    fun clearCache() {
        safUriCache.clear()
    }

    fun resolveWithDiagnostics(
        rawReference: String,
        mediaTreeUri: Uri?
    ): MediaLookupDiagnostics {
        val relativePath = normalizeToRelativeMediaPath(rawReference)
        val mimeType = guessMimeType(relativePath)
        val checkedPaths = mutableListOf<String>()
        var existsButUnreadable = false

        // 1. Persisted SAF Document Tree (works across Android 11-16 and .nomedia folders)
        if (mediaTreeUri != null) {
            resolveFromSafTree(mediaTreeUri, relativePath)?.let { docUri ->
                return MediaLookupDiagnostics(
                    resolved = ResolvedAnkiMedia.ContentUri(docUri, mimeType),
                    existsButUnreadable = false,
                    checkedPaths = checkedPaths
                )
            }
        }

        // 2. Direct file paths (if caller passed an absolute file:// URI or path)
        val directCandidate = extractDirectFileCandidate(rawReference)
        if (directCandidate != null) {
            checkedPaths.add(directCandidate.absolutePath)
            if (directCandidate.exists()) {
                if (directCandidate.isFile && directCandidate.canRead() && directCandidate.length() > 0L) {
                    return MediaLookupDiagnostics(
                        resolved = ResolvedAnkiMedia.LocalFile(directCandidate, mimeType),
                        existsButUnreadable = false,
                        checkedPaths = checkedPaths
                    )
                } else {
                    existsButUnreadable = true
                }
            }
        }

        // 3. Probe all standard AnkiDroid collection.media directories
        for (dir in candidateMediaDirectories()) {
            val candidate = File(dir, relativePath)
            checkedPaths.add(candidate.absolutePath)
            if (candidate.exists()) {
                if (candidate.isFile && candidate.canRead() && candidate.length() > 0L) {
                    return MediaLookupDiagnostics(
                        resolved = ResolvedAnkiMedia.LocalFile(candidate, mimeType),
                        existsButUnreadable = false,
                        checkedPaths = checkedPaths
                    )
                } else {
                    existsButUnreadable = true
                }
            }
        }

        // 4. Fallback to basename match if relativePath had nested folders
        val baseName = relativePath.substringAfterLast('/')
        if (baseName != relativePath && baseName.isNotBlank()) {
            for (dir in candidateMediaDirectories()) {
                val candidate = File(dir, baseName)
                if (candidate.exists() && candidate.isFile && candidate.canRead() && candidate.length() > 0L) {
                    return MediaLookupDiagnostics(
                        resolved = ResolvedAnkiMedia.LocalFile(candidate, mimeType),
                        existsButUnreadable = false,
                        checkedPaths = checkedPaths
                    )
                }
            }
        }

        // 5. MediaStore query fallback (works when files are indexed by Android MediaStore)
        resolveFromMediaStore(baseName.ifBlank { relativePath })?.let { storeUri ->
            return MediaLookupDiagnostics(
                resolved = ResolvedAnkiMedia.ContentUri(storeUri, mimeType),
                existsButUnreadable = false,
                checkedPaths = checkedPaths
            )
        }

        return MediaLookupDiagnostics(
            resolved = null,
            existsButUnreadable = existsButUnreadable,
            checkedPaths = checkedPaths
        )
    }

    fun openInputStream(resolved: ResolvedAnkiMedia): InputStream? {
        return runCatching {
            when (resolved) {
                is ResolvedAnkiMedia.LocalFile -> FileInputStream(resolved.file)
                is ResolvedAnkiMedia.ContentUri -> appContext.contentResolver.openInputStream(resolved.uri)
            }
        }.getOrNull()
    }

    private fun extractDirectFileCandidate(rawReference: String): File? {
        val trimmed = rawReference.trim()
        val path = when {
            trimmed.startsWith("file://", ignoreCase = true) -> {
                decodePathSafely(Uri.parse(trimmed).path ?: trimmed.removePrefix("file://"))
            }
            trimmed.startsWith("/") -> decodePathSafely(trimmed)
            else -> return null
        }
        return File(path)
    }

    internal fun normalizeToRelativeMediaPath(rawReference: String): String {
        val trimmed = rawReference.trim()
        val stripped = when {
            trimmed.startsWith("file://", ignoreCase = true) -> {
                Uri.parse(trimmed).path ?: trimmed.removePrefix("file://")
            }
            trimmed.startsWith(AnkiFieldMediaParser.ANKI_MEDIA_VIRTUAL_HOST_BASE, ignoreCase = true) -> {
                trimmed.removePrefix(AnkiFieldMediaParser.ANKI_MEDIA_VIRTUAL_HOST_BASE)
            }
            else -> trimmed
        }
        val decoded = decodePathSafely(stripped)
        val marker = "collection.media/"
        val markerIdx = decoded.indexOf(marker, ignoreCase = true)
        val relative = if (markerIdx >= 0) {
            decoded.substring(markerIdx + marker.length)
        } else {
            decoded
        }
        return relative.trimStart('/').substringBefore('?').substringBefore('#')
    }

    private fun decodePathSafely(value: String): String {
        return runCatching {
            URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
        }.getOrDefault(value)
    }

    private fun candidateMediaDirectories(): List<File> {
        val dirs = linkedSetOf<File>()
        @Suppress("DEPRECATION")
        val extRoot = runCatching { Environment.getExternalStorageDirectory() }.getOrNull()
        val roots = listOfNotNull(
            File("/storage/emulated/0"),
            extRoot
        ).distinctBy { it.absolutePath }

        for (root in roots) {
            dirs.add(File(root, "AnkiDroid/collection.media"))
            dirs.add(File(root, "AnkiDroid"))
            dirs.add(File(root, "Documents/AnkiDroid/collection.media"))
            dirs.add(File(root, "Download/AnkiDroid/collection.media"))
            dirs.add(File(root, "Android/data/com.ichi2.anki/files/AnkiDroid/collection.media"))
            dirs.add(File(root, "Android/data/com.ichi2.anki.debug/files/AnkiDroid/collection.media"))
            dirs.add(File(root, "Android/data/com.ichi2.anki.A/files/AnkiDroid/collection.media"))
            dirs.add(File(root, "Android/data/com.ichi2.anki.B/files/AnkiDroid/collection.media"))
        }

        return dirs.filter { it.exists() && it.isDirectory }
    }

    private fun resolveFromSafTree(treeUri: Uri, relativePath: String): Uri? {
        val cacheKey = "${treeUri}::$relativePath"
        safUriCache[cacheKey]?.let { cached ->
            if (isUriReadable(cached)) return cached
            safUriCache.remove(cacheKey)
        }

        val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
            ?: return null

        // Direct path inside picked tree
        findSafDescendant(treeUri, rootDocId, relativePath)?.let { uri ->
            safUriCache[cacheKey] = uri
            return uri
        }

        // If the user picked the parent "AnkiDroid" folder instead of "collection.media", check inside collection.media/
        val subCollectionDocId = findChildDirectoryDocId(treeUri, rootDocId, "collection.media")
        if (subCollectionDocId != null) {
            findSafDescendant(treeUri, subCollectionDocId, relativePath)?.let { uri ->
                safUriCache[cacheKey] = uri
                return uri
            }
        }

        // Fallback to basename match inside root or collection.media
        val baseName = relativePath.substringAfterLast('/')
        if (baseName != relativePath && baseName.isNotBlank()) {
            findSafDescendant(treeUri, rootDocId, baseName)?.let { uri ->
                safUriCache[cacheKey] = uri
                return uri
            }
            if (subCollectionDocId != null) {
                findSafDescendant(treeUri, subCollectionDocId, baseName)?.let { uri ->
                    safUriCache[cacheKey] = uri
                    return uri
                }
            }
        }

        return null
    }

    private fun findSafDescendant(treeUri: Uri, startDocId: String, relativePath: String): Uri? {
        val segments = relativePath.split('/').filter { it.isNotBlank() }
        if (segments.isEmpty()) return null

        var currentDocId = startDocId
        for (i in 0 until segments.lastIndex) {
            currentDocId = findChildDirectoryDocId(treeUri, currentDocId, segments[i]) ?: return null
        }
        val targetName = segments.last()
        return findChildFileUri(treeUri, currentDocId, targetName)
    }

    private fun findChildDirectoryDocId(treeUri: Uri, parentDocId: String, dirName: String): String? {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        return queryChildren(childrenUri, projection) { cursor ->
            val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            while (cursor.moveToNext()) {
                val name = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx) else null
                if (name.equals(dirName, ignoreCase = true) &&
                    mime == DocumentsContract.Document.MIME_TYPE_DIR &&
                    idIdx >= 0
                ) {
                    return@queryChildren cursor.getString(idIdx)
                }
            }
            null
        }
    }

    private fun findChildFileUri(treeUri: Uri, parentDocId: String, fileName: String): Uri? {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        val docId = queryChildren(childrenUri, projection) { cursor ->
            val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            while (cursor.moveToNext()) {
                val name = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx) else null
                if (mime != DocumentsContract.Document.MIME_TYPE_DIR &&
                    name.equals(fileName, ignoreCase = true) &&
                    idIdx >= 0
                ) {
                    return@queryChildren cursor.getString(idIdx)
                }
            }
            null
        } ?: return null

        return DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
    }

    private inline fun <T> queryChildren(
        uri: Uri,
        projection: Array<String>,
        crossinline block: (Cursor) -> T?
    ): T? {
        return runCatching {
            appContext.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                block(cursor)
            }
        }.getOrNull()
    }

    private fun resolveFromMediaStore(fileName: String): Uri? {
        if (fileName.isBlank()) return null
        val collectionUris = buildList {
            add(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI)
            add(MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
            add(MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
            add(MediaStore.Files.getContentUri("external"))
        }

        val projection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.RELATIVE_PATH)
        } else {
            arrayOf(MediaStore.MediaColumns._ID)
        }

        for (collection in collectionUris) {
            val found = runCatching {
                appContext.contentResolver.query(
                    collection,
                    projection,
                    "${MediaStore.MediaColumns.DISPLAY_NAME} = ?",
                    arrayOf(fileName),
                    null
                )?.use { cursor ->
                    val idIdx = cursor.getColumnIndex(MediaStore.MediaColumns._ID)
                    val relIdx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                    } else {
                        -1
                    }
                    var fallbackId: Long? = null
                    while (cursor.moveToNext()) {
                        if (idIdx < 0) continue
                        val id = cursor.getLong(idIdx)
                        if (fallbackId == null) fallbackId = id
                        if (relIdx >= 0) {
                            val rel = cursor.getString(relIdx) ?: ""
                            if (rel.contains("AnkiDroid", ignoreCase = true)) {
                                return@use ContentUris.withAppendedId(collection, id)
                            }
                        }
                    }
                    fallbackId?.let { ContentUris.withAppendedId(collection, it) }
                }
            }.getOrNull()
            if (found != null) return found
        }
        return null
    }

    private fun isUriReadable(uri: Uri): Boolean {
        return runCatching {
            appContext.contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false
        }.getOrDefault(false)
    }

    companion object {
        fun guessMimeType(fileNameOrPath: String): String {
            val ext = fileNameOrPath.substringBefore('?').substringBefore('#')
                .substringAfterLast('.', "")
                .lowercase()
            return when (ext) {
                "mp3" -> "audio/mpeg"
                "ogg", "oga" -> "audio/ogg"
                "opus" -> "audio/opus"
                "m4a", "aac" -> "audio/mp4"
                "wav" -> "audio/wav"
                "flac" -> "audio/flac"
                "amr" -> "audio/amr"
                "weba" -> "audio/webm"
                "3gp" -> "audio/3gpp"
                "mp4", "m4v" -> "video/mp4"
                "webm" -> "video/webm"
                "mkv" -> "video/x-matroska"
                "mov" -> "video/quicktime"
                "jpg", "jpeg" -> "image/jpeg"
                "png" -> "image/png"
                "gif" -> "image/gif"
                "webp" -> "image/webp"
                "svg" -> "image/svg+xml"
                else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
            }
        }
    }
}
