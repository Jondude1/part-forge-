package com.jondude.partforge.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jondude.partforge.BuildConfig
import com.jondude.partforge.MainActivity
import com.jondude.partforge.coach.Brain
import com.jondude.partforge.coach.Checks
import com.jondude.partforge.coach.Coach
import com.jondude.partforge.coach.Lessons
import com.jondude.partforge.coach.Mode
import com.jondude.partforge.core.Designs
import com.jondude.partforge.core.FileActions
import com.jondude.partforge.core.Prefs
import com.jondude.partforge.engine.Bridge
import com.jondude.partforge.engine.TabletSetup
import com.jondude.partforge.engine.Engine
import com.jondude.partforge.engine.EngineSpec
import com.jondude.partforge.update.Updater
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.text.DateFormat
import java.util.Date

@Composable
fun SidePanel(act: MainActivity, bridge: Bridge?, tab: PanelTab, onTab: (PanelTab) -> Unit, onMeasure: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = tab.ordinal, containerColor = PF.panel, contentColor = PF.text) {
            PanelTab.entries.forEach { t -> Tab(selected = t == tab, onClick = { onTab(t) }, text = { Text(t.label) }) }
        }
        Box(Modifier.fillMaxSize()) {
            when (tab) {
                PanelTab.COACH -> CoachPanel(bridge, onTab, onMeasure)
                PanelTab.LEARN -> LearnPanel(act, bridge, onTab)
                PanelTab.FILES -> FilesPanel(act, bridge)
                PanelTab.SETTINGS -> SettingsPanel(act)
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, color = PF.text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.padding(top = 14.dp, bottom = 6.dp))
}

@Composable
private fun Card(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier.fillMaxWidth().background(PF.card, RoundedCornerShape(10.dp)).padding(12.dp)) { content() }
}

// ---------------------------------------------------------------- Coach

@Composable
private fun CoachPanel(bridge: Bridge?, onTab: (PanelTab) -> Unit, onMeasure: () -> Unit) {
    val scope = rememberCoroutineScope()
    val messages by Coach.messages.collectAsState()
    val busy by Coach.busy.collectAsState()
    val status by Coach.status.collectAsState()
    val mode by Coach.mode.collectAsState()
    val assignment by Coach.assignment.collectAsState()
    val checkpoint by Coach.checkpoint.collectAsState()
    val guideOn by Coach.guideOn.collectAsState()
    var input by remember { mutableStateOf("") }
    val list = rememberLazyListState()
    LaunchedEffect(messages.size) { if (messages.isNotEmpty()) list.animateScrollToItem(messages.size - 1) }

    fun send(text: String) {
        if (text.isBlank() || busy) return
        input = ""
        scope.launch { Coach.send(bridge, text.trim()) }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Mode.entries.forEach { m -> FilterChip(selected = m == mode, onClick = { Coach.setMode(m) }, label = { Text(m.label) }) }
        }
        Text(
            when (mode) {
                Mode.TEACH -> "The coach explains and checks your work. You do the modeling."
                Mode.SHOW -> "The coach does one step at a time and explains it, then you try the next."
                Mode.BUILD -> "The coach builds the part for you. You can undo its changes."
            },
            color = PF.dim, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp)
        )
        if (!Brain.configured) {
            Card(Modifier.padding(top = 10.dp)) {
                Text("The coach needs a brain. Add your Nexus address or a Claude API key in Settings.", color = PF.orange)
                TextButton(onClick = { onTab(PanelTab.SETTINGS) }) { Text("Open Settings") }
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp), state = list, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (messages.isEmpty()) item {
                Text(
                    "Tell the coach what you want to make, like \"a bracket to hold a 32 mm pipe to the wall\". " +
                        "It will break it into steps, show you the tool for each one, and check what you did.",
                    color = PF.dim
                )
            }
            items(messages) { m -> Bubble(m) }
        }
        if (busy) Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(16.dp), color = PF.blue, strokeWidth = 2.dp)
            Text(status.ifBlank { "Thinking" } + "…", color = PF.blue, fontSize = 13.sp, modifier = Modifier.weight(1f).padding(horizontal = 8.dp))
            TextButton(onClick = { Coach.stop() }) { Text("Stop") }
        }
        assignment?.let { a ->
            Card(Modifier.padding(vertical = 6.dp)) {
                Text("Your step", color = PF.dim, fontSize = 12.sp)
                Text(a.step, color = PF.text)
                Row {
                    TextButton(enabled = bridge != null && !busy, onClick = { scope.launch { bridge?.let { Coach.checkAssignment(it) } } }) { Text("Check my work") }
                    TextButton(enabled = !busy, onClick = { send("I'm stuck on this step. Can you give me a hint?") }) { Text("Hint") }
                }
            }
        }
        if (checkpoint != null && !busy) {
            TextButton(onClick = { scope.launch { bridge?.let { Coach.undoCoach(it) } } }) { Text("Undo the coach's changes") }
        }
        Row(Modifier.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = { send("What should I do next?") }, enabled = !busy) { Text("Next step?", fontSize = 12.sp) }
            OutlinedButton(onClick = onMeasure) { Text("Measure a thing", fontSize = 12.sp) }
            if (guideOn) TextButton(onClick = { Coach.hideGuide() }) { Text("Hide hints", fontSize = 12.sp) }
            if (messages.isNotEmpty()) TextButton(onClick = { Coach.clear() }, enabled = !busy) { Text("New chat", fontSize = 12.sp) }
        }
        Row(Modifier.padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = input, onValueChange = { input = it }, modifier = Modifier.weight(1f),
                placeholder = { Text("Ask the coach") }, maxLines = 5
            )
            IconButton(onClick = { send(input) }, enabled = !busy && input.isNotBlank()) {
                Icon(Icons.AutoMirrored.Filled.Send, "Send", tint = if (input.isNotBlank()) PF.blue else PF.dim)
            }
        }
    }
}

@Composable
private fun Bubble(m: Coach.Msg) {
    when (m.role) {
        "note" -> Text(m.text, color = PF.dim, fontStyle = FontStyle.Italic, fontSize = 13.sp)
        "problem" -> ProblemBubble(m)
        else -> {
            val mine = m.fromJon
            Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                Column(
                    Modifier.fillMaxWidth(0.9f)
                        .background(if (mine) PF.blue.copy(alpha = 0.22f) else PF.card, RoundedCornerShape(10.dp))
                        .padding(10.dp)
                ) {
                    if (m.jpeg != null) Text("Photo attached", color = PF.dim, fontSize = 12.sp)
                    Text(m.text, color = PF.text)
                }
            }
        }
    }
}

/** A failure in plain words, with the raw reply one tap away for when Jon wants to dig in. */
@Composable
private fun ProblemBubble(m: Coach.Msg) {
    var open by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth(0.9f)
            .background(PF.orange.copy(alpha = 0.12f), RoundedCornerShape(10.dp))
            .border(1.dp, PF.orange.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
            .padding(10.dp)
    ) {
        Text(m.text, color = PF.text)
        if (!m.details.isNullOrBlank()) {
            TextButton(onClick = { open = !open }) { Text(if (open) "Hide details" else "Show details", fontSize = 12.sp) }
            if (open) SelectionContainer {
                Text(m.details, color = PF.dim, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            }
        }
    }
}

// ---------------------------------------------------------------- Learn

@Composable
private fun LearnPanel(act: MainActivity, bridge: Bridge?, onTab: (PanelTab) -> Unit) {
    val scope = rememberCoroutineScope()
    var lessonId by remember { mutableStateOf(Prefs.lessonId) }
    var step by remember { mutableIntStateOf(Prefs.lessonStep) }
    var done by remember { mutableStateOf(Prefs.doneLessons) }
    var result by remember { mutableStateOf<Checks.Result?>(null) }
    var askFresh by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val lesson = Lessons.byId(lessonId)

    fun pick(id: String) { lessonId = id; step = 0; result = null; Prefs.lessonId = id; Prefs.lessonStep = 0 }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
        if (lesson == null) {
            Text("Ten short lessons. Each one teaches a tool on a real part, and the app checks your work as you go.", color = PF.dim)
            Lessons.all.forEachIndexed { i, l ->
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp).background(PF.card, RoundedCornerShape(10.dp)).clickable { pick(l.id) }.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(if (l.id in done) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked, null, tint = if (l.id in done) PF.good else PF.dim)
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text("${i + 1}. ${l.title}", color = PF.text, fontWeight = FontWeight.SemiBold)
                        Text(l.why, color = PF.dim, fontSize = 13.sp)
                    }
                }
            }
        } else {
        TextButton(onClick = { lessonId = ""; Prefs.lessonId = ""; result = null }) { Text("All lessons") }
        Text(lesson.title, color = PF.text, fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Text(lesson.why, color = PF.dim)
        if (lesson.freshStart && step == 0) {
            OutlinedButton(onClick = { askFresh = true }, enabled = bridge != null, modifier = Modifier.padding(top = 8.dp)) { Text("Start with an empty design") }
        }
        lesson.steps.forEachIndexed { i, s ->
            val current = i == step
            Column(
                Modifier.fillMaxWidth().padding(top = 8.dp)
                    .background(if (current) PF.card else PF.panel, RoundedCornerShape(10.dp))
                    .border(1.dp, if (current) PF.blue else PF.line, RoundedCornerShape(10.dp))
                    .clickable { step = i; Prefs.lessonStep = i; result = null }
                    .padding(12.dp)
            ) {
                Text("${i + 1}. ${s.title}", color = if (i < step) PF.good else PF.text, fontWeight = FontWeight.SemiBold)
                if (current) {
                    Text(s.how, color = PF.text, modifier = Modifier.padding(top = 4.dp))
                    result?.let { r -> Text(r.summary(), color = if (r.passed) PF.good else PF.orange, modifier = Modifier.padding(top = 6.dp)) }
                    if (error.isNotBlank()) Text(error, color = PF.bad, modifier = Modifier.padding(top = 6.dp))
                    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val spec = s.spec()
                        if (spec != null) Button(enabled = bridge != null, onClick = {
                            scope.launch {
                                error = ""
                                try { result = Checks.run(spec, bridge!!.inspect()) } catch (e: Exception) { error = e.message ?: "Couldn't read the design." }
                            }
                        }) { Text("Check my work") }
                        val last = i == lesson.steps.lastIndex
                        OutlinedButton(onClick = {
                            result = null
                            if (last) {
                                done = done + lesson.id; Prefs.doneLessons = done
                                val next = Lessons.all.getOrNull(Lessons.all.indexOf(lesson) + 1)
                                if (next != null) pick(next.id) else { lessonId = ""; Prefs.lessonId = "" }
                            } else { step = i + 1; Prefs.lessonStep = i + 1 }
                        }) { Text(if (last) "Finish lesson" else "Next step") }
                    }
                    TextButton(onClick = {
                        Coach.setMode(Mode.TEACH)
                        onTab(PanelTab.COACH)
                        scope.launch { Coach.send(bridge, "I'm on \"${s.title}\" in the lesson \"${lesson.title}\". Can you walk me through it?") }
                    }) { Text("Ask the coach about this step") }
                }
            }
        }
        }
    }

    if (askFresh && bridge != null) {
        AlertDialog(
            onDismissRequest = { askFresh = false },
            title = { Text("Start with an empty design?") },
            text = { Text("I'll keep the design on screen in Files as \"Before ${lesson?.title}\", then open a blank one.") },
            confirmButton = {
                Button(onClick = {
                    askFresh = false
                    scope.launch {
                        try {
                            val doc = bridge.request("document.export") as? JSONObject
                            val text = doc?.optString("text").orEmpty()
                            if (act.designs.hasFeatures(text)) act.designs.save("Before ${lesson?.title}", text)
                            bridge.execute("file.new", JSONObject().put("name", lesson?.title ?: "Lesson"))
                            runCatching { bridge.request("ui.home", JSONObject().put("open", false)) }
                        } catch (e: Exception) { error = e.message ?: "Couldn't start a new design." }
                    }
                }) { Text("Start fresh") }
            },
            dismissButton = { TextButton(onClick = { askFresh = false }) { Text("Cancel") } }
        )
    }
}

// ---------------------------------------------------------------- Files

@Composable
private fun FilesPanel(act: MainActivity, bridge: Bridge?) {
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    val newFile by act.newFile.collectAsState()
    val designs = remember(refresh) { act.designs.list() }
    val exports = remember(refresh, newFile) {
        (act.exportDir.listFiles { f -> f.isFile && !f.name.startsWith(".") } ?: emptyArray()).sortedByDescending { it.lastModified() }
    }
    var opening by remember { mutableStateOf<Designs.Entry?>(null) }
    var msg by remember { mutableStateOf("") }
    val fmt = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
        if (msg.isNotBlank()) Text(msg, color = PF.text, modifier = Modifier.padding(bottom = 6.dp))
        SectionTitle("Designs")
        if (designs.isEmpty()) Text("Nothing saved yet. Tap Save at the top to keep a design here.", color = PF.dim)
        designs.forEach { d ->
            Card(Modifier.padding(bottom = 6.dp)) {
                Text(d.name, color = PF.text, fontWeight = FontWeight.SemiBold)
                Text(fmt.format(Date(d.saved)), color = PF.dim, fontSize = 12.sp)
                Row {
                    TextButton(enabled = bridge != null, onClick = { opening = d }) { Text("Open") }
                    TextButton(onClick = { act.designs.delete(d); refresh++ }) { Text("Delete", color = PF.bad) }
                }
            }
        }
        SectionTitle("Exported files")
        if (exports.isEmpty()) Text("Files you export for the printer show up here.", color = PF.dim)
        exports.forEach { f -> ExportRow(act, f, onChange = { refresh++ }, onMsg = { msg = it }) }
        Spacer(Modifier.height(10.dp))
        Text("To bring in a STEP, STL or other file, use the modeler's own Import (File menu). It opens the tablet's file picker.", color = PF.dim, fontSize = 12.sp)
    }

    opening?.let { d ->
        AlertDialog(
            onDismissRequest = { opening = null },
            title = { Text("Open ${d.name}?") },
            text = { Text("It replaces the design on screen. Save that one first if you want to keep it.") },
            confirmButton = {
                Button(onClick = {
                    opening = null
                    scope.launch {
                        val b = bridge ?: return@launch
                        val pair = act.designs.read(d)
                        if (pair == null) { msg = "That design file couldn't be read."; return@launch }
                        try {
                            val r = b.request("document.import", JSONObject().put("text", pair.second).put("name", pair.first)) as? JSONObject
                            val errs = r?.optJSONArray("errors")?.length() ?: 0
                            Prefs.lastDesign = pair.first
                            msg = if (errs > 0) "Opened ${pair.first}, with $errs problem(s) in its history." else "Opened ${pair.first}."
                        } catch (e: Exception) { msg = e.message ?: "It didn't open." }
                    }
                }) { Text("Open") }
            },
            dismissButton = { TextButton(onClick = { opening = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun ExportRow(act: MainActivity, f: File, onChange: () -> Unit, onMsg: (String) -> Unit) {
    Card(Modifier.padding(bottom = 6.dp)) {
        Text(f.name, color = PF.text, fontWeight = FontWeight.SemiBold)
        Text("${"%.1f".format(f.length() / 1_000_000.0)} MB", color = PF.dim, fontSize = 12.sp)
        Row {
            TextButton(onClick = { if (!FileActions.open(act, f)) onMsg("No app on this tablet opens ${f.extension.uppercase()} files.") }) { Text("Open") }
            TextButton(onClick = { FileActions.share(act, f) }) { Text("Share") }
            TextButton(onClick = { onMsg(if (FileActions.saveToDownloads(act, f)) "Saved ${f.name} to Downloads/PartForge." else "That copy didn't save.") }) { Text("To Downloads") }
            TextButton(onClick = { f.delete(); onChange() }) { Text("Delete", color = PF.bad) }
        }
    }
}

// ---------------------------------------------------------------- Settings

/** Pen and touch: how the S Pen and fingers work in the modeler, and how big its controls are. */
@Composable
private fun TabletSettings(act: MainActivity) {
    val scope = rememberCoroutineScope()
    var pencil by remember { mutableStateOf(Prefs.pencilMode) }
    var size by remember { mutableStateOf(TabletSetup.size(Prefs.uiScale.toDouble())) }
    var twist by remember { mutableStateOf(Prefs.twistTurns) }
    var pen by remember { mutableStateOf(TabletSetup.penButton(Prefs.penButton)) }
    val rail by act.toolRail.collectAsState()
    var draw by remember { mutableStateOf(Prefs.penDraw) }
    val signals by act.penSignals.collectAsState()
    val lastShape by act.lastPenShape.collectAsState()
    fun applyNow() = scope.launch { act.applyTablet() }

    SectionTitle("Pen and touch")
    SettingSwitch(
        "Draw with the S Pen",
        if (draw) "Draw a line, a box shape or a circle on a flat face or on empty space, and it becomes an exact sketch shape. " +
            "Tap with the pen to pick. While a tool is running, the pen works the tool instead."
        else "The S Pen picks and works tools like a mouse; shapes are drawn with the Sketch tools.",
        draw
    ) { draw = it; Prefs.penDraw = it; applyNow() }
    if (lastShape != null) Text("Last shape the pen drew: $lastShape", color = PF.dim, fontSize = 12.sp)
    SettingSwitch(
        "S Pen draws, fingers move the view",
        if (pencil) "One finger turns the view, two fingers slide it, pinch zooms. A finger tap clicks, and a resting palm is ignored."
        else "Fingers and the S Pen both work like a mouse.",
        pencil
    ) { pencil = it; Prefs.pencilMode = it; applyNow() }
    SettingSwitch("Twist two fingers to roll the view", "Off keeps two fingers for sliding and zooming only.", twist) {
        twist = it; Prefs.twistTurns = it; applyNow()
    }
    SettingSwitch("Tool rail", "Large buttons beside the modeler for the tools most parts need.", rail) {
        Prefs.toolRail = it; act.toolRail.value = it
    }
    Text("Size of the modeler's buttons and text", color = PF.text, modifier = Modifier.padding(top = 10.dp))
    Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        TabletSetup.SIZES.forEach { (v, l) ->
            FilterChip(selected = size == v, onClick = { size = v; Prefs.uiScale = v.toFloat(); applyNow() }, label = { Text(l) })
        }
    }
    Text("S Pen side button", color = PF.text, modifier = Modifier.padding(top = 10.dp))
    Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        TabletSetup.PenButton.entries.forEach { b ->
            FilterChip(selected = pen == b, onClick = { pen = b; Prefs.penButton = b.name; applyNow() }, label = { Text(b.label) })
        }
    }
    Text("S Pen Air Actions", color = PF.text, modifier = Modifier.padding(top = 12.dp))
    Text(
        "Hold the S Pen's button and wave it in the air: left to undo, right to redo, up to fit the part, down to cancel a tool, " +
            "and a circle to turn to the next view. A press finishes a sketch and a double press starts Push/Pull. " +
            "Turn them on, or change the gestures, in your tablet's Settings under Advanced features, S Pen, Air actions, PartForge.",
        color = PF.dim, fontSize = 12.sp
    )
    Text("S Pen signals PartForge received", color = PF.text, modifier = Modifier.padding(top = 10.dp))
    if (signals.isEmpty()) {
        Text(
            "None yet. Hold the S Pen's button and swipe it left in the air. If nothing shows up here, the tablet didn't send it: " +
                "check that PartForge is listed and switched on under Air actions. The S Pen must be one that connects by Bluetooth.",
            color = PF.dim, fontSize = 12.sp
        )
    } else {
        signals.forEach { Text(it, color = PF.dim, fontSize = 12.sp) }
    }
    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { act.showGestures.value = true }) { Text("Show the gestures") }
        OutlinedButton(onClick = { act.showWelcome.value = true }) { Text("Show the welcome") }
    }
}

@Composable
private fun SettingSwitch(title: String, detail: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = PF.text)
            Text(detail, color = PF.dim, fontSize = 12.sp)
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = on, onCheckedChange = onChange)
    }
}

@Composable
private fun SettingsPanel(act: MainActivity) {
    val scope = rememberCoroutineScope()
    var host by remember { mutableStateOf(Prefs.nexusHost) }
    var atlas by remember { mutableStateOf(Prefs.atlasUrlOverride) }
    var token by remember { mutableStateOf(Prefs.nexusToken) }
    var key by remember { mutableStateOf(Prefs.claudeKey) }
    var model by remember { mutableStateOf(Prefs.claudeModel) }
    var order by remember { mutableStateOf(Prefs.brainOrder) }
    var renderer by remember { mutableStateOf(Prefs.renderer) }
    var test by remember { mutableStateOf("") }
    var reinstall by remember { mutableStateOf(false) }
    val upStatus by Updater.status.collectAsState()
    val rel by Updater.available.collectAsState()

    fun saveBrain() {
        Prefs.nexusHost = host; Prefs.atlasUrlOverride = atlas; Prefs.nexusToken = token
        Prefs.claudeKey = key; Prefs.claudeModel = model.ifBlank { "claude-opus-5-5" }; Prefs.brainOrder = order
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
        SectionTitle("Coach brain")
        Text("The coach asks Nexus first and Claude if Nexus can't be reached. Photos always go to Claude, because only Claude can see them.", color = PF.dim, fontSize = 12.sp)
        OutlinedTextField(host, { host = it }, label = { Text("Nexus address (Tailscale)") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
        OutlinedTextField(atlas, { atlas = it }, label = { Text("ATLAS URL (optional, overrides the address)") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
        OutlinedTextField(token, { token = it }, label = { Text("Nexus token") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
        OutlinedTextField(key, { key = it }, label = { Text("Claude API key") }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
        OutlinedTextField(model, { model = it }, label = { Text("Claude model") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(selected = order == "nexus", onClick = { order = "nexus" }, label = { Text("Nexus first") })
            FilterChip(selected = order == "claude", onClick = { order = "claude" }, label = { Text("Claude first") })
        }
        Row {
            Button(onClick = { saveBrain(); test = "Saved." }) { Text("Save") }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = {
                saveBrain(); test = "Testing…"
                scope.launch {
                    test = try {
                        val r = Brain.ask("Reply with the single word ready.", listOf(Brain.Turn("user", "Are you there?")))
                        "${Brain.lastRoute} answered: ${r.take(80)}"
                    } catch (e: Exception) { "No answer: ${e.message}" }
                }
            }) { Text("Test") }
        }
        if (test.isNotBlank()) Text(test, color = PF.text, modifier = Modifier.padding(top = 6.dp))

        HorizontalDivider(Modifier.padding(top = 14.dp), color = PF.line)
        TabletSettings(act)

        HorizontalDivider(Modifier.padding(top = 14.dp), color = PF.line)
        SectionTitle("Graphics")
        Text("Auto uses WebGPU when the tablet supports it, and switches to WebGL by itself if WebGPU crashes.", color = PF.dim, fontSize = 12.sp)
        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("auto" to "Auto", "webgpu" to "WebGPU", "webgl" to "WebGL").forEach { (v, l) ->
                FilterChip(selected = renderer == v, onClick = { renderer = v; Prefs.renderer = v }, label = { Text(l) })
            }
        }
        OutlinedButton(onClick = { act.reloadEngine() }, modifier = Modifier.padding(top = 6.dp)) { Text("Reload the modeler") }

        HorizontalDivider(Modifier.padding(top = 14.dp), color = PF.line)
        SectionTitle("Updates")
        Text("PartForge ${BuildConfig.VERSION_NAME}", color = PF.text)
        if (upStatus.isNotBlank()) Text(upStatus, color = PF.dim)
        Row {
            OutlinedButton(onClick = { scope.launch { Updater.check(force = true) } }) { Text("Check now") }
            rel?.let { r ->
                Spacer(Modifier.width(8.dp))
                Button(onClick = { scope.launch { Updater.downloadAndInstall(act, r) } }) { Text("Install ${r.tag}") }
            }
        }

        HorizontalDivider(Modifier.padding(top = 14.dp), color = PF.line)
        SectionTitle("Modeler")
        Text("SolidCraft ${EngineSpec.VERSION}", color = PF.text)
        TextButton(onClick = { reinstall = true }) { Text("Download it again") }

        HorizontalDivider(Modifier.padding(top = 14.dp), color = PF.line)
        SectionTitle("Credits")
        Text(
            "The modeling engine is SolidCraft by Tangency Labs, used under its MIT and Apache 2.0 licenses. " +
                "PartForge is not made or endorsed by the SolidCraft project.",
            color = PF.dim, fontSize = 12.sp
        )
        TextButton(onClick = { act.openOutside(Uri.parse("https://github.com/tangency-labs/solidcraft")) }) { Text("SolidCraft on GitHub") }
        Spacer(Modifier.height(24.dp))
    }

    if (reinstall) {
        AlertDialog(
            onDismissRequest = { reinstall = false },
            title = { Text("Download the modeler again?") },
            text = { Text("This downloads about ${EngineSpec.SIZE / 1_000_000} MB. Your saved designs and exports stay.") },
            confirmButton = {
                Button(onClick = {
                    reinstall = false
                    Engine.dir(act).deleteRecursively()
                    Engine.refresh(act)
                    act.reloadEngine()
                    act.installEngine()
                }) { Text("Download") }
            },
            dismissButton = { TextButton(onClick = { reinstall = false }) { Text("Cancel") } }
        )
    }
}
