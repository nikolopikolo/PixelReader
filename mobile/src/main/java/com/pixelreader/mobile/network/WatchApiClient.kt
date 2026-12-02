package com.pixelreader.mobile.network

import android.content.Context
import android.net.Uri
import android.os.Build
import com.google.gson.Gson
import com.pixelreader.shared.model.DeleteDocumentsRequest
import com.pixelreader.shared.model.DeleteDocumentsResponse
import com.pixelreader.shared.model.DocumentListResponse
import com.pixelreader.shared.model.DocumentTransferItem
import com.pixelreader.shared.model.PairingRequest
import com.pixelreader.shared.model.PairingResponse
import com.pixelreader.shared.model.WatchDocument
import com.pixelreader.shared.model.WatchStatusResponse
import com.pixelreader.shared.protocol.TransferConstants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import java.io.InputStream
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

class WatchApiClient(private val context: Context) {
    private val gson = Gson()
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    suspend fun getWatchStatus(host: String, port: Int): Result<WatchStatusResponse> = withContext(Dispatchers.IO) {
        try {
            val url = "http://$host:$port${TransferConstants.ENDPOINT_STATUS}"
            val request = Request.Builder().url(url).get().build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(Exception("HTTP error: ${response.code}"))
                }
                val body = response.body?.string() ?: return@withContext Result.failure(Exception("Empty response"))
                Result.success(gson.fromJson(body, WatchStatusResponse::class.java))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun pairWithWatch(host: String, port: Int, pin: String): Result<PairingResponse> = withContext(Dispatchers.IO) {
        try {
            val url = "http://$host:$port${TransferConstants.ENDPOINT_PAIR}"
            val pairingReq = PairingRequest(
                clientName = Build.MODEL ?: "Android Phone",
                clientIp = "",
                pin = pin
            )
            val reqBody = gson.toJson(pairingReq).toRequestBody("application/json".toMediaTypeOrNull())
            val request = Request.Builder().url(url).post(reqBody).build()

            client.newCall(request).execute().use { response ->
                val body = response.body?.string() ?: ""
                val pairingResponse = gson.fromJson(body, PairingResponse::class.java)
                if (response.isSuccessful && pairingResponse.success) {
                    Result.success(pairingResponse)
                } else {
                    Result.failure(Exception(pairingResponse?.message?.ifEmpty { "Pairing failed (${response.code})" } ?: "Pairing failed"))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getWatchDocuments(host: String, port: Int, authToken: String): Result<List<WatchDocument>> = withContext(Dispatchers.IO) {
        try {
            val url = "http://$host:$port${TransferConstants.ENDPOINT_DOCUMENTS}"
            val request = Request.Builder()
                .url(url)
                .header(TransferConstants.HEADER_AUTH_TOKEN, authToken)
                .get()
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(Exception("HTTP error: ${response.code}"))
                }
                val body = response.body?.string() ?: return@withContext Result.failure(Exception("Empty body"))
                val listResponse = gson.fromJson(body, DocumentListResponse::class.java)
                Result.success(listResponse.documents)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun deleteDocuments(
        host: String,
        port: Int,
        authToken: String,
        documentIds: List<String>
    ): Result<Int> = withContext(Dispatchers.IO) {
        try {
            val url = "http://$host:$port${TransferConstants.ENDPOINT_DELETE}"
            val reqBody = gson.toJson(DeleteDocumentsRequest(documentIds))
                .toRequestBody("application/json".toMediaTypeOrNull())
            val request = Request.Builder()
                .url(url)
                .header(TransferConstants.HEADER_AUTH_TOKEN, authToken)
                .post(reqBody)
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(Exception("Delete failed: ${response.code}"))
                }
                val body = response.body?.string() ?: ""
                val deleteResponse = gson.fromJson(body, DeleteDocumentsResponse::class.java)
                Result.success(deleteResponse.deletedCount)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun streamUploadDocument(
        host: String,
        port: Int,
        authToken: String,
        item: DocumentTransferItem,
        onProgress: (bytesWritten: Long, totalBytes: Long) -> Unit
    ): Result<WatchDocument> = withContext(Dispatchers.IO) {
        try {
            val uri = Uri.parse(item.uriString)
            val url = "http://$host:$port${TransferConstants.ENDPOINT_TRANSFER}"

            val streamingBody = object : RequestBody() {
                override fun contentType() = item.mimeType.toMediaTypeOrNull()
                override fun contentLength(): Long = item.fileSize

                override fun writeTo(sink: BufferedSink) {
                    val inputStream: InputStream = context.contentResolver.openInputStream(uri)
                        ?: throw Exception("Could not open input stream for $uri")

                    inputStream.use { stream ->
                        val buffer = ByteArray(65536)
                        var totalWritten = 0L
                        var bytesRead: Int
                        while (stream.read(buffer).also { bytesRead = it } != -1) {
                            if (!coroutineContext.isActive) {
                                throw Exception("Transfer cancelled")
                            }
                            sink.write(buffer, 0, bytesRead)
                            totalWritten += bytesRead
                            onProgress(totalWritten, item.fileSize)
                        }
                        sink.flush()
                    }
                }
            }

            val encodedFilename = URLEncoder.encode(item.filename, "UTF-8")
            val request = Request.Builder()
                .url(url)
                .header(TransferConstants.HEADER_AUTH_TOKEN, authToken)
                .header(TransferConstants.HEADER_FILENAME, encodedFilename)
                .header(TransferConstants.HEADER_FILE_SIZE, item.fileSize.toString())
                .header(TransferConstants.HEADER_SHA256, item.sha256)
                .header(TransferConstants.HEADER_DOC_TYPE, item.type.name)
                .post(streamingBody)
                .build()

            client.newCall(request).execute().use { response ->
                if (response.code == 409) {
                    return@withContext Result.failure(DuplicateDocumentException("Document already exists on watch"))
                }
                if (!response.isSuccessful) {
                    return@withContext Result.failure(Exception("Server returned HTTP ${response.code}"))
                }
                val body = response.body?.string() ?: return@withContext Result.failure(Exception("Empty watch response"))
                val savedDoc = gson.fromJson(body, WatchDocument::class.java)

                if (savedDoc.sha256.isNotEmpty() && item.sha256.isNotEmpty() &&
                    !savedDoc.sha256.equals(item.sha256, ignoreCase = true)
                ) {
                    return@withContext Result.failure(Exception("SHA-256 mismatch! Transfer corrupted."))
                }

                Result.success(savedDoc)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}

class DuplicateDocumentException(message: String) : Exception(message)
