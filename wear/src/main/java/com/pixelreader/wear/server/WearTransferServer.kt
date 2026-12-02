package com.pixelreader.wear.server

import android.content.Context
import android.os.Build
import android.util.Log
import com.google.gson.Gson
import com.pixelreader.shared.model.DeleteDocumentsRequest
import com.pixelreader.shared.model.DeleteDocumentsResponse
import com.pixelreader.shared.model.DocumentListResponse
import com.pixelreader.shared.model.DocumentType
import com.pixelreader.shared.model.PairingRequest
import com.pixelreader.shared.model.PairingResponse
import com.pixelreader.shared.model.WatchDocument
import com.pixelreader.shared.model.WatchStatusResponse
import com.pixelreader.shared.protocol.TransferConstants
import com.pixelreader.wear.data.DocumentStorageManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.UUID

class WearTransferServer(
    context: Context,
    private val storageManager: DocumentStorageManager,
    private val onDocumentReceived: (WatchDocument) -> Unit,
    private val onLibraryUpdated: () -> Unit
) {
    private val tag = "WearTransferServer"
    private val gson = Gson()
    private val nsdServerManager = NsdServerManager(context)

    private var serverSocket: ServerSocket? = null
    private var serverJob: Job? = null
    private var isRunning = false

    private var currentAuthToken: String = UUID.randomUUID().toString()

    fun start(port: Int = TransferConstants.DEFAULT_PORT) {
        if (isRunning) return
        isRunning = true

        serverJob = CoroutineScope(Dispatchers.IO).launch {
            try {
                serverSocket = ServerSocket(port).apply {
                    reuseAddress = true
                    receiveBufferSize = 524288 // 512 KB socket buffer
                }
                Log.d(tag, "Wear Transfer Server started on port $port")

                nsdServerManager.registerService(port)

                while (isRunning) {
                    val socket = try {
                        serverSocket?.accept() ?: break
                    } catch (_: Exception) {
                        break
                    }
                    launch {
                        handleClient(socket)
                    }
                }
            } catch (e: Exception) {
                Log.e(tag, "Server error", e)
            } finally {
                stop()
            }
        }
    }

    private fun handleClient(socket: Socket) {
        try {
            socket.use { s ->
                s.tcpNoDelay = true
                s.soTimeout = 120000 // 120s timeout for large PDFs
                s.receiveBufferSize = 524288
                s.sendBufferSize = 65536

                val rawInputStream = s.getInputStream()
                val outputStream = BufferedOutputStream(s.getOutputStream(), 65536)

                // Read HTTP Header byte-by-byte until CRLF CRLF so zero payload bytes are pre-buffered
                val headerBaos = ByteArrayOutputStream(1024)
                var p1 = -1
                var p2 = -1
                var p3 = -1
                while (true) {
                    val b = rawInputStream.read()
                    if (b == -1) break
                    headerBaos.write(b)
                    if (p3 == '\r'.code && p2 == '\n'.code && p1 == '\r'.code && b == '\n'.code) {
                        break
                    }
                    p3 = p2
                    p2 = p1
                    p1 = b
                }

                val headerText = headerBaos.toString("US-ASCII")
                if (headerText.isBlank()) return

                val lines = headerText.split("\r\n")
                if (lines.isEmpty()) return
                val requestLine = lines[0]
                val headers = mutableMapOf<String, String>()

                for (i in 1 until lines.size) {
                    val line = lines[i]
                    val colonIdx = line.indexOf(':')
                    if (colonIdx > 0) {
                        val key = line.substring(0, colonIdx).trim().lowercase()
                        val value = line.substring(colonIdx + 1).trim()
                        headers[key] = value
                    }
                }

                val parts = requestLine.split(" ")
                if (parts.size < 2) return
                val method = parts[0].uppercase()
                val path = parts[1].substringBefore('?')

                when {
                    method == "GET" && path == TransferConstants.ENDPOINT_STATUS -> {
                        handleStatus(outputStream)
                    }
                    method == "POST" && path == TransferConstants.ENDPOINT_PAIR -> {
                        handlePair(headers, rawInputStream, outputStream)
                    }
                    method == "GET" && path == TransferConstants.ENDPOINT_DOCUMENTS -> {
                        handleGetDocuments(outputStream)
                    }
                    method == "POST" && path == TransferConstants.ENDPOINT_DELETE -> {
                        handleDelete(headers, rawInputStream, outputStream)
                    }
                    method == "POST" && path == TransferConstants.ENDPOINT_TRANSFER -> {
                        handleTransfer(headers, rawInputStream, outputStream)
                    }
                    else -> {
                        sendHttpResponse(outputStream, 404, "Not Found", "text/plain", "Endpoint not found")
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(tag, "Error handling client connection", e)
        }
    }

    private fun handleStatus(out: OutputStream) {
        val (freeBytes, totalBytes) = storageManager.getStorageInfo()
        val count = storageManager.getDocumentCount()
        val deviceName = Build.MODEL ?: "Pixel Watch 3"

        val status = WatchStatusResponse(
            deviceName = deviceName,
            documentCount = count,
            storageFreeBytes = freeBytes,
            storageTotalBytes = totalBytes
        )
        sendJsonResponse(out, 200, "OK", gson.toJson(status))
    }

    private fun handlePair(headers: Map<String, String>, inStream: InputStream, out: OutputStream) {
        val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
        val bodyBytes = readExactBytes(inStream, contentLength)
        val body = String(bodyBytes, Charsets.UTF_8)
        val pairReq = try { gson.fromJson(body, PairingRequest::class.java) } catch (_: Exception) { null }

        if (pairReq != null && (pairReq.pin == TransferConstants.DEFAULT_PAIRING_PIN || pairReq.pin.isBlank())) {
            currentAuthToken = UUID.randomUUID().toString()
            val resp = PairingResponse(success = true, authToken = currentAuthToken, message = "Paired successfully")
            sendJsonResponse(out, 200, "OK", gson.toJson(resp))
        } else {
            val resp = PairingResponse(success = false, authToken = null, message = "Incorrect PIN")
            sendJsonResponse(out, 401, "Unauthorized", gson.toJson(resp))
        }
    }

    private fun handleGetDocuments(out: OutputStream) {
        val docs = storageManager.getAllDocuments().map { it.document }
        val response = DocumentListResponse(docs)
        sendJsonResponse(out, 200, "OK", gson.toJson(response))
    }

    private fun handleDelete(headers: Map<String, String>, inStream: InputStream, out: OutputStream) {
        val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
        val bodyBytes = readExactBytes(inStream, contentLength)
        val body = String(bodyBytes, Charsets.UTF_8)
        val deleteReq = try { gson.fromJson(body, DeleteDocumentsRequest::class.java) } catch (_: Exception) { null }

        if (deleteReq == null || deleteReq.documentIds.isEmpty()) {
            sendJsonResponse(out, 400, "Bad Request", gson.toJson(DeleteDocumentsResponse(false, 0)))
            return
        }

        val deletedCount = storageManager.deleteDocuments(deleteReq.documentIds)
        onLibraryUpdated()
        sendJsonResponse(out, 200, "OK", gson.toJson(DeleteDocumentsResponse(true, deletedCount)))
    }

    private fun handleTransfer(headers: Map<String, String>, inStream: InputStream, out: OutputStream) {
        val rawFilename = headers[TransferConstants.HEADER_FILENAME.lowercase()]
            ?: "document_${System.currentTimeMillis()}.pdf"
        val filename = try {
            URLDecoder.decode(rawFilename, "UTF-8")
        } catch (_: Exception) {
            rawFilename
        }
        val expectedSha256 = headers[TransferConstants.HEADER_SHA256.lowercase()] ?: ""
        val typeHeader = headers[TransferConstants.HEADER_DOC_TYPE.lowercase()]
        val docType = typeHeader?.let {
            try { DocumentType.valueOf(it.uppercase()) } catch (_: Exception) { null }
        } ?: DocumentType.fromFilename(filename) ?: DocumentType.PDF

        val contentLength = headers["content-length"]?.toLongOrNull() ?: 0L

        if (expectedSha256.isNotBlank() && storageManager.documentExistsBySha256(expectedSha256)) {
            Log.d(tag, "Duplicate document detected: $filename ($expectedSha256)")
            sendHttpResponse(out, 409, "Conflict", "application/json", "{\"message\":\"Document already exists\"}")
            return
        }

        val boundedStream = object : InputStream() {
            private var remaining = contentLength
            override fun read(): Int {
                if (remaining <= 0) return -1
                val b = inStream.read()
                if (b != -1) remaining--
                return b
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (remaining <= 0) return -1
                val toRead = minOf(len.toLong(), remaining).toInt()
                val read = inStream.read(b, off, toRead)
                if (read != -1) remaining -= read
                return read
            }
        }

        val saveResult = storageManager.saveIncomingDocumentStream(filename, docType, expectedSha256, boundedStream)
        saveResult.onSuccess { savedDoc ->
            onDocumentReceived(savedDoc)
            onLibraryUpdated()
            sendJsonResponse(out, 200, "OK", gson.toJson(savedDoc))
        }.onFailure { err ->
            Log.e(tag, "Transfer failed: ${err.message}", err)
            sendHttpResponse(out, 500, "Internal Server Error", "application/json", "{\"error\":\"${err.message}\"}")
        }
    }

    private fun readExactBytes(inStream: InputStream, length: Int): ByteArray {
        val bytes = ByteArray(length)
        var totalRead = 0
        while (totalRead < length) {
            val r = inStream.read(bytes, totalRead, length - totalRead)
            if (r == -1) break
            totalRead += r
        }
        return bytes
    }

    private fun sendJsonResponse(out: OutputStream, code: Int, status: String, json: String) {
        sendHttpResponse(out, code, status, "application/json", json)
    }

    private fun sendHttpResponse(out: OutputStream, code: Int, status: String, contentType: String, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val header = "HTTP/1.1 $code $status\r\n" +
                "Content-Type: $contentType; charset=utf-8\r\n" +
                "Content-Length: ${bytes.size}\r\n" +
                "Connection: close\r\n\r\n"
        out.write(header.toByteArray(Charsets.US_ASCII))
        out.write(bytes)
        out.flush()
    }

    fun getLocalIpAddress(): String {
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (iface.isLoopback || !iface.isUp) continue
                val addresses = iface.inetAddresses
                while (addresses.hasMoreElements()) {
                    val addr = addresses.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        return addr.hostAddress ?: continue
                    }
                }
            }
        } catch (_: Exception) {
        }
        return "0.0.0.0"
    }

    fun stop() {
        isRunning = false
        nsdServerManager.unregisterService()
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverJob?.cancel()
        serverSocket = null
    }
}
