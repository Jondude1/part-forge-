package com.jondude.partforge.ui

import android.view.ViewGroup
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import com.jondude.partforge.engine.PenActions
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.CropSquare
import androidx.compose.material.icons.outlined.Done
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.FitScreen
import androidx.compose.material.icons.outlined.HorizontalRule
import androidx.compose.material.icons.outlined.RadioButtonChecked
import androidx.compose.material.icons.outlined.RoundedCorner
import androidx.compose.material.icons.outlined.SquareFoot
import androidx.compose.material.icons.outlined.UnfoldMore
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.semantics
import com.jondude.partforge.engine.TabletSetup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Straighten
import androidx.compose.material.icons.outlined.ViewSidebar
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import com.jondude.partforge.MainActivity
import com.jondude.partforge.coach.Checks
import com.jondude.partforge.core.FileActions
import com.jondude.partforge.core.Prefs
import com.jondude.partforge.engine.Bridge
import com.jondude.partforge.engine.Diag
import com.jondude.partforge.engine.Engine
import com.jondude.partforge.engine.EngineSpec
import com.jondude.partforge.measure.MeasureScreen
import com.jondude.partforge.scanui.ScanScreen
import com.jondude.partforge.update.Updater
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.util.Locale

/** The Kobra S1's build volume, in millimeters. */
const val BED_MM = 250.0

enum class PanelTab(val label: String) { COACH("Coach"), LEARN("Learn"), FILES("Files"), SETTINGS("Settings") }

@Composable
fun AppScreen(act: MainActivity) {
    val engine by Engine.state.collectAsState()
    var measuring by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    var tab by remember { mutableStateOf(PanelTab.COACH) }

    Surface(Modifier.fillMaxSize(), color = PF.bg) {
        Box(Modifier.fillMaxSize().safeDrawingPadding()) {
            if (engine is Engine.State.Ready) {
                Workspace(act, tab, onTab = { tab = it }, onMeasure = { measuring = true }, onScan = { scanning = true })
            } else {
                EngineSetup(act, engine)
            }
            if (measuring) {
                MeasureScreen(act, onClose = { measuring = false }, onSent = { measuring = false; tab = PanelTab.COACH })
            }
            if (scanning) {
                ScanScreen(act, onClose = { scanning = false })
            }
        }
    }
}

@Composable
private fun Workspace(act: MainActivity, tab: PanelTab, onTab: (PanelTab) -> Unit, onMeasure: () -> Unit, onScan: () -> Unit) {
    val bridge by act.bridge.collectAsState()
    val gone by act.rendererGone.collectAsState()
    val crash by act.engineCrash.collectAsState()
    val newFile by act.newFile.collectAsState()
    val restored by act.restored.collectAsState()
    var panelOpen by remember { mutableStateOf(Prefs.panelOpen) }
    var exporting by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val ready by (bridge?.ready ?: act.rendererGone).collectAsState()
    val isReady = bridge != null && ready
    val rail by act.toolRail.collectAsState()
    val toolError by act.toolError.collectAsState()
    val gestures by act.showGestures.collectAsState()
    val welcome by act.showWelcome.collectAsState()
    val notice by act.notice.collectAsState()
    val hint by act.hint.collectAsState()

    Column(Modifier.fillMaxSize()) {
        TopBar(
            enabled = isReady,
            onSave = { saving = true },
            onExport = { exporting = true },
            onMeasure = onMeasure,
            onScan = onScan,
            onPanel = { panelOpen = !panelOpen; Prefs.panelOpen = panelOpen }
        )
        UpdateBanner(act)
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // In split screen, a pop-up window or a narrow DeX window, the panel slides over the
            // modeler instead of squeezing it.
            val narrow = maxWidth < 840.dp
            val panelWidth = if (narrow) minOf(400.dp, maxWidth * 0.85f) else 400.dp
            Row(Modifier.fillMaxSize()) {
                if (isReady && rail) ToolRail(act, onHelp = { act.showGestures.value = true })
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    AndroidView(modifier = Modifier.fillMaxSize(), factory = {
                        (act.container.parent as? ViewGroup)?.removeView(act.container)
                        act.container
                    })
                    if (gone) {
                        Overlay("The modeler stopped, most likely because the tablet ran short of memory. Reloading brings back your design as it was up to 15 seconds ago.") {
                            Button(onClick = { act.reloadEngine() }) { Text("Reload the modeler") }
                        }
                    } else if (crash != null) {
                        Overlay("The modeler hit an error and stopped: $crash. Reloading brings back your design as it was up to 15 seconds ago.") {
                            Button(onClick = { act.reloadEngine() }) { Text("Reload the modeler") }
                        }
                    } else if (!isReady) {
                        StartingOverlay(act)
                    }
                    hint?.let { text ->
                        LaunchedEffect(text) { delay(6000); if (act.hint.value == text) act.hint.value = null }
                        Bubble(text, Modifier.align(Alignment.TopStart).padding(12.dp).widthIn(max = 360.dp)) { act.hint.value = null }
                    }
                    toolError?.let { msg ->
                        LaunchedEffect(msg) { delay(4000); act.toolError.value = null }
                        Bubble(msg, Modifier.align(Alignment.TopCenter).padding(top = 12.dp, start = 16.dp, end = 16.dp)) { act.toolError.value = null }
                    }
                    notice?.let { msg ->
                        LaunchedEffect(msg) { delay(1500); act.notice.value = null }
                        Bubble(msg, Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp)) { act.notice.value = null }
                    }
                    if (narrow) {
                        androidx.compose.animation.AnimatedVisibility(visible = panelOpen, modifier = Modifier.align(Alignment.CenterEnd)) {
                            Surface(color = PF.panel, shadowElevation = 12.dp, modifier = Modifier.width(panelWidth).fillMaxHeight()) {
                                SidePanel(act, bridge, tab, onTab, onMeasure)
                            }
                        }
                    }
                }
                if (!narrow) {
                    AnimatedVisibility(panelOpen) {
                        Box(Modifier.width(panelWidth).fillMaxHeight().background(PF.panel)) {
                            SidePanel(act, bridge, tab, onTab, onMeasure)
                        }
                    }
                }
            }
        }
    }

    restored?.let { name ->
        AlertDialog(
            onDismissRequest = { act.restored.value = null },
            confirmButton = { TextButton(onClick = { act.restored.value = null }) { Text("OK") } },
            title = { Text("Picked up where you left off") },
            text = { Text("I reopened \"$name\" from the last time PartForge was running.") }
        )
    }
    if (welcome && isReady) Welcome(
        onFirstPart = {
            act.showWelcome.value = false; Prefs.welcomed = true
            Prefs.lessonId = "move"; Prefs.lessonStep = 0
            panelOpen = true; Prefs.panelOpen = true; onTab(PanelTab.LEARN)
            act.showGestures.value = true
        },
        onExplore = { act.showWelcome.value = false; Prefs.welcomed = true; act.showGestures.value = true }
    )
    if (gestures && isReady && !welcome) GestureGuide(onDismiss = { act.showGestures.value = false; Prefs.gesturesSeen = true })
    newFile?.let { f -> FileReadyDialog(act, f, onDismiss = { act.newFile.value = null }) }
    if (exporting && bridge != null) ExportDialog(act, bridge!!, onDismiss = { exporting = false })
    if (saving && bridge != null) SaveDialog(act, bridge!!, onDismiss = { saving = false })
}

@Composable
private fun TopBar(enabled: Boolean, onSave: () -> Unit, onExport: () -> Unit, onMeasure: () -> Unit, onScan: () -> Unit, onPanel: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(48.dp).background(PF.panel).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("PartForge", color = PF.text, fontWeight = FontWeight.Bold, fontSize = 17.sp, modifier = Modifier.padding(start = 6.dp))
        Spacer(Modifier.weight(1f))
        TextButton(onClick = onSave, enabled = enabled) {
            Icon(Icons.Outlined.Save, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Save")
        }
        TextButton(onClick = onMeasure) {
            Icon(Icons.Outlined.Straighten, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Measure")
        }
        TextButton(onClick = onScan) {
            Icon(Icons.Outlined.CameraAlt, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Scan")
        }
        Button(onClick = onExport, enabled = enabled) {
            Icon(Icons.Outlined.Print, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Export for Kobra S1")
        }
        IconButton(onClick = onPanel) { Icon(Icons.Outlined.ViewSidebar, "Show or hide the side panel", tint = PF.text) }
    }
}

@Composable
private fun UpdateBanner(act: MainActivity) {
    val rel by Updater.available.collectAsState()
    val progress by Updater.progress.collectAsState()
    val status by Updater.status.collectAsState()
    val scope = rememberCoroutineScope()
    val r = rel ?: return
    Row(
        Modifier.fillMaxWidth().background(PF.card).padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            if (progress >= 0f) "Downloading ${r.tag}: ${(progress * 100).toInt()}%" else status.ifBlank { "PartForge ${r.tag} is ready to install." },
            color = PF.text, modifier = Modifier.weight(1f)
        )
        TextButton(onClick = { scope.launch { Updater.downloadAndInstall(act, r) } }, enabled = progress < 0f) { Text("Update") }
    }
}

@Composable
private fun Overlay(text: String, action: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().background(PF.bg), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.widthIn(max = 420.dp).padding(24.dp)) {
            Text(text, color = PF.text)
            Spacer(Modifier.height(16.dp))
            action()
        }
    }
}

/**
 * Shown while the modeler starts. It shows how far the engine has loaded and what the page last
 * reported, and after a short wait offers to show the modeler's own screen, try WebGL, or copy
 * the details, so a start that hangs is never a dead end.
 */
@Composable
private fun StartingOverlay(act: MainActivity) {
    val started by act.startedAt.collectAsState()
    val peek by act.peek.collectAsState()
    val lines by Diag.recent.collectAsState()
    val served by Diag.wasmServed.collectAsState()
    val total by Diag.wasmTotal.collectAsState()
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = System.currentTimeMillis() } }
    val secs = if (started > 0) ((now - started) / 1000).coerceAtLeast(0) else 0
    val clip = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }

    if (peek) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Surface(color = PF.panel, shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp), modifier = Modifier.padding(8.dp)) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Still starting (${secs} s)", color = PF.text, fontSize = 13.sp)
                    TextButton(onClick = { act.peek.value = false }) { Text("Back to the loading screen") }
                }
            }
        }
        return
    }

    Box(Modifier.fillMaxSize().background(PF.bg), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.widthIn(max = 560.dp).padding(24.dp)) {
            Text("Starting the modeler", color = PF.text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(12.dp))
            if (total > 0 && served < total) {
                LinearProgressIndicator(progress = { (served.toFloat() / total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                Text("Loading the engine: ${served / 1_000_000} of ${total / 1_000_000} MB", color = PF.dim, fontSize = 13.sp)
            } else {
                CircularProgressIndicator()
                Spacer(Modifier.height(6.dp))
                Text(
                    if (total > 0) "Preparing the engine. The first start on a tablet can take a minute or two." else "Opening the engine",
                    color = PF.dim, fontSize = 13.sp
                )
            }
            Text("${secs} s", color = PF.dim, fontSize = 13.sp)
            Spacer(Modifier.height(12.dp))
            Column(Modifier.fillMaxWidth().background(PF.panel).padding(8.dp)) {
                lines.forEach { Text(it, color = PF.dim, fontSize = 11.sp, fontFamily = FontFamily.Monospace, maxLines = 2) }
            }
            if (secs >= 30) {
                Spacer(Modifier.height(12.dp))
                Text("This is taking longer than it should.", color = PF.text, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { act.peek.value = true }) { Text("Show the modeler's screen") }
                    if (Prefs.renderer != "webgl") {
                        Button(onClick = { Prefs.renderer = "webgl"; act.reloadEngine() }) { Text("Try WebGL") }
                    }
                    TextButton(onClick = {
                        clip.setText(AnnotatedString("PartForge ${com.jondude.partforge.BuildConfig.VERSION_NAME}, renderer setting ${Prefs.renderer}\n" + Diag.all()))
                        copied = true
                    }) { Text(if (copied) "Copied" else "Copy details") }
                }
            }
        }
    }
}

@Composable
private fun EngineSetup(act: MainActivity, s: Engine.State) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 520.dp).padding(32.dp)) {
            Text("PartForge", color = PF.text, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text(
                "PartForge models with SolidCraft ${EngineSpec.VERSION}, a full CAD engine. It is a one-time " +
                    "download of about ${EngineSpec.SIZE / 1_000_000} MB, and after that it works offline.",
                color = PF.dim
            )
            Spacer(Modifier.height(24.dp))
            when (s) {
                is Engine.State.Downloading -> {
                    val f = if (s.total > 0) s.done.toFloat() / s.total else 0f
                    Text("Downloading: ${s.done / 1_000_000} of ${s.total / 1_000_000} MB", color = PF.text)
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(progress = { f }, modifier = Modifier.fillMaxWidth())
                }
                Engine.State.Verifying -> { Text("Checking the download", color = PF.text); LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp)) }
                is Engine.State.Unpacking -> { Text("Unpacking: ${s.files} files", color = PF.text); LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp)) }
                is Engine.State.Failed -> {
                    Text("The download didn't finish: ${s.message}", color = PF.bad)
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = { act.installEngine() }) { Text("Try again") }
                    Text("It picks up where it stopped.", color = PF.dim, modifier = Modifier.padding(top = 6.dp))
                }
                else -> Button(onClick = { act.installEngine() }) { Text("Download the modeler") }
            }
        }
    }
}

@Composable
private fun FileReadyDialog(act: MainActivity, f: File, onDismiss: () -> Unit) {
    var msg by remember(f) { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${f.name} is ready") },
        text = {
            Column {
                Text("${String.format(Locale.US, "%.1f", f.length() / 1_000_000.0)} MB. Open it in Anycubic Slicer Next to slice it for your Kobra S1, or save a copy to Downloads.", color = PF.dim)
                if (msg.isNotBlank()) Text(msg, color = PF.text, modifier = Modifier.padding(top = 10.dp))
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { msg = if (FileActions.saveToDownloads(act, f)) "Saved to Downloads, in the PartForge folder." else "That copy didn't save." }) { Text("Save to Downloads") }
                TextButton(onClick = { FileActions.share(act, f) }) { Text("Share") }
                Button(onClick = { if (!FileActions.open(act, f)) msg = "No app on this tablet opens ${f.extension.uppercase()} files. Install Anycubic Slicer Next, or use Share or Save to Downloads." }) { Text("Open in slicer") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

/** The overall size of every body in the design, or null when there is none. */
fun designSize(inspect: JSONObject): List<Double>? {
    val bodies = inspect.optJSONArray("bodies") ?: return null
    if (bodies.length() == 0) return null
    val lo = DoubleArray(3) { Double.MAX_VALUE }
    val hi = DoubleArray(3) { -Double.MAX_VALUE }
    for (i in 0 until bodies.length()) {
        val bb = bodies.optJSONObject(i)?.optJSONObject("bbox") ?: continue
        val mn = bb.optJSONArray("min") ?: continue
        val mx = bb.optJSONArray("max") ?: continue
        for (k in 0..2) { lo[k] = minOf(lo[k], mn.optDouble(k)); hi[k] = maxOf(hi[k], mx.optDouble(k)) }
    }
    if (lo[0] == Double.MAX_VALUE) return null
    return (0..2).map { hi[it] - lo[it] }
}

@Composable
private fun ExportDialog(act: MainActivity, bridge: Bridge, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(Prefs.lastDesign.ifBlank { "part" }) }
    var stl by remember { mutableStateOf(false) }
    var size by remember { mutableStateOf<List<Double>?>(null) }
    var looked by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        size = runCatching { designSize(bridge.inspect(false)) }.getOrNull()
        looked = true
    }
    val tooBig = size?.any { it > BED_MM } == true
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Export for the Kobra S1") },
        text = {
            Column {
                when {
                    !looked -> Text("Measuring the part", color = PF.dim)
                    size == null -> Text("There's no solid to export yet. Make a body first.", color = PF.bad)
                    else -> Text(
                        "Size ${size!!.joinToString(" × ") { Checks.fmt(it) }} mm. " +
                            if (tooBig) "That's bigger than the Kobra S1's 250 mm bed, so the slicer won't fit it in one piece." else "It fits the Kobra S1's 250 mm bed.",
                        color = if (tooBig) PF.orange else PF.dim
                    )
                }
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("File name") }, singleLine = true)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !stl, onClick = { stl = false }, label = { Text("3MF (best for Anycubic Slicer)") })
                    FilterChip(selected = stl, onClick = { stl = true }, label = { Text("STL") })
                }
                if (error.isNotBlank()) Text(error, color = PF.bad, modifier = Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = {
            Button(enabled = !busy && size != null && name.isNotBlank(), onClick = {
                busy = true; error = ""
                scope.launch {
                    val cmd = if (stl) "file.export_stl" else "file.export_3mf"
                    val path = "/downloads/" + com.jondude.partforge.coach.Policy.exportName(name, cmd)
                    try {
                        bridge.execute(cmd, JSONObject().put("path", path).put("quality", "fine"))
                        Prefs.lastDesign = name.trim()
                        onDismiss()
                    } catch (e: Exception) {
                        error = e.message ?: "The export didn't work."
                    } finally {
                        busy = false
                    }
                }
            }) { Text(if (busy) "Exporting" else "Export") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancel") } }
    )
}

@Composable
private fun SaveDialog(act: MainActivity, bridge: Bridge, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(Prefs.lastDesign) }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Save design") },
        text = {
            Column {
                Text("Saved designs live in Files, and you can reopen and keep editing them.", color = PF.dim)
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") }, singleLine = true)
                if (error.isNotBlank()) Text(error, color = PF.bad, modifier = Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = {
            Button(enabled = !busy && name.isNotBlank(), onClick = {
                busy = true
                scope.launch {
                    try {
                        saveDesign(act, bridge, name.trim())
                        onDismiss()
                    } catch (e: Exception) {
                        error = e.message ?: "The design didn't save."
                    } finally { busy = false }
                }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancel") } }
    )
}

/** Saves the design on screen under [name] in the app's design library. */
suspend fun saveDesign(act: MainActivity, bridge: Bridge, name: String) {
    val doc = bridge.request("document.export") as? JSONObject ?: throw IllegalStateException("The modeler didn't hand over the design.")
    val text = doc.optString("text")
    if (text.isBlank()) throw IllegalStateException("The modeler handed over an empty design.")
    act.designs.save(name, text)
    Prefs.lastDesign = name
}


private fun toolIcon(id: String): ImageVector = when (id) {
    "sketch.create" -> Icons.Outlined.Draw
    "sketch.line" -> Icons.Outlined.HorizontalRule
    "sketch.rectangle.two_point" -> Icons.Outlined.CropSquare
    "sketch.circle.center" -> Icons.Outlined.Circle
    "sketch.dimension" -> Icons.Outlined.SquareFoot
    "sketch.finish" -> Icons.Outlined.Done
    "solid.press_pull" -> Icons.Outlined.UnfoldMore
    "solid.fillet" -> Icons.Outlined.RoundedCorner
    "solid.hole" -> Icons.Outlined.RadioButtonChecked
    "edit.undo" -> Icons.AutoMirrored.Outlined.Undo
    "edit.redo" -> Icons.AutoMirrored.Outlined.Redo
    else -> Icons.Outlined.FitScreen
}

/** Large buttons for the tools most parts need, sized for a finger or the S Pen. */
@Composable
private fun ToolRail(act: MainActivity, onHelp: () -> Unit) {
    val scope = rememberCoroutineScope()
    val pointed by act.guideRail.collectAsState()
    Column(
        Modifier.width(76.dp).fillMaxHeight().background(PF.panel).verticalScroll(rememberScrollState()).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        TabletSetup.TOOLS.forEachIndexed { i, t ->
            if (i == 6 || i == 9) HorizontalDivider(Modifier.padding(vertical = 4.dp, horizontal = 12.dp), color = PF.line)
            RailButton(
                toolIcon(t.id), t.label,
                glow = t.id in pointed,
                onHint = { show -> if (show) act.hint.value = "${t.label}: ${t.hint}" else if (act.hint.value?.startsWith("${t.label}:") == true) act.hint.value = null },
                onClick = {
                    act.hint.value = null
                    if (t.id in pointed) act.guideRail.value = pointed - t.id
                    scope.launch { act.runTool(t) }
                }
            )
        }
        HorizontalDivider(Modifier.padding(vertical = 4.dp, horizontal = 12.dp), color = PF.line)
        RailButton(Icons.AutoMirrored.Outlined.HelpOutline, "Gestures", onHint = {}, onClick = onHelp)
    }
}

/**
 * One rail button. Holding the S Pen over it for a moment, or pressing and holding it, explains the
 * tool in plain words, so someone who has never used CAD can find their way without a manual.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RailButton(icon: ImageVector, label: String, glow: Boolean = false, onHint: (Boolean) -> Unit, onClick: () -> Unit) {
    var hovering by remember { mutableStateOf(false) }
    // The coach is pointing at this button: a pulsing amber ring, like the rings in the modeler.
    val pulse = if (glow) rememberInfiniteTransition(label = "glow").animateFloat(
        0.35f, 1f, infiniteRepeatable(tween(650), RepeatMode.Reverse), label = "glow"
    ).value else 0f
    LaunchedEffect(hovering) {
        if (hovering) { delay(450); onHint(true) } else onHint(false)
    }
    Column(
        Modifier.width(68.dp)
            .then(if (glow) Modifier.border((2 + 2 * pulse).dp, PF.amber.copy(alpha = pulse), RoundedCornerShape(10.dp)) else Modifier)
            .clip(RoundedCornerShape(10.dp))
            .then(if (glow) Modifier.background(PF.amber.copy(alpha = 0.12f * pulse)) else Modifier)
            .pointerInput(label) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent()
                        when (e.type) {
                            PointerEventType.Enter -> hovering = true
                            PointerEventType.Exit -> hovering = false
                        }
                    }
                }
            }
            .combinedClickable(onClick = onClick, onLongClick = { onHint(true) }, onLongClickLabel = "Explain $label")
            .padding(vertical = 8.dp)
            .semantics(mergeDescendants = true) {},
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, contentDescription = null, tint = PF.text, modifier = Modifier.size(28.dp))
        Text(label, color = PF.dim, fontSize = 11.sp, maxLines = 1, modifier = Modifier.padding(top = 2.dp))
    }
}

/** A small floating note over the modeler. Tapping it closes it. */
@Composable
private fun Bubble(text: String, modifier: Modifier, onClose: () -> Unit) {
    Surface(
        color = PF.panel, shape = RoundedCornerShape(10.dp), shadowElevation = 4.dp,
        modifier = modifier.clickable(onClick = onClose)
    ) { Text(text, color = PF.text, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) }
}

/** The first thing someone new sees: what PartForge does and one clear way to start. */
@Composable
private fun Welcome(onFirstPart: () -> Unit, onExplore: () -> Unit) {
    AlertDialog(
        onDismissRequest = onExplore,
        confirmButton = { Button(onClick = onFirstPart) { Text("Make my first part") } },
        dismissButton = { TextButton(onClick = onExplore) { Text("Just look around") } },
        title = { Text("Welcome to PartForge") },
        text = {
            Column {
                Text("Design parts for your 3D printer, even if you have never used CAD before.", color = PF.text)
                Text(
                    "Short lessons walk you through a real part one step at a time, and check your work as you go. " +
                        "The coach in the side panel can answer questions, point at things on screen, or build a part for you.",
                    color = PF.dim, modifier = Modifier.padding(top = 10.dp)
                )
                Text("Hold the S Pen over any tool on the left to see what it does.", color = PF.dim, modifier = Modifier.padding(top = 10.dp))
            }
        }
    )
}

/** How fingers and the S Pen work in the modeler. */
@Composable
private fun GestureGuide(onDismiss: () -> Unit) {
    val rows = listOf(
        "One finger" to "turns the view",
        "Two fingers" to "slide the view",
        "Pinch" to "zooms in and out",
        "Tap" to "picks a face, edge or button",
        "Double-tap a flat face" to "starts a sketch on it",
        "Draw with the S Pen" to "a line, a box shape or a circle becomes an exact sketch shape",
        "Draw on a flat face" to "starts a sketch on that face",
        "Tap with the S Pen" to "picks a face or edge; tap twice for the whole part",
        "Hold the S Pen still" to "opens the menu to pick what's underneath",
        "S Pen side button" to "does what you chose in Settings, the menu at first",
        "Hold the S Pen over a tool" to "explains what the tool does",
        "Your palm" to "is ignored while the S Pen is on the screen",
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Got it") } },
        title = { Text("Fingers move the view, the S Pen draws") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                rows.forEach { (k, v) -> GuideRow(k, v) }
                Text("S Pen Air Actions", color = PF.text, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 14.dp, bottom = 2.dp))
                Text("Hold the side button and wave the S Pen in the air:", color = PF.dim, fontSize = 13.sp)
                PenActions.ALL.forEach { a -> GuideRow(PenActions.GESTURE_WORDS[a.gesture] ?: a.gesture, a.label) }
                Text(
                    "To use them, turn on PartForge in your tablet's Settings, under Advanced features, S Pen, Air actions. " +
                        "The same actions are on F6 to F12 on a keyboard. You can change pen and touch settings in Settings, under Pen and touch.",
                    color = PF.dim, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp)
                )
            }
        }
    )
}

@Composable
private fun GuideRow(k: String, v: String) {
    Row(Modifier.padding(vertical = 4.dp)) {
        Text(k, color = PF.text, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(170.dp))
        Text(v, color = PF.dim)
    }
}
