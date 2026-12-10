package com.jondude.partforge.measure

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import com.jondude.partforge.MainActivity
import com.jondude.partforge.coach.Brain
import com.jondude.partforge.coach.Checks
import com.jondude.partforge.coach.Coach
import com.jondude.partforge.coach.Mode
import com.jondude.partforge.ui.PF
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private data class Reading(val label: String, val points: List<Offset>, val value: String)

/**
 * Measure a real object from a photo. A card or a sheet of paper lying flat beside it sets the scale:
 * Jon drags four handles onto its corners, then taps points to measure lengths (two taps) or holes and
 * round parts (three taps on the edge). Caliper readings can be typed in as well. Everything goes to
 * the coach, which either teaches Jon to model the part or models it for Jon.
 */
@Composable
fun MeasureScreen(act: MainActivity, onClose: () -> Unit, onSent: () -> Unit) {
    val scope = rememberCoroutineScope()
    val bridge by act.bridge.collectAsState()
    var photo by remember { mutableStateOf<Bitmap?>(null) }
    var image by remember { mutableStateOf<ImageBitmap?>(null) }
    var loadError by remember { mutableStateOf("") }
    var corners by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var ref by remember { mutableStateOf(Reference.CARD) }
    var customW by remember { mutableStateOf("100") }
    var customH by remember { mutableStateOf("100") }
    var circleTool by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var readings by remember { mutableStateOf<List<Reading>>(emptyList()) }
    var calipers by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var calLabel by remember { mutableStateOf("") }
    var calValue by remember { mutableStateOf("") }
    var want by remember { mutableStateOf("") }
    var shotFile by remember { mutableStateOf<File?>(null) }

    BackHandler { onClose() }

    fun load(uri: Uri) {
        scope.launch {
            loadError = ""
            val bmp = withContext(Dispatchers.IO) { runCatching { decodePhoto(act, uri) }.getOrNull() }
            if (bmp == null) { loadError = "That photo couldn't be opened."; return@launch }
            photo = bmp
            image = bmp.asImageBitmap()
            val w = bmp.width.toFloat(); val h = bmp.height.toFloat()
            val s = min(w, h) * 0.18f
            corners = listOf(Offset(w / 2 - s * 1.4f, h / 2 - s), Offset(w / 2 + s * 1.4f, h / 2 - s), Offset(w / 2 + s * 1.4f, h / 2 + s), Offset(w / 2 - s * 1.4f, h / 2 + s))
            pending = emptyList(); readings = emptyList()
        }
    }
    val take = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = shotFile
        if (ok && f != null) load(Uri.fromFile(f))
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> if (uri != null) load(uri) }

    val refSize: Pair<Double, Double>? = if (ref == Reference.CUSTOM) {
        val w = customW.toDoubleOrNull(); val h = customH.toDoubleOrNull()
        if (w != null && h != null && w > 0 && h > 0) w to h else null
    } else ref.widthMm to ref.heightMm
    val homography = remember(corners, refSize, ref) {
        if (corners.size != 4 || refSize == null) null else {
            val landscape = dist(corners[0], corners[1]) >= dist(corners[1], corners[2])
            Homography.fromPoints(corners.map { it.x.toDouble() to it.y.toDouble() }, ref.corners(refSize.first, refSize.second, landscape))
        }
    }

    fun measure(points: List<Offset>): String? {
        val hg = homography ?: return null
        return if (points.size == 2) {
            Checks.fmt(hg.distance(points[0].x.toDouble() to points[0].y.toDouble(), points[1].x.toDouble() to points[1].y.toDouble())) + " mm"
        } else {
            val m = points.map { hg.map(it.x.toDouble(), it.y.toDouble()) }
            Homography.circle(m[0], m[1], m[2])?.let { "Ø " + Checks.fmt(it.third * 2) + " mm" }
        }
    }

    fun addPoint(p: Offset) {
        val next = pending + p
        val need = if (circleTool) 3 else 2
        if (next.size < need) { pending = next; return }
        pending = emptyList()
        val value = measure(next) ?: return
        val n = readings.count { (it.points.size == 3) == circleTool } + 1
        readings = readings + Reading(if (circleTool) "Round $n" else "Length $n", next, value)
    }

    fun summary(): String = buildString {
        if (photo != null && refSize != null) {
            append("Here's a photo of the real thing. The scale comes from a ${ref.label.lowercase()} (${Checks.fmt(refSize.first)} × ${Checks.fmt(refSize.second)} mm) lying flat in the picture. ")
            append("Sizes from the photo are only exact on the surface the reference lies on.\n")
        }
        val all = readings.map { r -> r.label to measure(r.points).orEmpty() }
        if (all.isNotEmpty()) append("Measured on the photo: ").append(all.joinToString("; ") { "${it.first}: ${it.second}" }).append("\n")
        if (calipers.isNotEmpty()) append("Caliper readings: ").append(calipers.joinToString("; ") { "${it.first}: ${it.second} mm" }).append("\n")
        if (want.isNotBlank()) append("What I want to make: ").append(want.trim()).append("\n")
    }

    fun send(mode: Mode) {
        val text = summary().trim()
        if (text.isBlank()) return
        val jpeg = photo?.let { jpegOf(it) }
        Coach.setMode(mode)
        val ask = if (mode == Mode.BUILD) "\nPlease build this part for me in the modeler." else "\nPlease teach me how to model this part myself, one step at a time."
        scope.launch { Coach.send(bridge, text + ask, jpeg) }
        onSent()
    }

    Row(Modifier.fillMaxSize().background(PF.bg).pointerInput(Unit) { detectTapGestures { } }) {
        // The photo, with the reference handles and the measurements drawn on it.
        Box(Modifier.weight(1f).fillMaxHeight().padding(8.dp)) {
            val img = image
            if (img == null) {
                Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Put a credit card or a sheet of paper flat next to the object, then take the photo from straight above.", color = PF.text)
                    Spacer(Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = {
                            val dir = File(act.cacheDir, "photos").apply { mkdirs() }
                            dir.listFiles()?.forEach { it.delete() }
                            val f = File(dir, "photo-${System.currentTimeMillis()}.jpg")
                            shotFile = f
                            try { take.launch(FileProvider.getUriForFile(act, "${act.packageName}.updates", f)) } catch (e: Exception) { loadError = "No camera app is available." }
                        }) { Text("Take a photo") }
                        OutlinedButton(onClick = { try { pick.launch("image/*") } catch (e: Exception) { loadError = "No photo picker is available." } }) { Text("Pick a photo") }
                    }
                    if (loadError.isNotBlank()) Text(loadError, color = PF.bad, modifier = Modifier.padding(top = 10.dp))
                }
            } else {
                PhotoCanvas(img, corners, pending, readings, onCorners = { corners = it }, onTap = { addPoint(it) })
            }
        }
        // The controls.
        Column(Modifier.width(380.dp).fillMaxHeight().background(PF.panel).verticalScroll(rememberScrollState()).padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Measure", color = PF.text, fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = onClose) { Text("Close") }
            }
            if (image != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = { image = null; photo = null; corners = emptyList(); readings = emptyList(); pending = emptyList() }) { Text("New photo") }
                }
                Label("1. Scale reference")
                Text("Drag the four orange dots onto the corners of your reference.", color = PF.dim, fontSize = 13.sp)
                Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Reference.entries.forEach { r ->
                        FilterChip(selected = ref == r, onClick = { ref = r }, label = { Text(when (r) { Reference.CARD -> "Card"; Reference.LETTER -> "Letter"; Reference.A4 -> "A4"; Reference.CUSTOM -> "Custom" }, fontSize = 12.sp) })
                    }
                }
                if (ref == Reference.CUSTOM) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NumberField("Width mm", customW, Modifier.weight(1f)) { customW = it }
                    NumberField("Height mm", customH, Modifier.weight(1f)) { customH = it }
                } else Text("${ref.label}: ${Checks.fmt(ref.widthMm)} × ${Checks.fmt(ref.heightMm)} mm", color = PF.dim, fontSize = 13.sp)
                if (homography == null) Text("Those corners don't make a usable shape yet.", color = PF.orange, fontSize = 13.sp)

                Label("2. Measure")
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = !circleTool, onClick = { circleTool = false; pending = emptyList() }, label = { Text("Length (2 taps)") })
                    FilterChip(selected = circleTool, onClick = { circleTool = true; pending = emptyList() }, label = { Text("Hole or round (3 taps)") })
                }
                Text("Tap on the photo. Only things lying on the same flat surface as the reference measure exactly.", color = PF.dim, fontSize = 12.sp)
                readings.forEachIndexed { i, r ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${r.label}: ${measure(r.points) ?: r.value}", color = PF.text, modifier = Modifier.weight(1f))
                        TextButton(onClick = { readings = readings.filterIndexed { j, _ -> j != i } }) { Text("Remove") }
                    }
                }
            }

            Label(if (image != null) "3. Caliper or ruler readings" else "Caliper or ruler readings")
            calipers.forEachIndexed { i, (l, v) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("$l: $v mm", color = PF.text, modifier = Modifier.weight(1f))
                    TextButton(onClick = { calipers = calipers.filterIndexed { j, _ -> j != i } }) { Text("Remove") }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(calLabel, { calLabel = it }, label = { Text("What") }, singleLine = true, modifier = Modifier.weight(1.3f))
                NumberField("mm", calValue, Modifier.weight(1f)) { calValue = it }
                TextButton(enabled = calValue.toDoubleOrNull() != null, onClick = {
                    calipers = calipers + ((calLabel.ifBlank { "Size ${calipers.size + 1}" }).trim() to calValue.trim())
                    calLabel = ""; calValue = ""
                }) { Text("Add") }
            }

            Label("What do you want to make?")
            OutlinedTextField(want, { want = it }, placeholder = { Text("A cover for this outlet box, 3 mm thick") }, modifier = Modifier.fillMaxWidth(), minLines = 2)

            HorizontalDivider(Modifier.padding(vertical = 12.dp), color = PF.line)
            if (photo != null && !Brain.canSee) Text("Add a Claude API key in Settings so the coach can look at the photo. Without it, the coach gets the numbers only.", color = PF.orange, fontSize = 12.sp)
            val ready = summary().isNotBlank()
            Button(enabled = ready, onClick = { send(Mode.TEACH) }, modifier = Modifier.fillMaxWidth()) { Text("Teach me to model it") }
            OutlinedButton(enabled = ready, onClick = { send(Mode.BUILD) }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) { Text("Build it for me") }
        }
    }
}

@Composable
private fun Label(text: String) {
    Text(text, color = PF.text, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 14.dp, bottom = 4.dp))
}

@Composable
private fun NumberField(label: String, value: String, modifier: Modifier, onChange: (String) -> Unit) {
    OutlinedTextField(
        value, { v -> onChange(v.filter { it.isDigit() || it == '.' }) }, label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = modifier
    )
}

@Composable
private fun PhotoCanvas(
    img: ImageBitmap, corners: List<Offset>, pending: List<Offset>, readings: List<Reading>,
    onCorners: (List<Offset>) -> Unit, onTap: (Offset) -> Unit
) {
    var dragging by remember { mutableStateOf(-1) }
    var fit by remember { mutableStateOf(Fit(1f, Offset.Zero)) }
    val current by androidx.compose.runtime.rememberUpdatedState(corners)

    Canvas(
        Modifier.fillMaxSize()
            .pointerInput(img) {
                detectTapGestures { pos -> onTap(fit.toImage(pos)) }
            }
            .pointerInput(img) {
                detectDragGestures(
                    onDragStart = { pos ->
                        val reach = 48.dp.toPx()
                        val hit = current.withIndex().minByOrNull { (_, c) -> dist(fit.toScreen(c), pos) }
                        dragging = if (hit != null && dist(fit.toScreen(hit.value), pos) < reach) hit.index else -1
                    },
                    onDragEnd = { dragging = -1 },
                    onDragCancel = { dragging = -1 },
                    onDrag = { change, amount ->
                        val i = dragging
                        if (i >= 0) {
                            change.consume()
                            val c = current[i] + amount / fit.scale
                            val clamped = Offset(c.x.coerceIn(0f, img.width.toFloat()), c.y.coerceIn(0f, img.height.toFloat()))
                            onCorners(current.mapIndexed { j, o -> if (j == i) clamped else o })
                        }
                    }
                )
            }
    ) {
        val scale = min(size.width / img.width, size.height / img.height)
        val origin = Offset((size.width - img.width * scale) / 2, (size.height - img.height * scale) / 2)
        val f = Fit(scale, origin)
        if (f != fit) fit = f
        drawImage(img, dstOffset = IntOffset(origin.x.roundToInt(), origin.y.roundToInt()),
            dstSize = IntSize((img.width * scale).roundToInt(), (img.height * scale).roundToInt()))

        val stroke = 2.dp.toPx()
        if (corners.size == 4) {
            val path = Path().apply {
                moveTo(f.toScreen(corners[0]).x, f.toScreen(corners[0]).y)
                for (i in 1..3) lineTo(f.toScreen(corners[i]).x, f.toScreen(corners[i]).y)
                close()
            }
            drawPath(path, PF.orange, style = Stroke(stroke))
            corners.forEach { c ->
                drawCircle(Color.Black.copy(alpha = 0.5f), 13.dp.toPx(), f.toScreen(c))
                drawCircle(PF.orange, 9.dp.toPx(), f.toScreen(c), style = Stroke(3.dp.toPx()))
            }
        }
        readings.forEach { r -> drawReading(r.points, f, stroke) }
        pending.forEach { p -> drawCircle(PF.blue, 5.dp.toPx(), f.toScreen(p)) }

        if (dragging in corners.indices) loupe(img, corners[dragging], f)
    }
}

private data class Fit(val scale: Float, val origin: Offset) {
    fun toScreen(p: Offset) = origin + p * scale
    fun toImage(p: Offset) = (p - origin) / scale
}

private fun DrawScope.drawReading(points: List<Offset>, f: Fit, stroke: Float) {
    val s = points.map { f.toScreen(it) }
    if (s.size == 2) {
        drawLine(PF.blue, s[0], s[1], stroke)
    } else {
        val c = Homography.circle(s[0].x.toDouble() to s[0].y.toDouble(), s[1].x.toDouble() to s[1].y.toDouble(), s[2].x.toDouble() to s[2].y.toDouble())
        if (c != null) drawCircle(PF.blue, c.third.toFloat(), Offset(c.first.toFloat(), c.second.toFloat()), style = Stroke(stroke))
    }
    s.forEach { drawCircle(PF.blue, 4.dp.toPx(), it) }
}

/** A magnified view of the photo around the handle being dragged, so it lands exactly on the corner. */
private fun DrawScope.loupe(img: ImageBitmap, at: Offset, f: Fit) {
    val r = 70.dp.toPx()
    val center = Offset(r + 12.dp.toPx(), r + 12.dp.toPx())
    val zoom = 3f
    val srcSide = max(8, (2 * r / (f.scale * zoom)).roundToInt()).coerceAtMost(min(img.width, img.height))
    val sx = (at.x - srcSide / 2f).roundToInt().coerceIn(0, img.width - srcSide)
    val sy = (at.y - srcSide / 2f).roundToInt().coerceIn(0, img.height - srcSide)
    val circle = Path().apply { addOval(Rect(center, r)) }
    clipPath(circle) {
        drawRect(Color.Black, Offset(center.x - r, center.y - r), androidx.compose.ui.geometry.Size(2 * r, 2 * r))
        drawImage(img, srcOffset = IntOffset(sx, sy), srcSize = IntSize(srcSide, srcSide),
            dstOffset = IntOffset((center.x - r).roundToInt(), (center.y - r).roundToInt()), dstSize = IntSize((2 * r).roundToInt(), (2 * r).roundToInt()))
    }
    // Where the handle sits inside the magnified square.
    val k = 2 * r / srcSide
    val p = Offset(center.x - r + (at.x - sx) * k, center.y - r + (at.y - sy) * k)
    drawLine(PF.orange, Offset(p.x - 14.dp.toPx(), p.y), Offset(p.x + 14.dp.toPx(), p.y), 1.5.dp.toPx())
    drawLine(PF.orange, Offset(p.x, p.y - 14.dp.toPx()), Offset(p.x, p.y + 14.dp.toPx()), 1.5.dp.toPx())
    drawCircle(PF.text, r, center, style = Stroke(2.dp.toPx()))
}

private fun dist(a: Offset, b: Offset) = hypot(a.x - b.x, a.y - b.y)

/** Opens a photo at a size the tablet can hold, turned the right way up. */
private fun decodePhoto(ctx: Context, uri: Uri): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0) return null
    var sample = 1
    while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 2400) sample *= 2
    val bmp = ctx.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
    } ?: return null
    val turn = ctx.contentResolver.openInputStream(uri)?.use {
        when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
    } ?: 0f
    if (turn == 0f) return bmp
    val out = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(turn) }, true)
    if (out !== bmp) bmp.recycle()
    return out
}

/** The photo as a JPEG small enough to send to the coach. */
private fun jpegOf(bmp: Bitmap): ByteArray {
    val scale = min(1f, 1568f / max(bmp.width, bmp.height))
    val small = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).roundToInt(), (bmp.height * scale).roundToInt(), true) else bmp
    val out = ByteArrayOutputStream()
    small.compress(Bitmap.CompressFormat.JPEG, 85, out)
    if (small !== bmp) small.recycle()
    return out.toByteArray()
}
