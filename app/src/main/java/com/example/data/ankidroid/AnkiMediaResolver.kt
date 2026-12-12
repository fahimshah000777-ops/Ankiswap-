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

/**
 * Thread-safe bounded LRU cache backed by LinkedHashMap(accessOrder = true) so
 * repeated media lookups across swipe cards complete in O(1) without DocumentFile Binder IPC.
 */
internal class MediaLruCache<K, V>(private val maxEntries: Int) {
    private val map = object : LinkedHashMap<K, V>(maxEntries.coerceAtLeast(16), 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean {
            return size > maxEntries
        }
    }

    @Synchronized
    operator fun get(key: K): V? = map[key]

    @Synchronized
    fun put(key: K, value: V) {
        map[key] = value
    }

    @Synchronized
    fun remove(key: K) {
        map.remove(key)
    }

    @Synchronized
    fun clear() {
        map.clear()
    }

    @Synchronized
    fun size(): Int = map.size
}

class AnkiMediaResolver(context: Context) {
    private val appContext = context.applicationContext

    fun clearCache() {
        resolvedMediaCache.clear()
        safSubfolderCache.clear()
        safDirectoryIndexCache.clear()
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

        val cacheKey = buildCacheKey(rawReference, relativePath, mediaTreeUri)
        resolvedMediaCache[cacheKey]?.let { cached ->
            if (isResolvedStillValid(cached)) {
                return MediaLookupDiagnostics(
                    resolved = cached,
                    existsButUnreadable = false,
                    allFilesAccessGranted = allFilesGranted,
                    checkedPaths = listOf("${cached.sourceDescription} (memory cache hit)"),
                    safStatus = mediaTreeUri?.toString() ?: "Not needed (cached)"
                )
            } else {
                resolvedMediaCache.remove(cacheKey)
            }
        }

        val checkedEntries = mutableListOf<String>()
        val seenFilePaths = hashSetOf<String>()
        var existsButUnreadable = false

        fun cacheAndReturn(
            resolved: ResolvedAnkiMedia,
            safStatus: String
        ): MediaLookupDiagnostics {
            resolvedMediaCache.put(cacheKey, resolved)
            return MediaLookupDiagnostics(
                resolved = resolved,
                existsButUnreadable = false,
                allFilesAccessGranted = allFilesGranted,
                checkedPaths = checkedEntries,
                safStatus = safStatus
            )
        }

        fun tryLocalCandidate(candidate: File): MediaLookupDiagnostics? {
            if (!seenFilePaths.add(candidate.absolutePath)) return null
            val exists = candidate.exists()
            val canRead = exists && candidate.isFile && candidate.canRead()
            val length = if (canRead) candidate.length() else -1L
            return if (exists && canRead && length > 0L) {
                checkedEntries.add("${candidate.absolutePath} (found, ${length}B)")
                val resolved = ResolvedAnkiMedia.LocalFile(
                    file = candidate,
                    mimeType = mimeType,
                    sourceDescription = candidate.absolutePath
                )
                cacheAndReturn(
                    resolved = resolved,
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
                val resolved = ResolvedAnkiMedia.ContentUri(
                    uri = docUri,
                    mimeType = mimeType,
                    sourceDescription = "SAF ($docUri)"
                )
                return cacheAndReturn(resolved = resolved, safStatus = safStatus)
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
            val resolved = ResolvedAnkiMedia.ContentUri(
                uri = providerUri,
                mimeType = mimeType,
                sourceDescription = "AnkiMedia ContentProvider ($providerUri)"
            )
            return cacheAndReturn(resolved = resolved, safStatus = safStatus)
        }
        checkedEntries.add("${FlashCardsContract.AnkiMedia.CONTENT_URI} (not exposed/not found)")

        // Fallback: MediaStore query
        resolveFromMediaStore(baseName.ifBlank { relativePath })?.let { storeUri ->
            checkedEntries.add("MediaStore (found: $storeUri)")
            val resolved = ResolvedAnkiMedia.ContentUri(
                uri = storeUri,
                mimeType = mimeType,
                sourceDescription = "MediaStore ($storeUri)"
            )
            return cacheAndReturn(resolved = resolved, safStatus = safStatus)
        }

        return MediaLookupDiagnostics(
            resolved = null,
            existsButUnreadable = existsButUnreadable,
            allFilesAccessGranted = allFilesGranted,
            checkedPaths = checkedEntries,
            safStatus = safStatus
        )
    }

    private fun isResolvedStillValid(resolved: ResolvedAnkiMedia): Boolean {
        return when (resolved) {
            is ResolvedAnkiMedia.LocalFile ->
                resolved.file.exists() && resolved.file.isFile && resolved.file.canRead() && resolved.file.length() > 0L
            is ResolvedAnkiMedia.ContentUri -> isUriReadable(resolved.uri)
        }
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
        findInDocumentTree(pickedDir, relativePath, baseName)?.let { matchUri ->
            return SafLookupResult(
                uri = matchUri,
                statusDescription = "Found in SAF root '$rootName': $matchUri"
            )
        }

        // 2. Check child folder named "collection.media": pickedDir.findFile("collection.media")
        val collectionMediaDir = resolveCachedSubfolder(treeUri, pickedDir, "collection.media")
        if (collectionMediaDir != null) {
            findInDocumentTree(collectionMediaDir, relativePath, baseName)?.let { matchUri ->
                return SafLookupResult(
                    uri = matchUri,
                    statusDescription = "Found in SAF '$rootName/collection.media': $matchUri"
                )
            }
        }

        // 3. Check AnkiDroid/collection.media in case user picked top-level storage root
        val nestedAnkiDir = resolveCachedSubfolder(treeUri, pickedDir, "AnkiDroid")
        val nestedCollectionMediaDir = nestedAnkiDir?.let {
            resolveCachedSubfolder(it.uri, it, "collection.media")
        }
        if (nestedCollectionMediaDir != null) {
            findInDocumentTree(nestedCollectionMediaDir, relativePath, baseName)?.let { matchUri ->
                return SafLookupResult(
                    uri = matchUri,
                    statusDescription = "Found in SAF '$rootName/AnkiDroid/collection.media': $matchUri"
                )
            }
        }

        val rootChildCount = safDirectoryIndexCache[pickedDir.uri.toString()]?.size
            ?: runCatching { pickedDir.listFiles().size }.getOrDefault(-1)
        val mediaChildInfo = if (collectionMediaDir != null) {
            val mediaCount = safDirectoryIndexCache[collectionMediaDir.uri.toString()]?.size
                ?: runCatching { collectionMediaDir.listFiles().size }.getOrDefault(-1)
            "collection.media subfolder found ($mediaCount items)"
        } else {
            "no collection.media subfolder"
        }

        return SafLookupResult(
            uri = null,
            statusDescription = "Checked SAF '$rootName' ($rootChildCount items, $mediaChildInfo, URI=$treeUri) — '$baseName' not found"
        )
    }

    private fun resolveCachedSubfolder(
        parentCacheScopeUri: Uri,
        parent: DocumentFile,
        folderName: String
    ): DocumentFile? {
        val key = "${parentCacheScopeUri}::dir::$folderName"
        safSubfolderCache[key]?.let { cachedDirUri ->
            val doc = runCatching { DocumentFile.fromTreeUri(appContext, cachedDirUri) }.getOrNull()
                ?: runCatching { DocumentFile.fromSingleUri(appContext, cachedDirUri) }.getOrNull()
            if (doc != null && doc.exists() && doc.isDirectory) return doc
            safSubfolderCache.remove(key)
        }
        val found = findDirectoryIgnoreCase(parent, folderName)
        if (found != null) {
            safSubfolderCache.put(key, found.uri)
        }
        return found
    }

    private fun findInDocumentTree(
        dir: DocumentFile,
        relativePath: String,
        baseName: String
    ): Uri? {
        val segments = relativePath.split('/').filter { it.isNotBlank() }
        if (segments.isEmpty()) return null

        if (segments.size > 1) {
            var current: DocumentFile? = dir
            for (i in 0 until segments.lastIndex) {
                current = current?.let { findDirectoryIgnoreCase(it, segments[i]) } ?: break
            }
            if (current != null) {
                findFileFlexible(current, segments.last())?.let { return it }
            }
        }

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

    private fun findFileFlexible(parent: DocumentFile, fileName: String): Uri? {
        val normalizedTarget = normalizeNameForMatch(fileName).lowercase()
        val parentKey = parent.uri.toString()

        // 1. Check in-memory folder index first (O(1) with zero Binder IPC)
        safDirectoryIndexCache[parentKey]?.let { index ->
            index[normalizedTarget]?.takeIf { isUriReadable(it) }?.let { return it }
        }

        // 2. Fast DocumentFile.findFile(filename)
        val exact = runCatching { parent.findFile(fileName) }.getOrNull()
        if (exact != null && exact.isFile && isUriReadable(exact.uri)) {
            return exact.uri
        }

        // 3. Build/refresh folder index once for case-insensitive & NFC/NFD Unicode matching
        val children = runCatching { parent.listFiles() }.getOrNull() ?: return null
        val index = HashMap<String, Uri>(children.size)
        for (child in children) {
            if (!child.isDirectory) {
                val childName = child.name ?: continue
                index[normalizeNameForMatch(childName).lowercase()] = child.uri
            }
        }
        safDirectoryIndexCache[parentKey] = index

        return index[normalizedTarget]?.takeIf { isUriReadable(it) }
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
        private const val MAX_RESOLVED_CACHE_ENTRIES = 512
        private val resolvedMediaCache = MediaLruCache<String, ResolvedAnkiMedia>(MAX_RESOLVED_CACHE_ENTRIES)
        private val safSubfolderCache = MediaLruCache<String, Uri>(64)
        private val safDirectoryIndexCache = ConcurrentHashMap<String, Map<String, Uri>>()

        internal fun buildCacheKey(
            rawReference: String,
            relativePath: String,
            mediaTreeUri: Uri?
        ): String {
            return "${mediaTreeUri?.toString().orEmpty()}::$relativePath::${rawReference.trim()}"
        }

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
