package com.jondude.partforge.coach

import org.json.JSONObject

/**
 * The built-in course. Lessons 2 to 7 grow one part, a small project box, so each lesson starts from
 * the last one's result. Every step says how to do it with fingers or the S Pen, and most can be checked
 * against the live design, so "Check my work" tells Jon what is right and what is off.
 */
object Lessons {
    data class Step(val title: String, val how: String, val check: String? = null) {
        fun spec(): JSONObject? = check?.let { JSONObject(it) }
    }
    data class Lesson(val id: String, val title: String, val why: String, val steps: List<Step>, val freshStart: Boolean = false)

    private const val SEARCH = "Can't find a tool? Tap Search commands at the top right (or press S) and type its name."

    val all: List<Lesson> = listOf(
        Lesson("move", "Find your way around", "Moving the view is half of modeling. Get this in your fingers first.", listOf(
            Step("Orbit, pan and zoom", "Drag one finger on the empty space to spin the view. Drag two fingers to slide it. Pinch to zoom. Tap Fit on the tool rail at the left to bring the whole part back into view."),
            Step("Use the view cube", "Tap the Z on the axis cube in the top right to look straight down, then the X and Y. These are the front, top and side views you'll use to check your work."),
            Step("Undo is your friend", "Every change can be undone with Undo on the tool rail, and brought back with Redo. With Air Actions on, wave the S Pen left to undo. Nothing you try here can break anything.")
        ), freshStart = true),
        Lesson("sketch", "Your first sketch", "Every solid part starts as a flat drawing. A good sketch has exact sizes, so the part does too.", listOf(
            Step("Start a sketch on the floor", "Tap Fit on the tool rail so you see the whole floor grid. Then, with the S Pen, draw a box shape on the empty floor, starting near the origin dot, as you would on paper. A sketch starts by itself and your stroke becomes an exact rectangle. (Without a pen: tap Sketch on the rail, then tap the floor.)", """{"features":{"Sketch":1}}"""),
            Step("Draw a rectangle", "If you drew one with the pen, it's already there: its size shows for a moment beside it. Otherwise tap Rectangle on the tool rail, tap one corner on the origin dot, then the opposite corner. Size doesn't matter yet. $SEARCH"),
            Step("Give it exact sizes", "Tap Size on the tool rail. Tap the bottom line and type 40, then tap a side line and type 25. Once the sketch is fully defined (no degrees of freedom left), nothing in it can move by accident.", """{"sketch_defined":true}"""),
            Step("Finish the sketch", "Tap Finish on the tool rail. Your rectangle is now ready to become a solid.")
        ), freshStart = true),
        Lesson("extrude", "Pull it into 3D", "Extrude lifts a closed sketch straight up into a solid block.", listOf(
            Step("Extrude 10 mm", "On the Model tab, tap Extrude, tap inside the rectangle, set the distance to 10 and confirm.", """{"bodies":1,"size":[40,25,10]}"""),
            Step("Check the size", "Use the view cube to look from the front and the top. You should see 40 by 25 from above and 10 tall from the front.")
        )),
        Lesson("fillet", "Round the corners", "Sharp corners snag and print with blobs. A small fillet makes the part feel finished.", listOf(
            Step("Fillet the four upright edges", "Tap Fillet, then tap each of the four vertical corner edges of the block. Set the radius to 3 and confirm.", """{"features":{"FilletFeature":1},"size":[40,25,10]}"""),
            Step("Try a chamfer too", "Chamfer cuts a corner at an angle instead of rounding it. Chamfer the bottom edges 0.6 mm: it stops the first layer from flaring out on the Kobra's bed.", """{"features":{"ChamferFeature":1}}""")
        )),
        Lesson("shell", "Hollow it out", "Shell turns a solid into a box with walls. It's how you make enclosures and trays.", listOf(
            Step("Shell from the top face", "Tap Shell, tap the top face so it opens, set the thickness to 2 and confirm. 2 mm is five lines of a 0.4 mm nozzle, plenty for a box.", """{"features":{"ShellFeature":1},"size":[40,25,10],"volume":[1000,6000]}""")
        )),
        Lesson("holes", "Screw holes", "A part has to attach to something. Holes are their own tool so they stay round and exact.", listOf(
            Step("Add an M3 clearance hole", "Tap Hole, tap the floor of the box where the hole goes, set the diameter to 3.4 and pick Through All. M3 screws are 3 mm, and the extra 0.4 mm is the room a printed hole needs.", """{"features":{"HoleFeature":1}}"""),
            Step("Add a second hole", "Do it again at the other end so the box can be screwed down flat.", """{"features":{"HoleFeature":2}}""")
        )),
        Lesson("params", "Make it adjustable", "Parameters are named sizes. Change one number and the whole part updates, which is how you fit a part to the real thing.", listOf(
            Step("Add a parameter", "On the Model tab, tap Parameters and add one named Width with the value 40 mm.", """{"params":["Width"]}"""),
            Step("Use it in the sketch", "Open Sketch1 from the Browser (double-tap it), double-tap the 40 dimension and type Width instead of 40. Finish the sketch."),
            Step("Change it and watch", "Go back to Parameters and set Width to 60. The box, its fillets, shell and holes all follow.", """{"size":[60,25,10],"tol":0.6}""")
        )),
        Lesson("revolve", "Turned parts", "Round parts like knobs, spacers and pulleys are a half profile spun around an axis.", listOf(
            Step("Sketch half a knob", "Start a new design (File, New). Start a sketch on the XZ plane (the back wall). Draw a closed shape to the right of the vertical axis: say a rectangle 15 wide and 12 tall touching the axis.", """{"features":{"Sketch":1}}"""),
            Step("Revolve it", "Finish the sketch, tap Revolve, pick the profile, pick the Z axis and leave the angle at 360.", """{"features":{"RevolveFeature":1},"bodies":1}""")
        ), freshStart = true),
        Lesson("print", "Ready for the Kobra S1", "A model that looks right can still print wrong. These are the habits that make parts fit the first time.", listOf(
            Step("Lay it flat", "The biggest flat face should sit on the floor (the XY plane), since that's what touches the bed. Turn the part with Move / Copy if it doesn't."),
            Step("Check overhangs", "On the Inspect tab, run Overhang Analysis. Red faces lean more than 45 degrees and need supports, or a chamfer instead of a fillet underneath. $SEARCH"),
            Step("Leave room for fits", "Parts that slide together need 0.2 to 0.3 mm of gap on each side. Holes print a little small, so add about 0.2 mm to their diameter."),
            Step("Export for the Kobra", "Tap Export for Kobra S1 in PartForge's top bar. It saves a 3MF, which keeps the real millimeters, and offers to open it in Anycubic Slicer Next or share it.")
        )),
        Lesson("capstone", "Your own part", "Now model something you need. The coach watches, gives you one step at a time and checks each one.", listOf(
            Step("Measure the real thing", "Use Measure to take a photo with a credit card next to the object, or type in caliper readings. Send the sizes to the coach."),
            Step("Plan it with the coach", "Ask the coach in Teach me mode: 'help me model this'. It breaks the part into sketches and features and gives you the first step."),
            Step("Print a test piece", "Export, print it on the Kobra, test the fit and tell the coach what was tight or loose. It'll tell you which size to change.")
        ))
    )

    fun byId(id: String) = all.firstOrNull { it.id == id }
}
