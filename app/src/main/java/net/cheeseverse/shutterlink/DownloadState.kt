package net.cheeseverse.shutterlink

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * State of "download images from camera" mode, shared by the screens and the foreground service's
 * notification. Top level so it survives Activity recreation like the rest of the connection.
 */
object DownloadState {
    var active by mutableStateOf(false) //the mode is on (service running)
    var connected by mutableStateOf(false) //camera found, paired and its pictures counted
    var connectionVersion by mutableIntStateOf(0) //bumped on every (re)connect so screens refresh the picture count
    var message by mutableStateOf("")
    var batchRunning by mutableStateOf(false)
    var batchDone by mutableIntStateOf(0)
    var batchTotal by mutableIntStateOf(0)
}

private var downloadJob: Job? = null

/** Starts download mode: foreground service plus a supervisor that connects and reconnects to the camera. */
fun startDownloadSession(ctx: Context) {
    val app = ctx.applicationContext
    downloadJob?.cancel()
    DownloadState.active = true
    DownloadState.connected = requestedPages >= 0 && cameraIPAddress.isNotEmpty() //may still be connected from before
    DownloadState.message = if (DownloadState.connected) "Connected to camera" else "Searching for camera..."
    ContextCompat.startForegroundService(app, Intent(app, SessionService::class.java))
    downloadJob = GlobalScope.launch(Dispatchers.IO) { superviseDownload() }
}

/** Ends the download session's service. The camera connection itself is left as it is. */
fun stopDownloadSession(ctx: Context) {
    val app = ctx.applicationContext
    downloadJob?.cancel()
    downloadJob = null
    DownloadState.active = false
    NetworkHint.clear()
    app.stopService(Intent(app, SessionService::class.java))
}

/**
 * Connects to the camera and keeps it connected: when the keep-alive notices the camera is gone
 * (Wi-Fi dropped, camera slept) the connection flag falls and a new connection is made as soon as
 * the phone is back on the camera's Wi-Fi.
 */
private suspend fun superviseDownload() = coroutineScope {
    var connectJob: Job? = null
    while (currentCoroutineContext().isActive) {
        val connected = requestedPages >= 0 && cameraIPAddress.isNotEmpty()
        val ip = wifiAddress()
        NetworkHint.update(ip, connected)
        if (connected) {
            if (!DownloadState.connected) DownloadState.message = "Connected to camera"
            DownloadState.connected = true
        } else {
            DownloadState.connected = false
            if (ip == null) {
                connectJob?.cancel()
                connectJob = null
                DownloadState.message = "No Wi-Fi connection. Join the camera's Wi-Fi network; the connection restarts by itself."
            } else if (connectJob?.isActive != true) {
                connectJob = launch(Dispatchers.IO) {
                    deviceIPAddress = ip
                    cameraIPAddress = ""
                    stopReceiver() //drop discovery sockets left from the previous connection
                    DownloadState.message = "Searching for camera..."
                    try {
                        resetGallery()
                        getAvailablePictures()
                        DownloadState.connectionVersion++
                        DownloadState.message = "Connected to camera"
                    } catch (e: Exception) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        println("Unable to connect to the camera: $e")
                        DownloadState.message = "Unable to connect, retrying..."
                        requestedPages = -1
                        cameraIPAddress = ""
                        delay(3000)
                    }
                }
            }
        }
        delay(2000)
    }
}
