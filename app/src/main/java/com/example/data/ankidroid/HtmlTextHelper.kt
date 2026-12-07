package com.example.data.ankidroid

import androidx.core.text.HtmlCompat

object HtmlTextHelper {
    private val styleRegex = Regex("(?is)<style[^>]*>.*?</style>")
    private val scriptRegex = Regex("(?is)<script[^>]*>.*?</script>")
    private val soundRegex = Regex("\\[sound:[^]]+]")
    private val blockBreakRegex = Regex("(?i)<\\s*(br\\s*/?|/p|/div|/li|/tr)\\s*>")
    private val htmlTagRegex = Regex("<[^>]+>")

    fun toDisplayText(rawHtml: String): String {
        if (rawHtml.isBlank()) return ""
        val cleaned = rawHtml
            .replace(styleRegex, "")
            .replace(scriptRegex, "")
            .replace(soundRegex, "")
            .replace(blockBreakRegex, "\n")

        val decoded = HtmlCompat.fromHtml(cleaned, HtmlCompat.FROM_HTML_MODE_COMPACT).toString()
        return decoded
            .replace('\u00A0', ' ')
            .lines()
            .joinToString("\n") { it.trimEnd() }
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }

    fun containsHtmlMarkup(value: String): Boolean {
        return htmlTagRegex.containsMatchIn(value)
    }

    fun splitAnkiFields(joined: String): List<String> {
        return joined.split('\u001f')
    }
}
