package com.pixelreader.mobile.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.pixelreader.shared.model.DocumentTransferItem
import com.pixelreader.shared.model.DocumentType
import com.pixelreader.shared.util.CryptoUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object DocumentPickerHelper {
    suspend fun resolveDocumentItem(context: Context, uri: Uri): DocumentTransferItem? = withContext(Dispatchers.IO) {
        try {
            val resolver = context.contentResolver
            val mimeType = resolver.getType(uri) ?: "application/octet-stream"
            var filename = "document.pdf"
            var fileSize = 0L

            resolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) filename = cursor.getString(nameIdx) ?: filename
                    if (sizeIdx >= 0) fileSize = cursor.getLong(sizeIdx)
                }
            }

            val docType = DocumentType.fromFilename(filename)
                ?: DocumentType.fromMimeType(mimeType)
                ?: return@withContext null

            val sha256 = resolver.openInputStream(uri)?.use { stream ->
                CryptoUtils.calculateSha256(stream)
            } ?: ""

            if (fileSize <= 0L) {
                fileSize = resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: 0L
            }

            DocumentTransferItem(
                uriString = uri.toString(),
                filename = filename,
                type = docType,
                fileSize = fileSize,
                mimeType = mimeType,
                sha256 = sha256
            )
        } catch (_: Exception) {
            null
        }
    }
}
