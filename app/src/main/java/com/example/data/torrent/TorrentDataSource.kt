package com.example.data.torrent

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.example.data.diagnostics.BreadcrumbLogger
import java.io.IOException
import java.io.RandomAccessFile
import kotlin.math.min

/**
 * Custom Media3 [DataSource] que lee directamente desde el archivo disperso (sparse) en disco
 * administrado por libtorrent4j sin servidor HTTP local ni copias extra de sockets.
 *
 * - Si la pieza solicitada ya está descargada y verificada, lee de inmediato desde disco.
 * - Si el usuario hace seek fuera del rango descargado, reprioriza la ventana deslizante sobre
 *   el nuevo offset, notifica el estado de espera a la UI y aguarda cooperativamente (cancelable
 *   de inmediato al cerrar o hacer otro seek).
 */
@OptIn(UnstableApi::class)
class TorrentDataSource(
    private val pieceAccess: TorrentPieceAccess,
    private val seekPieceTimeoutMs: Long = DEFAULT_SEEK_PIECE_TIMEOUT_MS,
    private val onWaitingForPiecesChanged: (Boolean) -> Unit = {},
) : BaseDataSource(/* isNetwork = */ true) {

    class Factory(
        private val pieceAccess: TorrentPieceAccess,
        private val seekPieceTimeoutMs: Long = DEFAULT_SEEK_PIECE_TIMEOUT_MS,
        private val onWaitingForPiecesChanged: (Boolean) -> Unit = {},
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource = TorrentDataSource(
            pieceAccess = pieceAccess,
            seekPieceTimeoutMs = seekPieceTimeoutMs,
            onWaitingForPiecesChanged = onWaitingForPiecesChanged,
        )
    }

    private var uri: Uri? = null
    private var randomAccessFile: RandomAccessFile? = null
    private var currentPosition: Long = 0L
    private var bytesRemaining: Long = 0L
    private var lastPrioritizedPiece: Int = -1
    private var opened: Boolean = false
    private var loggedFirstRead: Boolean = false

    @Volatile
    private var closed: Boolean = false

    override fun open(dataSpec: DataSpec): Long {
        closed = false
        loggedFirstRead = false
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        BreadcrumbLogger.log(
            "datasource_open",
            "pos=${dataSpec.position} fileSize=${pieceAccess.fileSizeBytes}",
        )

        val fileSize = pieceAccess.fileSizeBytes.coerceAtLeast(0L)
        if (dataSpec.position < 0L || dataSpec.position > fileSize) {
            throw IOException("Posición de lectura fuera de rango: ${dataSpec.position} / $fileSize")
        }

        currentPosition = dataSpec.position
        val availableFromPosition = (fileSize - currentPosition).coerceAtLeast(0L)
        bytesRemaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
            min(dataSpec.length, availableFromPosition)
        } else {
            availableFromPosition
        }

        // Priorizar inmediatamente la ventana deslizante desde el offset solicitado
        if (bytesRemaining > 0L) {
            val startPiece = pieceAccess.pieceIndexForFileByte(currentPosition)
            lastPrioritizedPiece = startPiece
            pieceAccess.prioritizeForByteOffset(currentPosition)
        }

        opened = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (closed || bytesRemaining <= 0L) return C.RESULT_END_OF_INPUT

        val currentPiece = pieceAccess.pieceIndexForFileByte(currentPosition)
        if (currentPiece != lastPrioritizedPiece) {
            lastPrioritizedPiece = currentPiece
            pieceAccess.prioritizeForByteOffset(currentPosition)
        }

        val deadlineNanos = System.nanoTime() +
            java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(seekPieceTimeoutMs.coerceAtLeast(100L))

        // 1. Bloquear hasta que la pieza solicitada esté completamente descargada y verificada.
        if (!pieceAccess.hasPiece(currentPiece)) {
            onWaitingForPiecesChanged(true)
            try {
                pieceAccess.prioritizeForByteOffset(currentPosition)
                val ready = pieceAccess.awaitPiece(
                    pieceIndex = currentPiece,
                    timeoutMs = seekPieceTimeoutMs,
                    isCancelled = { closed },
                )
                if (closed) {
                    return C.RESULT_END_OF_INPUT
                }
                if (!ready || !pieceAccess.hasPiece(currentPiece)) {
                    throw TorrentSeekTimeoutException()
                }
            } finally {
                onWaitingForPiecesChanged(false)
            }
        }

        if (closed) return C.RESULT_END_OF_INPUT

        val safePieceLen = pieceAccess.pieceLengthBytes.coerceAtLeast(1).toLong()
        val absPos = pieceAccess.fileOffsetBytes + currentPosition
        val pieceEndAbs = (currentPiece.toLong() + 1L) * safePieceLen
        val bytesLeftInPiece = (pieceEndAbs - absPos).coerceAtLeast(1L)

        val maxToRead = minOf(
            length.toLong(),
            bytesRemaining,
            bytesLeftInPiece,
        ).toInt()

        if (maxToRead <= 0) return C.RESULT_END_OF_INPUT

        // 2. Proteger contra latencia de escritura en archivos dispersos (sparse) en disco:
        //    jamás devolver ceros, lectura corta por falta de flush ni EOF prematuro mientras
        //    bytesRemaining > 0 y el DataSource siga abierto.
        val bytesRead = readFlushedBytesWithTimeout(
            buffer = buffer,
            offset = offset,
            maxToRead = maxToRead,
            deadlineNanos = deadlineNanos,
        )
        if (closed) return C.RESULT_END_OF_INPUT

        if (!loggedFirstRead && bytesRead > 0) {
            loggedFirstRead = true
            BreadcrumbLogger.log(
                "datasource_first_read",
                "bytes=$bytesRead piece=$currentPiece",
            )
        }

        currentPosition += bytesRead.toLong()
        bytesRemaining -= bytesRead.toLong()
        bytesTransferred(bytesRead)
        return bytesRead
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        closed = true
        onWaitingForPiecesChanged(false)
        uri = null
        try {
            randomAccessFile?.close()
        } catch (_: IOException) {
            // Ignorar errores al cerrar archivo temporal durante cancelación
        } finally {
            randomAccessFile = null
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }

    private fun readFlushedBytesWithTimeout(
        buffer: ByteArray,
        offset: Int,
        maxToRead: Int,
        deadlineNanos: Long,
    ): Int {
        val expectedEndPosition = currentPosition + maxToRead.toLong()
        while (!closed) {
            val file = pieceAccess.file
            if (file.exists()) {
                val raf = ensureRandomAccessFileOpen()
                val diskLength = raf.length()
                if (diskLength >= expectedEndPosition) {
                    raf.seek(currentPosition)
                    val readCount = raf.read(buffer, offset, maxToRead)
                    if (readCount > 0) {
                        return readCount
                    }
                }
            }
            if (System.nanoTime() >= deadlineNanos) {
                throw TorrentSeekTimeoutException()
            }
            try {
                Thread.sleep(DISK_FLUSH_POLL_MS)
            } catch (_: InterruptedException) {
                if (closed) return 0
                throw TorrentSeekTimeoutException()
            }
        }
        return 0
    }

    private fun ensureRandomAccessFileOpen(): RandomAccessFile {
        randomAccessFile?.let { return it }
        val file = pieceAccess.file
        if (!file.exists()) {
            throw IOException("El archivo temporal del torrent aún no existe en disco.")
        }
        val openedFile = RandomAccessFile(file, "r")
        randomAccessFile = openedFile
        return openedFile
    }

    companion object {
        const val DEFAULT_SEEK_PIECE_TIMEOUT_MS: Long = 25_000L
        private const val DISK_FLUSH_POLL_MS: Long = 15L
    }
}
