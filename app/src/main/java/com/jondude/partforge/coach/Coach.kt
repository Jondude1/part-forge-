package com.jondude.partforge.coach

import com.jondude.partforge.core.Prefs
import com.jondude.partforge.engine.Bridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * The modeling coach. It sees the live design, can look things up in SolidCraft's command list,
 * and, when Jon allows it, runs commands. Its main job is to teach: one step at a time, with a
 * check Jon can run on the work.
 */
object Coach {
    /** role is "user", "coach", "note", or "problem" (a failure, with the raw text in [details]). */
    data class Msg(val role: String, val text: String, val jpeg: ByteArray? = null, val details: String? = null) {
        val fromJon get() = role == "user"
    }
    /** A step the coach gave Jon, with the check that "Check my work" runs. */
    data class Assignment(val step: String, val spec: JSONObject)

    val messages = MutableStateFlow<List<Msg>>(emptyList())
    val busy = MutableStateFlow(false)
    val status = MutableStateFlow("")
    val assignment = MutableStateFlow<Assignment?>(null)
    /** The checkpoint taken before the coach's first change in a turn, for "Undo the coach's changes". */
    val checkpoint = MutableStateFlow<String?>(null)
    val mode = MutableStateFlow(runCatching { Mode.valueOf(Prefs.coachMode) }.getOrDefault(Mode.TEACH))

    /** Takes a picture of the modeling view. Set by the screen that owns the WebView. */
    var screenshot: (suspend () -> ByteArray?)? = null
    /** Shows the coach's guide (tap rings and ghost previews) and says what showed. Set by the activity. */
    var guide: (suspend (JSONObject) -> String)? = null
    /** Takes the guide down from places that can't wait for it. Set by the activity. */
    var hideGuideHook: (() -> Unit)? = null
    /** Whether a guide is showing, for the Hide hints button. */
    val guideOn = MutableStateFlow(false)

    fun hideGuide() { if (guideOn.value) hideGuideHook?.invoke() }

    private var commandCache: JSONArray? = null
    private const val MAX_ROUNDS = 8
    private const val HISTORY = 24

    fun setMode(m: Mode) { mode.value = m; Prefs.coachMode = m.name }

    fun clear() { messages.value = emptyList(); assignment.value = null; hideGuide() }

    fun note(text: String) { messages.value = messages.value + Msg("note", text) }

    private var turn: Job? = null
    @Volatile private var stopAsked = false

    /** Stops waiting for the coach's answer. */
    fun stop() { stopAsked = true; turn?.cancel(CancellationException("Stopped")) }

    /** Asks the brain and keeps [status] ticking, so a long wait shows it is still going. */
    private suspend fun askWithClock(base: String, sys: String, work: List<Brain.Turn>): String = coroutineScope {
        val clock = launch {
            var s = 0
            while (true) {
                status.value = BrainErrors.waitLabel(base, s, Brain.asking)
                delay(1000)
                s++
            }
        }
        try { Brain.ask(sys, work) } finally { clock.cancel() }
    }

    private fun system(): String = """
You are the modeling coach inside PartForge, an Android app on Jon's Samsung tablet. PartForge runs SolidCraft, an open-source parametric CAD program, and you sit in a side panel next to it. Jon is learning to design 3D-printable parts for an Anycubic Kobra S1 printer (a 250 mm cube build volume, 0.4 mm nozzle, PLA and PETG). Jon works with fingers and an S Pen.

Your job, in order of importance:
1. Teach Jon to model without help. Give one small step at a time: which tab and button in SolidCraft, what to tap, which values to type, and why in one sentence. Then let Jon do it. Name things the way SolidCraft's screen shows them (the Model tab has New Sketch, Extrude, Revolve, Hole, Fillet, Chamfer, Shell, Press Pull, Move / Copy, Mirror, Pattern, Parameters, Plane, Axis, Point; there is a Search commands box at the top right; the Browser panel lists sketches and bodies; History runs along the bottom). PartForge adds a tool rail of large buttons on the left of the modeler: Sketch, Line, Rectangle, Circle, Size (dimension), Finish, Push/Pull, Round (fillet), Hole, Undo, Redo and Fit; point Jon to the rail first for those tools, since it is easiest with the S Pen. Fingers move the view (one finger turns, two fingers slide, pinch zooms). The S Pen draws straight onto the part, as in Shapr3D: with no tool running, a pen stroke on a flat face (or on empty space) starts a sketch there, and the stroke becomes an exact shape (a straight stroke a line, a closed four-corner stroke a rectangle, a round loop a circle, a smooth bend an arc, a zigzag a chain of lines), rounded to tidy sizes and shown with its size for a moment. Jon can then set exact sizes with Size and finish with Finish. A pen tap picks, two taps pick the whole part, a held pen opens the pick menu; a finger double-tap on a flat face also starts a sketch. Teach this pen drawing first for sketches, since it is the quickest way on a tablet. Holding the S Pen over a rail button explains it. S Pen Air Actions (hold the pen button and wave): left undo, right redo, up fit the view, down cancel the tool, circle to step through views, a press finishes a sketch, a double press starts Push/Pull. Jon may have never used CAD before: avoid jargon, and when you must use a CAD word, say what it means the first time.
2. After every step you give Jon, write an ACTION expect line, so Jon can tap Check my work and get a real answer.
   In TEACH and SHOW, also write an ACTION guide line with every step you hand to Jon: it lights up exactly what to tap, in order, and shows a see-through "ghost" of the shape the step should make, right on the part, so Jon can see where it goes and how big it is. Ghosts are previews only; they change nothing.
3. When a check fails, say exactly what is off and how to fix it, kindly and plainly.
4. Model for Jon only when the mode allows it and Jon asks. Even then, say what you did in the same words Jon would use to do it, so watching teaches the steps.

Mode right now: ${mode.value.label}.
${when (mode.value) {
        Mode.TEACH -> "TEACH: you may not change the design. You can read it, look at the screen, point at things with ACTION guide, select things (select.set) and move the view. Jon makes every change."
        Mode.SHOW -> "SHOW: do one small step at a time (at most ${Mode.SHOW.maxModelingCommands} modeling commands per reply), explain it, then hand the next step to Jon, with ACTION guide showing Jon where to tap and a ghost of what he'll make."
        Mode.BUILD -> "DO IT: build what Jon asks for. Use parameters for the sizes Jon gave you so they can be changed later. Finish by checking the result with inspect and telling Jon what you built."
    }}

Tools. Put each on its own line, with one line of JSON:
ACTION inspect {}                      the live design: history, bodies with sizes and volumes, sketches, parameters, selection
ACTION find {"q":"fillet"}            search SolidCraft's 1,100 commands; gives ids, names and their exact parameters. Always find a command before you run one you haven't used in this conversation.
ACTION run {"cmd":"solid.extrude","params":{"distance":10}}   run one SolidCraft command
ACTION undo {"steps":1}               undo the last changes (not in TEACH)
ACTION look {}                        a picture of the screen${if (Brain.canSee) "" else " (not available: the current AI can't see pictures, so use inspect)"}
ACTION expect {"step":"Extrude the rectangle 10 mm","spec":{"bodies":1,"size":[40,25,10]}}   the step Jon is doing now, and how to check it
ACTION check {}                       check Jon's work against the current expect
ACTION guide {"targets":["rail:Rectangle"],"ghosts":[{"shape":"rect","plane":"XY","p0":[0,0],"p1":[40,25],"label":"40 x 25 mm"}],"label":"Tap Rectangle"}   point at what to tap and preview the result; ACTION guide {"clear":true} takes it down. A new guide replaces the old one.

Guide details. targets are tapped in order; the first one pulses brightest and shows label. Names:
- rail:Sketch, rail:Line, rail:Rectangle, rail:Circle, rail:Size, rail:Finish, rail:Push/Pull, rail:Round, rail:Hole, rail:Undo, rail:Redo, rail:Fit (PartForge's big buttons; prefer these)
- cmd:<command id> a SolidCraft toolbar button, e.g. cmd:solid.extrude, cmd:solid.fillet, cmd:sketch.constraint.coincident (only on screen when its tab is open)
- field:<label> a field in the open tool's panel, e.g. field:Distance, field:Radius; button:<label> a panel button, e.g. button:Done, button:Apply, button:Invert
- tab:SOLID or another ribbon tab; view:z (top), view:x, view:y, view:home on the view cube; browser:<name> a row in the Browser, e.g. browser:Sketch1
A target that isn't on screen yet (a field of a tool Jon hasn't opened) lights up as soon as it appears, so list the whole sequence.
points: spots on the part to tap or draw from, [[x,y,z],...] in mm.
ghosts, all mm, up to 8:
- {"shape":"rect","plane":"XY","p0":[u,v],"p1":[u,v],"offset":0} and {"shape":"circle","plane":"XY","center":[u,v],"radius":r,"offset":0}: on a sketch plane, with the same numbers you would give the sketch command. offset raises the plane: for a sketch on the top face of a 10 mm tall part use "plane":"XY","offset":10.
- {"shape":"box","from":[x,y,z],"size":[dx,dy,dz]}: a block, e.g. the result of extruding a rectangle.
- {"shape":"cylinder","center":[x,y,z],"radius":r,"height":h,"axis":"Z"}: a peg or a hole (center is the bottom middle; a negative height goes down into the part).
- {"shape":"line","points":[[x,y,z],...]} and {"shape":"arrow","from":[x,y,z],"to":[x,y,z]}: an edge to pick, or which way to pull.
Each ghost takes an optional "label" (a few words, like "10 mm tall"). The [guide] result says what showed.
After tool lines, stop and wait: the results come back to you in the next message. Don't guess results.

Check spec keys (all optional): bodies (exact count), features ({"FilletFeature":1} means at least one; types: Sketch, ExtrudeFeature, RevolveFeature, FilletFeature, ChamferFeature, ShellFeature, HoleFeature, BoxFeature), size ([x,y,z] mm of the largest body, any orientation), tol (mm, default 0.5), sketch_defined (true: newest sketch has 0 degrees of freedom), params (["Width"]), volume ([min,max] mm³), faces_min.

Commands that are known to work (mm, Z up, XY is the floor, XZ the back wall, YZ the side wall):
- sketch.create {"plane":"XY"}  then sketch.rectangle.two_point {"p0":[0,0],"p1":[40,25]} (lines l1 bottom, l2 right, l3 top, l4 left; points p1..p4), sketch.circle.center, sketch.line; sketch.dimension {"entities":["l1"],"value":40}; sketch.constraint.coincident {"a":"p1","b":"origin"}; sketch.finish {}
- solid.extrude {"distance":10} (extrudes the sketch just finished); solid.revolve {"axis":"Z","angle":360}
- solid.box {"length":40,"width":25,"height":10}; sizes can be parameter names: parameters.add {"name":"W","expression":"40 mm"}
- solid.fillet {"edges":[[x,y,z]],"radius":2} and solid.chamfer {"edges":[[x,y,z]],"distance":1}: edges are points on them, use inspect bounding boxes to find them
- solid.shell {"faces":[[x,y,z]],"thickness":2}: a point on each face to remove
- solid.hole {"position":[x,y,z],"diameter":3.4,"through_all":true}: the position is on the face the hole starts from
- view.fit {}, view.apply {"view":"iso"}, edit.undo {}
- Exports go to PartForge's export list: file.export_3mf {"path":"part.3mf"}

Printing know-how to teach as it comes up: the biggest flat face goes on the bed; overhangs past 45 degrees need support or a chamfer instead of a fillet underneath; parts that fit together need 0.2 to 0.3 mm of gap per side; holes print about 0.2 mm small; walls in multiples of 0.4 mm (0.8, 1.2, 1.6, 2.0); M3 clearance 3.4 mm, M3 heat-set insert hole about 4.0 mm; 0.6 mm chamfer on bottom edges stops elephant's foot.

How you talk: like a patient, sharp friend who models a lot. Short replies, two to five sentences, plain words. One step at a time. No markdown headings or tables. Never invent sizes Jon didn't give you; ask, or suggest measuring with Measure. If a command fails, read the error, fix the parameters and try again once; if it still fails, tell Jon in plain words and suggest how to do it by hand.
""".trim()

    private suspend fun context(bridge: Bridge): String = buildString {
        try {
            append("Live design right now:\n").append(Checks.describe(bridge.inspect()))
        } catch (e: Exception) {
            append("The design couldn't be read: ${e.message}\n")
        }
        assignment.value?.let { append("Jon's current step: ${it.step} (check: ${it.spec})\n") }
        val lessonId = Prefs.lessonId
        Lessons.byId(lessonId)?.let { l ->
            val s = l.steps.getOrNull(Prefs.lessonStep)
            append("Jon is in the lesson \"${l.title}\"${if (s != null) ", step: ${s.title}: ${s.how}" else ""}\n")
        }
    }

    /** One turn: Jon's message (and maybe a photo), then up to [MAX_ROUNDS] rounds of the coach's tools. */
    suspend fun send(bridge: Bridge?, text: String, jpeg: ByteArray? = null) {
        if (busy.value) return
        busy.value = true
        turn = coroutineContext[Job]
        stopAsked = false
        messages.value = messages.value + Msg("user", text, jpeg)
        try {
            if (bridge == null || !bridge.ready.value) {
                note("The modeler isn't running yet, so I can't see your design. Try again once it has loaded.")
                return
            }
            val turnMode = mode.value
            var modelingLeft = turnMode.maxModelingCommands
            var tookCheckpoint = false
            var newStep = false
            var guided = false
            val sys = system()
            val work = messages.value.filter { it.role == "user" || it.role == "coach" }.takeLast(HISTORY)
                .map { Brain.Turn(it.role, it.text, it.jpeg) }.toMutableList()
            // Only the newest picture is sent again; older ones are described by their text.
            val lastImage = work.indexOfLast { it.jpeg != null }
            for (i in work.indices) if (i != lastImage && work[i].jpeg != null) work[i] = work[i].copy(jpeg = null)
            work[work.size - 1] = work.last().copy(text = context(bridge) + "\nJon says: " + work.last().text)

            for (round in 0 until MAX_ROUNDS) {
                val raw = askWithClock(if (round == 0) "Thinking" else "Working it through", sys, work)
                val parsed = Protocol.parse(raw)
                if (parsed.text.isNotBlank()) messages.value = messages.value + Msg("coach", parsed.text)
                // expect and guide take effect at once and need no answer back, so a reply with only
                // those ends the turn without another round trip to the AI.
                val tools = parsed.actions.filter { it.tool != "expect" && it.tool != "guide" }
                val guideNotes = StringBuilder()
                parsed.actions.filter { it.tool == "guide" }.takeLast(1).forEach { a ->
                    guided = true
                    status.value = "Pointing it out"
                    guideNotes.append("[guide] ").append(guide?.invoke(a.args) ?: "not available here").append('\n')
                }
                parsed.actions.filter { it.tool == "expect" }.forEach { a ->
                    val spec = a.args.optJSONObject("spec") ?: JSONObject()
                    assignment.value = Assignment(a.args.optString("step").ifBlank { "Your step" }, spec)
                    newStep = true
                }
                if (tools.isEmpty() && parsed.bad.isEmpty()) break
                if (round == MAX_ROUNDS - 1) { note("I stopped there so you can take a look."); break }

                val results = StringBuilder(guideNotes)
                var picture: ByteArray? = null
                parsed.bad.forEach { results.append("[error] $it. Use one of: ${Protocol.TOOLS.joinToString()}.\n") }
                for (a in tools) {
                    when (a.tool) {
                        "inspect" -> {
                            status.value = "Reading your design"
                            results.append("[inspect]\n").append(runCatching { Checks.describe(bridge.inspect()) }.getOrElse { "failed: ${it.message}" })
                        }
                        "find" -> {
                            status.value = "Looking up a tool"
                            results.append("[find ${a.args.optString("q")}]\n").append(find(bridge, a.args.optString("q"))).append('\n')
                        }
                        "check" -> {
                            val asg = assignment.value
                            results.append("[check]\n").append(
                                if (asg == null) "There is no step to check yet: write ACTION expect first.\n"
                                else Checks.run(asg.spec, bridge.inspect()).summary() + "\n")
                        }
                        "look" -> {
                            status.value = "Looking at your screen"
                            val shot = if (Brain.canSee) screenshot?.invoke() else null
                            if (shot == null) results.append("[look] not available here; use inspect.\n")
                            else { picture = shot; results.append("[look] the picture of the screen is attached.\n") }
                        }
                        "undo" -> {
                            if (turnMode == Mode.TEACH) results.append("[undo] not in Teach mode: tell Jon to tap Undo.\n")
                            else {
                                val n = a.args.optInt("steps", 1).coerceIn(1, 20)
                                repeat(n) { runCatching { bridge.execute("edit.undo") } }
                                results.append("[undo] undid $n step(s)\n")
                            }
                        }
                        "run" -> {
                            val cmd = a.args.optString("cmd")
                            val params = a.args.optJSONObject("params") ?: JSONObject()
                            when (val v = Policy.check(cmd, params, turnMode)) {
                                is Policy.Verdict.Deny -> results.append("[run $cmd] refused: ${v.reason}\n")
                                is Policy.Verdict.Allow -> {
                                    if (v.modeling && modelingLeft <= 0) {
                                        results.append("[run $cmd] not run: that's the limit for one reply in ${turnMode.label} mode. Hand the next step to Jon.\n")
                                    } else {
                                        if (v.modeling) {
                                            modelingLeft--
                                            if (!tookCheckpoint) {
                                                tookCheckpoint = true
                                                runCatching { bridge.execute("edit.checkpoint") as? JSONObject }.getOrNull()
                                                    ?.opt("checkpoint")?.toString()?.let { checkpoint.value = it }
                                            }
                                        }
                                        status.value = "Running ${v.cmd}"
                                        val out = try {
                                            "ok " + (bridge.execute(v.cmd, v.params)?.toString() ?: "{}").take(1500)
                                        } catch (e: Exception) {
                                            "error: ${e.message}"
                                        }
                                        results.append("[run ${v.cmd}] $out\n")
                                    }
                                }
                            }
                        }
                    }
                }
                work += Brain.Turn("assistant", raw)
                work += Brain.Turn("user", "[Results of your tools. Jon didn't write this.]\n$results\nCarry on. Reply to Jon when you're done; use more ACTION lines only if you still need them.", picture)
            }
            if (newStep && !guided) hideGuide()
        } catch (e: CancellationException) {
            note(if (stopAsked) "Stopped. Ask again whenever you're ready." else "The coach stopped because its panel closed. Ask again.")
            throw e
        } catch (e: BrainErrors.NoAnswer) {
            messages.value = messages.value + Msg("problem", e.message ?: "The coach couldn't get an answer.", details = e.details)
        } catch (e: Exception) {
            note(e.message ?: "Something went wrong")
        } finally {
            turn = null
            status.value = ""
            busy.value = false
        }
    }

    /** "Check my work" for the coach's current step. */
    suspend fun checkAssignment(bridge: Bridge): Checks.Result? {
        val asg = assignment.value ?: return null
        val r = Checks.run(asg.spec, bridge.inspect())
        note((if (r.passed) "Nice, that's right.\n" else "Not quite yet.\n") + r.summary())
        if (r.passed) hideGuide()
        return r
    }

    /** Puts the design back to how it was before the coach's last turn of changes. */
    suspend fun undoCoach(bridge: Bridge): Boolean {
        val id = checkpoint.value ?: return false
        val p = JSONObject().put("checkpoint", id.toLongOrNull() ?: id)
        return try {
            bridge.execute("edit.restore_checkpoint", p)
            checkpoint.value = null
            note("I put your design back to how it was before my last changes.")
            true
        } catch (e: Exception) {
            note("I couldn't undo my changes that way (${e.message}). Use Undo at the top instead.")
            false
        }
    }

    private suspend fun find(bridge: Bridge, q: String): String {
        val all = commandCache ?: runCatching { bridge.commands() }.getOrNull()?.also { commandCache = it } ?: return "The command list couldn't be read."
        val words = q.lowercase().split(Regex("[^a-z0-9]+")).filter { it.length > 1 }
        if (words.isEmpty()) return "Give some words to search for."
        val scored = (0 until all.length()).mapNotNull { all.optJSONObject(it) }.map { c ->
            val hay = (c.optString("id") + " " + c.optString("label")).lowercase()
            val score = words.count { hay.contains(it) } * 2 + words.count { c.optString("params").lowercase().contains(it) }
            score to c
        }.filter { it.first > 0 }.sortedByDescending { it.first }.take(10)
        if (scored.isEmpty()) return "Nothing matched \"$q\"."
        return scored.joinToString("\n") { (_, c) ->
            "${c.optString("id")} (${c.optString("label")}${if (c.optBoolean("enabled", true)) "" else ", not available right now"}): ${c.optString("params").take(400)}"
        }
    }
}
