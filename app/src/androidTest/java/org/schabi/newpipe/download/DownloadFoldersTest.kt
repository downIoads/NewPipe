/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.download

import android.net.Uri
import android.provider.DocumentsContract
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.streams.io.StoredDirectoryHelper

@RunWith(AndroidJUnit4::class)
class DownloadFoldersTest {
    @Test
    fun onlyWholeFoldersAreDestinations() {
        val tree = Uri.parse("content://example.documents/tree/primary%3AMusic%2FExample")
        assertTrue(DownloadFolders.isFolder(tree))
        assertEquals("Music/Example", DownloadFolders.label(tree))
        assertFalse(DownloadFolders.isFolder(Uri.parse("$tree/document/primary%3AMusic%2FExample%2Ffile")))
        assertFalse(DownloadFolders.isFolder(Uri.parse("content://example.documents/document/123")))
    }

    // Opt in with -e downloadTestFolder to verify an existing grant after reinstall.
    @Test
    fun reusePreviouslyGrantedFolder() {
        val label = InstrumentationRegistry.getArguments().getString("downloadTestFolder")
        assumeNotNull(label)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val folder = DownloadFolders.available(context).first()
        assertEquals(label, DownloadFolders.label(folder))
        val directory = StoredDirectoryHelper(context, folder, "audio")
        val scratch = requireNotNull(directory.createUniqueFile("test-${UUID.randomUUID()}.tmp", "application/octet-stream"))
        try {
            scratch.stream.use { it.write(byteArrayOf(1, 2, 3)) }
            assertEquals(3L, scratch.length())
        } finally {
            assertTrue(DocumentsContract.deleteDocument(context.contentResolver, scratch.uri))
        }
        assertEquals(folder, DownloadFolders.available(context).first())
    }
}
