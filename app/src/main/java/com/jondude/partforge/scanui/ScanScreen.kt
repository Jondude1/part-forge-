package com.jondude.partforge.scanui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jondude.partforge.MainActivity
import com.jondude.partforge.core.Prefs
import com.jondude.partforge.scan.Board
import com.jondude.partforge.scan.Scan
import com.jondude.partforge.ui.PF
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Scan a part from photos: print the board, connect PartForge Camera on the phone, take the four
 * required photos (top, bottom, left side, right side) and up to two more, then build the part and
 * bring it into the model.
 */
@Composable
fun ScanScreen(act: MainActivity, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val bridge by act.bridge.collectAsState()
    val slots by ScanSession.slots.collectAsState()
    val pairing by ScanSession.pairing.collectAsState()
    val phone by ScanSession.phone.collectAsState()
    val problem by ScanSession.problem.collectAsState()
    val stage by ScanBuild.stage.collectAsState()
    var picking by remember { mutableStateOf<Scan.Rest?>(null) }
    var pickError by remember { mutableStateOf("") }

    DisposableEffect(Unit) {
        ScanSession.open()
        onDispose { ScanSession.close() }
    }
    BackHandler { onClose() }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        val rest = picking
        picking = null
        if (uri == null || rest == null) return@rememberLauncherForActivityResult
        scope.launch {
            val bytes = withContext(Dispatchers.IO) {
                runCatching { act.contentResolver.openInputStream(uri)?.use { s -> s.readBytes().takeIf { it.size < 40 * 1024 * 1024 } } }.getOrNull()
            }
            if (bytes == null) pickError = "That photo couldn't be opened." else { pickError = ""; ScanSession.addFromGallery(rest, bytes) }
        }
    }

    Row(Modifier.fillMaxSize().background(PF.bg).pointerInput(Unit) { detectTapGestures { } }) {
        // Left: setting up.
        Column(Modifier.width(380.dp).fillMaxHeight().background(PF.panel).verticalScroll(rememberScrollState()).padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Scan a part", color = PF.text, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, "Close", tint = PF.text) }
            }
            Text("The board and phone stay put. You turn the part between photos.", color = PF.dim, fontSize = 14.sp)

            Heading("1. Print the board")
            Text("Print on Letter paper at actual size (100%), and lay it flat under the phone holder.", color = PF.text, fontSize = 14.sp)
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = { BoardPrint.print(act) }) {
                Icon(Icons.Outlined.Print, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Print the board")
            }
            Spacer(Modifier.height(10.dp))
            Calibration()

            Heading("2. Connect PartForge Camera")
            when {
                phone != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.PhoneAndroid, null, tint = PF.good)
                    Spacer(Modifier.width(8.dp))
                    Text("Connected to $phone. Take the photos on the phone.", color = PF.text, fontSize = 14.sp)
                }
                pairing != null -> {
                    Text("Open PartForge Camera on the phone and scan this code. Both need the same Wi-Fi.", color = PF.text, fontSize = 14.sp)
                    Spacer(Modifier.height(10.dp))
                    val qr = remember(pairing!!.qr) { Qr.bitmap(pairing!!.qr).asImageBitmap() }
                    Image(qr, "Code for PartForge Camera", Modifier.size(220.dp).clip(RoundedCornerShape(8.dp)))
                    Text("Tablet at ${pairing!!.hosts.first()}, port ${pairing!!.port}", color = PF.dim, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                }
                else -> Text(problem ?: "Getting ready for the phone…", color = if (problem != null) PF.amber else PF.dim, fontSize = 14.sp)
            }
            Spacer(Modifier.height(8.dp))
            Text("No phone app? Each photo below can come from the gallery instead.", color = PF.dim, fontSize = 13.sp)
            if (pickError.isNotBlank()) Text(pickError, color = PF.bad, fontSize = 13.sp)
        }

        // Right: the photos and the build.
        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(20.dp)) {
            Text("3. Take the photos", color = PF.text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text("Set the part in the middle of the board with its front toward the arrow. Top, bottom, left and right are needed; front and back help when something sticks up from the top.", color = PF.dim, fontSize = 14.sp)
            Spacer(Modifier.height(12.dp))
            for (row in Scan.ORDER.chunked(2)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    for (rest in row) {
                        val slot = slots[rest] ?: ScanSession.Slot(rest)
                        PhotoCard(slot, rest in ScanSession.required, Modifier.weight(1f),
                            onPick = { picking = rest; runCatching { pick.launch("image/*") }.onFailure { picking = null; pickError = "No photo picker is available." } },
                            onRemove = { ScanSession.remove(rest) })
                    }
                }
                Spacer(Modifier.height(12.dp))
            }

            Text("4. Build the part", color = PF.text, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))
            Spacer(Modifier.height(8.dp))
            val working = stage is ScanBuild.Stage.Working
            val canBuild = ScanSession.ready(slots) && !working
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { scope.launch { ScanBuild.run(bridge, act.cacheDir) } }, enabled = canBuild) { Text("Build it and add it to the model") }
                Spacer(Modifier.width(12.dp))
                if (!ScanSession.ready(slots)) {
                    val missing = ScanSession.required.filter { slots[it]?.state != ScanSession.State.OK }.joinToString(", ") { it.label.lowercase() }
                    Text("Still needed: $missing", color = PF.dim, fontSize = 14.sp)
                }
            }
            Spacer(Modifier.height(10.dp))
            when (val s = stage) {
                is ScanBuild.Stage.Working -> {
                    Text(s.what + "…", color = PF.text, fontSize = 14.sp)
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(progress = { s.fraction }, modifier = Modifier.fillMaxWidth())
                }
                is ScanBuild.Stage.Done -> Column(Modifier.fillMaxWidth().background(PF.card, RoundedCornerShape(10.dp)).padding(14.dp)) {
                    val m = s.measured
                    Text("The part is in the model as ${s.body}.", color = PF.good, fontWeight = FontWeight.Bold)
                    Text("Measured ${ScanBuild.mm(m[0])} × ${ScanBuild.mm(m[1])} × ${ScanBuild.mm(m[2])} mm (left to right, front to back, height). Check one size with a ruler before you build around it.", color = PF.text, fontSize = 14.sp)
                    s.warnings.forEach { Text(it, color = PF.amber, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp)) }
                    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = onClose) { Text("See it in the model") }
                        OutlinedButton(onClick = { ScanSession.clear(); ScanBuild.stage.value = ScanBuild.Stage.Idle }) { Text("Scan another part") }
                    }
                }
                is ScanBuild.Stage.Failed -> Text(s.message, color = PF.bad, fontSize = 14.sp)
                ScanBuild.Stage.Idle -> {}
            }
        }
    }
}

@Composable
private fun Heading(text: String) {
    Text(text, color = PF.text, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 20.dp, bottom = 6.dp))
}

/** The printed board's check bar, measured with a ruler, corrects a printer that scaled the page. */
@Composable
private fun Calibration() {
    var text by remember { mutableStateOf(String.format(Locale.US, "%.1f", Prefs.boardScale * Board.CHECK_BAR)) }
    val v = text.toDoubleOrNull()
    val ok = v != null && v in 90.0..110.0
    OutlinedTextField(
        value = text,
        onValueChange = { t -> text = t; t.toDoubleOrNull()?.takeIf { it in 90.0..110.0 }?.let { Prefs.boardScale = (it / Board.CHECK_BAR).toFloat() } },
        label = { Text("The 100 mm check bar measures (mm)") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        isError = !ok,
        modifier = Modifier.fillMaxWidth()
    )
    Text(
        if (ok) "Leave it at 100 unless your ruler says the bar on the print is longer or shorter." else "Type a length between 90 and 110 mm. If it's further off, print again at actual size.",
        color = if (ok) PF.dim else PF.bad, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp)
    )
}

@Composable
private fun PhotoCard(slot: ScanSession.Slot, required: Boolean, modifier: Modifier, onPick: () -> Unit, onRemove: () -> Unit) {
    val border = when (slot.state) {
        ScanSession.State.OK -> PF.good
        ScanSession.State.BAD -> PF.bad
        else -> PF.line
    }
    Column(modifier.background(PF.card, RoundedCornerShape(10.dp)).border(1.dp, border, RoundedCornerShape(10.dp)).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            when (slot.state) {
                ScanSession.State.OK -> Icon(Icons.Outlined.CheckCircle, null, tint = PF.good)
                ScanSession.State.BAD -> Icon(Icons.Outlined.ErrorOutline, null, tint = PF.bad)
                ScanSession.State.CHECKING -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                ScanSession.State.EMPTY -> Icon(Icons.Outlined.RadioButtonUnchecked, null, tint = PF.dim)
            }
            Spacer(Modifier.width(8.dp))
            Text(slot.rest.label, color = PF.text, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text(if (required) "Needed" else "Optional", color = if (required) PF.amber else PF.dim, fontSize = 12.sp)
        }
        Text(slot.rest.how, color = PF.dim, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
        slot.thumb?.let { t ->
            val img = remember(t) { t.asImageBitmap() }
            Box(Modifier.padding(top = 8.dp).fillMaxWidth().height(150.dp).clip(RoundedCornerShape(6.dp)).background(PF.bg)) {
                Image(img, "${slot.rest.label} photo", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            }
        }
        if (slot.message.isNotBlank()) Text(slot.message, color = if (slot.state == ScanSession.State.BAD) PF.bad else PF.text, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
        Row {
            TextButton(onClick = onPick, enabled = slot.state != ScanSession.State.CHECKING) { Text(if (slot.state == ScanSession.State.EMPTY) "Pick a photo" else "Use another photo") }
            if (slot.state == ScanSession.State.OK || slot.state == ScanSession.State.BAD) TextButton(onClick = onRemove) { Text("Remove") }
        }
    }
}
