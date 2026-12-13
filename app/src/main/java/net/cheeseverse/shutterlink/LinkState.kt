package net.cheeseverse.shutterlink

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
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
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Collections

enum class LinkPhase { Stopped, NoWifi, SearchingCamera, Pairing, WaitingForCamera, Ready, Receiving }

/** A picture the camera sent. [uri] is null (and [error] set) if the transfer failed. */
class ReceivedPicture(
    val name: String,
    val uri: Uri?,
    val time: Long,
    val bytes: Long,
    val error: String? = null,
    val note: String? = null
)

/**
 * What the background link is doing, shared by the link screen and the notification. Top level
 * state like the rest of the connection: the link keeps running when the Activity is recreated.
 */
object LinkState {
    var phase by mutableStateOf(LinkPhase.Stopped); private set
    var message by mutableStateOf(""); private set
    var currentName by mutableStateOf<String?>(null); private set
    var currentBytes by mutableLongStateOf(0L); private set
    var currentTotal by mutableLongStateOf(-1L); private set //-1 when the camera did not announce a size
    val received = mutableStateListOf<ReceivedPicture>() //newest first

    fun set(phase: LinkPhase, message: String) {
        this.phase = phase
        this.message = message
    }

    fun begin() {
        received.clear()
        currentName = null
        set(LinkPhase.SearchingCamera, "Searching for camera...")
    }

    fun stopped() {
        currentName = null
        set(LinkPhase.Stopped, "")
    }

    fun startReceiving(name: String, total: Long) {
        currentName = name
        currentBytes = 0
        currentTotal = total
        set(LinkPhase.Receiving, "Receiving $name")
    }

    fun progress(bytes: Long) { currentBytes = bytes }

    /** Records the finished (or failed) picture and goes back to waiting for the next one. */
    fun finishReceiving(pic: ReceivedPicture) {
        received.add(0, pic)
        currentName = null
        set(LinkPhase.Ready, READY_MESSAGE)
    }
}

const val READY_MESSAGE = "Connected. Take a picture and it will be sent here."

/**
 * Creates the shared Compose state holders up front. They are created on first use, and if that
 * happens on a background thread while a screen is composing, the screen fails with "Reading a state
 * that was created after the snapshot was taken". Call before setContent.
 */
fun initStateHolders() {
    LinkState.phase
    DownloadState.active
    CameraStatus.fields
    LiveView.running
    NetworkHint.clear()
}

private var linkJob: Job? = null

/** Starts the background link: foreground service, receiver servers and the Wi-Fi supervisor. */
fun startLink(ctx: Context) {
    val app = ctx.applicationContext
    stopDownloadSession(app)
    linkJob?.cancel()
    LinkState.begin()
    ContextCompat.startForegroundService(app, Intent(app, SessionService::class.java))
    linkJob = GlobalScope.launch(Dispatchers.IO) { superviseLink(app) }
}

/** Stops the background link and its service; the received list stays until the next start. */
fun stopLink(ctx: Context) {
    val app = ctx.applicationContext
    linkJob?.cancel()
    linkJob = null
    stopReceiver()
    NetworkHint.clear()
    LinkState.stopped()
    app.stopService(Intent(app, SessionService::class.java))
}

/** The phone's address on the camera's Wi-Fi (not on mobile data), or null when not on Wi-Fi. */
fun wifiAddress(): String? {
    val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
    val addresses = Collections.list(interfaces)
        .filter { it.isUp && !it.isLoopback && !it.isPointToPoint && it.name.startsWith("wlan") }
        .flatMap { Collections.list(it.inetAddresses) }
        .filter { it is Inet4Address && it.isSiteLocalAddress }
        .mapNotNull { it.hostAddress }
    return addresses.firstOrNull { it.startsWith(cameraSubnet) } ?: addresses.firstOrNull()
}

/**
 * Hint shown while the camera is not connected and the phone is on a Wi-Fi network other than the
 * camera's (Android likes to jump to a network with internet). Null when there is nothing to say.
 */
object NetworkHint {
    var text by mutableStateOf<String?>(null); private set

    fun update(ip: String?, cameraConnected: Boolean) {
        text = if (ip != null && !cameraConnected && !ip.startsWith(cameraSubnet))
            "The phone is on a different Wi-Fi network ($ip), not the camera's. Join the camera's Wi-Fi network."
        else null
    }

    fun clear() { text = null }
}

/** Opens the system Wi-Fi panel so the camera's network can be selected again. */
fun openWifiPanel(ctx: Context) {
    ctx.startActivity(Intent(android.provider.Settings.Panel.ACTION_WIFI).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/**
 * Keeps the link alive: waits for Wi-Fi, starts a receiver session, and starts a fresh one whenever
 * the phone's Wi-Fi address changes (the camera went to sleep and came back, or the phone roamed).
 */
private suspend fun superviseLink(ctx: Context) = coroutineScope {
    var lastIp: String? = null
    var hadSession = false
    var session: Job? = null
    while (currentCoroutineContext().isActive) {
        val ip = wifiAddress()
        NetworkHint.update(ip, LinkState.phase == LinkPhase.Ready || LinkState.phase == LinkPhase.Receiving)
        if (ip == null) {
            if (lastIp != null || LinkState.phase == LinkPhase.SearchingCamera) {
                session?.cancel()
                stopReceiver()
                LinkState.set(LinkPhase.NoWifi, "No Wi-Fi connection. Join the camera's Wi-Fi network; the link restarts by itself.")
            }
            lastIp = null
        } else if (ip != lastIp) {
            session?.cancel()
            if (hadSession) cameraIPAddress = "" //the camera has to be found again
            deviceIPAddress = ip
            hadSession = true
            lastIp = ip
            session = launch(Dispatchers.IO) { startReceiverSession(ctx) }
        }
        delay(2000)
    }
}
