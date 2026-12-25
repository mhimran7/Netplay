package com.wistream.app.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import com.wistream.app.data.Ftp
import com.wistream.app.data.Server
import org.apache.commons.net.ftp.FTPClient
import java.io.IOException
import java.io.InputStream

/**
 * Media3 DataSource that streams one file from an FTP server.
 * Each open() makes a fresh FTP connection and uses the restart
 * offset for the requested position, which is how seeking works.
 *
 * Future: when MHUSIQ's FFmpeg engine is plugged in behind
 * [PlayerEngine], it will open the same server/path pair through
 * its own network layer; this class stays Media3-only.
 */
class FtpDataSource(
    private val serverProvider: () -> Server?,
    private val pathProvider: () -> String?
) : BaseDataSource(true) {

    private var client: FTPClient? = null
    private var stream: InputStream? = null
    private var uri: Uri? = null
    private var bytesRemaining: Long = C.LENGTH_UNSET.toLong()

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        val server = serverProvider()
            ?: throw IOException("No FTP server selected for playback.")
        val path = pathProvider()
            ?: throw IOException("No file selected for playback.")
        transferInitializing(dataSpec)
        val (ftpClient, input) = Ftp.openStream(server, path, dataSpec.position)
        client = ftpClient
        stream = input
        bytesRemaining = if (dataSpec.length == C.LENGTH_UNSET.toLong()) {
            C.LENGTH_UNSET.toLong()
        } else {
            dataSpec.length
        }
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
        val input = stream ?: throw IOException("FTP stream is not open.")
        val toRead = if (bytesRemaining == C.LENGTH_UNSET.toLong()) {
            length
        } else {
            minOf(length.toLong(), bytesRemaining).toInt()
        }
        val read = input.read(buffer, offset, toRead)
        if (read > 0) {
            if (bytesRemaining != C.LENGTH_UNSET.toLong()) {
                bytesRemaining -= read
            }
            bytesTransferred(read)
        }
        return read
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        val currentClient = client
        val currentStream = stream
        client = null
        stream = null
        uri = null
        if (currentClient != null || currentStream != null) {
            Ftp.closeStream(currentClient, currentStream)
            transferEnded()
        }
    }
}
