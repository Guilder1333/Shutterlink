package net.cheeseverse.shutterlink

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage

private fun megabytes(bytes: Long) = String.format(java.util.Locale.US, "%.1f MB", bytes / 1_000_000.0)

/** The background link screen: status, transfer progress and the pictures received so far. */
@Composable
fun LinkScreen(ctx: Context, contentPadding: PaddingValues, onLeave: () -> Unit) {
    var selected by remember { mutableStateOf<ReceivedPicture?>(null) }
    var details by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    LaunchedEffect(selected) {
        details = emptyList()
        selected?.let { details = loadLocalDetails(ctx, it) }
    }
    BackHandler { if (selected != null) selected = null else onLeave() }

    val received = LinkState.received
    val okCount = received.count { it.error == null }
    val failedCount = received.size - okCount

    Surface(modifier = Modifier.fillMaxSize().zIndex(5f), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier.padding(contentPadding).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("Background link", fontSize = 5.em, color = MaterialTheme.colorScheme.onBackground)
            Text(LinkState.message, color = MaterialTheme.colorScheme.onBackground)
            NetworkHint.text?.let { hint ->
                Text(hint, color = MaterialTheme.colorScheme.error)
                Button(onClick = { openWifiPanel(ctx) }) { Text("Open Wi-Fi settings") }
            }

            if (LinkState.phase == LinkPhase.Receiving) {
                val total = LinkState.currentTotal
                val bytes = LinkState.currentBytes
                if (total > 0) {
                    LinearProgressIndicator(progress = { (bytes.toFloat() / total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                    Text("${megabytes(bytes)} of ${megabytes(total)}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(megabytes(bytes), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else if (LinkState.phase == LinkPhase.SearchingCamera || LinkState.phase == LinkPhase.Pairing) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            Text(
                if (received.isEmpty()) "No pictures received yet."
                else "Received $okCount picture(s)" + if (failedCount > 0) ", $failedCount failed" else "",
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 110.dp),
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(received.toList()) { pic ->
                    val shape = RoundedCornerShape(8.dp)
                    val cell = Modifier
                        .fillMaxWidth()
                        .aspectRatio(4f / 3f)
                        .clip(shape)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                        .clickable { selected = pic }
                    if (pic.uri != null) {
                        AsyncImage(model = pic.uri, contentDescription = pic.name, modifier = cell, contentScale = ContentScale.Crop)
                    } else {
                        Box(cell.background(MaterialTheme.colorScheme.errorContainer), contentAlignment = Alignment.Center) {
                            Text("Failed\n${pic.name}", textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onErrorContainer)
                        }
                    }
                }
            }

            OutlinedButton(onClick = onLeave, modifier = Modifier.fillMaxWidth()) { Text("Stop link") }
        }
    }

    selected?.let { pic ->
        Surface(modifier = Modifier.fillMaxSize().zIndex(6f), color = MaterialTheme.colorScheme.background) {
            Column(modifier = Modifier.padding(contentPadding).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    if (pic.uri != null) {
                        AsyncImage(model = pic.uri, contentDescription = pic.name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                    }
                }
                pic.error?.let { Text("Transfer failed: $it", color = MaterialTheme.colorScheme.error) }
                pic.note?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Column(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    details.forEach { (label, value) ->
                        Row {
                            Text(label, modifier = Modifier.width(130.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(value, color = MaterialTheme.colorScheme.onBackground)
                        }
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { selected = null }, modifier = Modifier.weight(1f)) { Text("Close") }
                    if (pic.uri != null) {
                        Button(
                            onClick = {
                                val intent = Intent(Intent.ACTION_VIEW).setDataAndType(pic.uri, "image/*")
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                if (intent.resolveActivity(ctx.packageManager) != null) ctx.startActivity(intent)
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Open") }
                    }
                }
            }
        }
    }
}
