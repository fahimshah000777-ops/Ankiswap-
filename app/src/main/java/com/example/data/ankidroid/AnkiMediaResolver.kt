package com.example.data.ankidroid

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.documentfile.provider.DocumentFile
import com.ichi2.anki.FlashCardsContract
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.net.URLDecoder
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap

sealed interface ResolvedAnkiMedia {
    val mimeType: String
    val sourceDescription: String

    data class LocalFile(
        val file: File,
        override val mimeType: String,
        override val sourceDescription: String = file.absolutePath
    ) : ResolvedAnkiMedia

    data class ContentUri(
        val uri: Uri,
        override val mimeType: String,
        override val sourceDescription: String = uri.toString()
    ) : ResolvedAnkiMedia
}

data class MediaLookupDiagnostics(
    val resolved: ResolvedAnkiMedia?,
    val existsButUnreadable: Boolean,
    val allFilesAccessGranted: Boolean,
    val checkedPaths: List<String>,
    val safStatus: String
) {
    fun formatDebugSummary(): String = buildString {
        append("All Files Access: ")
        append(if (allFilesAccessGranted) "Granted" else "Denied")
        append('\n')
        append("SAF: ")
        append(safStatus)
        if (checkedPaths.isNotEmpty()) {
            append('\n')
            append("Checked:")
            checkedPaths.forEach { entry ->
                append("\n• ")
                append(entry)
            }
        }
    }
}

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
        val baseName = relativePath.substringAfterLast('/')
        val mimeType = guessMimeType(relativePath)
        val allFilesGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            true
        }
        val checkedEntries = mutableListOf<String>()
        val seenFilePaths = hashSetOf<String>()
        var existsButUnreadable = false

        fun tryLocalCandidate(candidate: File): MediaLookupDiagnostics? {
            if (!seenFilePaths.add(candidate.absolutePath)) return null
            val exists = candidate.exists()
            val canRead = exists && candidate.isFile && candidate.canRead()
            val length = if (canRead) candidate.length() else -1L
            return if (exists && canRead && length > 0L) {
                checkedEntries.add("${candidate.absolutePath} (found, ${length}B)")
                MediaLookupDiagnostics(
                    resolved = ResolvedAnkiMedia.LocalFile(
                        file = candidate,
                        mimeType = mimeType,
                        sourceDescription = candidate.absolutePath
                    ),
                    existsButUnreadable = false,
                    allFilesAccessGranted = allFilesGranted,
                    checkedPaths = checkedEntries,
                    safStatus = if (mediaTreeUri == null) "Not checked (found locally)" else "Skipped (found locally): $mediaTreeUri"
                )
            } else {
                val status = when {
                    exists && !canRead -> {
                        existsButUnreadable = true
                        "exists, unreadable"
                    }
                    exists && length == 0L -> "exists, empty (0B)"
                    else -> "not found"
                }
                checkedEntries.add("${candidate.absolutePath} ($status)")
                null
            }
        }

        // Direct custom file path if caller passed something outside standard candidate directories
        val directCandidate = extractDirectFileCandidate(rawReference)
        val standardDirs = orderedCandidateDirectories()
        val standardPathsSet = standardDirs.map { File(it, relativePath).absolutePath }.toSet()
        if (directCandidate != null && directCandidate.absolutePath !in standardPathsSet) {
            tryLocalCandidate(directCandidate)?.let { return it }
        }

        // a) /storage/emulated/0/AnkiDroid/collection.media/$filename
        // b) /storage/emulated/0/Android/data/com.ichi2.anki/files/AnkiDroid/collection.media/$filename
        // c) /storage/emulated/0/Android/data/com.ichi2.anki.debug/files/AnkiDroid/collection.media/$filename
        for (dir in primaryCandidateDirectories()) {
            tryLocalCandidate(File(dir, relativePath))?.let { return it }
            if (baseName != relativePath && baseName.isNotBlank()) {
                tryLocalCandidate(File(dir, baseName))?.let { return it }
            }
        }

        // d) SAF DocumentFile (both selected root and child "collection.media" subfolder)
        var safStatus = "Not linked"
        if (mediaTreeUri != null) {
            val safResult = resolveFromSafTree(mediaTreeUri, relativePath, baseName)
            safStatus = safResult.statusDescription
            safResult.uri?.let { docUri ->
                return MediaLookupDiagnostics(
                    resolved = ResolvedAnkiMedia.ContentUri(
                        uri = docUri,
                        mimeType = mimeType,
                        sourceDescription = "SAF ($docUri)"
                    ),
                    existsButUnreadable = false,
                    allFilesAccessGranted = allFilesGranted,
                    checkedPaths = checkedEntries,
                    safStatus = safStatus
                )
            }
        }

        // Fallback directories (other AnkiDroid variants .A/.B, Documents, Download)
        for (dir in secondaryCandidateDirectories()) {
            tryLocalCandidate(File(dir, relativePath))?.let { return it }
            if (baseName != relativePath && baseName.isNotBlank()) {
                tryLocalCandidate(File(dir, baseName))?.let { return it }
            }
        }

        // Fallback: AnkiDroid official ContentProvider AnkiMedia URI
        resolveFromAnkiContentProvider(relativePath, baseName)?.let { providerUri ->
            checkedEntries.add("ContentProvider ${FlashCardsContract.AnkiMedia.CONTENT_URI} (found)")
            return MediaLookupDiagnostics(
                resolved = ResolvedAnkiMedia.ContentUri(
                    uri = providerUri,
                    mimeType = mimeType,
                    sourceDescription = "AnkiMedia ContentProvider ($providerUri)"
                ),
                existsButUnreadable = false,
                allFilesAccessGranted = allFilesGranted,
                checkedPaths = checkedEntries,
                safStatus = safStatus
            )
        }
        checkedEntries.add("${FlashCardsContract.AnkiMedia.CONTENT_URI} (not exposed/not found)")

        // Fallback: MediaStore query
        resolveFromMediaStore(baseName.ifBlank { relativePath })?.let { storeUri ->
            checkedEntries.add("MediaStore (found: $storeUri)")
            return MediaLookupDiagnostics(
                resolved = ResolvedAnkiMedia.ContentUri(
                    uri = storeUri,
                    mimeType = mimeType,
                    sourceDescription = "MediaStore ($storeUri)"
                ),
                existsButUnreadable = false,
                allFilesAccessGranted = allFilesGranted,
                checkedPaths = checkedEntries,
                safStatus = safStatus
            )
        }

        return MediaLookupDiagnostics(
            resolved = null,
            existsButUnreadable = existsButUnreadable,
            allFilesAccessGranted = allFilesGranted,
            checkedPaths = checkedEntries,
            safStatus = safStatus
        )
    }

    fun openParcelFileDescriptor(resolved: ResolvedAnkiMedia): ParcelFileDescriptor? {
        return runCatching {
            when (resolved) {
                is ResolvedAnkiMedia.LocalFile ->
                    ParcelFileDescriptor.open(resolved.file, ParcelFileDescriptor.MODE_READ_ONLY)
                is ResolvedAnkiMedia.ContentUri ->
                    appContext.contentResolver.openFileDescriptor(resolved.uri, "r")
            }
        }.getOrNull()
    }

    fun openInputStream(resolved: ResolvedAnkiMedia): InputStream? {
        return runCatching {
            when (resolved) {
                is ResolvedAnkiMedia.LocalFile -> FileInputStream(resolved.file)
                is ResolvedAnkiMedia.ContentUri -> appContext.contentResolver.openInputStream(resolved.uri)
            }
        }.getOrNull()
    }

    internal fun primaryCandidateDirectories(): List<File> {
        val dirs = linkedSetOf<File>()
        @Suppress("DEPRECATION")
        val extRoot = runCatching { Environment.getExternalStorageDirectory() }.getOrNull()
        val roots = listOfNotNull(
            File("/storage/emulated/0"),
            extRoot
        ).distinctBy { it.absolutePath }

        // a) /storage/emulated/0/AnkiDroid/collection.media/
        for (root in roots) {
            dirs.add(File(root, "AnkiDroid/collection.media"))
        }
        // b) /storage/emulated/0/Android/data/com.ichi2.anki/files/AnkiDroid/collection.media/
        for (root in roots) {
            dirs.add(File(root, "Android/data/com.ichi2.anki/files/AnkiDroid/collection.media"))
        }
        // c) /storage/emulated/0/Android/data/com.ichi2.anki.debug/files/AnkiDroid/collection.media/
        for (root in roots) {
            dirs.add(File(root, "Android/data/com.ichi2.anki.debug/files/AnkiDroid/collection.media"))
        }
        return dirs.toList()
    }

    internal fun secondaryCandidateDirectories(): List<File> {
        val dirs = linkedSetOf<File>()
        @Suppress("DEPRECATION")
        val extRoot = runCatching { Environment.getExternalStorageDirectory() }.getOrNull()
        val roots = listOfNotNull(
            File("/storage/emulated/0"),
            extRoot
        ).distinctBy { it.absolutePath }

        for (root in roots) {
            dirs.add(File(root, "Android/data/com.ichi2.anki.A/files/AnkiDroid/collection.media"))
            dirs.add(File(root, "Android/data/com.ichi2.anki.B/files/AnkiDroid/collection.media"))
            dirs.add(File(root, "AnkiDroid"))
            dirs.add(File(root, "Documents/AnkiDroid/collection.media"))
            dirs.add(File(root, "Download/AnkiDroid/collection.media"))
        }
        return dirs.toList()
    }

    internal fun orderedCandidateDirectories(): List<File> {
        return primaryCandidateDirectories() + secondaryCandidateDirectories()
    }

    private data class SafLookupResult(
        val uri: Uri?,
        val statusDescription: String
    )

    private fun resolveFromSafTree(
        treeUri: Uri,
        relativePath: String,
        baseName: String
    ): SafLookupResult {
        val cacheKey = "${treeUri}::$relativePath"
        safUriCache[cacheKey]?.let { cached ->
            if (isUriReadable(cached)) {
                return SafLookupResult(
                    uri = cached,
                    statusDescription = "Matched cached SAF document ($cached)"
                )
            }
            safUriCache.remove(cacheKey)
        }

        val pickedDir = runCatching { DocumentFile.fromTreeUri(appContext, treeUri) }.getOrNull()
            ?: return SafLookupResult(
                uri = null,
                statusDescription = "Invalid SAF tree URI: $treeUri"
            )

        val rootName = pickedDir.name ?: treeUri.lastPathSegment ?: "root"
        val canReadRoot = runCatching { pickedDir.canRead() }.getOrDefault(false)
        if (!pickedDir.exists() || !canReadRoot) {
            return SafLookupResult(
                uri = null,
                statusDescription = "Linked '$rootName' ($treeUri) is unreadable (exists=${pickedDir.exists()}, canRead=$canReadRoot). Re-link folder."
            )
        }

        // 1. Check selected root DocumentFile directly
        findInDocumentTree(pickedDir, relativePath, baseName)?.let { match ->
            safUriCache[cacheKey] = match.uri
            return SafLookupResult(
                uri = match.uri,
                statusDescription = "Found in SAF root '$rootName': ${match.uri}"
            )
        }

        // 2. Check child folder named "collection.media": pickedDir.findFile("collection.media")
        val collectionMediaDir = findDirectoryIgnoreCase(pickedDir, "collection.media")
        if (collectionMediaDir != null) {
            findInDocumentTree(collectionMediaDir, relativePath, baseName)?.let { match ->
                safUriCache[cacheKey] = match.uri
                return SafLookupResult(
                    uri = match.uri,
                    statusDescription = "Found in SAF '$rootName/collection.media': ${match.uri}"
                )
            }
        }

        // 3. Also check AnkiDroid/collection.media in case user picked top-level storage root
        val nestedCollectionMediaDir = findDirectoryIgnoreCase(pickedDir, "AnkiDroid")
            ?.let { findDirectoryIgnoreCase(it, "collection.media") }
        if (nestedCollectionMediaDir != null) {
            findInDocumentTree(nestedCollectionMediaDir, relativePath, baseName)?.let { match ->
                safUriCache[cacheKey] = match.uri
                return SafLookupResult(
                    uri = match.uri,
                    statusDescription = "Found in SAF '$rootName/AnkiDroid/collection.media': ${match.uri}"
                )
            }
        }

        val rootChildCount = runCatching { pickedDir.listFiles().size }.getOrDefault(-1)
        val mediaChildInfo = if (collectionMediaDir != null) {
            val mediaCount = runCatching { collectionMediaDir.listFiles().size }.getOrDefault(-1)
            "collection.media subfolder found ($mediaCount items)"
        } else {
            "no collection.media subfolder"
        }

        return SafLookupResult(
            uri = null,
            statusDescription = "Checked SAF '$rootName' ($rootChildCount items, $mediaChildInfo, URI=$treeUri) — '$baseName' not found"
        )
    }

    private fun findInDocumentTree(
        dir: DocumentFile,
        relativePath: String,
        baseName: String
    ): DocumentFile? {
        val segments = relativePath.split('/').filter { it.isNotBlank() }
        if (segments.isEmpty()) return null

        // First try fast DocumentFile.findFile path walk
        var current: DocumentFile? = dir
        for (i in 0 until segments.lastIndex) {
            current = current?.let { findDirectoryIgnoreCase(it, segments[i]) } ?: break
        }
        if (current != null && segments.size > 1) {
            findFileFlexible(current, segments.last())?.let { return it }
        }

        // Try direct baseName / single-segment lookup on dir
        val targetName = baseName.ifBlank { segments.last() }
        return findFileFlexible(dir, targetName)
    }

    private fun findDirectoryIgnoreCase(parent: DocumentFile, dirName: String): DocumentFile? {
        val direct = runCatching { parent.findFile(dirName) }.getOrNull()
        if (direct != null && direct.isDirectory) return direct

        val normalizedTarget = normalizeNameForMatch(dirName)
        return runCatching { parent.listFiles() }.getOrNull()?.firstOrNull { child ->
            child.isDirectory && normalizeNameForMatch(child.name.orEmpty()).equals(normalizedTarget, ignoreCase = true)
        }
    }

    private fun findFileFlexible(parent: DocumentFile, fileName: String): DocumentFile? {
        // Fast path via DocumentFile.findFile(filename)
        val exact = runCatching { parent.findFile(fileName) }.getOrNull()
        if (exact != null && exact.isFile && isUriReadable(exact.uri)) {
            return exact
        }

        // Fallback scan for case differences or NFC/NFD Unicode normalization differences
        val normalizedTarget = normalizeNameForMatch(fileName)
        val children = runCatching { parent.listFiles() }.getOrNull() ?: return null
        val matched = children.firstOrNull { child ->
            !child.isDirectory &&
                normalizeNameForMatch(child.name.orEmpty()).equals(normalizedTarget, ignoreCase = true)
        }
        return matched?.takeIf { isUriReadable(it.uri) }
    }

    private fun normalizeNameForMatch(name: String): String {
        return Normalizer.normalize(name.trim(), Normalizer.Form.NFC)
    }

    private fun resolveFromAnkiContentProvider(relativePath: String, baseName: String): Uri? {
        val candidates = buildList {
            val baseMediaUri = FlashCardsContract.AnkiMedia.CONTENT_URI
            val encodedRel = Uri.encode(relativePath, "/")
            add(Uri.withAppendedPath(baseMediaUri, encodedRel))
            add(baseMediaUri.buildUpon().appendPath(relativePath).build())
            if (baseName != relativePath && baseName.isNotBlank()) {
                add(baseMediaUri.buildUpon().appendPath(baseName).build())
            }
        }.distinct()

        for (candidateUri in candidates) {
            if (isUriReadable(candidateUri)) {
                return candidateUri
            }
        }

        return runCatching {
            appContext.contentResolver.query(
                FlashCardsContract.AnkiMedia.CONTENT_URI,
                null,
                "${FlashCardsContract.AnkiMedia.PREFERRED_NAME} = ?",
                arrayOf(baseName.ifBlank { relativePath }),
                null
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val fileUriIdx = cursor.getColumnIndex(FlashCardsContract.AnkiMedia.FILE_URI)
                val uriStr = if (fileUriIdx >= 0) cursor.getString(fileUriIdx) else null
                uriStr?.let { Uri.parse(it) }?.takeIf { isUriReadable(it) }
            }
        }.getOrNull()
    }

    private fun extractDirectFileCandidate(rawReference: String): File? {
        val trimmed = rawReference.trim()
        val path = when {
            trimmed.startsWith("file://", ignoreCase = true) -> {
                decodePathSafely(Uri.parse(trimmed).encodedPath ?: trimmed.removePrefix("file://"))
            }
            trimmed.startsWith("/") -> decodePathSafely(trimmed)
            else -> return null
        }
        return File(path)
    }

    internal fun normalizeToRelativeMediaPath(rawReference: String): String {
        val trimmed = rawReference.trim()
        val strippedWithoutQueryOrFragment = when {
            trimmed.startsWith("file://", ignoreCase = true) -> {
                Uri.parse(trimmed).encodedPath ?: trimmed.removePrefix("file://")
            }
            trimmed.startsWith(AnkiFieldMediaParser.ANKI_MEDIA_VIRTUAL_HOST_BASE, ignoreCase = true) -> {
                trimmed.removePrefix(AnkiFieldMediaParser.ANKI_MEDIA_VIRTUAL_HOST_BASE)
                    .substringBefore('?')
                    .substringBefore('#')
            }
            trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true) -> {
                trimmed.substringBefore('?').substringBefore('#')
            }
            else -> trimmed
        }
        val decoded = decodePathSafely(strippedWithoutQueryOrFragment)
        val marker = "collection.media/"
        val markerIdx = decoded.indexOf(marker, ignoreCase = true)
        val relative = if (markerIdx >= 0) {
            decoded.substring(markerIdx + marker.length)
        } else {
            decoded
        }
        return relative.trimStart('/')
    }

    private fun decodePathSafely(value: String): String {
        return runCatching {
            URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
        }.getOrDefault(value)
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
