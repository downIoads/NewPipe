/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.download

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import org.schabi.newpipe.settings.NewPipeSettings

/** Android keeps the grants across restarts, including folders selected before this dialog. */
internal object DownloadFolders {
    private const val PREFERENCES = "download_folders"
    private const val LAST = "last"

    @JvmStatic
    fun available(context: Context): List<Uri> {
        val last = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .getString(LAST, null)?.let(Uri::parse)
        if (!NewPipeSettings.useStorageAccessFramework(context)) {
            return listOfNotNull(last?.takeIf { it.scheme == "file" })
        }
        // Only downloads request tree access. Exclude individual documents, including
        // persisted child URIs whose paths also start with /tree/.
        return context.contentResolver.persistedUriPermissions
            .filter { it.isReadPermission && it.isWritePermission && isFolder(it.uri) }
            .sortedByDescending { it.persistedTime }
            .map { it.uri }
            .sortedByDescending { it == last }
    }

    fun isFolder(uri: Uri): Boolean = uri.scheme == "content" && uri.pathSegments.size == 2 && uri.pathSegments.first() == "tree"

    @JvmStatic
    fun remember(context: Context, uri: Uri) {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .edit().putString(LAST, uri.toString()).apply()
    }

    @JvmStatic
    fun label(uri: Uri): String {
        if (uri.scheme == "file") return uri.path.orEmpty()
        val id = DocumentsContract.getTreeDocumentId(uri)
        return id.removePrefix("primary:").ifEmpty { id }
    }
}
