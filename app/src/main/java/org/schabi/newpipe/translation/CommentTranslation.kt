/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.translation

/** Keep only source-provided emoji shortcodes out of both translation engines. */
object CommentTranslation {
    @JvmStatic
    fun hasText(text: String, emojis: Set<String>): Boolean {
        return emojis.fold(text) { remaining, code -> remaining.replace(code, "") }.isNotBlank()
    }

    @JvmStatic
    fun translate(text: String, emojis: Set<String>, translatePart: (String) -> String?): String? {
        if (emojis.isEmpty()) return translatePart(text)
        val output = StringBuilder()
        var start = 0
        while (start < text.length) {
            val match = text.findAnyOf(emojis, start)
            val end = match?.first ?: text.length
            val part = text.substring(start, end)
            val trimmed = part.trim()
            if (trimmed.isEmpty()) {
                output.append(part)
            } else {
                val translated = translatePart(trimmed) ?: return null
                output.append(part.takeWhile(Char::isWhitespace))
                    .append(translated)
                    .append(part.takeLastWhile(Char::isWhitespace))
            }
            if (match == null) break
            output.append(match.second)
            start = end + match.second.length
        }
        return output.toString()
    }
}
