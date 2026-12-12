package com.example.data.ankidroid

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

data class OggAudioSource(
    val displayName: String,
    val uriOrPath: String,
    val isLocalFile: Boolean
)

data class ParsedFieldContent(
    val rawInput: String,
    val htmlBody: String,
    val fullHtmlDocument: String,
    val directLoadUrl: String? = null,
    val requiresLocalMediaPermission: Boolean = false,
    val hasMediaOrWebContent: Boolean = false,
    val hasEmbeddedIframe: Boolean = false,
    val oggAudioSources: List<OggAudioSource> = emptyList(),
    val audioSources: List<OggAudioSource> = emptyList(),
    val isEmpty: Boolean = false
)

object AnkiFieldMediaParser {
    const val ANKI_MEDIA_DIR_PATH = "/storage/emulated/0/AnkiDroid/collection.media/"
    const val ANKI_MEDIA_BASE_URL = "file://$ANKI_MEDIA_DIR_PATH"
    const val ANKI_MEDIA_VIRTUAL_HOST_BASE = "https://anki-media.localhost/"

    private val DIRECT_AUDIO_URL_EXTENSIONS = setOf(
        "mp3", "wav", "ogg", "oga", "m4a", "opus", "aac", "flac", "amr", "weba"
    )
    private val OGG_AUDIO_EXTENSIONS = setOf("ogg", "opus")
    private val VIDEO_EXTENSIONS = setOf("mp4", "webm", "mkv", "mov", "m4v", "3gp", "avi")
    private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "svg", "avif")
    private val DIRECT_VIDEO_URL_EXTENSIONS = setOf("mp4", "webm")

    val AUTO_PLAY_JS_SNIPPET = """
        (function() {
            try {
                var media = document.querySelectorAll('audio, video');
                for (var i = 0; i < media.length; i++) {
                    var el = media[i];
                    var sourceEl = el.querySelector('source');
                    var sourceSrc = sourceEl ? (sourceEl.getAttribute('src') || '') : '';
                    var resolved = (el.currentSrc || el.getAttribute('src') || sourceSrc || '')
                        .toLowerCase().split('?')[0].split('#')[0];
                    if (resolved.endsWith('.ogg') || resolved.endsWith('.opus')) {
                        continue;
                    }
                    el.autoplay = true;
                    if (el.tagName === 'VIDEO') {
                        el.setAttribute('playsinline', '');
                        el.playsInline = true;
                    }
                    var playPromise = el.play();
                    if (playPromise && typeof playPromise.catch === 'function') {
                        playPromise.catch(function() {});
                    }
                }
            } catch (e) {}
        })();
    """.trimIndent()

    val PAUSE_HTML_AUDIO_JS_SNIPPET = """
        (function() {
            try {
                var audios = document.querySelectorAll('audio');
                for (var i = 0; i < audios.length; i++) {
                    audios[i].autoplay = false;
                    audios[i].pause();
                    audios[i].currentTime = 0;
                }
            } catch (e) {}
        })();
    """.trimIndent()

    private val soundTagRegex = Regex("""\[sound:([^\]]+)]""", RegexOption.IGNORE_CASE)
    private val imgTagRegex = Regex("""(?is)<img\b([^>]*)>""")
    private val mediaTagRegex = Regex("""(?is)<(audio|video|source)\b([^>]*)>""")
    private val mediaDetectionRegex = Regex(
        """(?is)(\[sound:[^\]]+]|<\s*(img|audio|video|source|iframe|a)\b|https?://|www\.)"""
    )
    private val quotedSrcRegex = Regex("""(?is)\bsrc\s*=\s*(['"])(.*?)\1""")
    private val unquotedSrcRegex = Regex("""(?is)\bsrc\s*=\s*([^\s"'=<>`]+)""")
    private val quotedStyleRegex = Regex("""(?is)\bstyle\s*=\s*(['"])(.*?)\1""")
    private val anchorTagRegex = Regex(
        """(?is)<a\b[^>]*\bhref\s*=\s*(?:(['"])(.*?)\1|([^\s"'=<>`]+))[^>]*>(.*?)</a>"""
    )
    private val htmlTagOrCommentRegex = Regex("""(?is)<!--.*?-->|<[^>]+>""")
    private val plainUrlRegex = Regex("""(?:https?://|www\.)[^\s<>"'`]+""", RegexOption.IGNORE_CASE)
    private val blockLayoutTagRegex = Regex("""(?is)<(p|div|br|ul|ol|li|table|h[1-6]|blockquote|pre)\b""")
    private val wrapperOnlyTagRegex = Regex(
        """(?is)</?(div|p|span|font|b|i|u|strong|em|center|small|big|br)\b[^>]*>"""
    )
    private val singleUrlOnlyRegex = Regex("""^((?:https?://|www\.)\S+)$""", RegexOption.IGNORE_CASE)
    private val singleAnchorOnlyRegex = Regex(
        """(?is)^\s*<a\b[^>]*\bhref\s*=\s*(?:(['"])(.*?)\1|([^\s"'=<>`]+))[^>]*>(.*?)</a>\s*$"""
    )
    private val youtubeIdPattern = Regex("""^[A-Za-z0-9_-]{6,20}$""")

    fun hasRenderableContent(rawField: String): Boolean {
        if (rawField.isBlank()) return false
        if (mediaDetectionRegex.containsMatchIn(rawField)) return true
        return estimateVisibleTextLength(rawField) > 0
    }

    fun parse(
        rawField: String,
        textColorHex: String = "#1C1B18",
        secondaryTextColorHex: String = "#5D5952",
        surfaceColorHex: String = "#FFFFFF",
        accentColorHex: String = "#1B5E52",
        isFirstField: Boolean = false,
        mediaBaseUrl: String = ANKI_MEDIA_BASE_URL
    ): ParsedFieldContent {
        val trimmed = rawField.trim()
        if (!hasRenderableContent(trimmed)) {
            val emptyBody = """<div class="empty-field">(Empty field)</div>"""
            return ParsedFieldContent(
                rawInput = rawField,
                htmlBody = emptyBody,
                fullHtmlDocument = wrapInHtmlDocument(
                    bodyHtml = emptyBody,
                    visibleTextLength = 0,
                    hasMediaOrWeb = false,
                    hasEmbeddedWebpage = false,
                    textColorHex = textColorHex,
                    secondaryTextColorHex = secondaryTextColorHex,
                    surfaceColorHex = surfaceColorHex,
                    accentColorHex = accentColorHex,
                    isFirstField = isFirstField
                ),
                isEmpty = true
            )
        }

        // Check if the field (even wrapped in <div>/<p>/<span>/<br>) is a single external URL or single <a> tag
        val standaloneUrl = extractStandaloneExternalUrl(trimmed)
        if (standaloneUrl != null) {
            val normalizedUrl = normalizeExternalUrl(standaloneUrl)
            val urlExt = extractUrlExtension(normalizedUrl)
            val youtubeId = extractYouTubeVideoId(normalizedUrl)

            when {
                urlExt in DIRECT_AUDIO_URL_EXTENSIONS -> {
                    val isOgg = urlExt in OGG_AUDIO_EXTENSIONS
                    val audioHtml = buildRemoteAudioHtml(normalizedUrl, autoplay = !isOgg)
                    val audioSource = OggAudioSource(
                        displayName = normalizedUrl.substringAfterLast('/').substringBefore('?').ifBlank { "audio.$urlExt" },
                        uriOrPath = normalizedUrl,
                        isLocalFile = false
                    )
                    val oggSources = if (isOgg) listOf(audioSource) else emptyList()
                    return ParsedFieldContent(
                        rawInput = rawField,
                        htmlBody = audioHtml,
                        fullHtmlDocument = wrapInHtmlDocument(
                            bodyHtml = audioHtml,
                            visibleTextLength = 0,
                            hasMediaOrWeb = true,
                            hasEmbeddedWebpage = false,
                            textColorHex = textColorHex,
                            secondaryTextColorHex = secondaryTextColorHex,
                            surfaceColorHex = surfaceColorHex,
                            accentColorHex = accentColorHex,
                            isFirstField = isFirstField
                        ),
                        directLoadUrl = null,
                        requiresLocalMediaPermission = false,
                        hasMediaOrWebContent = true,
                        oggAudioSources = oggSources,
                        audioSources = listOf(audioSource)
                    )
                }

                urlExt in DIRECT_VIDEO_URL_EXTENSIONS -> {
                    val videoHtml = buildRemoteVideoHtml(normalizedUrl)
                    return ParsedFieldContent(
                        rawInput = rawField,
                        htmlBody = videoHtml,
                        fullHtmlDocument = wrapInHtmlDocument(
                            bodyHtml = videoHtml,
                            visibleTextLength = 0,
                            hasMediaOrWeb = true,
                            hasEmbeddedWebpage = false,
                            textColorHex = textColorHex,
                            secondaryTextColorHex = secondaryTextColorHex,
                            surfaceColorHex = surfaceColorHex,
                            accentColorHex = accentColorHex,
                            isFirstField = isFirstField
                        ),
                        directLoadUrl = null,
                        requiresLocalMediaPermission = false,
                        hasMediaOrWebContent = true
                    )
                }

                youtubeId != null -> {
                    val youtubeHtml = buildYouTubeIframeHtml(youtubeId, normalizedUrl, fullHeight = true)
                    return ParsedFieldContent(
                        rawInput = rawField,
                        htmlBody = youtubeHtml,
                        fullHtmlDocument = wrapInHtmlDocument(
                            bodyHtml = youtubeHtml,
                            visibleTextLength = 0,
                            hasMediaOrWeb = true,
                            hasEmbeddedWebpage = true,
                            textColorHex = textColorHex,
                            secondaryTextColorHex = secondaryTextColorHex,
                            surfaceColorHex = surfaceColorHex,
                            accentColorHex = accentColorHex,
                            isFirstField = isFirstField
                        ),
                        directLoadUrl = null,
                        requiresLocalMediaPermission = false,
                        hasMediaOrWebContent = true,
                        hasEmbeddedIframe = true
                    )
                }

                else -> {
                    val webpageCardHtml = buildWebpageSectionHtml(
                        url = normalizedUrl,
                        label = normalizedUrl,
                        fullHeight = true
                    )
                    return ParsedFieldContent(
                        rawInput = rawField,
                        htmlBody = webpageCardHtml,
                        fullHtmlDocument = wrapInHtmlDocument(
                            bodyHtml = webpageCardHtml,
                            visibleTextLength = 0,
                            hasMediaOrWeb = true,
                            hasEmbeddedWebpage = true,
                            textColorHex = textColorHex,
                            secondaryTextColorHex = secondaryTextColorHex,
                            surfaceColorHex = surfaceColorHex,
                            accentColorHex = accentColorHex,
                            isFirstField = isFirstField
                        ),
                        directLoadUrl = normalizedUrl,
                        requiresLocalMediaPermission = false,
                        hasMediaOrWebContent = true,
                        hasEmbeddedIframe = true
                    )
                }
            }
        }

        var requiresLocalMedia = false
        var hasMediaOrWeb = false
        var hasEmbeddedWebpage = false
        var hasEmbeddedIframe = false
        val oggSources = linkedMapOf<String, OggAudioSource>()
        val allAudioSources = linkedMapOf<String, OggAudioSource>()
        val localDirBase = mediaBaseUrl.removePrefix("file://").let {
            if (it.endsWith("/")) it else "$it/"
        }

        fun recordAudioIfApplicable(
            rawRef: String,
            isLocal: Boolean,
            forceAudio: Boolean = false
        ) {
            val ext = extractUrlExtension(rawRef)
            if (ext in VIDEO_EXTENSIONS || ext in IMAGE_EXTENSIONS) return
            if (!forceAudio && ext !in DIRECT_AUDIO_URL_EXTENSIONS) return

            val entityDecoded = decodeBasicHtmlEntities(rawRef).trim()
            val decodedForLocal = if (isLocal) {
                runCatching {
                    URLDecoder.decode(entityDecoded.replace("+", "%2B"), "UTF-8")
                }.getOrDefault(entityDecoded)
            } else {
                entityDecoded
            }
            val targetPathOrUri = if (isLocal) {
                localDirBase + decodedForLocal.trimStart('/')
            } else {
                entityDecoded
            }
            val displayName = decodedForLocal.substringAfterLast('/')
                .substringBefore('?')
                .ifBlank { "audio.${ext.ifBlank { "mp3" }}" }
            val source = OggAudioSource(
                displayName = displayName,
                uriOrPath = targetPathOrUri,
                isLocalFile = isLocal
            )
            allAudioSources.putIfAbsent(targetPathOrUri, source)
            if (ext in OGG_AUDIO_EXTENSIONS) {
                oggSources.putIfAbsent(targetPathOrUri, source)
            }
        }

        // 1. Rewrite relative <img src="..."> tags to local AnkiDroid collection.media + responsive styling
        var processed = imgTagRegex.replace(rawField) { match ->
            hasMediaOrWeb = true
            val attrs = match.groupValues[1]
            val rewrittenAttrs = rewriteTagSrcAttributes(
                attrs = attrs,
                mediaBaseUrl = mediaBaseUrl,
                defaultStyle = "max-width:100%; height:auto;",
                ensureControls = false,
                ensureAutoplay = false,
                ensurePlaysInline = false
            ) { usedLocal, _ ->
                if (usedLocal) requiresLocalMedia = true
            }
            "<img$rewrittenAttrs>"
        }

        // 2. Rewrite relative <audio>, <video>, and <source> tags to local AnkiDroid collection.media
        processed = mediaTagRegex.replace(processed) { match ->
            hasMediaOrWeb = true
            val tagName = match.groupValues[1].lowercase()
            val attrs = match.groupValues[2]
            val defaultStyle = if (tagName == "video") "width:100%; border-radius:12px;" else "width:100%;"
            val srcPreview = extractSrcValue(attrs)
            val isOggTag = srcPreview != null && extractUrlExtension(srcPreview) in OGG_AUDIO_EXTENSIONS
            val rewrittenAttrs = rewriteTagSrcAttributes(
                attrs = attrs,
                mediaBaseUrl = mediaBaseUrl,
                defaultStyle = if (tagName == "source") null else defaultStyle,
                ensureControls = tagName == "audio" || tagName == "video",
                ensureAutoplay = (tagName == "audio" && !isOggTag) || tagName == "video",
                ensurePlaysInline = tagName == "video"
            ) { usedLocal, rawSrc ->
                if (usedLocal) requiresLocalMedia = true
                if (!rawSrc.isNullOrBlank() && tagName != "video") {
                    recordAudioIfApplicable(
                        rawRef = rawSrc,
                        isLocal = usedLocal,
                        forceAudio = tagName == "audio"
                    )
                }
            }
            "<$tagName$rewrittenAttrs>"
        }

        // 3. Replace [sound:filename.ext] with HTML5 <audio> or <video>
        processed = soundTagRegex.replace(processed) { match ->
            hasMediaOrWeb = true
            val mediaRef = match.groupValues[1].trim()
            val isRemoteOrUri = isAbsoluteOrSpecialUri(mediaRef)
            if (!isRemoteOrUri) {
                requiresLocalMedia = true
            }
            val resolvedSrc = if (isRemoteOrUri) mediaRef else buildLocalMediaUrl(mediaBaseUrl, mediaRef)
            val ext = extractUrlExtension(mediaRef)
            val isOgg = ext in OGG_AUDIO_EXTENSIONS
            if (ext !in VIDEO_EXTENSIONS && ext !in IMAGE_EXTENSIONS) {
                val isLocalFile = !isRemoteOrUri || mediaRef.startsWith("file://", ignoreCase = true)
                val normalizedPathOrUri = if (mediaRef.startsWith("file://", ignoreCase = true)) {
                    mediaRef.removePrefix("file://")
                } else {
                    mediaRef
                }
                recordAudioIfApplicable(
                    rawRef = normalizedPathOrUri,
                    isLocal = isLocalFile,
                    forceAudio = true
                )
            }
            val displayFilename = escapeHtmlText(mediaRef.substringAfterLast('/'))
            when {
                ext in VIDEO_EXTENSIONS -> {
                    """<div class="media-player-card"><div class="media-label">$displayFilename</div><video controls autoplay playsinline style="width:100%; border-radius:12px;" src="${escapeHtmlAttr(resolvedSrc)}"></video></div>"""
                }
                isOgg -> {
                    """<div class="media-player-card"><div class="media-label">$displayFilename</div><audio controls src="${escapeHtmlAttr(resolvedSrc)}"></audio></div>"""
                }
                else -> {
                    """<div class="media-player-card"><div class="media-label">$displayFilename</div><audio controls autoplay src="${escapeHtmlAttr(resolvedSrc)}"></audio></div>"""
                }
            }
        }

        // 4. Convert <a href="https://...">...</a> links for direct media, YouTube, or webpage link + embed
        processed = anchorTagRegex.replace(processed) { match ->
            val rawHref = match.groupValues[2].ifEmpty { match.groupValues[3] }.trim()
            val normalizedHref = normalizeExternalUrl(rawHref)
            val label = match.groupValues[4].trim().ifBlank { normalizedHref }
            if (!normalizedHref.startsWith("http://", ignoreCase = true) &&
                !normalizedHref.startsWith("https://", ignoreCase = true)
            ) {
                return@replace match.value
            }

            val ext = extractUrlExtension(normalizedHref)
            val ytId = extractYouTubeVideoId(normalizedHref)
            hasMediaOrWeb = true
            when {
                ext in DIRECT_AUDIO_URL_EXTENSIONS -> {
                    val isOgg = ext in OGG_AUDIO_EXTENSIONS
                    recordAudioIfApplicable(normalizedHref, isLocal = false, forceAudio = true)
                    buildRemoteAudioHtml(normalizedHref, autoplay = !isOgg)
                }
                ext in DIRECT_VIDEO_URL_EXTENSIONS -> buildRemoteVideoHtml(normalizedHref)
                ytId != null -> {
                    hasEmbeddedWebpage = true
                    hasEmbeddedIframe = true
                    buildYouTubeIframeHtml(ytId, normalizedHref, fullHeight = false)
                }
                else -> {
                    hasEmbeddedWebpage = true
                    hasEmbeddedIframe = true
                    buildWebpageSectionHtml(
                        url = normalizedHref,
                        label = HtmlTextHelperFallback.stripTags(label).ifBlank { normalizedHref },
                        fullHeight = false
                    )
                }
            }
        }

        // 5. Convert plain-text URLs outside HTML tags (preserving attributes inside tags)
        processed = replacePlainTextUrlsOutsideHtmlTags(processed) { rawUrl ->
            val (cleanUrl, trailingPunctuation) = splitTrailingUrlPunctuation(rawUrl)
            val normalizedUrl = normalizeExternalUrl(cleanUrl)
            val ext = extractUrlExtension(normalizedUrl)
            val ytId = extractYouTubeVideoId(normalizedUrl)
            hasMediaOrWeb = true
            val replacement = when {
                ext in DIRECT_AUDIO_URL_EXTENSIONS -> {
                    val isOgg = ext in OGG_AUDIO_EXTENSIONS
                    recordAudioIfApplicable(normalizedUrl, isLocal = false, forceAudio = true)
                    buildRemoteAudioHtml(normalizedUrl, autoplay = !isOgg)
                }
                ext in DIRECT_VIDEO_URL_EXTENSIONS -> buildRemoteVideoHtml(normalizedUrl)
                ytId != null -> {
                    hasEmbeddedWebpage = true
                    hasEmbeddedIframe = true
                    buildYouTubeIframeHtml(ytId, normalizedUrl, fullHeight = false)
                }
                else -> {
                    hasEmbeddedWebpage = true
                    hasEmbeddedIframe = true
                    buildWebpageSectionHtml(
                        url = normalizedUrl,
                        label = normalizedUrl,
                        fullHeight = false
                    )
                }
            }
            replacement + trailingPunctuation
        }

        if (processed.contains("<iframe", ignoreCase = true)) {
            hasMediaOrWeb = true
            hasEmbeddedWebpage = true
            hasEmbeddedIframe = true
        }

        // 6. Preserve line breaks for plain text fields that lack HTML block tags
        if (!blockLayoutTagRegex.containsMatchIn(processed)) {
            processed = processed
                .replace("\r\n", "\n")
                .replace("\n", "<br/>")
        }

        val visibleTextLength = estimateVisibleTextLength(rawField)
        val wrappedBody = """<div class="field-content">$processed</div>"""
        val fullHtml = wrapInHtmlDocument(
            bodyHtml = wrappedBody,
            visibleTextLength = visibleTextLength,
            hasMediaOrWeb = hasMediaOrWeb,
            hasEmbeddedWebpage = hasEmbeddedWebpage,
            textColorHex = textColorHex,
            secondaryTextColorHex = secondaryTextColorHex,
            surfaceColorHex = surfaceColorHex,
            accentColorHex = accentColorHex,
            isFirstField = isFirstField
        )

        return ParsedFieldContent(
            rawInput = rawField,
            htmlBody = wrappedBody,
            fullHtmlDocument = fullHtml,
            directLoadUrl = null,
            requiresLocalMediaPermission = requiresLocalMedia,
            hasMediaOrWebContent = hasMediaOrWeb,
            hasEmbeddedIframe = hasEmbeddedIframe,
            oggAudioSources = oggSources.values.toList(),
            audioSources = allAudioSources.values.toList(),
            isEmpty = false
        )
    }

    internal fun buildLocalMediaUrl(mediaBaseUrl: String, filename: String): String {
        val cleanRelative = decodeBasicHtmlEntities(filename).trim().trimStart('/')
        val encodedSegments = cleanRelative.split('/').joinToString("/") { segment ->
            URLEncoder.encode(segment, "UTF-8")
                .replace("+", "%20")
                .replace("%7E", "~")
        }
        val normalizedBase = if (mediaBaseUrl.endsWith("/")) mediaBaseUrl else "$mediaBaseUrl/"
        return normalizedBase + encodedSegments
    }

    internal fun extractYouTubeVideoId(url: String): String? {
        val decoded = normalizeExternalUrl(url)
        val parsed = runCatching { URI(decoded) }.getOrNull() ?: return null
        val host = parsed.host?.lowercase()?.removePrefix("www.")?.removePrefix("m.") ?: return null
        val pathSegments = parsed.path?.trim('/')?.split('/')?.filter { it.isNotEmpty() }.orEmpty()

        val candidate = when {
            host == "youtu.be" -> pathSegments.firstOrNull()
            host == "youtube.com" || host == "youtube-nocookie.com" -> {
                val first = pathSegments.firstOrNull()
                when (first) {
                    "watch" -> parseQueryParam(parsed.rawQuery, "v")
                    "embed", "shorts", "live", "v" -> pathSegments.getOrNull(1)
                    else -> parseQueryParam(parsed.rawQuery, "v")
                }
            }
            else -> null
        }

        return candidate?.takeIf { youtubeIdPattern.matches(it) }
    }

    private fun parseQueryParam(rawQuery: String?, key: String): String? {
        if (rawQuery.isNullOrBlank()) return null
        return rawQuery.split('&')
            .asSequence()
            .mapNotNull { pair ->
                val idx = pair.indexOf('=')
                if (idx <= 0) null else pair.substring(0, idx) to pair.substring(idx + 1)
            }
            .firstOrNull { it.first == key }
            ?.second
    }

    private fun extractStandaloneExternalUrl(trimmedRaw: String): String? {
        val unwrapped = trimmedRaw
            .replace(wrapperOnlyTagRegex, " ")
            .replace("&nbsp;", " ", ignoreCase = true)
            .trim()

        singleUrlOnlyRegex.matchEntire(unwrapped)?.let { match ->
            return match.groupValues[1]
        }

        // Also unwrap outer container tags around a single <a> tag (e.g., <div><a href="...">...</a></div>)
        val withoutBlockWrappers = trimmedRaw
            .replace(wrapperOnlyTagRegex, "")
            .replace("&nbsp;", " ", ignoreCase = true)
            .trim()
        singleAnchorOnlyRegex.matchEntire(withoutBlockWrappers)?.let { match ->
            val href = match.groupValues[2].ifEmpty { match.groupValues[3] }.trim()
            if (href.startsWith("http://", ignoreCase = true) ||
                href.startsWith("https://", ignoreCase = true) ||
                href.startsWith("www.", ignoreCase = true)
            ) {
                return href
            }
        }
        return null
    }

    private fun normalizeExternalUrl(rawUrl: String): String {
        val decoded = decodeBasicHtmlEntities(rawUrl.trim())
        return if (decoded.startsWith("www.", ignoreCase = true)) {
            "https://$decoded"
        } else {
            decoded
        }
    }

    private fun extractSrcValue(attrs: String): String? {
        quotedSrcRegex.find(attrs)?.let { return it.groupValues[2].trim() }
        unquotedSrcRegex.find(attrs)?.let { return it.groupValues[1].trim() }
        return null
    }

    private fun rewriteTagSrcAttributes(
        attrs: String,
        mediaBaseUrl: String,
        defaultStyle: String?,
        ensureControls: Boolean,
        ensureAutoplay: Boolean,
        ensurePlaysInline: Boolean,
        onLocalUsed: (Boolean, String?) -> Unit
    ): String {
        var updatedAttrs = attrs
        var foundSrc = false
        var rawSrcCaptured: String? = null
        var usedLocal = false

        val quotedMatch = quotedSrcRegex.find(updatedAttrs)
        if (quotedMatch != null) {
            foundSrc = true
            val quote = quotedMatch.groupValues[1]
            val rawSrc = quotedMatch.groupValues[2].trim()
            rawSrcCaptured = rawSrc
            if (!isAbsoluteOrSpecialUri(rawSrc) && !rawSrc.startsWith("//")) {
                usedLocal = true
                val resolved = buildLocalMediaUrl(mediaBaseUrl, rawSrc)
                updatedAttrs = updatedAttrs.replaceRange(
                    quotedMatch.range,
                    "src=$quote${escapeHtmlAttr(resolved)}$quote"
                )
            } else if (rawSrc.startsWith("file://", ignoreCase = true)) {
                usedLocal = true
            }
        } else {
            val unquotedMatch = unquotedSrcRegex.find(updatedAttrs)
            if (unquotedMatch != null) {
                foundSrc = true
                val rawSrc = unquotedMatch.groupValues[1].trim()
                rawSrcCaptured = rawSrc
                if (!isAbsoluteOrSpecialUri(rawSrc) && !rawSrc.startsWith("//")) {
                    usedLocal = true
                    val resolved = buildLocalMediaUrl(mediaBaseUrl, rawSrc)
                    updatedAttrs = updatedAttrs.replaceRange(
                        unquotedMatch.range,
                        "src=\"${escapeHtmlAttr(resolved)}\""
                    )
                } else if (rawSrc.startsWith("file://", ignoreCase = true)) {
                    usedLocal = true
                }
            }
        }

        if (!foundSrc) {
            onLocalUsed(false, null)
        } else {
            onLocalUsed(usedLocal, rawSrcCaptured)
        }

        fun appendBooleanAttr(attrName: String) {
            if (!Regex("""(?i)\b$attrName\b""").containsMatchIn(updatedAttrs)) {
                updatedAttrs = if (updatedAttrs.endsWith("/")) {
                    updatedAttrs.dropLast(1).trimEnd() + " $attrName /"
                } else {
                    updatedAttrs.trimEnd() + " $attrName"
                }
            }
        }

        if (ensureControls) appendBooleanAttr("controls")
        if (ensureAutoplay) appendBooleanAttr("autoplay")
        if (ensurePlaysInline) appendBooleanAttr("playsinline")

        if (defaultStyle != null) {
            val styleMatch = quotedStyleRegex.find(updatedAttrs)
            updatedAttrs = if (styleMatch != null) {
                val quote = styleMatch.groupValues[1]
                val existingStyle = styleMatch.groupValues[2].trim()
                val mergedStyle = buildString {
                    if (existingStyle.isNotEmpty()) {
                        append(existingStyle)
                        if (!existingStyle.endsWith(';')) append(';')
                        append(' ')
                    }
                    if (!existingStyle.contains("max-width", ignoreCase = true)) {
                        append("max-width:100%; ")
                    }
                    if (defaultStyle.contains("height:auto") && !existingStyle.contains("height", ignoreCase = true)) {
                        append("height:auto;")
                    }
                }.trim()
                updatedAttrs.replaceRange(styleMatch.range, "style=$quote$mergedStyle$quote")
            } else {
                if (updatedAttrs.endsWith("/")) {
                    updatedAttrs.dropLast(1).trimEnd() + """ style="$defaultStyle" /"""
                } else {
                    updatedAttrs.trimEnd() + """ style="$defaultStyle""""
                }
            }
        }

        return if (updatedAttrs.startsWith(" ")) updatedAttrs else " $updatedAttrs"
    }

    private fun replacePlainTextUrlsOutsideHtmlTags(
        html: String,
        transform: (String) -> String
    ): String {
        val result = StringBuilder(html.length + 64)
        var cursor = 0
        for (tagMatch in htmlTagOrCommentRegex.findAll(html)) {
            if (tagMatch.range.first > cursor) {
                val textSegment = html.substring(cursor, tagMatch.range.first)
                result.append(plainUrlRegex.replace(textSegment) { urlMatch ->
                    transform(urlMatch.value)
                })
            }
            result.append(tagMatch.value)
            cursor = tagMatch.range.last + 1
        }
        if (cursor < html.length) {
            val trailingText = html.substring(cursor)
            result.append(plainUrlRegex.replace(trailingText) { urlMatch ->
                transform(urlMatch.value)
            })
        }
        return result.toString()
    }

    private fun splitTrailingUrlPunctuation(url: String): Pair<String, String> {
        var end = url.length
        while (end > 0 && url[end - 1] in charArrayOf('.', ',', ';', '!', '?', ')', ']')) {
            if (url[end - 1] == ')' && url.count { it == '(' } >= url.count { it == ')' }) {
                break
            }
            end--
        }
        return url.substring(0, end) to url.substring(end)
    }

    private fun buildRemoteAudioHtml(url: String, autoplay: Boolean = true): String {
        val label = escapeHtmlText(url.substringAfterLast('/').substringBefore('?').ifBlank { url })
        val autoplayAttr = if (autoplay) " autoplay" else ""
        return """<div class="media-player-card"><div class="media-label">$label</div><audio controls$autoplayAttr style="width:100%;" src="${escapeHtmlAttr(url)}"></audio></div>"""
    }

    private fun buildRemoteVideoHtml(url: String): String {
        val label = escapeHtmlText(url.substringAfterLast('/').substringBefore('?').ifBlank { url })
        return """<div class="media-player-card"><div class="media-label">$label</div><video controls autoplay playsinline style="width:100%; border-radius:12px;" src="${escapeHtmlAttr(url)}"></video></div>"""
    }

    private fun buildYouTubeIframeHtml(videoId: String, originalUrl: String, fullHeight: Boolean): String {
        val embedUrl = "https://www.youtube.com/embed/$videoId?playsinline=1&rel=0&autoplay=1"
        val containerClass = if (fullHeight) "iframe-full" else "iframe-video"
        val safeOriginalUrl = escapeHtmlAttr(originalUrl)
        return """
            <div class="media-player-card">
                <a class="web-link-card" href="$safeOriginalUrl">Open YouTube Video in Card</a>
                <div class="$containerClass">
                    <iframe
                        src="${escapeHtmlAttr(embedUrl)}"
                        allow="accelerometer; autoplay; clipboard-write; encrypted-media; gyroscope; picture-in-picture; web-share"
                        allowfullscreen
                        frameborder="0">
                    </iframe>
                </div>
            </div>
        """.trimIndent()
    }

    private fun buildWebpageSectionHtml(url: String, label: String, fullHeight: Boolean): String {
        val containerClass = if (fullHeight) "iframe-full" else "iframe-webpage"
        val safeUrl = escapeHtmlAttr(url)
        val safeLabel = escapeHtmlText(label)
        return """
            <div class="web-section-card">
                <a class="web-link-card" href="$safeUrl">$safeLabel</a>
                <div class="$containerClass">
                    <iframe
                        src="$safeUrl"
                        allow="autoplay; encrypted-media; fullscreen"
                        allowfullscreen
                        frameborder="0">
                    </iframe>
                </div>
            </div>
        """.trimIndent()
    }

    private fun wrapInHtmlDocument(
        bodyHtml: String,
        visibleTextLength: Int,
        hasMediaOrWeb: Boolean,
        hasEmbeddedWebpage: Boolean,
        textColorHex: String,
        secondaryTextColorHex: String,
        surfaceColorHex: String,
        accentColorHex: String,
        isFirstField: Boolean
    ): String {
        val fontSizePx = when {
            hasEmbeddedWebpage -> 16
            hasMediaOrWeb && visibleTextLength == 0 -> 17
            visibleTextLength <= 10 -> 34
            visibleTextLength <= 28 -> 27
            visibleTextLength <= 70 -> 21
            visibleTextLength <= 160 -> 18
            else -> 16
        }
        val lineHeight = when {
            fontSizePx >= 30 -> "1.32"
            fontSizePx >= 21 -> "1.42"
            else -> "1.52"
        }
        val fontWeight = if (isFirstField && visibleTextLength <= 28 && !hasEmbeddedWebpage) 600 else 500
        val verticalAlignment = if (hasEmbeddedWebpage || visibleTextLength > 180) "flex-start" else "center"

        return """
            <!DOCTYPE html>
            <html>
            <head>
                <meta charset="utf-8" />
                <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no" />
                <style>
                    * {
                        box-sizing: border-box;
                    }
                    html, body {
                        margin: 0;
                        padding: 0;
                        width: 100%;
                        min-height: 100%;
                        background-color: $surfaceColorHex;
                        color: $textColorHex;
                        font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, "Noto Sans JP", sans-serif;
                        -webkit-font-smoothing: antialiased;
                        overflow-x: hidden;
                    }
                    body {
                        display: flex;
                        flex-direction: column;
                        justify-content: $verticalAlignment;
                        align-items: center;
                        padding: ${if (hasEmbeddedWebpage) "6px" else "12px 8px"};
                    }
                    .field-content {
                        width: 100%;
                        text-align: center;
                        font-size: ${fontSizePx}px;
                        line-height: $lineHeight;
                        font-weight: $fontWeight;
                        word-wrap: break-word;
                        overflow-wrap: anywhere;
                    }
                    .empty-field {
                        color: $secondaryTextColorHex;
                        opacity: 0.65;
                        font-size: 18px;
                        text-align: center;
                    }
                    .media-player-card, .web-section-card {
                        width: 100%;
                        margin: 10px 0;
                        padding: 10px;
                        border-radius: 14px;
                        border: 1px solid rgba(128,128,128,0.22);
                        background-color: rgba(128,128,128,0.06);
                        text-align: left;
                    }
                    .media-label {
                        font-size: 13px;
                        font-weight: 600;
                        color: $secondaryTextColorHex;
                        margin-bottom: 8px;
                        word-break: break-all;
                    }
                    .web-link-card {
                        display: block;
                        width: 100%;
                        padding: 10px 12px;
                        margin-bottom: 8px;
                        border-radius: 10px;
                        background-color: rgba(27,94,82,0.12);
                        color: $accentColorHex;
                        font-size: 14px;
                        font-weight: 600;
                        text-decoration: underline;
                        word-break: break-all;
                    }
                    img {
                        max-width: 100%;
                        height: auto;
                        border-radius: 12px;
                        margin: 8px auto;
                        display: block;
                    }
                    audio {
                        width: 100%;
                        min-height: 48px;
                        margin: 4px auto;
                        display: block;
                    }
                    video {
                        width: 100%;
                        max-height: 360px;
                        border-radius: 12px;
                        margin: 4px auto;
                        display: block;
                        background-color: #000000;
                    }
                    .iframe-video {
                        position: relative;
                        width: 100%;
                        padding-bottom: 56.25%;
                        height: 0;
                        margin: 4px 0;
                        border-radius: 12px;
                        overflow: hidden;
                        background: #000000;
                    }
                    .iframe-webpage {
                        position: relative;
                        width: 100%;
                        height: 240px;
                        margin: 4px 0 0 0;
                        border-radius: 12px;
                        overflow: hidden;
                        border: 1px solid rgba(128,128,128,0.2);
                    }
                    .iframe-full {
                        position: relative;
                        width: 100%;
                        height: calc(100vh - 84px);
                        min-height: 280px;
                        border-radius: 12px;
                        overflow: hidden;
                    }
                    .iframe-video iframe,
                    .iframe-webpage iframe,
                    .iframe-full iframe {
                        position: absolute;
                        top: 0;
                        left: 0;
                        width: 100%;
                        height: 100%;
                        border: 0;
                    }
                    a {
                        color: $accentColorHex;
                        text-decoration: underline;
                        word-break: break-all;
                    }
                    ruby rt {
                        font-size: 0.55em;
                        color: $secondaryTextColorHex;
                    }
                </style>
            </head>
            <body>
                $bodyHtml
                <script>
                    (function() {
                        var delayedPlayTimer = null;
                        function scheduleDelayedAutoPlay() {
                            if (delayedPlayTimer !== null) {
                                clearTimeout(delayedPlayTimer);
                            }
                            delayedPlayTimer = setTimeout(function() {
                                $AUTO_PLAY_JS_SNIPPET
                            }, 350);
                        }
                        window.addEventListener('DOMContentLoaded', function() {
                            try {
                                var media = document.querySelectorAll('audio, video');
                                for (var i = 0; i < media.length; i++) {
                                    media[i].pause();
                                    media[i].currentTime = 0;
                                }
                            } catch (e) {}
                        });
                        window.addEventListener('load', scheduleDelayedAutoPlay);
                    })();
                </script>
            </body>
            </html>
        """.trimIndent()
    }

    internal fun extractUrlExtension(urlOrPath: String): String {
        val withoutFragment = urlOrPath.substringBefore('#')
        val withoutQuery = withoutFragment.substringBefore('?')
        val lastSegment = withoutQuery.substringAfterLast('/')
        return lastSegment.substringAfterLast('.', "").lowercase()
    }

    internal fun isAbsoluteOrSpecialUri(value: String): Boolean {
        val lower = value.trim().lowercase()
        return lower.startsWith("http://") ||
            lower.startsWith("https://") ||
            lower.startsWith("file://") ||
            lower.startsWith("content://") ||
            lower.startsWith("data:") ||
            lower.startsWith("about:")
    }

    private fun decodeBasicHtmlEntities(value: String): String {
        return value
            .replace("&amp;", "&", ignoreCase = true)
            .replace("&quot;", "\"", ignoreCase = true)
            .replace("&#39;", "'")
            .replace("&lt;", "<", ignoreCase = true)
            .replace("&gt;", ">", ignoreCase = true)
    }

    private fun escapeHtmlAttr(value: String): String {
        return value
            .replace("&", "&amp;")
            .replace("\"", "&quot;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
    }

    private fun escapeHtmlText(value: String): String {
        return value
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
    }

    private fun estimateVisibleTextLength(rawField: String): Int {
        return rawField
            .replace(soundTagRegex, "")
            .replace(htmlTagOrCommentRegex, "")
            .replace("&nbsp;", " ", ignoreCase = true)
            .trim()
            .length
    }

    private object HtmlTextHelperFallback {
        fun stripTags(input: String): String {
            return input.replace(htmlTagOrCommentRegex, " ")
                .replace("&nbsp;", " ", ignoreCase = true)
                .trim()
        }
    }
}
