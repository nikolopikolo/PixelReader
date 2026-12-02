package com.pixelreader.shared.protocol

object TransferConstants {
    const val NSD_SERVICE_TYPE = "_pixelreader._tcp."
    const val NSD_SERVICE_NAME = "PixelReader-Watch"
    const val DEFAULT_PORT = 8990

    // HTTP Endpoints
    const val ENDPOINT_STATUS = "/status"
    const val ENDPOINT_PAIR = "/pair"
    const val ENDPOINT_TRANSFER = "/transfer"
    const val ENDPOINT_DOCUMENTS = "/documents"
    const val ENDPOINT_DELETE = "/documents/delete"

    // HTTP Headers
    const val HEADER_AUTH_TOKEN = "X-PixelReader-Auth"
    const val HEADER_FILENAME = "X-PixelReader-Filename"
    const val HEADER_FILE_SIZE = "X-PixelReader-Size"
    const val HEADER_SHA256 = "X-PixelReader-SHA256"
    const val HEADER_DOC_TYPE = "X-PixelReader-Type"

    // Pre-shared default PIN for pairing confirmation UI
    const val DEFAULT_PAIRING_PIN = "7493"
}
