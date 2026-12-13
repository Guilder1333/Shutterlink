package net.cheeseverse.shutterlink

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.PrintWriter
import java.net.DatagramPacket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.URL
import java.time.LocalDate
import java.util.Collections
import kotlinx.coroutines.CancellationException

var curIndex = 0;
var numPicsOnCamera = 0;
var requestedPages = -1;
var picReceiverConnectionStage = 0;
var deviceIPAddress = ""
var cameraIPAddress = ""
/** Subnet prefix of the network the camera was last found on; the camera's own hotspot is 192.168.54.x. */
var cameraSubnet = "192.168.54."
val imagesPerRequest = 21
var deviceUUID = "4D454930-0100-1000-8001-"
var cameraMode = ""
var cameraName = "" //camera model, used as the download folder name

/** Download folder under DCIM: the camera model name, or "Lumix" if it couldn't be read. */
fun downloadFolder(): String = cameraName.ifEmpty { "Lumix" }

/** Reads the camera model (e.g. DMC-G85) from the capability info; leaves the name empty on failure. */
fun readCameraName() {
    try {
        val text = String(readBytesWithTimeout("http://$cameraIPAddress:80/cam.cgi?mode=getinfo&type=capability"))
        println("Capability info: $text")
        for (tag in listOf("model_name", "modelname", "productname", "product_name")) {
            val m = Regex("<$tag>([^<]+)</$tag>", RegexOption.IGNORE_CASE).find(text) ?: continue
            val name = m.groupValues[1].trim().replace(Regex("[^A-Za-z0-9_\\- ]"), "").trim()
            if (name.isNotEmpty()) { cameraName = name; return }
        }
    } catch (e: Exception) {
        println("Unable to read camera name: $e")
    }
}

suspend fun doKeepAlive() {
    while(true) {
        try {
            val url = URL("http://$cameraIPAddress:80/cam.cgi?mode=getstate")
//            val con = url.openConnection() as HttpURLConnection
//            delay(100);
//            if (con.responseCode != 200) {
//                println("Keepalive Failed with Message: " + con.responseMessage)
//            }
            val text = url.readText()
            cameraMode = text.substring(text.indexOf("<cammode>") + 9, text.indexOf("</cammode>"))
            CameraStatus.update(text)
//            con.disconnect();
            delay(500)
        } catch(e: Exception) {
            println("Keepalive failed catastrophically: $e")
            requestedPages = -1
            picReceiverConnectionStage = 0
            cameraIPAddress = ""
            deviceIPAddress = ""
            break
        }
    }
}

suspend fun getCameraIntoPlaybackMode() = getCameraIntoMode("playmode")

/** Discovers and pairs with the camera and puts it into [mode] ("playmode" or "recmode"). */
suspend fun getCameraIntoMode(mode: String) {
    GlobalScope.launch { ackDiscoveryPackets() } //Discover the camera
    while(cameraIPAddress == "") { delay(100) } //suspends, so the connection attempt can be cancelled
    println("Pairing and connecting")
    withContext(Dispatchers.IO) {
        var url = URL("http://$cameraIPAddress:80/cam.cgi?mode=accctrl&type=req_acc&value=0&value2=Shutterlink")
        var con = url.openConnection() as HttpURLConnection
        delay(250);
        println("First Request: " + con.responseMessage)
        con.disconnect();

        url = URL("http://$cameraIPAddress:80/cam.cgi?mode=getsetting&type=pa")
        con = url.openConnection() as HttpURLConnection
        delay(250);
        println("Second Request: " + con.responseMessage)
        con.disconnect();

        url = URL("http://$cameraIPAddress:80/cam.cgi?mode=camcmd&value=$mode")
        con = url.openConnection() as HttpURLConnection
        delay(250);
        println("Third Request: " + con.responseMessage)
        con.disconnect();
    }
    GlobalScope.launch { doKeepAlive() }
}

suspend fun getAvailablePictures() {
    getCameraIntoPlaybackMode() //first get the camera ready
    withContext(Dispatchers.IO) {
        readCameraName()
        println("Requesting Available Images")
        val url = URL("http://$cameraIPAddress:60606/Server0/CDS_control")
        val con = url.openConnection() as HttpURLConnection
        con.requestMethod = "POST"  // optional default is GET
        con.setRequestProperty("Content-Type", "text/xml");
        con.setRequestProperty(
            "SOAPACTION",
            "urn:schemas-upnp-org:service:ContentDirectory:1#Browse"
        );
        con.doOutput = true;
        con.outputStream.use { os ->
            val body =
                "<?xml version=\"1.0\" encoding=\"utf-8\"?><s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body><u:Browse xmlns:u=\"urn:schemas-upnp-org:service:ContentDirectory:1\" xmlns:pana=\"urn:schemas-panasonic-com:pana\"><ObjectID>0</ObjectID><BrowseFlag>BrowseDirectChildren</BrowseFlag><Filter>*</Filter><StartingIndex>0</StartingIndex><RequestedCount>15</RequestedCount><SortCriteria></SortCriteria><pana:X_FromCP>Shutterlink</pana:X_FromCP></u:Browse></s:Body></s:Envelope>".toByteArray(
                    Charsets.UTF_8
                )
            os.write(body, 0, body.size)
        }
        val data = con.inputStream.bufferedReader().readText();
        numPicsOnCamera = data.substring(data.indexOf("<TotalMatches>") + 14, data.indexOf("</TotalMatches>")).toInt(); //there are x number of pictures on the camera
        curIndex = numPicsOnCamera;
        println("There are $numPicsOnCamera available on the camera")
        requestedPages = 0;
    }
}

const val CAMERA_TIMEOUT_MS = 8000
const val THUMBNAIL_PAUSE_MS = 50L

/** Like URL.readBytes() but a stalled camera raises an exception instead of blocking forever. */
fun readBytesWithTimeout(address: String): ByteArray {
    val con = URL(address).openConnection() as HttpURLConnection
    con.connectTimeout = CAMERA_TIMEOUT_MS
    con.readTimeout = CAMERA_TIMEOUT_MS
    try {
        return con.inputStream.use { it.readBytes() }
    } finally {
        con.disconnect()
    }
}

/**
 * Loads one page of [imagesPerRequest] thumbnails. Page 0 holds the newest pictures; grid index
 * 0 is the newest picture. Thumbnails already in the app cache are not downloaded again.
 * [onLoaded] receives the grid index and cached file name of each thumbnail.
 */
suspend fun loadThumbnailPage(context: Context, page: Int, onLoaded: (Int, String) -> Unit) = withContext(Dispatchers.IO) {
    val firstGridIndex = page * imagesPerRequest
    val count = minOf(imagesPerRequest, numPicsOnCamera - firstGridIndex)
    if (count <= 0) return@withContext
    val startingIndex = numPicsOnCamera - firstGridIndex - count //camera index is oldest first
    println("Requesting page $page: start $startingIndex, count $count")
    val url = URL("http://$cameraIPAddress:60606/Server0/CDS_control")
    val con = url.openConnection() as HttpURLConnection
    con.connectTimeout = CAMERA_TIMEOUT_MS
    con.readTimeout = CAMERA_TIMEOUT_MS
    try {
        con.requestMethod = "POST"
        con.setRequestProperty("Content-Type", "text/xml");
        con.setRequestProperty("SOAPACTION", "urn:schemas-upnp-org:service:ContentDirectory:1#Browse");
        con.doOutput = true;
        con.outputStream.use { os ->
            val body = "<?xml version=\"1.0\" encoding=\"utf-8\"?><s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body><u:Browse xmlns:u=\"urn:schemas-upnp-org:service:ContentDirectory:1\" xmlns:pana=\"urn:schemas-panasonic-com:pana\"><ObjectID>0</ObjectID><BrowseFlag>BrowseDirectChildren</BrowseFlag><Filter>*</Filter><StartingIndex>$startingIndex</StartingIndex><RequestedCount>$count</RequestedCount><SortCriteria></SortCriteria><pana:X_FromCP>Shutterlink</pana:X_FromCP></u:Browse></s:Body></s:Envelope>".toByteArray(Charsets.UTF_8)
            os.write(body, 0, body.size)
        }
        val data = con.inputStream.bufferedReader().readText();
        val picURLs = Regex("http://\\d{2,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}:\\d+/\\w+\\.JPG").findAll(data).map { m -> m.value }.filter { it.contains("/DT") }.toList()
        //the camera lists oldest first; reverse so grid index 0 is the newest
        picURLs.reversed().forEachIndexed { i, pic ->
            val filename = pic.substring(pic.lastIndexOf("/") + 1)
            val cached = File(context.cacheDir, filename)
            if (!cached.exists()) {
                val tempFile = File.createTempFile(filename, null, context.cacheDir);
                tempFile.appendBytes(readBytesWithTimeout(pic))
                tempFile.renameTo(cached)
                delay(THUMBNAIL_PAUSE_MS) //go easy on the camera
            }
            onLoaded(firstGridIndex + i, filename)
        }
    } finally {
        con.disconnect()
    }
}

suspend fun downloadHQImage(path: String, ctx: Context, downloadDialogVisible: (Boolean) -> Unit, downloadProgress: (Float) -> Unit): Uri {
    downloadDialogVisible(true)
    val fileName = "DO" + path.substring(2);
    println(fileName);
    var url = URL("http://$cameraIPAddress:50001/$fileName");
//    var con = url.openConnection() as HttpURLConnection
//    val fileSize = con.getHeaderField("X-FILE_SIZE").toInt()
    var imageData = "".toByteArray()
    var isVideo = false
    try {
        imageData = url.readBytes()
    } catch(e: FileNotFoundException) {
        url = URL("http://$cameraIPAddress:50001/${fileName.substring(0, fileName.length - 3) + "mp4"}");
        imageData = url.readBytes()
        isVideo = true
    }
    val resolver = ctx.contentResolver;
    val info = ContentValues();
    // Fill in the name/path/type BEFORE inserting, otherwise MediaStore picks its own name and folder
    if(isVideo) {
        info.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName.substring(0, fileName.length - 3) + "mp4");
        info.put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4");
    } else {
        info.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
        info.put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg");
    }
    info.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DCIM + File.separator + downloadFolder());
    val imageUri = resolver.insert(
        if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
        info
    );
    val os = resolver.openOutputStream(imageUri!!);
    if (os != null) {
        os.write(imageData)
        os.close()
    }
    downloadDialogVisible(false)
    return imageUri
}

suspend fun constantlyAdvertiseSSDP(socket: MulticastSocket) {
    while(picReceiverConnectionStage < 4 && !socket.isClosed) {
        try { //the send fails while the phone is off the camera's network; keep trying instead of crashing
            val bytes = ("M-SEARCH * HTTP/1.1\r\n" +
                    "HOST: 239.255.255.250:1900\r\n" +
                    "MAN: \"ssdp:discover\"\r\n" +
                    "MX: 2\r\n" +
                    "ST: urn:schemas-upnp-org:device:MediaServer:1\r\n" +
                    "\r\n").toByteArray(Charsets.UTF_8)
            val advPacket =
                DatagramPacket(bytes, bytes.size, InetAddress.getByName("239.255.255.250"), 1900)
            socket.send(advPacket)

            advertiseSSDPPacket(
                "NOTIFY * HTTP/1.1\r\n" +
                        "HOST: 239.255.255.250:1900\r\n" +
                        "CACHE-CONTROL: max-age=1800\r\n" +
                        "LOCATION: http://$deviceIPAddress:49152/dms/ddd.xml\r\n" +
                        "NT: uuid:$deviceUUID\r\n" +
                        "NTS: ssdp:alive\r\n" +
                        "SERVER: Shutterlink/1.0/1\r\n" +
                        "USN: uuid:$deviceUUID\r\n" +
                        "\r\n", socket
            )

            advertiseSSDPPacket(
                "NOTIFY * HTTP/1.1\r\n" +
                        "HOST: 239.255.255.250:1900\r\n" +
                        "CACHE-CONTROL: max-age=1800\r\n" +
                        "LOCATION: http://$deviceIPAddress:49152/dms/ddd.xml\r\n" +
                        "NT: upnp:rootdevice\r\n" +
                        "NTS: ssdp:alive\r\n" +
                        "SERVER: Shutterlink/1.0/1\r\n" +
                        "USN: uuid:$deviceUUID::upnp:rootdevice\r\n" +
                        "\r\n", socket
            )

            advertiseSSDPPacket(
                "NOTIFY * HTTP/1.1\r\n" +
                        "HOST: 239.255.255.250:1900\r\n" +
                        "CACHE-CONTROL: max-age=1800\r\n" +
                        "LOCATION: http://$deviceIPAddress:49152/dms/ddd.xml\r\n" +
                        "NT: urn:schemas-upnp-org:device:MediaServer:1\r\n" +
                        "NTS: ssdp:alive\r\n" +
                        "SERVER: Shutterlink/1.0/1\r\n" +
                        "USN: uuid:$deviceUUID::urn:schemas-upnp-org:device:MediaServer:1\r\n" +
                        "\r\n", socket
            )

            advertiseSSDPPacket(
                "NOTIFY * HTTP/1.1\r\n" +
                        "HOST: 239.255.255.250:1900\r\n" +
                        "CACHE-CONTROL: max-age=1800\r\n" +
                        "LOCATION: http://$deviceIPAddress:49152/dms/ddd.xml\r\n" +
                        "NT: urn:schemas-upnp-org:service:ContentDirectory:1\r\n" +
                        "NTS: ssdp:alive\r\n" +
                        "SERVER: Shutterlink/1.0/1\r\n" +
                        "USN: uuid:$deviceUUID::urn:schemas-upnp-org:service:ContentDirectory:1\r\n" +
                        "\r\n", socket
            )

            advertiseSSDPPacket(
                "NOTIFY * HTTP/1.1\r\n" +
                        "HOST: 239.255.255.250:1900\r\n" +
                        "CACHE-CONTROL: max-age=1800\r\n" +
                        "LOCATION: http://$deviceIPAddress:49152/dms/ddd.xml\r\n" +
                        "NT: urn:schemas-upnp-org:service:ConnectionManager:1\r\n" +
                        "NTS: ssdp:alive\r\n" +
                        "SERVER: Shutterlink/1.0/1\r\n" +
                        "USN: uuid:$deviceUUID::urn:schemas-upnp-org:service:ConnectionManager:1\r\n" +
                        "\r\n", socket
            )
        } catch (e: java.io.IOException) {
            if (socket.isClosed) break
            println("SSDP send failed, will retry: $e")
        }
        delay(4000)
    }
}

suspend fun advertiseSSDPPacket(data: String, socket: MulticastSocket) {
    val bytes = data.toByteArray(Charsets.UTF_8)
    val packet = DatagramPacket(bytes, bytes.size)
    packet.address = InetAddress.getByName("239.255.255.250")
    packet.port = 1900
    socket.send(packet)
}

suspend fun ackDiscoveryPackets() {
    var gotRequest = false
    var senderPort = -1
    val listenSocket = MulticastSocket(1900)
    trackReceiverSocket(listenSocket)
    val group = InetAddress.getByName("239.255.255.250")
    // Send and receive on the Wi-Fi interface. The camera's network has no internet, so Android keeps
    // mobile data as the default route and an unbound multicast socket sends over that instead.
    if (deviceIPAddress.isEmpty()) getIPAddress()
    val wifiInterface = Collections.list(NetworkInterface.getNetworkInterfaces())
        .firstOrNull { ni -> ni.inetAddresses.toList().any { it.hostAddress == deviceIPAddress } }
    if (wifiInterface != null) {
        listenSocket.networkInterface = wifiInterface
        listenSocket.joinGroup(java.net.InetSocketAddress(group, 1900), wifiInterface)
        println("SSDP bound to ${wifiInterface.name} ($deviceIPAddress)")
    } else {
        listenSocket.joinGroup(group)
        println("SSDP: no interface found for $deviceIPAddress, using the default route")
    }

    GlobalScope.launch { constantlyAdvertiseSSDP(listenSocket) }

    while(!gotRequest) {
        var receivedData = ByteArray(255)
        var receivedPacket = DatagramPacket(receivedData, 255)
        try {
            listenSocket.receive(receivedPacket)
        } catch (e: java.io.IOException) {
            if (listenSocket.isClosed) return //closed by stopReceiver()
            println("SSDP receive failed, will retry: $e")
            delay(1000)
            continue
        }
        if(receivedPacket.address == InetAddress.getByName(deviceIPAddress)) {
            continue
        }
        val gotText = receivedPacket.data.toString(Charsets.UTF_8)
        println("SSDP packet from ${receivedPacket.address.hostAddress}:${receivedPacket.port}: " + gotText.lineSequence().filter { it.isNotBlank() && !it.startsWith("\u0000") }.take(6).joinToString(" | "))
//        if(gotText.startsWith("M-SEARCH")) {
//            senderPort = receivedPacket.port
////            gotRequest = true;
//            sendUDPPacket("HTTP/1.1 200 OK\r\n" +
//                    "CACHE-CONTROL: max-age=1800\r\n" +
//                    "EXT: \r\n" +
//                    "LOCATION: http://$deviceIPAddress:49152/dms/ddd.xml\r\n" +
//                    "SERVER: Shutterlink/1.0/1\r\n" +
//                    "ST: urn:schemas-upnp-org:device:MediaServer:1\r\n" +
//                    "USN: uuid:$deviceUUID::urn:schemas-upnp-org:device:MediaServer:1\r\n" +
//                    "\r\n", "$cameraIPAddress", senderPort)
//            println("ACKed a request for directory")
//            gotRequest = true
////            picReceiverConnectionStage = 1
//        } else
        if (gotText.startsWith("HTTP/1.1 200 OK")) {
            gotRequest = true;
            println("Got an OK from the camera")
            cameraIPAddress = receivedPacket.address.hostAddress!!
            cameraSubnet = cameraIPAddress.substringBeforeLast('.') + "."
        }
    }
    runCatching { if (wifiInterface != null) listenSocket.leaveGroup(java.net.InetSocketAddress(group, 1900), wifiInterface) else listenSocket.leaveGroup(group) }
}

fun getContentLengthFromStream(ins: InputStream): Int {
    fun next(): Byte {
        val b = ins.read()
        if (b < 0) throw java.io.EOFException("connection closed in the middle of a transfer")
        return b.toByte()
    }
    var buf: List<Byte> = List<Byte>(0) {'a'.code.toByte()}
    buf += next()
    buf += next()
    while(buf[buf.size-2] != '\r'.code.toByte() && buf[buf.size-1] != '\n'.code.toByte()) {
        buf += next()
    }
    return buf.dropLast(2).toByteArray().decodeToString().toInt(16)
}

// --- Background-link receiver lifecycle -------------------------------------------------
// The servers live in GlobalScope, so they outlive the Activity (rotation recreates it). They are
// tracked here so that pressing Connect again, or leaving the mode, closes the old ones first
// instead of failing with "Address already in use".
private val receiverLock = Any()
private var receiverSockets = ArrayList<java.io.Closeable>()
@Volatile private var receiverGeneration = 0

private fun trackReceiverSocket(socket: java.io.Closeable) = synchronized(receiverLock) { receiverSockets.add(socket) }

private fun openReceiverServer(port: Int): ServerSocket {
    val ss = ServerSocket()
    ss.reuseAddress = true
    ss.bind(java.net.InetSocketAddress(port))
    trackReceiverSocket(ss)
    return ss
}

private var multicastLock: android.net.wifi.WifiManager.MulticastLock? = null

/** Android drops incoming multicast (the camera's SSDP search) on Wi-Fi unless a lock is held. */
private fun acquireMulticastLock(ctx: Context) = synchronized(receiverLock) {
    if (multicastLock?.isHeld == true) return@synchronized
    val wifi = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager
    multicastLock = wifi.createMulticastLock("shutterlink-ssdp").also { it.setReferenceCounted(false); it.acquire() }
}

/** Closes the receiver's sockets (which ends their loops) and forgets the connection stage. */
fun stopReceiver() {
    synchronized(receiverLock) {
        receiverGeneration++
        receiverSockets.forEach { runCatching { it.close() } }
        receiverSockets.clear()
        runCatching { multicastLock?.takeIf { it.isHeld }?.release() }
    }
    picReceiverConnectionStage = 0
}

suspend fun imageServer(ctx: Context) {
    val ss = openReceiverServer(49153)
    while(currentCoroutineContext().isActive) {
        val socket = try { ss.accept() } catch (e: java.io.IOException) { break } //closed by stopReceiver()
        if(socket.inetAddress.hostAddress != cameraIPAddress || !socket.inetAddress.isSiteLocalAddress) {
            socket.close()
            continue
        }
        try {
            socket.soTimeout = 30000
            handleImageUpload(ctx, socket)
        } catch (e: Exception) {
            println("Image upload failed: $e")
        } finally {
            if (LinkState.phase == LinkPhase.Receiving) LinkState.set(LinkPhase.Ready, READY_MESSAGE)
            runCatching { socket.close() }
        }
    }
}

/** A picture the camera announced with CreateObject and is about to upload (name and size if known). */
private class PendingUpload(val name: String, val size: Long)
private val pendingUploads = ArrayDeque<PendingUpload>()

private fun linkFolder(): String = downloadFolder()

/** True if a picture with this name is already in the link's folder. */
private fun alreadySaved(ctx: Context, fileName: String): Boolean =
    ctx.contentResolver.query(
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
        arrayOf(MediaStore.MediaColumns._ID),
        "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
        arrayOf(fileName, "DCIM/${linkFolder()}/%"),
        null
    )?.use { it.moveToFirst() } ?: false

private fun handleImageUpload(ctx: Context, socket: java.net.Socket) {
    val out = socket.getOutputStream()
    val input = socket.getInputStream()
    var s = ""
    while (!s.endsWith("\r\n\r\n")) {
        val c = input.read()
        if (c < 0) throw java.io.EOFException("camera closed the connection")
        s += c.toChar()
    }
    println("Processing incoming image: \n$s")
    val pending = synchronized(pendingUploads) { pendingUploads.removeFirstOrNull() }
    val fileName = (pending?.name ?: System.currentTimeMillis().toString()) + ".JPG"
    val total = pending?.size
        ?: Regex("(?i)content-length:\\s*(\\d+)").find(s)?.groupValues?.get(1)?.toLongOrNull()
        ?: -1L
    LinkState.startReceiving(fileName, total)
    out.write(
        ("HTTP/1.1 100 Continue\r\n" +
                "Content-Length: 0\r\n\r\n").toByteArray(Charsets.UTF_8)
    )
    out.flush()

    val resolver = ctx.contentResolver
    val duplicate = alreadySaved(ctx, fileName)
    val info = ContentValues()
    info.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
    info.put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
    info.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DCIM + File.separator + linkFolder())
    info.put(MediaStore.MediaColumns.IS_PENDING, 1) //hidden from the gallery until complete
    val imageUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, info)
        ?: throw java.io.IOException("could not create $fileName in the gallery")
    var received = 0L
    try {
        resolver.openOutputStream(imageUri)!!.use { os ->
            var toRead = getContentLengthFromStream(input)
            while (toRead > 0) {
                val dataChunk = input.readNBytes(toRead)
                os.write(dataChunk)
                received += dataChunk.size
                LinkState.progress(received)
                input.skip(2) //skips the \r\n at the end of the chunk
                toRead = getContentLengthFromStream(input)
            }
        }
    } catch (e: Exception) {
        println("ERROR receiving $fileName: $e")
        runCatching { resolver.delete(imageUri, null, null) } //don't leave a half picture behind
        LinkState.finishReceiving(ReceivedPicture(fileName, null, System.currentTimeMillis(), received, error = e.message ?: e.toString()))
        throw e
    }
    resolver.update(imageUri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
    LinkState.finishReceiving(
        ReceivedPicture(
            fileName, imageUri, System.currentTimeMillis(), received,
            note = if (duplicate) "A picture with this name already existed; saved as a new copy" else null
        )
    )
    out.write(
        ("HTTP/1.1 200 OK\r\n" +
                "Content-Length: 0\r\n\r\n").toByteArray(Charsets.UTF_8)
    )
    out.flush()
}

suspend fun listenForControlRequests(ctx: Context) {
    val ss = openReceiverServer(49152)
    while(currentCoroutineContext().isActive) {
        val socket = try { ss.accept() } catch (e: java.io.IOException) { break } //closed by stopReceiver()
        try {
            socket.soTimeout = 15000
            handleControlRequest(socket)
        } catch (e: Exception) {
            println("Control request failed: $e")
        } finally {
            runCatching { socket.close() }
        }
    }
}

private fun handleControlRequest(socket: java.net.Socket) {
        cameraIPAddress = socket.inetAddress.hostAddress!! //the camera contacting us is the authority on its address
        cameraSubnet = cameraIPAddress.substringBeforeLast('.') + "."
        var request = ""
        var s = "empty"
        val streamReader = BufferedReader(InputStreamReader(socket.getInputStream()))
        while(s != "") {
            s = streamReader.readLine() ?: break
            request += s + "\n"
        }
        println("Server got request from ${socket.inetAddress.hostAddress}: $request")
        val writer = PrintWriter(socket.getOutputStream())
        if(request.startsWith("GET /dms/ddd.xml")) {
            val toSend  = "<?xml version=\"1.0\"?>\r\n" +
                    "  <root xmlns=\"urn:schemas-upnp-org:device-1-0\" xmlns:vli=\"urn:schemas-panasonic-com:vli\">\r\n" +
                    "  <specVersion><major>1</major><minor>0</minor></specVersion>\r\n" +
                    "  <device>\r\n" +
                    "    <deviceType>urn:schemas-upnp-org:device:MediaServer:1</deviceType>\r\n" +
                    "    <friendlyName>Shutterlink</friendlyName>\r\n" +
                    "    <manufacturer>Panasonic</manufacturer>\r\n" +
                    "    <modelName>LUMIX_UP_SERVER_SMP</modelName>\r\n" +
                    "    <modelNumber>1.00</modelNumber>\r\n" +
                    "    <UDN>uuid:$deviceUUID</UDN>\r\n" +
                    "    <dlna:X_DLNADOC xmlns:dlna=\"urn:schemas-dlna-org:device-1-0\">DMS-1.50</dlna:X_DLNADOC>\r\n" +
                    "    <dlna:X_DLNACAP xmlns:dlna=\"urn:schemas-dlna-org:device-1-0\">image-upload</dlna:X_DLNACAP>\r\n" +
                    "    <serviceList>\r\n" +
                    "      <service>\r\n" +
                    "        <serviceType>urn:schemas-upnp-org:service:ContentDirectory:1</serviceType>\r\n" +
                    "        <serviceId>urn:upnp-org:serviceId:ContentDirectory</serviceId>\r\n" +
                    "        <SCPDURL>/dms/sdd_0.xml</SCPDURL>\r\n" +
                    "        <controlURL>/dms/control_0</controlURL>\r\n" +
                    "        <eventSubURL>/dms/event_0</eventSubURL>\r\n" +
                    "      </service>\r\n" +
                    "    </serviceList>\r\n" +
                    "  </device>\r\n" +
                    "</root>"
            writer.write("HTTP/1.1 200 OK\r\n" +
                    "CONTENT-LANGUAGE: ja\r\n" +
                    "CONTENT-LENGTH: ${toSend.toByteArray(Charsets.UTF_8).size}\r\n" +
                    "Content-Type: text/xml; charset=\"utf-8\"\r\n" +
                    "SERVER: Shutterlink/1.0/1\r\n" +
                    "CONNECTION: close\r\n" +
                    "\r\n" +
                    toSend
            )
            writer.flush()
//            socket.getOutputStream().flush()
        } else if (request.startsWith("POST /dms/control_0")) {
            var intent = Regex("SOAPACTION: .+\"").find(request)!!.value
            intent = intent.substring(intent.indexOf("#") + 1)

            if(intent == "X_GetDLNAUploadProfiles\"") {
                val toSend =
                    "<?xml version=\"1.0\" encoding=\"utf-8\"?>\r\n" +
                            "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">\r\n" +
                            " <s:Body>\r\n" +
                            "  <u:X_GetDLNAUploadProfilesResponse xmlns:u=\"urn:schemas-upnp-org:service:ContentDirectory:1\">\r\n" +
                            "   <SupportedUploadProfiles>JPEG_LRG</SupportedUploadProfiles>\r\n" +
                            "  </u:X_GetDLNAUploadProfilesResponse>\r\n" +
                            " </s:Body>\r\n" +
                            "</s:Envelope>"

                writer.write(
                    "HTTP/1.1 200 OK\r\n" +
                            "CONTENT-LENGTH: ${toSend.toByteArray(Charsets.UTF_8).size}\r\n" +
                            "Content-Type: text/xml; charset=\"utf-8\"\r\n" +
                            "EXT:\r\n" +
                            "SERVER: Shutterlink/1.0/1\r\n" +
                            "CONNECTION: close\r\n" +
                            "\r\n" +
                            toSend
                )
                writer.flush()
                picReceiverConnectionStage = 4
                if (LinkState.phase != LinkPhase.Receiving) LinkState.set(LinkPhase.Ready, READY_MESSAGE)
            } else if (intent == "CreateObject\"") {
                s = "empty"
                while(s != "</s:Envelope>") { //this part looks better if you don't look at it....
                    s = streamReader.readLine() ?: break
                    request += s + "\n"
                }
                var imageName = Regex("&lt;dc:title&gt;\\w+&lt;/dc:title&gt;").find(request)!!.value
                imageName = imageName.substring(16, imageName.length - 17)
                println(imageName)
                val announcedSize = Regex("size=(?:&quot;|\")(\\d+)").find(request)?.groupValues?.get(1)?.toLongOrNull() ?: -1L
                synchronized(pendingUploads) { pendingUploads.addLast(PendingUpload(imageName, announcedSize)) }

                val toSend =
                    "<?xml version=\"1.0\" encoding=\"utf-8\"?>\r\n" +
                            "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">\r\n" +
                            " <s:Body>\r\n" +
                            "  <u:CreateObjectResponse xmlns:u=\"urn:schemas-upnp-org:service:ContentDirectory:1\">\r\n" +
                            "   <ObjectID>1-media-i</ObjectID>\r\n" +
                            "   <Result>&lt;DIDL-Lite xmlns:dc=&quot;http://purl.org/dc/elements/1.1/&quot; xmlns:upnp=&quot;urn:schemas-upnp-org:metadata-1-0/upnp/&quot; xmlns=&quot;urn:schemas-upnporg:metadata-1-0/DIDL-Lite&quot;&gt;&lt;item id=&quot;1-media-i&quot; parentID=&quot;i&quot; restricted=&quot;0&quot;&gt;&lt;dc:title&gt;$imageName&lt;/dc:title&gt;&lt;res importUri=&quot;http://$deviceIPAddress:49153/MEDIA-027-i-1&quot; protocolInfo=&quot;*:*:image/jpeg:DLNA.ORG_PN=JPEG_LRG;DLNA.ORG_CI=0&quot;/&gt;&lt;upnp:class&gt;object.item.imageItem&lt;/upnp:class&gt;&lt;/item&gt;&lt;/DIDL-Lite&gt;</Result>\r\n" +
                            "  </u:CreateObjectResponse>\r\n" +
                            " </s:Body>\r\n" +
                            "</s:Envelope>"

                writer.write("HTTP/1.1 200 OK\r\n" +
                        "CONTENT-LENGTH: ${toSend.toByteArray(Charsets.UTF_8).size}\r\n" +
                        "Content-Type: text/xml; charset=\"utf-8\"\r\n" +
                        "EXT:\r\n" +
                        "SERVER: Shutterlink/1.0/1\r\n" +
                        "CONNECTION: close\r\n" +
                        "\r\n" + toSend)
                writer.flush()
            }


        }
}

/** Finds this phone's address on the local network; false if there is none (not on Wi-Fi). */
fun getIPAddress(): Boolean {
    var addresses = List<InetAddress>(0) {InetAddress.getByName("127.0.0.1")}
    Collections.list(NetworkInterface.getNetworkInterfaces()).filter { net -> !net.isPointToPoint() }.forEach{it -> addresses += it.inetAddresses.toList().filter {add->add.isSiteLocalAddress} }
    addresses.forEach { it->println(it) }
    if(addresses.isEmpty()) return false
    if(addresses.size > 1) { //Can happen if the user has just transitioned to the camera wifi, or if they somehow have more than one [non-P2P] network connection (like with an ethernet dongle or something)
        if(addresses.filter {add->add.hostAddress.startsWith("192.168.54.")}.size > 0) { //both cameras I have use this subnet for their hotspot, so I'm hopeful that it's consistent.
            deviceIPAddress = addresses.filter {add->add.hostAddress.startsWith("192.168.54")}[0].hostAddress!!
        } else {
            deviceIPAddress = addresses[0].hostAddress!!
        }
    } else {
        deviceIPAddress = addresses[0].hostAddress!!
    }
    return true
}

/**
 * Starts the background-link servers and pairs with the camera, reporting progress through
 * [LinkState]. [deviceIPAddress] must already be set. Returns false if it was stopped meanwhile.
 */
suspend fun startReceiverSession(ctx: Context): Boolean {
    stopReceiver() //close servers left over from an earlier attempt (Connect pressed twice, rotation)
    val generation = receiverGeneration
    synchronized(pendingUploads) { pendingUploads.clear() }
    acquireMulticastLock(ctx)
    LinkState.set(LinkPhase.SearchingCamera, "Searching for camera...")
    GlobalScope.launch { listenForControlRequests(ctx) }
    GlobalScope.launch { imageServer(ctx) }
    GlobalScope.launch { ackDiscoveryPackets() }
    while(cameraIPAddress == "") {
        if (generation != receiverGeneration) return false //stopped or restarted meanwhile
        delay(100)
    }
    LinkState.set(LinkPhase.Pairing, "Camera found. Pairing - check the camera.")
    try {
        withContext(Dispatchers.IO) {
            val con = URL("http://$cameraIPAddress:80/cam.cgi?mode=accctrl&type=req_acc&value=0&value2=Shutterlink").openConnection() as HttpURLConnection
            con.connectTimeout = CAMERA_TIMEOUT_MS
            con.readTimeout = CAMERA_TIMEOUT_MS
            delay(125);
            println("Sent Pairing Request to Camera: " + con.responseMessage)
            con.disconnect();
        }
    } catch(e: Exception) {
        println("Failed to send control request: \n$e")
    }
    if (generation != receiverGeneration) return false
    if (picReceiverConnectionStage < 4) {
        LinkState.set(LinkPhase.WaitingForCamera, "Paired. On the camera, choose Shutterlink as the destination.")
    }
    if (cameraName.isEmpty()) { //the folder for received pictures is named after the camera, if it will tell us
        withContext(Dispatchers.IO) { readCameraName() }
    }
    return true
}

/** Sends a camera command (`camcmd`) and returns whether the camera acknowledged it. */
fun sendCameraCommand(value: String): Boolean = try {
    val con = URL("http://$cameraIPAddress:80/cam.cgi?mode=camcmd&value=$value").openConnection() as HttpURLConnection
    con.connectTimeout = CAMERA_TIMEOUT_MS
    con.readTimeout = CAMERA_TIMEOUT_MS
    val reply = con.inputStream.bufferedReader().readText()
    con.disconnect()
    println("Camera command $value: $reply")
    reply.contains("<result>ok</result>")
} catch (e: Exception) {
    println("Camera command $value failed: $e")
    false
}

/** The live view size the camera streams (`vga` or `qvga`), or null if it did not answer. */
suspend fun readLiveViewSize(): String? = withContext(Dispatchers.IO) {
    try {
        val con = URL("http://$cameraIPAddress:80/cam.cgi?mode=getsetting&type=liveviewsize").openConnection() as HttpURLConnection
        con.connectTimeout = CAMERA_TIMEOUT_MS
        con.readTimeout = CAMERA_TIMEOUT_MS
        val reply = con.inputStream.bufferedReader().readText().also { con.disconnect() }
        Regex("liveviewsize=\"(\\w+)\"").find(reply)?.groupValues?.get(1)
    } catch (e: Exception) { null }
}

/** Sets the live view size (`vga` or `qvga`); the camera takes effect on the next stream. Returns whether it accepted. */
suspend fun setLiveViewSize(size: String): Boolean = withContext(Dispatchers.IO) {
    try {
        val con = URL("http://$cameraIPAddress:80/cam.cgi?mode=setsetting&type=liveviewsize&value=$size").openConnection() as HttpURLConnection
        con.connectTimeout = CAMERA_TIMEOUT_MS
        con.readTimeout = CAMERA_TIMEOUT_MS
        val reply = con.inputStream.bufferedReader().readText().also { con.disconnect() }
        println("Live view size $size: $reply")
        reply.contains("<result>ok</result>")
    } catch (e: Exception) { println("Live view size $size failed: $e"); false }
}

/**
 * The lens's focal length range in 35 mm equivalent mm, from `getinfo&type=lens` (fields 8 and 9:
 * maximum then minimum; the maximum doubles in the camera's extended zoom mode). Null if unavailable.
 */
suspend fun readZoomRange(): Pair<Int, Int>? = withContext(Dispatchers.IO) {
    try {
        val con = URL("http://$cameraIPAddress:80/cam.cgi?mode=getinfo&type=lens").openConnection() as HttpURLConnection
        con.connectTimeout = CAMERA_TIMEOUT_MS
        con.readTimeout = CAMERA_TIMEOUT_MS
        val fields = con.inputStream.bufferedReader().readText().trim().also { con.disconnect() }.split(',')
        val max = fields.getOrNull(7)?.toIntOrNull()
        val min = fields.getOrNull(8)?.toIntOrNull()
        if (min != null && max != null && min in 1 until max) min to max else null
    } catch (e: Exception) { null }
}

/** Switches the camera between record ("recmode") and playback ("playmode") if it is not there already. */
fun switchCameraMode(target: String) {
    val wanted = if (target == "recmode") "rec" else "play"
    if (cameraMode != wanted) sendCameraCommand(target)
}

fun captureImage() {
    if(cameraMode != "rec") {
        try {
            var url = URL("http://$cameraIPAddress:80/cam.cgi?mode=camcmd&value=recmode")
            var con = url.openConnection() as HttpURLConnection
//        delay(125);
            println("Requesting record mode " + con.responseMessage)
            con.disconnect();
        } catch(e: Exception) {
            println("Failed to send control request: \n$e")
        }
    }
        try {
            var url = URL("http://$cameraIPAddress:80/cam.cgi?mode=camcmd&value=capture")
            var con = url.openConnection() as HttpURLConnection
//        delay(125);
            println("Asked camera to take a picture " + con.responseMessage)
            con.disconnect();
        } catch (e: Exception) {
            println("Failed to send control request: \n$e")
        }
}

suspend fun downloadThumbnail(context: Context, pic: String, downloadLocation: (String) -> Unit) {
    var url = URL("http://$cameraIPAddress:50001/$pic")
    val imageData = url.readBytes();
    val tempFile = File.createTempFile(pic, null, context.cacheDir);
    tempFile.appendBytes(imageData)
    tempFile.renameTo(File(context.cacheDir, pic))
    downloadLocation(pic)
}


const val BATCH_PAUSE_MS = 2000L //let the camera finish processing before the next picture

/** A picture on the camera: its thumbnail file name (DT*) and the date it was taken, if reported. */
data class CameraPicture(val thumbName: String, val date: LocalDate?)

/** Browses [count] items starting at the camera index [startingIndex] (oldest first). */
private fun browsePictures(startingIndex: Int, count: Int): List<CameraPicture> {
    val con = URL("http://$cameraIPAddress:60606/Server0/CDS_control").openConnection() as HttpURLConnection
    con.connectTimeout = CAMERA_TIMEOUT_MS
    con.readTimeout = CAMERA_TIMEOUT_MS
    try {
        con.requestMethod = "POST"
        con.setRequestProperty("Content-Type", "text/xml");
        con.setRequestProperty("SOAPACTION", "urn:schemas-upnp-org:service:ContentDirectory:1#Browse");
        con.doOutput = true;
        con.outputStream.use { os ->
            val body = "<?xml version=\"1.0\" encoding=\"utf-8\"?><s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body><u:Browse xmlns:u=\"urn:schemas-upnp-org:service:ContentDirectory:1\" xmlns:pana=\"urn:schemas-panasonic-com:pana\"><ObjectID>0</ObjectID><BrowseFlag>BrowseDirectChildren</BrowseFlag><Filter>*</Filter><StartingIndex>$startingIndex</StartingIndex><RequestedCount>$count</RequestedCount><SortCriteria></SortCriteria><pana:X_FromCP>Shutterlink</pana:X_FromCP></u:Browse></s:Body></s:Envelope>".toByteArray(Charsets.UTF_8)
            os.write(body, 0, body.size)
        }
        // The DIDL-Lite result is XML-escaped inside the SOAP response
        val data = con.inputStream.bufferedReader().readText()
            .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&amp;", "&")
        val urlRegex = Regex("http://\\d{2,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}:\\d+/(DT\\w+\\.JPG)")
        val dateRegex = Regex("<dc:date>\\s*(\\d{4}-\\d{2}-\\d{2})")
        return data.split("<item").drop(1).mapNotNull { item ->
            val name = urlRegex.find(item)?.groupValues?.get(1) ?: return@mapNotNull null
            val date = dateRegex.find(item)?.groupValues?.get(1)?.let { LocalDate.parse(it) }
            CameraPicture(name, date)
        } //oldest first, like the camera lists them
    } finally {
        con.disconnect()
    }
}

/** A temporarily downloaded preview image plus whatever the camera told us about the picture. */
data class PicturePreview(val file: File, val details: List<Pair<String, String>>)

/** HEAD request against the camera's media server; null if the file does not exist. */
private fun headFile(name: String): HttpURLConnection? {
    val con = URL("http://$cameraIPAddress:50001/$name").openConnection() as HttpURLConnection
    con.requestMethod = "HEAD"
    con.connectTimeout = CAMERA_TIMEOUT_MS
    con.readTimeout = CAMERA_TIMEOUT_MS
    if (con.responseCode != 200) { con.disconnect(); return null }
    return con
}

private fun formatBytes(bytes: Long): String =
    if (bytes >= 1_000_000) String.format(java.util.Locale.US, "%.1f MB", bytes / 1_000_000.0) else "${bytes / 1000} kB"

/** Camera and exposure details present in [exif], as label/value rows. */
internal fun exifDetails(exif: android.media.ExifInterface): List<Pair<String, String>> {
    val details = ArrayList<Pair<String, String>>()
    val model = listOfNotNull(
        exif.getAttribute(android.media.ExifInterface.TAG_MAKE),
        exif.getAttribute(android.media.ExifInterface.TAG_MODEL)
    ).joinToString(" ")
    if (model.isNotBlank()) details.add("Camera" to model)
    exif.getAttribute("LensModel")?.takeIf { it.isNotBlank() }?.let { details.add("Lens" to it) }
    val exposure = exif.getAttributeDouble(android.media.ExifInterface.TAG_EXPOSURE_TIME, 0.0)
    if (exposure > 0) details.add("Exposure" to if (exposure < 1) "1/${Math.round(1 / exposure)} s" else "$exposure s")
    val aperture = exif.getAttributeDouble(android.media.ExifInterface.TAG_F_NUMBER, 0.0)
    if (aperture > 0) details.add("Aperture" to String.format(java.util.Locale.US, "f/%.1f", aperture))
    exif.getAttribute(android.media.ExifInterface.TAG_ISO_SPEED_RATINGS)?.let { details.add("ISO" to it) }
    val focal = exif.getAttributeDouble(android.media.ExifInterface.TAG_FOCAL_LENGTH, 0.0)
    if (focal > 0) details.add("Focal length" to String.format(java.util.Locale.US, "%.0f mm", focal))
    val bias = exif.getAttributeDouble(android.media.ExifInterface.TAG_EXPOSURE_BIAS_VALUE, Double.NaN)
    if (!bias.isNaN()) details.add("Exposure comp." to String.format(java.util.Locale.US, "%+.1f EV", bias))
    return details
}

/** Details of a picture already saved on the phone: sizes, taken time and EXIF. */
suspend fun loadLocalDetails(ctx: Context, pic: ReceivedPicture): List<Pair<String, String>> = withContext(Dispatchers.IO) {
    val details = ArrayList<Pair<String, String>>()
    details.add("File" to pic.name)
    details.add("Received" to java.text.DateFormat.getDateTimeInstance().format(java.util.Date(pic.time)))
    details.add("Size" to formatBytes(pic.bytes))
    val uri = pic.uri ?: return@withContext details
    try {
        ctx.contentResolver.openInputStream(uri)?.use { ins ->
            val exif = android.media.ExifInterface(ins)
            exif.getAttribute(android.media.ExifInterface.TAG_DATETIME_ORIGINAL)?.let {
                details.add(2, "Taken" to it.take(10).replace(':', '-') + it.drop(10))
            }
            val w = exif.getAttributeInt(android.media.ExifInterface.TAG_IMAGE_WIDTH, 0).takeIf { it > 0 }
                ?: exif.getAttributeInt(android.media.ExifInterface.TAG_PIXEL_X_DIMENSION, 0)
            val h = exif.getAttributeInt(android.media.ExifInterface.TAG_IMAGE_LENGTH, 0).takeIf { it > 0 }
                ?: exif.getAttributeInt(android.media.ExifInterface.TAG_PIXEL_Y_DIMENSION, 0)
            if (w > 0 && h > 0) details.add("Dimensions" to "$w × $h")
            details.addAll(exifDetails(exif))
        }
    } catch (e: Exception) { println("Unable to read EXIF of ${pic.name}: $e") }
    details
}

/**
 * Downloads the small preview of a picture (DS*, or DL* on cameras that use that name) into the
 * app cache (wiped when the app stops) and collects the information available about it: the
 * recording time and file size from the camera's response headers, and the EXIF data in the preview.
 * [thumbName] is the grid thumbnail name (DT*.JPG).
 */
suspend fun loadPicturePreview(ctx: Context, thumbName: String): PicturePreview = withContext(Dispatchers.IO) {
    val rest = thumbName.substring(2) // e.g. 1110078.JPG
    var previewName = "DS$rest"
    val bytes = try {
        readBytesWithTimeout("http://$cameraIPAddress:50001/$previewName")
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        previewName = "DL$rest"
        readBytesWithTimeout("http://$cameraIPAddress:50001/$previewName")
    }
    val file = File(ctx.cacheDir, previewName)
    file.writeBytes(bytes)

    val details = ArrayList<Pair<String, String>>()
    val id = rest.substringBefore('.')
    details.add("Picture" to if (id.length == 7) id.take(3) + "-" + id.drop(3) else id)

    // Recording time: header of the thumbnail request (the original reports 0000-00-00)
    var taken: String? = null
    try {
        headFile(thumbName)?.let { con ->
            taken = con.getHeaderField("X-REC_DATE_TIME")?.takeUnless { it.startsWith("0000") }?.replace('T', ' ')
            con.disconnect()
        }
    } catch (e: Exception) { println("No recording time for $thumbName: $e") }

    // Original: file size, and whether it is a video
    var isVideo = false
    try {
        val orig = "DO$rest"
        var con = headFile(orig)
        if (con == null) { con = headFile(orig.dropLast(3) + "mp4"); isVideo = con != null }
        con?.let {
            val size = it.getHeaderField("X-FILE_SIZE")?.toLongOrNull()
            it.disconnect()
            if (size != null) details.add("Original size" to formatBytes(size))
        }
    } catch (e: Exception) { println("No original info for $thumbName: $e") }
    details.add(1, "Type" to if (isVideo) "Video (preview frame shown)" else "Photo")

    // Dimensions: the preview's size from the file itself, the original's from the EXIF in its first bytes
    val previewSize = android.graphics.BitmapFactory.Options().also {
        it.inJustDecodeBounds = true
        android.graphics.BitmapFactory.decodeFile(file.absolutePath, it)
    }.let { if (it.outWidth > 0) "${it.outWidth} × ${it.outHeight}" else null }
    var fullSize: String? = null
    if (!isVideo) {
        try {
            val con = URL("http://$cameraIPAddress:50001/DO$rest").openConnection() as HttpURLConnection
            con.connectTimeout = CAMERA_TIMEOUT_MS
            con.readTimeout = CAMERA_TIMEOUT_MS
            con.setRequestProperty("Range", "bytes=0-131071") //EXIF sits at the start; don't pull the whole original
            val head = try {
                con.inputStream.use { ins ->
                    val buf = ByteArray(131072)
                    var n = 0
                    while (n < buf.size) { val r = ins.read(buf, n, buf.size - n); if (r < 0) break; n += r }
                    buf.copyOf(n)
                }
            } finally { con.disconnect() }
            val ex = android.media.ExifInterface(head.inputStream())
            var w = ex.getAttributeInt(android.media.ExifInterface.TAG_PIXEL_X_DIMENSION, 0)
            var h = ex.getAttributeInt(android.media.ExifInterface.TAG_PIXEL_Y_DIMENSION, 0)
            if (w <= 0 || h <= 0) {
                w = ex.getAttributeInt(android.media.ExifInterface.TAG_IMAGE_WIDTH, 0)
                h = ex.getAttributeInt(android.media.ExifInterface.TAG_IMAGE_LENGTH, 0)
            }
            if (w > 0 && h > 0) fullSize = "$w × $h"
            println("Preview of $thumbName: preview=$previewSize full=$fullSize (read ${head.size} bytes of original)")
        } catch (e: Exception) { println("No full size for $thumbName: $e") }
    }
    if (previewSize != null || fullSize != null) {
        details.add("Dimensions" to listOfNotNull(fullSize?.let { "$it (full)" }, previewSize?.let { "$it (preview)" }).joinToString(" · "))
    }

    try {
        val exif = android.media.ExifInterface(file.absolutePath)
        if (taken == null) taken = exif.getAttribute(android.media.ExifInterface.TAG_DATETIME_ORIGINAL)
            ?.let { it.take(10).replace(':', '-') + it.drop(10) }
        taken?.let { details.add(1, "Taken" to it) }

        details.addAll(exifDetails(exif))
    } catch (e: Exception) {
        println("Unable to read EXIF of $previewName: $e")
        taken?.let { details.add(1, "Taken" to it) }
    }
    PicturePreview(file, details)
}

/**
 * The camera's Browse response carries no dates (seen on the DC-FZ85, which reports modelname DC9602), but it sends the
 * recording time in an X-REC_DATE_TIME header when a thumbnail is requested. A HEAD request is enough.
 * Returns null if the header is missing or not a real date (videos / unset clocks report 0000-00-00).
 */
private fun fetchPictureDate(thumbName: String): LocalDate? {
    val con = URL("http://$cameraIPAddress:50001/$thumbName").openConnection() as HttpURLConnection
    con.connectTimeout = CAMERA_TIMEOUT_MS
    con.readTimeout = CAMERA_TIMEOUT_MS
    try {
        con.requestMethod = "HEAD"
        val header = con.getHeaderField("X-REC_DATE_TIME") ?: return null
        return Regex("^(\\d{4}-\\d{2}-\\d{2})").find(header)?.groupValues?.get(1)
            ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    } finally {
        con.disconnect()
    }
}

/**
 * Lists the pictures taken on or after [cutoff], newest first. Pages are read from the newest
 * picture backwards and reading stops at the first picture older than the cutoff.
 */
suspend fun listPicturesSince(cutoff: LocalDate): List<CameraPicture> = withContext(Dispatchers.IO) {
    val result = ArrayList<CameraPicture>()
    var page = 0
    while (true) {
        val first = page * imagesPerRequest
        val count = minOf(imagesPerRequest, numPicsOnCamera - first)
        if (count <= 0) break
        val items = browsePictures(numPicsOnCamera - first - count, count).reversed()
        for (item in items) {
            val date = item.date ?: fetchPictureDate(item.thumbName)
            if (date != null && date < cutoff) return@withContext result
            result.add(if (date != null) item.copy(date = date) else item) //undated items are kept rather than lost
        }
        page++
        delay(THUMBNAIL_PAUSE_MS)
    }
    result
}

/**
 * Smallest index in [from, count] whose picture was taken on or after [target], or [count] if none.
 * Relies on the camera listing pictures in shooting order. [dateAt] returns null for pictures
 * without a usable date (videos, unset clock); up to [UNDATED_SCAN_LIMIT] of them are skipped
 * over when probing.
 */
internal fun firstIndexOnOrAfter(count: Int, target: LocalDate, from: Int = 0, dateAt: (Int) -> LocalDate?): Int {
    var lo = from
    var hi = count
    while (lo < hi) {
        val mid = (lo + hi) / 2
        var j = mid
        var d: LocalDate? = null
        while (j < minOf(hi, mid + UNDATED_SCAN_LIMIT)) {
            d = dateAt(j)
            if (d != null) break
            j++
        }
        if (d == null || d >= target) hi = mid else lo = j + 1
    }
    return lo
}

const val UNDATED_SCAN_LIMIT = 10

/**
 * Lists the pictures taken on [date], newest first. The start and end of that day are found by
 * binary search (about 14 probes each, a Browse plus a HEAD request per probe) instead of reading
 * every picture's date.
 */
suspend fun listPicturesOn(date: LocalDate): List<CameraPicture> = withContext(Dispatchers.IO) {
    val total = numPicsOnCamera
    val cache = HashMap<Int, LocalDate?>()
    val dateAt = { i: Int ->
        if (cache.containsKey(i)) cache[i] else {
            val pic = browsePictures(i, 1).firstOrNull()
            val d = pic?.let { it.date ?: fetchPictureDate(it.thumbName) }
            cache[i] = d
            d
        }
    }
    val start = firstIndexOnOrAfter(total, date, 0, dateAt)
    val end = firstIndexOnOrAfter(total, date.plusDays(1), start, dateAt)
    val result = ArrayList<CameraPicture>()
    var index = start
    while (index < end) {
        val count = minOf(imagesPerRequest, end - index)
        result.addAll(browsePictures(index, count))
        index += count
        delay(THUMBNAIL_PAUSE_MS)
    }
    result.reversed()
}

/**
 * Downloads the originals of [pictures] one by one, pausing [BATCH_PAUSE_MS] between them so the
 * camera has time to process. [onProgress] receives (finished so far, failed so far).
 * Returns the number of failed pictures.
 */
suspend fun downloadBatch(ctx: Context, pictures: List<CameraPicture>, onProgress: (Int, Int) -> Unit): Int {
    var failed = 0
    onProgress(0, 0)
    for ((i, pic) in pictures.withIndex()) {
        try {
            withContext(Dispatchers.IO) { downloadHQImage(pic.thumbName, ctx, {}, {}) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            println("Batch download of ${pic.thumbName} failed: $e")
            failed++
        }
        onProgress(i + 1, failed)
        if (i < pictures.size - 1) delay(BATCH_PAUSE_MS)
    }
    return failed
}

/** Names (DO*.JPG / DO*.mp4) of files already saved in the camera's download folder (or the old DCIM/Shutterlink). */
private fun alreadyDownloadedNames(ctx: Context): Set<String> {
    val names = HashSet<String>()
    for (collection in listOf(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)) {
        ctx.contentResolver.query(
            collection,
            arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
            "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? OR ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
            arrayOf("DCIM/${downloadFolder()}/%", "DCIM/Shutterlink/%"), //also the old folder name
            null
        )?.use { c -> while (c.moveToNext()) names.add(c.getString(0)) }
    }
    return names
}

/** Splits [pictures] into those still to download and the number already saved on the phone. */
suspend fun skipAlreadyDownloaded(ctx: Context, pictures: List<CameraPicture>): Pair<List<CameraPicture>, Int> =
    withContext(Dispatchers.IO) {
        val have = alreadyDownloadedNames(ctx)
        val todo = pictures.filter {
            val base = "DO" + it.thumbName.substring(2, it.thumbName.length - 3)
            !(have.contains(base + "JPG") || have.contains(base + "mp4"))
        }
        todo to (pictures.size - todo.size)
    }
