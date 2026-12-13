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
    var fastZoom by remember { mutableStateOf(false) }
    var showState by remember { mutableStateOf(false) }
    BackHandler { onLeave() }

    var liveOn by remember { mutableStateOf(true) }
    LaunchedEffect(connected, liveOn) { //the camera may still be in playback mode from the other mode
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
                val focal = LiveView.focalMm
                val range = zoomRange
                if (focal > 0) {
                    Text("Zoom $focal mm (35 mm equivalent)", color = MaterialTheme.colorScheme.onBackground)
                    if (range != null) { //logarithmic: each doubling of the focal length is the same distance
                        val position = (kotlin.math.ln(focal.toFloat() / range.first) / kotlin.math.ln(range.second.toFloat() / range.first)).coerceIn(0f, 1f)
                        LinearProgressIndicator(progress = { position }, modifier = Modifier.fillMaxWidth())
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("${range.first} mm", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${range.second} mm", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                } else if (liveOn) {
                    Text("The zoom value appears once live view delivers frames.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Text("Turn live view on to see the zoom value.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Switch(checked = liveOn, onCheckedChange = { liveOn = it })
                    Text("Live view", color = MaterialTheme.colorScheme.onBackground)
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

                // Zoom: held while pressed
                Text("Zoom (hold)", color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.padding(top = 12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    ZoomButton("Wide", ctx) { if (fastZoom) "wide-fast" else "wide-normal" }
                    ZoomButton("Tele", ctx) { if (fastZoom) "tele-fast" else "tele-normal" }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Switch(checked = fastZoom, onCheckedChange = { fastZoom = it })
                    Text("Fast zoom", color = MaterialTheme.colorScheme.onBackground)
                }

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

/** A button that zooms while it is held and stops the zoom when released. */
@Composable
private fun ZoomButton(label: String, ctx: Context, command: () -> String) {
    val scope = rememberCoroutineScope()
    Box(
        modifier = Modifier
            .size(width = 120.dp, height = 56.dp)
            .clip(RoundedCornerShape(28.dp))
            .background(MaterialTheme.colorScheme.secondary)
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    val cmd = command()
                    scope.launch(Dispatchers.IO) { sendCameraCommand(cmd) }
                    tryAwaitRelease()
                    scope.launch(Dispatchers.IO) { sendCameraCommand("zoomstop") }
                })
            },
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = MaterialTheme.colorScheme.onSecondary)
    }
}
