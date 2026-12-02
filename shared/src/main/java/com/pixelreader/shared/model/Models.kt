package com.pixelreader.shared.model

enum class DocumentType(val extension: String, val displayName: String) {
    PDF("pdf", "PDF"),
    DOCX("docx", "Word"),
    DOC("doc", "Word");

    companion object {
        fun fromFilename(filename: String): DocumentType? {
            val lower = filename.lowercase()
            return when {
                lower.endsWith(".pdf") -> PDF
                lower.endsWith(".docx") -> DOCX
                lower.endsWith(".doc") -> DOC
                else -> null
            }
        }

        fun fromMimeType(mimeType: String?): DocumentType? {
            return when (mimeType?.lowercase()) {
                "application/pdf" -> PDF
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> DOCX
                "application/msword" -> DOC
                else -> null
            }
        }
    }
}

enum class TransferItemStatus {
    PENDING,
    TRANSFERRING,
    COMPLETED,
    FAILED,
    CANCELLED,
    ALREADY_EXISTS
}

data class WatchDocument(
    val id: String,
    val filename: String,
    val type: DocumentType,
    val pageCount: Int,
    val fileSize: Long,
    val addedTimestamp: Long,
    val sha256: String
)

data class WatchDeviceInfo(
    val deviceName: String,
    val host: String,
    val port: Int,
    val isConnected: Boolean = false,
    val storageFreeBytes: Long = 0L,
    val storageTotalBytes: Long = 0L,
    val documentCount: Int = 0
)

data class PairingRequest(
    val clientName: String,
    val clientIp: String,
    val pin: String
)

data class PairingResponse(
    val success: Boolean,
    val authToken: String? = null,
    val message: String = ""
)

data class WatchStatusResponse(
    val deviceName: String,
    val documentCount: Int,
    val storageFreeBytes: Long,
    val storageTotalBytes: Long
)

data class DocumentListResponse(
    val documents: List<WatchDocument>
)

data class DeleteDocumentsRequest(
    val documentIds: List<String>
)

data class DeleteDocumentsResponse(
    val success: Boolean,
    val deletedCount: Int
)

data class DocumentTransferItem(
    val uriString: String,
    val filename: String,
    val type: DocumentType,
    val fileSize: Long,
    val mimeType: String,
    val sha256: String = "",
    val status: TransferItemStatus = TransferItemStatus.PENDING,
    val progress: Float = 0f,
    val errorMessage: String? = null
)
