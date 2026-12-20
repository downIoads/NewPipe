/*
 * SPDX-FileCopyrightText: 2017-2025 NewPipe contributors <https://newpipe.net>
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.util

object FilenameUtils {
    private val invalidCharacters = "[\\n\\r|?*<\":\\\\>/']+".toRegex()

    @JvmStatic
    fun createFilename(title: String): String = title.replace(invalidCharacters, "_")
}
