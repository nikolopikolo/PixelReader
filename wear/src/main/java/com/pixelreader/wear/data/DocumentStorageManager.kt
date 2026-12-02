package com.pixelreader.wear.data

import android.content.Context
import android.graphics.pdf.PdfRenderer
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.StatFs
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.pixelreader.shared.model.DocumentType
import com.pixelreader.shared.model.WatchDocument
import com.pixelreader.shared.util.CryptoUtils
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

data class StoredDocumentRecord(
    val document: WatchDocument,
    val filePath: String
)

class DocumentStorageManager(private val context: Context) {
    private val gson = Gson()
    private val lock = ReentrantLock()

    private val docsDir: File = File(context.filesDir, "documents").apply { mkdirs() }
    private val metadataFile: File = File(context.filesDir, "documents_metadata.json")

    private val records = mutableListOf<StoredDocumentRecord>()

    init {
        loadMetadata()
    }

    private fun loadMetadata() {
        lock.withLock {
            if (!metadataFile.exists()) return
            try {
                val json = metadataFile.readText()
                val type = object : TypeToken<List<StoredDocumentRecord>>() {}.type
                val loaded: List<StoredDocumentRecord>? = gson.fromJson(json, type)
                if (loaded != null) {
                    records.clear()
                    // Keep only records whose files still exist
                    records.addAll(loaded.filter { File(it.filePath).exists() })
                }
            } catch (_: Exception) {
                records.clear()
            }
        }
    }

    private fun saveMetadata() {
        lock.withLock {
            try {
                metadataFile.writeText(gson.toJson(records))
            } catch (_: Exception) {
            }
        }
    }

    fun getAllDocuments(): List<StoredDocumentRecord> = lock.withLock {
        records.sortedByDescending { it.document.addedTimestamp }
    }

    fun getDocumentById(id: String): StoredDocumentRecord? = lock.withLock {
        records.find { it.document.id == id }
    }

    fun getDocumentCount(): Int = lock.withLock { records.size }

    fun documentExistsBySha256(sha256: String): Boolean = lock.withLock {
        if (sha256.isBlank()) return false
        records.any { it.document.sha256.equals(sha256, ignoreCase = true) }
    }

    fun getStorageInfo(): Pair<Long, Long> {
        return try {
            val stat = StatFs(Environment.getDataDirectory().path)
            val free = stat.availableBytes
            val total = stat.totalBytes
            Pair(free, total)
        } catch (_: Exception) {
            Pair(0L, 0L)
        }
    }

    fun saveIncomingDocumentStream(
        filename: String,
        docType: DocumentType,
        expectedSha256: String,
        inputStream: InputStream
    ): Result<WatchDocument> {
        val docId = UUID.randomUUID().toString()
        val safeFilename = filename.replace(Regex("[^a-zA-Z0-9._\\- ()]"), "_")
        val destFile = File(docsDir, "${docId}_${safeFilename}")

        return try {
            FileOutputStream(destFile).use { fos ->
                val buffer = ByteArray(65536)
                var read: Int
                while (inputStream.read(buffer).also { read = it } != -1) {
                    fos.write(buffer, 0, read)
                }
                fos.flush()
            }

            val actualSha256 = FileInputStream(destFile).use { CryptoUtils.calculateSha256(it) }
            if (expectedSha256.isNotBlank() && !actualSha256.equals(expectedSha256, ignoreCase = true)) {
                destFile.delete()
                return Result.failure(Exception("SHA-256 mismatch on watch"))
            }

            val pageCount = computePageCount(destFile, docType)
            val watchDoc = WatchDocument(
                id = docId,
                filename = filename,
                type = docType,
                pageCount = pageCount,
                fileSize = destFile.length(),
                addedTimestamp = System.currentTimeMillis(),
                sha256 = actualSha256
            )

            val record = StoredDocumentRecord(
                document = watchDoc,
                filePath = destFile.absolutePath
            )

            lock.withLock {
                records.add(record)
                saveMetadata()
            }

            Result.success(watchDoc)
        } catch (e: Exception) {
            destFile.delete()
            Result.failure(e)
        }
    }

    private fun computePageCount(file: File, docType: DocumentType): Int {
        if (docType != DocumentType.PDF) return 1
        return try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    renderer.pageCount.coerceAtLeast(1)
                }
            }
        } catch (_: Exception) {
            1
        }
    }

    fun deleteDocuments(documentIds: List<String>): Int {
        var deleted = 0
        lock.withLock {
            val idSet = documentIds.toSet()
            val toRemove = records.filter { it.document.id in idSet }
            for (rec in toRemove) {
                try {
                    File(rec.filePath).delete()
                } catch (_: Exception) {
                }
                records.remove(rec)
                deleted++
            }
            if (deleted > 0) {
                saveMetadata()
            }
        }
        return deleted
    }
}
