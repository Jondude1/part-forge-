package com.jondude.partforge.engine

import org.json.JSONObject

/**
 * The SolidCraft preferences that make it work as a tablet app. SolidCraft's web build already
 * reads fingers and pens apart: with touchscreen navigation on, one finger turns the view, two
 * fingers pan and pinch zooms; Pencil mode keeps the pen for drawing and picking, takes a short
 * finger tap as a click and ignores a palm resting on the screen. These are off until set, so
 * PartForge sets them each time the modeler starts, from its own Settings.
 */
object TabletSetup {
    /** Interface sizes offered in Settings, as SolidCraft's ui_scale. */
    val SIZES = listOf(1.0 to "Standard", 1.15 to "Large", 1.3 to "Extra large")
    const val DEFAULT_SIZE = 1.15

    /** What the S Pen's side button does. */
    enum class PenButton(val label: String) {
        MENU("Menu"), ORBIT("Turn view"), UNDO("Undo")
    }

    data class Options(
        val pencilMode: Boolean = true,
        val uiScale: Double = DEFAULT_SIZE,
        val twistTurns: Boolean = false,
        val penButton: PenButton = PenButton.MENU,
    )

    fun penButton(name: String): PenButton = PenButton.entries.firstOrNull { it.name == name } ?: PenButton.MENU

    fun size(scale: Double): Double = SIZES.minByOrNull { kotlin.math.abs(it.first - scale) }!!.first

    /**
     * The script that tells the page's pen layer (assets/pf/pen.js) whether the S Pen draws shapes
     * and how large the modeler's points are. Harmless before the layer has loaded.
     */
    fun penScript(enabled: Boolean, uiScale: Double): String =
        "window.__pfPen && window.__pfPen.set(" + JSONObject().put("enabled", enabled).put("scale", size(uiScale)) + ");"

    /** The ui.prefs request that applies [o]. */
    fun prefs(o: Options): JSONObject {
        val barrel: Any = when (o.penButton) {
            PenButton.MENU -> "right_click"
            PenButton.ORBIT -> "orbit"
            PenButton.UNDO -> JSONObject().put("run", JSONObject().put("command", "edit.undo"))
        }
        return JSONObject()
            .put("touchscreen_navigation", true)
            .put("touchscreen_navigation_set_by_user", true)
            .put("pencil_mode", o.pencilMode)
            .put("ui_scale", size(o.uiScale))
            .put("touch_twist_turns", o.twistTurns)
            .put("pen_buttons", JSONObject().put("barrel", barrel))
    }

    /** One tool on PartForge's tool rail. Tapping it presses SolidCraft's own button for [id]. */
    data class Tool(val id: String, val label: String, val hint: String = "")

    /** The few tools most parts need, in the order a part is usually made. */
    val TOOLS = listOf(
        Tool("sketch.create", "Sketch",
            "Start a flat drawing. Tap a flat face of your part, or one of the three planes, to draw on it."),
        Tool("sketch.line", "Line",
            "Draw straight lines. Tap where a line starts, then where it ends. Keep tapping to draw connected lines."),
        Tool("sketch.rectangle.two_point", "Rectangle",
            "Draw a rectangle. Tap one corner, then the opposite corner. Set its exact size with Size afterwards."),
        Tool("sketch.circle.center", "Circle",
            "Draw a circle. Tap its center, then tap again to set how big it is."),
        Tool("sketch.dimension", "Size",
            "Give a line or circle an exact size. Tap it, then type the size in millimeters."),
        Tool("sketch.finish", "Finish",
            "Done drawing. Leaves the sketch, ready to turn into a solid with Push/Pull."),
        Tool("solid.press_pull", "Push/Pull",
            "Make it 3D. Tap a closed shape or a face, then drag or type a distance to pull it out or push it in."),
        Tool("solid.fillet", "Round",
            "Round off sharp edges. Tap the edges to round, then type how big the rounding is."),
        Tool("solid.hole", "Hole",
            "Add a hole. Tap where it goes on a face, then set its size. It can go all the way through."),
        Tool("edit.undo", "Undo",
            "Take back the last change. Nothing you try can break your part."),
        Tool("edit.redo", "Redo",
            "Bring back a change you took back."),
        Tool("view.fit", "Fit",
            "Zoom so the whole part fits on the screen."),
    )
}
