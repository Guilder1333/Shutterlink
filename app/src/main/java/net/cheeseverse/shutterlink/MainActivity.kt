package net.cheeseverse.shutterlink

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.window.Dialog
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.Surface
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.DatePicker
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat.startActivity
import coil.compose.AsyncImage
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.cheeseverse.shutterlink.ui.theme.ShutterlinkTheme
import java.io.File
import java.time.LocalDate
import java.util.UUID


class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            initBox(this);
        }
        //initialize the uuid
        val sharedPrefs = this.getPreferences(Context.MODE_PRIVATE)
        deviceUUID = sharedPrefs.getString("persistUUID", deviceUUID + UUID.randomUUID().toString().substring(24).uppercase())!!
        if(!sharedPrefs.contains("persistUUID")) {
            with (sharedPrefs.edit()) {
                putString("persistUUID", deviceUUID)
                commit()
            }
        }
        startActivity(this, Intent(Settings.Panel.ACTION_WIFI), null)

    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if(cameraMode != "" && (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP)) {
            GlobalScope.launch { captureImage() }
            return true
        }
        return super.onKeyDown(keyCode, event) //must reach super or the Back key is swallowed
    }

    override fun onStop() {
        super.onStop()
        // Keep thumbnails (DT*) cached so they aren't reloaded; drop the larger previews (DL*)
        applicationContext.cacheDir.listFiles { f -> !f.name.startsWith("DT") }?.forEach { it.deleteRecursively() }
    }
}

//UI Below
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun initBox(ctx: Context) {
    var totalPictures by remember { mutableStateOf(numPicsOnCamera)}
    var connectionProgressVisible by remember { mutableStateOf(false) }
    var connectionProgressText by remember { mutableStateOf("Searching for Camera")}
    var downloading by remember { mutableStateOf(false)}
    var downloadProgress by remember { mutableStateOf(0.0f)}
    var connectionMethodSelected by remember { mutableStateOf(LinkState.phase != LinkPhase.Stopped || DownloadState.active) } //a running session survives rotation
    var connectionToSelect by remember { mutableStateOf(if (LinkState.phase != LinkPhase.Stopped) 2 else 1) }
    var previewThumb by remember { mutableStateOf<String?>(null) } //thumbnail name of the picture being previewed
    var previewData by remember { mutableStateOf<PicturePreview?>(null) }
    var previewError by remember { mutableStateOf<String?>(null) }
    var downloadScreen by remember { mutableStateOf("menu") } //"menu" or "preview" in download mode
    val cameraReady = DownloadState.connected
    var batchBusyText by remember { mutableStateOf<String?>(null) } //shown while counting pictures
    var batchPeriod by remember { mutableStateOf("") } //e.g. "today", "on 2026-11-16"
    var batchSkipped by remember { mutableStateOf(0) }
    var batchPending by remember { mutableStateOf<List<CameraPicture>?>(null) } //awaiting confirmation
    var batchRunning by DownloadState::batchRunning //shared with the notification and wake lock
    var batchDone by DownloadState::batchDone
    var batchTotal by DownloadState::batchTotal
    var batchJob by remember { mutableStateOf<Job?>(null) }
    var batchResult by remember { mutableStateOf<String?>(null) }
    val lookupBatch: (String, suspend () -> List<CameraPicture>) -> Unit = { period, lookup ->
        batchPeriod = period
        batchBusyText = "Counting pictures..."
        GlobalScope.launch {
            try {
                val (todo, skipped) = skipAlreadyDownloaded(ctx, lookup())
                batchSkipped = skipped
                batchPending = todo
            } catch (e: Exception) {
                println("Unable to list pictures: $e")
                batchResult = "Unable to read the picture list: ${e.message ?: e}"
            }
            batchBusyText = null
        }
    }
    LaunchedEffect(previewThumb) {
        previewData = null
        previewError = null
        val thumb = previewThumb ?: return@LaunchedEffect
        try {
            previewData = loadPicturePreview(ctx, thumb)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            println("Unable to load preview of $thumb: $e")
            previewError = "Unable to load the preview: ${e.message ?: e}"
        }
    }
    LaunchedEffect(DownloadState.connectionVersion) { totalPictures = numPicsOnCamera } //grid loads visible pages itself
    LaunchedEffect(DownloadState.active) { //the notification's Stop action ends the session from outside the screen
        if (!DownloadState.active && connectionMethodSelected && connectionToSelect == 1) connectionMethodSelected = false
    }
    LaunchedEffect(LinkState.phase) { //the notification's Stop action ends the link from outside the screen
        if (LinkState.phase == LinkPhase.Stopped && connectionMethodSelected && connectionToSelect == 2) connectionMethodSelected = false
    }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val datePickerState = rememberDatePickerState(
        initialSelectedDateMillis = LocalDate.now().atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli(),
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) =
                java.time.Instant.ofEpochMilli(utcTimeMillis).atZone(java.time.ZoneOffset.UTC).toLocalDate() <= LocalDate.now()
        }
    )
    val inDownloadMenu = connectionMethodSelected && connectionToSelect == 1 && downloadScreen == "menu"

    val snackbarHostState = remember { SnackbarHostState() }
    Scaffold(
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState, modifier = Modifier.zIndex(10.0f))
        },
    ) { contentPadding ->
        if (downloading) {
            Dialog(onDismissRequest = { /*This dialog can't be dismissed*/ }) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp)
                        .padding(16.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                ) {
                    Column(verticalArrangement = Arrangement.SpaceAround) {
                        Row(modifier = Modifier.height(30.dp)) {}
                        Row {
                            Text(
                                text = "Downloading",
                                fontSize = 4.em,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(60.dp)
                                    .wrapContentSize(Alignment.Center),
                                textAlign = TextAlign.Center,
                                color = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                        }
                        Row(
                            modifier = Modifier
                                .height(40.dp)
                                .fillMaxWidth()
                        ) {}
                        Row {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                            )
                        }
                    }
                }
            }
        }

        if (connectionMethodSelected && connectionToSelect == 2) {
            LinkScreen(ctx, contentPadding) { //leave background link mode: stop the link and return to the mode selection
                stopLink(ctx)
                connectionMethodSelected = false
            }
        }

        if (connectionMethodSelected && connectionToSelect == 1 && downloadScreen == "preview") {
            BackHandler { downloadScreen = "menu" }
        }

        previewThumb?.let { thumb ->
            BackHandler { previewThumb = null }
            Surface(modifier = Modifier.fillMaxSize().zIndex(6f), color = MaterialTheme.colorScheme.background) {
                Column(modifier = Modifier.padding(contentPadding).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        // the small thumbnail stands in until the larger preview arrives
                        AsyncImage(
                            model = previewData?.file ?: File(ctx.cacheDir, thumb),
                            contentDescription = "Image Preview",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                        if (previewData == null && previewError == null) CircularProgressIndicator()
                    }
                    previewError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    previewData?.let { data ->
                        Column(
                            modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            data.details.forEach { (label, value) ->
                                Row {
                                    Text(label, modifier = Modifier.width(130.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(value, color = MaterialTheme.colorScheme.onBackground)
                                }
                            }
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { previewThumb = null }, modifier = Modifier.weight(1f)) { Text("Close") }
                        Button(
                            onClick = {
                                GlobalScope.launch {
                                    downloadAndNotify(ctx, thumb, snackbarHostState, { visible -> downloading = visible }, { dp -> downloadProgress = dp })
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Download") }
                    }
                }
            }
        }

        if (inDownloadMenu && batchBusyText == null && batchPending == null && !batchRunning && batchResult == null) {
            BackHandler { //back returns to the mode selection; the service ends, the connection itself stays
                stopDownloadSession(ctx)
                connectionMethodSelected = false
            }
            Surface(modifier = Modifier.fillMaxSize().zIndex(5f), color = MaterialTheme.colorScheme.background) {
                Column(
                    modifier = Modifier
                        .padding(contentPadding)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (!cameraReady) {
                        Text(DownloadState.message.ifEmpty { "Connecting to camera..." }, color = MaterialTheme.colorScheme.onBackground)
                        NetworkHint.text?.let { hint ->
                            Text(hint, color = MaterialTheme.colorScheme.error)
                            Button(onClick = { openWifiPanel(ctx) }, modifier = Modifier.fillMaxWidth()) { Text("Open Wi-Fi settings") }
                        }
                    }
                    Button(
                        onClick = { downloadScreen = "preview" },
                        enabled = cameraReady,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Preview") }
                    Text(
                        "Batch transfer",
                        fontSize = 4.em,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                    DatePicker(state = datePickerState, title = null, headline = null, showModeToggle = false)
                    val selectedDate = datePickerState.selectedDateMillis?.let {
                        java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneOffset.UTC).toLocalDate()
                    }
                    Button(
                        onClick = { selectedDate?.let { d -> lookupBatch("on $d") { listPicturesOn(d) } } },
                        enabled = cameraReady && selectedDate != null,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (selectedDate == null) "Select a date" else "Download pictures from $selectedDate") }
                    Text("Or download several days at once:", color = MaterialTheme.colorScheme.onBackground)
                    listOf(1 to "Today", 2 to "Last 2 days", 3 to "Last 3 days", 7 to "Last 7 days").forEach { (days, label) ->
                        OutlinedButton(
                            onClick = {
                                val period = if (days == 1) "today" else "in the last $days days"
                                lookupBatch(period) { listPicturesSince(LocalDate.now().minusDays((days - 1).toLong())) }
                            },
                            enabled = cameraReady,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(label) }
                    }
                }
            }
        }

        batchBusyText?.let { text ->
            Dialog(onDismissRequest = { /*This dialog can't be dismissed*/ }) {
                Card(modifier = Modifier.fillMaxWidth().padding(16.dp), shape = RoundedCornerShape(16.dp)) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(text)
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }

        batchPending?.let { pics ->
            val periodText = batchPeriod
            if (pics.isEmpty()) {
                AlertDialog(
                    onDismissRequest = { batchPending = null },
                    title = { Text("Batch transfer") },
                    text = { Text(if (batchSkipped > 0) "All $batchSkipped picture(s) taken $periodText are already downloaded." else "No pictures were taken $periodText.") },
                    confirmButton = { TextButton(onClick = { batchPending = null }) { Text("OK") } }
                )
            } else {
                AlertDialog(
                    onDismissRequest = { batchPending = null },
                    title = { Text("Batch transfer") },
                    text = { Text("${pics.size} picture(s) taken $periodText will be downloaded${if (batchSkipped > 0) " ($batchSkipped already downloaded, skipped)" else ""}. A short pause is made between pictures so the camera can keep up. Start?") },
                    confirmButton = {
                        TextButton(onClick = {
                            batchPending = null
                            batchTotal = pics.size
                            batchDone = 0
                            batchRunning = true
                            batchJob = GlobalScope.launch {
                                try {
                                    val failed = downloadBatch(ctx, pics) { done, _ -> batchDone = done }
                                    batchResult = if (failed == 0) "Downloaded ${pics.size} picture(s)."
                                    else "Downloaded ${pics.size - failed} of ${pics.size} picture(s); $failed failed."
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    batchResult = "Cancelled after $batchDone of ${pics.size} picture(s)."
                                } finally {
                                    batchRunning = false
                                }
                            }
                        }) { Text("Download") }
                    },
                    dismissButton = { TextButton(onClick = { batchPending = null }) { Text("Cancel") } }
                )
            }
        }

        if (batchRunning) {
            Dialog(onDismissRequest = { batchJob?.cancel() }, properties = DialogProperties(dismissOnClickOutside = false)) { //back = Cancel
                Card(modifier = Modifier.fillMaxWidth().padding(16.dp), shape = RoundedCornerShape(16.dp)) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Downloading $batchDone of $batchTotal")
                        LinearProgressIndicator(
                            progress = { if (batchTotal == 0) 0f else batchDone.toFloat() / batchTotal },
                            modifier = Modifier.fillMaxWidth()
                        )
                        TextButton(onClick = { batchJob?.cancel() }) { Text("Cancel") }
                    }
                }
            }
        }

        batchResult?.let { msg ->
            AlertDialog(
                onDismissRequest = { batchResult = null },
                title = { Text("Batch transfer") },
                text = { Text(msg) },
                confirmButton = { TextButton(onClick = { batchResult = null }) { Text("OK") } }
            )
        }

        if (!connectionMethodSelected) {
            Dialog(onDismissRequest = { (ctx as? android.app.Activity)?.finish() }) { //back leaves the app
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(400.dp)
                        .padding(16.dp),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Row {
                        Column(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(0.5f)
                                .clickable(
                                    indication = null,
                                    interactionSource = remember { MutableInteractionSource() }) {
                                    connectionToSelect = 1
                                }
                                .background(if (connectionToSelect == 1) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxHeight(0.6f)
                                    .fillMaxWidth(),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = ImageVector.vectorResource(R.drawable.downloadicon),
                                    contentDescription = "Download Icon",
                                    tint = if (connectionToSelect == 2) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondary
                                )
                            }
                            Row {
                                Box(
                                    modifier = Modifier
                                        .padding(6.dp)
                                        .fillMaxWidth()
                                ) {
                                    Column {
                                        Row {
                                            Text(
                                                "Download Images From Camera",
                                                textAlign = TextAlign.Center,
                                                fontSize = 4.em,
                                                color = if (connectionToSelect == 2) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondary
                                            )
                                        }
                                        Row(
                                            horizontalArrangement = Arrangement.Center,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            RadioButton(
                                                selected = (connectionToSelect == 1),
                                                onClick = { connectionToSelect = 1 }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        Column(modifier = Modifier
                            .fillMaxHeight()
                            .clickable(
                                indication = null,
                                interactionSource = remember { MutableInteractionSource() }) {
                                connectionToSelect = 2
                            }
                            .background(if (connectionToSelect == 2) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxHeight(0.6f)
                                    .fillMaxWidth(),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = ImageVector.vectorResource(R.drawable.camera_transfer),
                                    contentDescription = "Download Icon",
                                    tint = if (connectionToSelect == 2) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondary
                                )
                            }
                            Row {
                                Box(
                                    modifier = Modifier
                                        .padding(6.dp)
                                        .fillMaxWidth()
                                ) {
                                    Column {
                                        Row {
                                            Text(
                                                "Create Background Link",
                                                textAlign = TextAlign.Center,
                                                fontSize = 4.em,
                                                color = if (connectionToSelect == 2) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondary
                                            )
                                        }
                                        Row(
                                            horizontalArrangement = Arrangement.Center,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            RadioButton(
                                                selected = (connectionToSelect == 2),
                                                onClick = { connectionToSelect = 2 })
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.Bottom,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(450.dp)
                ) {
                    Button(onClick = {
                        if (connectionToSelect == 1) {
                            downloadScreen = "menu"
                            if (ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                                notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                            }
                            startDownloadSession(ctx) //connects (and reconnects) to the camera in the background
                        } else if (connectionToSelect == 2) {
                            if (ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                                notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS) //only for the notification; the link works without it
                            }
                            startLink(ctx)
                        }

                        connectionMethodSelected =
                            true //runs regardless of the selected connection method
                    }) {
                        Text("Connect")
                    }
                }
            }
        }

        ShutterlinkTheme {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(color = MaterialTheme.colorScheme.background),
                verticalArrangement = Arrangement.Top
            ) {
                Row(modifier = Modifier.fillMaxSize()) {
                    if (downloadScreen == "preview" && connectionToSelect == 1) PicList(
                        totalPictures,
                        ctx,
                        snackbarHostState,
                        { visible -> downloading = visible },
                        { dp -> downloadProgress = dp },
                        { thumb -> previewThumb = thumb });
                } //PicList
            }

            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Bottom
            ) {
                Row(modifier = Modifier.fillMaxWidth()) {
                    Box {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceAround
                        ) {
                            if (connectionProgressVisible) {
                                Text(
                                    connectionProgressText,
                                    color = MaterialTheme.colorScheme.onBackground
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp))
            }

        }
    }
}
