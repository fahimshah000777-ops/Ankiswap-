package com.example.data.ankidroid

import java.net.URI
import java.net.URLEncoder

data class ParsedFieldContent(
    val rawInput: String,
    val htmlBody: String,
    val fullHtmlDocument: String,
    val directLoadUrl: String? = null,
    val requiresLocalMediaPermission: Boolean = false,
    val hasMediaOrWebContent: Boolean = false,
    val isEmpty: Boolean = false
)

object AnkiFieldMediaParser {
    const val ANKI_MEDIA_BASE_URL = "file:///storage/emulated/0/AnkiDroid/collection.media/"

    private val AUDIO_EXTENSIONS = setOf("mp3", "wav", "ogg", "m4a", "aac", "flac", "opus", "amr", "wma")
    private val DIRECT_AUDIO_URL_EXTENSIONS = setOf("mp3", "wav", "ogg", "m4a")
    private val VIDEO_EXTENSIONS = setOf("mp4", "webm", "mkv", "mov", "m4v", "3gp", "avi")
    private val DIRECT_VIDEO_URL_EXTENSIONS = setOf("mp4", "webm")

    private val soundTagRegex = Regex("""\[sound:([^\]]+)]""", RegexOption.IGNORE_CASE)
    private val imgTagRegex = Regex("""(?is)<img\b([^>]*)>""")
    private val quotedSrcRegex = Regex("""(?is)\bsrc\s*=\s*(['"])(.*?)\1""")
    private val unquotedSrcRegex = Regex("""(?is)\bsrc\s*=\s*([^\s"'=<>`]+)""")
    private val quotedStyleRegex = Regex("""(?is)\bstyle\s*=\s*(['"])(.*?)\1""")
    private val anchorTagRegex = Regex("""(?is)<a\b[^>]*\bhref\s*=\s*(['"])(https?://.*?)\1[^>]*>(.*?)</a>""")
    private val htmlTagOrCommentRegex = Regex("""(?is)<!--.*?-->|<[^>]+>""")
    private val plainUrlRegex = Regex("""https?://[^\s<>"'`]+""")
    private val blockLayoutTagRegex = Regex("""(?is)<(p|div|br|ul|ol|li|table|h[1-6]|blockquote|pre)\b""")
    private val singleUrlOnlyRegex = Regex("""^(https?://\S+)$""", RegexOption.IGNORE_CASE)
    private val singleAnchorOnlyRegex = Regex("""(?is)^\s*<a\b[^>]*\bhref\s*=\s*(['"])(https?://.*?)\1[^>]*>.*?</a>\s*$""")
    private val youtubeIdPattern = Regex("""^[A-Za-z0-9_-]{6,20}$""")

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
        if (trimmed.isEmpty()) {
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

        // Check if the entire field is a single external URL (or single <a> tag wrapping one URL)
        val standaloneUrl = extractStandaloneExternalUrl(trimmed)
        if (standaloneUrl != null) {
            val urlExt = extractUrlExtension(standaloneUrl)
            val youtubeId = extractYouTubeVideoId(standaloneUrl)

            when {
                urlExt in DIRECT_AUDIO_URL_EXTENSIONS -> {
                    val audioHtml = buildRemoteAudioHtml(standaloneUrl)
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
                        hasMediaOrWebContent = true
                    )
                }

                urlExt in DIRECT_VIDEO_URL_EXTENSIONS -> {
                    val videoHtml = buildRemoteVideoHtml(standaloneUrl)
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
                    val youtubeHtml = buildYouTubeIframeHtml(youtubeId, fullHeight = true)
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
                        hasMediaOrWebContent = true
                    )
                }

                else -> {
                    val iframeHtml = buildWebpageIframeHtml(standaloneUrl, fullHeight = true)
                    return ParsedFieldContent(
                        rawInput = rawField,
                        htmlBody = iframeHtml,
                        fullHtmlDocument = wrapInHtmlDocument(
                            bodyHtml = iframeHtml,
                            visibleTextLength = 0,
                            hasMediaOrWeb = true,
                            hasEmbeddedWebpage = true,
                            textColorHex = textColorHex,
                            secondaryTextColorHex = secondaryTextColorHex,
                            surfaceColorHex = surfaceColorHex,
                            accentColorHex = accentColorHex,
                            isFirstField = isFirstField
                        ),
                        directLoadUrl = standaloneUrl,
                        requiresLocalMediaPermission = false,
                        hasMediaOrWebContent = true
                    )
                }
            }
        }

        var requiresLocalMedia = false
        var hasMediaOrWeb = false
        var hasEmbeddedWebpage = false

        // 1. Replace [sound:filename.ext] with HTML5 <audio> or <video>
        var processed = soundTagRegex.replace(rawField) { match ->
            hasMediaOrWeb = true
            val mediaRef = match.groupValues[1].trim()
            val isRemoteOrUri = isAbsoluteOrSpecialUri(mediaRef)
            if (!isRemoteOrUri) {
                requiresLocalMedia = true
            }
            val resolvedSrc = if (isRemoteOrUri) mediaRef else buildLocalMediaUrl(mediaBaseUrl, mediaRef)
            val ext = extractUrlExtension(mediaRef)
            if (ext in VIDEO_EXTENSIONS) {
                """<video controls playsinline style="width:100%; border-radius:12px;" src="${escapeHtmlAttr(resolvedSrc)}"></video>"""
            } else {
                """<audio controls autoplay src="${escapeHtmlAttr(resolvedSrc)}"></audio>"""
            }
        }

        // 2. Rewrite relative <img src="..."> tags to local AnkiDroid collection.media + responsive styling
        processed = imgTagRegex.replace(processed) { match ->
            hasMediaOrWeb = true
            val attrs = match.groupValues[1]
            val rewrittenAttrs = rewriteImageTagAttributes(attrs, mediaBaseUrl) { usedLocal ->
                if (usedLocal) requiresLocalMedia = true
            }
            "<img$rewrittenAttrs>"
        }

        // 3. Convert <a href="https://...">...</a> links for direct media, YouTube, or embedded webpage preview
        processed = anchorTagRegex.replace(processed) { match ->
            val href = match.groupValues[2].trim()
            val label = match.groupValues[3]
            val ext = extractUrlExtension(href)
            val ytId = extractYouTubeVideoId(href)
            hasMediaOrWeb = true
            when {
                ext in DIRECT_AUDIO_URL_EXTENSIONS -> buildRemoteAudioHtml(href)
                ext in DIRECT_VIDEO_URL_EXTENSIONS -> buildRemoteVideoHtml(href)
                ytId != null -> {
                    hasEmbeddedWebpage = true
                    buildYouTubeIframeHtml(ytId, fullHeight = false)
                }
                else -> {
                    hasEmbeddedWebpage = true
                    val safeHref = escapeHtmlAttr(href)
                    """${buildWebpageIframeHtml(href, fullHeight = false)}<div class="link-caption"><a href="$safeHref">$label</a></div>"""
                }
            }
        }

        // 4. Convert plain-text URLs outside HTML tags (preserving attributes inside tags)
        processed = replacePlainTextUrlsOutsideHtmlTags(processed) { rawUrl ->
            val (cleanUrl, trailingPunctuation) = splitTrailingUrlPunctuation(rawUrl)
            val ext = extractUrlExtension(cleanUrl)
            val ytId = extractYouTubeVideoId(cleanUrl)
            hasMediaOrWeb = true
            val replacement = when {
                ext in DIRECT_AUDIO_URL_EXTENSIONS -> buildRemoteAudioHtml(cleanUrl)
                ext in DIRECT_VIDEO_URL_EXTENSIONS -> buildRemoteVideoHtml(cleanUrl)
                ytId != null -> {
                    hasEmbeddedWebpage = true
                    buildYouTubeIframeHtml(ytId, fullHeight = false)
                }
                else -> {
                    hasEmbeddedWebpage = true
                    val safeUrl = escapeHtmlAttr(cleanUrl)
                    """${buildWebpageIframeHtml(cleanUrl, fullHeight = false)}<div class="link-caption"><a href="$safeUrl">${escapeHtmlText(cleanUrl)}</a></div>"""
                }
            }
            replacement + trailingPunctuation
        }

        // 5. Preserve line breaks for plain text fields that lack HTML block tags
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
            isEmpty = false
        )
    }

    internal fun buildLocalMediaUrl(mediaBaseUrl: String, filename: String): String {
        val cleanRelative = filename.trim().trimStart('/')
        val encodedSegments = cleanRelative.split('/').joinToString("/") { segment ->
            URLEncoder.encode(segment, "UTF-8")
                .replace("+", "%20")
                .replace("%7E", "~")
        }
        val normalizedBase = if (mediaBaseUrl.endsWith("/")) mediaBaseUrl else "$mediaBaseUrl/"
        return normalizedBase + encodedSegments
    }

    internal fun extractYouTubeVideoId(url: String): String? {
        val parsed = runCatching { URI(url.trim()) }.getOrNull() ?: return null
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
        singleUrlOnlyRegex.matchEntire(trimmedRaw)?.let { match ->
            return match.groupValues[1]
        }
        singleAnchorOnlyRegex.matchEntire(trimmedRaw)?.let { match ->
            return match.groupValues[2].trim()
        }
        return null
    }

    private fun rewriteImageTagAttributes(
        attrs: String,
        mediaBaseUrl: String,
        onLocalUsed: (Boolean) -> Unit
    ): String {
        var updatedAttrs = attrs
        var foundSrc = false

        val quotedMatch = quotedSrcRegex.find(updatedAttrs)
        if (quotedMatch != null) {
            foundSrc = true
            val quote = quotedMatch.groupValues[1]
            val rawSrc = quotedMatch.groupValues[2].trim()
            if (!isAbsoluteOrSpecialUri(rawSrc) && !rawSrc.startsWith("//")) {
                onLocalUsed(true)
                val resolved = buildLocalMediaUrl(mediaBaseUrl, rawSrc)
                updatedAttrs = updatedAttrs.replaceRange(
                    quotedMatch.range,
                    "src=$quote${escapeHtmlAttr(resolved)}$quote"
                )
            }
        } else {
            val unquotedMatch = unquotedSrcRegex.find(updatedAttrs)
            if (unquotedMatch != null) {
                foundSrc = true
                val rawSrc = unquotedMatch.groupValues[1].trim()
                if (!isAbsoluteOrSpecialUri(rawSrc) && !rawSrc.startsWith("//")) {
                    onLocalUsed(true)
                    val resolved = buildLocalMediaUrl(mediaBaseUrl, rawSrc)
                    updatedAttrs = updatedAttrs.replaceRange(
                        unquotedMatch.range,
                        "src=\"${escapeHtmlAttr(resolved)}\""
                    )
                }
            }
        }

        if (!foundSrc) {
            onLocalUsed(false)
        }

        val responsiveCss = "max-width:100%; height:auto;"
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
                if (!existingStyle.contains("height", ignoreCase = true)) {
                    append("height:auto;")
                }
            }.trim()
            updatedAttrs.replaceRange(styleMatch.range, "style=$quote$mergedStyle$quote")
        } else {
            val suffix = if (updatedAttrs.endsWith("/")) "" else " "
            if (updatedAttrs.endsWith("/")) {
                updatedAttrs.dropLast(1).trimEnd() + """ style="$responsiveCss" /"""
            } else {
                updatedAttrs.trimEnd() + suffix + """style="$responsiveCss""""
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

    private fun buildRemoteAudioHtml(url: String): String {
        return """<audio controls style="width:100%;" src="${escapeHtmlAttr(url)}"></audio>"""
    }

    private fun buildRemoteVideoHtml(url: String): String {
        return """<video controls playsinline style="width:100%; border-radius:12px;" src="${escapeHtmlAttr(url)}"></video>"""
    }

    private fun buildYouTubeIframeHtml(videoId: String, fullHeight: Boolean): String {
        val embedUrl = "https://www.youtube.com/embed/$videoId?playsinline=1&rel=0"
        val containerClass = if (fullHeight) "iframe-full" else "iframe-video"
        return """
            <div class="$containerClass">
                <iframe
                    src="${escapeHtmlAttr(embedUrl)}"
                    allow="accelerometer; autoplay; clipboard-write; encrypted-media; gyroscope; picture-in-picture; web-share"
                    allowfullscreen
                    frameborder="0">
                </iframe>
            </div>
        """.trimIndent()
    }

    private fun buildWebpageIframeHtml(url: String, fullHeight: Boolean): String {
        val containerClass = if (fullHeight) "iframe-full" else "iframe-webpage"
        return """
            <div class="$containerClass">
                <iframe
                    src="${escapeHtmlAttr(url)}"
                    allow="autoplay; encrypted-media; fullscreen"
                    allowfullscreen
                    frameborder="0">
                </iframe>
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
                        padding: ${if (hasEmbeddedWebpage) "4px" else "12px 8px"};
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
                    img {
                        max-width: 100%;
                        height: auto;
                        border-radius: 12px;
                        margin: 8px auto;
                        display: block;
                    }
                    audio {
                        width: 100%;
                        max-width: 460px;
                        margin: 12px auto;
                        display: block;
                    }
                    video {
                        width: 100%;
                        max-height: 360px;
                        border-radius: 12px;
                        margin: 10px auto;
                        display: block;
                        background-color: #000000;
                    }
                    .iframe-video {
                        position: relative;
                        width: 100%;
                        padding-bottom: 56.25%;
                        height: 0;
                        margin: 10px 0;
                        border-radius: 12px;
                        overflow: hidden;
                        background: #000000;
                    }
                    .iframe-webpage {
                        position: relative;
                        width: 100%;
                        height: 62vh;
                        min-height: 260px;
                        margin: 10px 0 4px 0;
                        border-radius: 12px;
                        overflow: hidden;
                        border: 1px solid rgba(128,128,128,0.2);
                    }
                    .iframe-full {
                        position: relative;
                        width: 100%;
                        height: calc(100vh - 12px);
                        min-height: 320px;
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
                    .link-caption {
                        font-size: 13px;
                        margin: 4px 0 10px 0;
                        color: $secondaryTextColorHex;
                    }
                    ruby rt {
                        font-size: 0.55em;
                        color: $secondaryTextColorHex;
                    }
                </style>
            </head>
            <body>
                $bodyHtml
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
            .replace("&nbsp;", " ")
            .trim()
            .length
    }
}
