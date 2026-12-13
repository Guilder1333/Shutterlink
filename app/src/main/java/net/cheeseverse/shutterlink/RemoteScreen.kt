package net.cheeseverse.shutterlink

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import kotlin.math.abs
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.Image
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.zIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Remote shutter: fire the camera, zoom, and see what the camera reports about itself. */
@Composable
fun RemoteScreen(ctx: Context, contentPadding: PaddingValues, onLeave: () -> Unit) {
    val scope = rememberCoroutineScope()
    val connected = DownloadState.connected
    var result by remember { mutableStateOf("") }
    val seeker = remember { ZoomSeeker() }
    var dragging by remember { mutableStateOf(false) }
    var sliderPos by remember { mutableFloatStateOf(0f) }
    var showState by remember { mutableStateOf(false) }
    BackHandler { onLeave() }

    var liveOn by remember { mutableStateOf(true) }
    var liveRestart by remember { mutableIntStateOf(0) } //changes to restart the stream, e.g. after a size change
    var liveSize by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(connected) { if (connected) liveSize = readLiveViewSize() }
    LaunchedEffect(connected, liveOn, liveRestart) { //the camera may still be in playback mode from the other mode
        if (connected) withContext(Dispatchers.IO) { switchCameraMode("recmode") }
        if (connected && liveOn) LiveView.start() else LiveView.stop()
    }
    DisposableEffect(Unit) { onDispose { LiveView.stop() } }
    var zoomRange by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    LaunchedEffect(connected) { //the maximum changes when the camera's extended zoom mode is switched
        while (connected) {
            readZoomRange()?.let { zoomRange = it }
            kotlinx.coroutines.delay(5000)
        }
    }

    LaunchedEffect(connected) { //chases the slider's target using the focal length the live view reports
        if (!connected) return@LaunchedEffect
        val lag = 0.4 //seconds the zoom keeps going after a stop is ordered
        val samples = ArrayList<Pair<Long, Int>>()
        var attempts = 0 //continuous runs and taps for the current target
        var tapMs = 150L
        var tapTarget: Int? = null
        while (true) {
            val now = android.os.SystemClock.uptimeMillis()
            val current = LiveView.focalMm
            if (current > 0) samples.add(now to current)
            samples.removeAll { now - it.first > 400 }
            val target = seeker.target
            if (target != tapTarget) { tapTarget = target; attempts = 0; tapMs = 150L }

            if (target != null && current > 0 && abs(target - current) < bandsFor(target).fine) {
                // Fine phase: stop the continuous zoom, then tap and look at the result after each tap
                if (seeker.moving != null) {
                    seeker.moving = null
                    withContext(Dispatchers.IO) { sendCameraCommand("zoomstop") }
                    kotlinx.coroutines.delay(350)
                    continue
                }
                val tap = fineTapToward(current, target)
                if (tap == null || attempts >= MAX_ATTEMPTS) {
                    println("Zoom seek ended at $current mm for target $target mm after $attempts attempts")
                    if (!dragging) seeker.target = null //close enough
                    kotlinx.coroutines.delay(100)
                    continue
                }
                val before = current
                withContext(Dispatchers.IO) { sendCameraCommand(tap) }
                val started = android.os.SystemClock.uptimeMillis()
                while (android.os.SystemClock.uptimeMillis() - started < tapMs) {
                    kotlinx.coroutines.delay(20)
                    val f = LiveView.focalMm
                    if (f > 0 && (f - target).toLong() * (before - target) <= 0L) break //passed the target: stop at once
                }
                withContext(Dispatchers.IO) { sendCameraCommand("zoomstop") }
                attempts++
                kotlinx.coroutines.delay(350) //let the frames catch up with where it ended
                val after = LiveView.focalMm
                if (after > 0) {
                    val overshot = (after - target).toLong() * (before - target) < 0L
                    println("Zoom tap $attempts: $tap for $tapMs ms, $before -> $after mm (target $target)")
                    tapMs = nextTapMs(tapMs, after - before, overshot, minMovedMm = (bandsFor(target).tolerance / 2).coerceAtLeast(1))
                }
                continue
            }

            if (target != null && seeker.moving == null && attempts >= MAX_ATTEMPTS) { //continuous runs count too
                println("Zoom seek gave up at $current mm for target $target mm after $attempts attempts")
                if (!dragging) seeker.target = null
                kotlinx.coroutines.delay(100)
                continue
            }
            val command = if (target == null || current <= 0) null else zoomCommandToward(current, target, seeker.moving, zoomVelocity(samples), lag)
            if (command != null && seeker.moving == null) {
                attempts++
                println("Zoom run $attempts: $command from $current mm (target $target)")
            }
            if (command != seeker.moving) {
                seeker.moving = command
                withContext(Dispatchers.IO) { sendCameraCommand(command ?: "zoomstop") }
                if (command == null && target != null) kotlinx.coroutines.delay(350) //settle, then the fine phase (or another run) takes over
            }
            kotlinx.coroutines.delay(40)
        }
    }

    Surface(modifier = Modifier.fillMaxSize().zIndex(5f), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier.padding(contentPadding).padding(12.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("Remote shutter", fontSize = 5.em, color = MaterialTheme.colorScheme.onBackground)
            if (!connected) {
                Text(DownloadState.message.ifEmpty { "Connecting to camera..." }, color = MaterialTheme.colorScheme.onBackground)
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                NetworkHint.text?.let { hint ->
                    Text(hint, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
                    Button(onClick = { openWifiPanel(ctx) }) { Text("Open Wi-Fi settings") }
                }
            } else {
                val fields = CameraStatus.fields
                val summary = listOfNotNull(
                    fields["batt"]?.let { "Battery $it" },
                    fields["remaincapacity"]?.let { "Remaining shots $it" },
                    fields["cammode"]?.let { "Mode $it" }
                ).joinToString("   ")
                if (summary.isNotEmpty()) Text(summary, color = MaterialTheme.colorScheme.onSurfaceVariant)

                // Live view
                Box(
                    modifier = Modifier.fillMaxWidth().aspectRatio(4f / 3f).clip(RoundedCornerShape(8.dp)).background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    val frame = LiveView.frame
                    if (frame != null) {
                        Image(bitmap = frame, contentDescription = "Live view", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                    } else {
                        Text(
                            if (!liveOn) "Live view is off" else LiveView.status.ifEmpty { "Starting live view..." },
                            color = Color.White, textAlign = TextAlign.Center
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Switch(checked = liveOn, onCheckedChange = { liveOn = it })
                    Text("Live view", color = MaterialTheme.colorScheme.onBackground)
                }
                if (liveSize != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Quality", color = MaterialTheme.colorScheme.onBackground)
                        for ((value, label) in listOf("qvga" to "Low (320x240)", "vga" to "Standard (640x480)")) {
                            FilterChip(
                                selected = liveSize == value,
                                onClick = {
                                    if (liveSize != value) scope.launch {
                                        if (setLiveViewSize(value)) { liveSize = value; liveRestart++ }
                                        else result = "The camera did not accept the live view quality"
                                    }
                                },
                                label = { Text(label) }
                            )
                        }
                    }
                }

                // Zoom: slider (needs the live view's focal length as feedback) and hold-to-zoom buttons
                val focal = LiveView.focalMm
                val range = zoomRange
                val canSlide = focal > 0 && range != null
                if (focal > 0) {
                    val goal = seeker.target
                    Text(
                        "Zoom $focal mm (35 mm equivalent)" + if (goal != null) " \u2192 $goal mm" else "",
                        color = MaterialTheme.colorScheme.onBackground
                    )
                } else {
                    Text(
                        if (liveOn) "The zoom value appears once live view delivers frames." else "Turn live view on to see and set the zoom value.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                val shown = if (canSlide && (dragging || seeker.target != null)) sliderPos
                    else if (canSlide) zoomPosition(focal, range!!.first, range.second) else 0f
                Slider(
                    value = shown,
                    onValueChange = {
                        dragging = true
                        sliderPos = it
                        seeker.target = focalAt(it, range!!.first, range.second)
                    },
                    onValueChangeFinished = { dragging = false },
                    enabled = canSlide,
                    modifier = Modifier.fillMaxWidth()
                )
                if (range != null) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("${range.first} mm", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("${range.second} mm", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ZoomButton("<<", "wide-fast") { seeker.cancel() }
                    ZoomButton("<", "wide-normal") { seeker.cancel() }
                    Icon(ImageVector.vectorResource(R.drawable.zoom_icon), contentDescription = "Zoom", tint = MaterialTheme.colorScheme.onBackground, modifier = Modifier.size(40.dp))
                    ZoomButton(">", "tele-normal") { seeker.cancel() }
                    ZoomButton(">>", "tele-fast") { seeker.cancel() }
                }

                // Shutter
                Box(
                    modifier = Modifier
                        .padding(vertical = 12.dp)
                        .size(110.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                        .pointerInput(Unit) {
                            detectTapGestures(onTap = {
                                result = "Releasing shutter..."
                                scope.launch(Dispatchers.IO) {
                                    switchCameraMode("recmode")
                                    result = if (sendCameraCommand("capture")) "Picture taken" else "The camera did not accept the shutter command"
                                }
                            })
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text("Shutter", fontSize = 5.em, color = MaterialTheme.colorScheme.onPrimary)
                }
                if (result.isNotEmpty()) Text(result, color = MaterialTheme.colorScheme.onBackground)
                Text("The volume keys also release the shutter.", color = MaterialTheme.colorScheme.onSurfaceVariant)


                TextButton(onClick = { showState = !showState }) { Text(if (showState) "Hide camera state" else "Show camera state") }
                if (showState) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        fields.forEach { (key, value) ->
                            Row {
                                Text(key, modifier = Modifier.width(150.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(value, color = MaterialTheme.colorScheme.onBackground)
                            }
                        }
                    }
                }
            }
            OutlinedButton(onClick = onLeave, modifier = Modifier.fillMaxWidth()) { Text("Disconnect") }
        }
    }
}

/** Where the zoom slider wants to go and what the zoom is doing to get there. */
private class ZoomSeeker {
    var target by mutableStateOf<Int?>(null)
    var moving: String? = null

    /** A zoom button took over: forget the target without sending a stop (the button sends its own commands). */
    fun cancel() {
        target = null
        moving = null
    }
}

/** A button that zooms with [command] while it is held and stops the zoom when released. */
@Composable
private fun ZoomButton(label: String, command: String, onPress: () -> Unit) {
    val scope = rememberCoroutineScope()
    Box(
        modifier = Modifier
            .size(width = 58.dp, height = 52.dp)
            .clip(RoundedCornerShape(26.dp))
            .background(MaterialTheme.colorScheme.secondary)
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    onPress()
                    scope.launch(Dispatchers.IO) { sendCameraCommand(command) }
                    tryAwaitRelease()
                    scope.launch(Dispatchers.IO) { sendCameraCommand("zoomstop") }
                })
            },
        contentAlignment = Alignment.Center
    ) {
        Text(label, fontSize = 4.5.em, color = MaterialTheme.colorScheme.onSecondary)
    }
}
