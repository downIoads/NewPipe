/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommentTranslationTest {
    private val codes = setOf(":wave:", ":star:")

    @Test
    fun onlySendWordsToTranslatorAndPreserveSpacingAndRepeatedEmoji() {
        val parts = mutableListOf<String>()
        val result = CommentTranslation.translate("Hello :wave::star: world!\n:wave:", codes) {
            parts.add(it)
            it.uppercase()
        }
        assertEquals(listOf("Hello", "world!"), parts)
        assertEquals("HELLO :wave::star: WORLD!\n:wave:", result)
    }

    @Test
    fun skipImageOnlyCommentsAndLeaveLiteralShortcodesAlone() {
        assertFalse(CommentTranslation.hasText("", emptySet()))
        assertFalse(CommentTranslation.hasText(" :wave: :star: ", codes))
        assertTrue(CommentTranslation.hasText(":literal:", codes))
        assertEquals(":LITERAL:", CommentTranslation.translate(":literal:", codes) { it.uppercase() })
    }

    @Test
    fun doNotCachePartialTranslations() {
        assertNull(CommentTranslation.translate("one :star: two", codes) { if (it == "one") "1" else null })
    }
}
