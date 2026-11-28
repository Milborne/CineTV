package com.example.data.torrent

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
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

    @Volatile
    private var closed: Boolean = false

    override fun open(dataSpec: DataSpec): Long {
        closed = false
        uri = dataSpec.uri
        transferInitializing(dataSpec)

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
                if (!ready) {
                    throw TorrentSeekTimeoutException()
                }
            } finally {
                onWaitingForPiecesChanged(false)
            }
        }

        if (closed) return C.RESULT_END_OF_INPUT

        val raf = ensureRandomAccessFileOpen()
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

        raf.seek(currentPosition)
        val bytesRead = raf.read(buffer, offset, maxToRead)
        if (bytesRead == -1) {
            return C.RESULT_END_OF_INPUT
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
    }
}
