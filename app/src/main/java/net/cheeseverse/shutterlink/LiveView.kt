package net.cheeseverse.shutterlink

import android.graphics.BitmapFactory
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * The camera's viewfinder. After `startstream` the camera sends JPEG frames as UDP packets to the
 * given port (each with a small header before the JPEG data) for as long as it keeps getting
 * requests, which the keep-alive's getstate polling provides.
 */
object LiveView {
    var frame by mutableStateOf<ImageBitmap?>(null); private set
    var status by mutableStateOf(""); private set
    var running by mutableStateOf(false); private set

    /** Current focal length in 35 mm equivalent mm (digital zoom included), 0 until the first frame. */
    var focalMm by mutableIntStateOf(0); private set

    private const val PORT = 49199
    private var job: Job? = null
    private var socket: java.net.DatagramSocket? = null

    fun start() {
        if (job?.isActive == true) return
        running = true
        status = "Starting live view..."
        job = GlobalScope.launch(Dispatchers.IO) { receiveFrames() }
    }

    fun stop() {
        running = false
        job?.cancel()
        job = null
        runCatching { socket?.close() }
        socket = null
        frame = null
        focalMm = 0
        status = ""
        if (cameraIPAddress.isNotEmpty()) GlobalScope.launch(Dispatchers.IO) { request("stopstream", "") }
    }

    private fun request(mode: String, value: String): String? = try {
        val v = if (value.isEmpty()) "" else "&value=$value"
        val con = URL("http://$cameraIPAddress:80/cam.cgi?mode=$mode$v").openConnection() as HttpURLConnection
        con.connectTimeout = CAMERA_TIMEOUT_MS
        con.readTimeout = CAMERA_TIMEOUT_MS
        val reply = con.inputStream.bufferedReader().readText()
        con.disconnect()
        reply
    } catch (e: Exception) {
        println("Live view request $mode failed: $e")
        null
    }

    private suspend fun receiveFrames() {
        val sock = java.net.DatagramSocket(null).also {
            it.reuseAddress = true
            it.bind(java.net.InetSocketAddress(PORT))
            it.soTimeout = 3000
        }
        socket = sock
        val buf = ByteArray(65535)
        var packets = 0
        var failures = 0
        try {
            val reply = request("startstream", PORT.toString())
            println("Live view startstream: $reply")
            while (currentCoroutineContext().isActive) {
                val packet = java.net.DatagramPacket(buf, buf.size)
                try {
                    sock.receive(packet)
                } catch (e: java.net.SocketTimeoutException) {
                    status = "Waiting for the camera's picture..."
                    request("startstream", PORT.toString()) //the camera may have stopped sending
                    continue
                }
                packets++
                if (packets <= 3) {
                    val head = buf.take(minOf(48, packet.length)).joinToString(" ") { "%02x".format(it) }
                    println("Live view packet #$packets: ${packet.length} bytes, head: $head")
                }
                val start = findJpegStart(buf, packet.length)
                parseFocalMm(buf, start)?.let { focalMm = it }
                if (start < 0) { if (failures++ < 5) println("Live view: no JPEG start in a ${packet.length} byte packet"); continue }
                val bitmap = BitmapFactory.decodeByteArray(buf, start, packet.length - start)
                if (bitmap == null) { if (failures++ < 5) println("Live view: undecodable frame, JPEG at $start of ${packet.length}"); continue }
                frame = bitmap.asImageBitmap()
                status = ""
            }
        } catch (e: Exception) {
            if (running) println("Live view stopped: $e")
            status = "Live view stopped: ${e.message ?: e}"
        } finally {
            runCatching { sock.close() }
        }
    }

    /** The JPEG data starts at the first FF D8 FF marker (the header in front of it is not fixed-size across models). */
    private fun findJpegStart(data: ByteArray, length: Int): Int {
        for (i in 0 until minOf(length - 3, 400)) {
            if (data[i] == 0xFF.toByte() && data[i + 1] == 0xD8.toByte() && data[i + 2] == 0xFF.toByte()) return i
        }
        return -1
    }
}

/**
 * The focal length (35 mm equivalent, digital zoom included) that the camera puts in the header of
 * every live view packet: a big-endian 16-bit value at offset 85, seen on the DC-FZ85 to run from 20
 * at wide to the camera's maximum at tele. Null if the header is too short or the value implausible.
 */
internal fun parseFocalMm(packet: ByteArray, jpegStart: Int): Int? {
    if (jpegStart < 87) return null
    val value = ((packet[85].toInt() and 0xFF) shl 8) or (packet[86].toInt() and 0xFF)
    return value.takeIf { it in 1..9999 }
}
