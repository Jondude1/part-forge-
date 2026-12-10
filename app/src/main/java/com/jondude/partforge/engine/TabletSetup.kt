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
    data class Tool(val id: String, val label: String)

    /** The few tools most parts need, in the order a part is usually made. */
    val TOOLS = listOf(
        Tool("sketch.create", "Sketch"),
        Tool("sketch.line", "Line"),
        Tool("sketch.rectangle.two_point", "Rectangle"),
        Tool("sketch.circle.center", "Circle"),
        Tool("sketch.dimension", "Size"),
        Tool("sketch.finish", "Finish"),
        Tool("solid.press_pull", "Push/Pull"),
        Tool("solid.fillet", "Round"),
        Tool("solid.hole", "Hole"),
        Tool("edit.undo", "Undo"),
        Tool("edit.redo", "Redo"),
        Tool("view.fit", "Fit"),
    )
}
