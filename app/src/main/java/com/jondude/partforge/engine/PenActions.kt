package com.jondude.partforge.engine

/**
 * S Pen Air Actions: gestures made with the S Pen held away from the screen. Samsung's S Pen
 * framework reads res/xml/remote_actions.xml, shows these actions under Settings > Advanced
 * features > S Pen > Air actions > PartForge, and sends each gesture to the app as the key press
 * named in [Action.triggerKey]. MainActivity turns those key presses into modeler commands. The
 * same keys work from a keyboard cover or a keyboard in DeX.
 */
object PenActions {
    enum class Kind { TOOL, CANCEL, VIEW_NEXT, VIEW_PREVIOUS }

    data class Action(
        val id: String,
        /** What it does, as shown when it runs and in the gesture guide. */
        val label: String,
        /** Samsung's default gesture for it. */
        val gesture: String,
        /** Samsung's trigger_key: an Android key name without KEYCODE_, modifiers joined with +. */
        val triggerKey: String,
        /** Android KeyEvent code of the main key (F6 is 136 up to F12 at 142). */
        val keyCode: Int,
        val shift: Boolean,
        val kind: Kind,
        /** The SolidCraft command a TOOL action presses. */
        val command: String = "",
    )

    val ALL = listOf(
        Action("finish_sketch", "Finish the sketch", "click", "F9", 139, false, Kind.TOOL, "sketch.finish"),
        Action("push_pull", "Push/Pull", "double_click", "F10", 140, false, Kind.TOOL, "solid.press_pull"),
        Action("undo", "Undo", "swipe_left", "F6", 136, false, Kind.TOOL, "edit.undo"),
        Action("redo", "Redo", "swipe_right", "F7", 137, false, Kind.TOOL, "edit.redo"),
        Action("fit", "Fit the part in view", "swipe_up", "F8", 138, false, Kind.TOOL, "view.fit"),
        Action("cancel", "Cancel the tool", "swipe_down", "F11", 141, false, Kind.CANCEL),
        Action("next_view", "Next view", "circle_cw", "F12", 142, false, Kind.VIEW_NEXT),
        Action("previous_view", "Previous view", "circle_ccw", "SHIFT_LEFT+F12", 142, true, Kind.VIEW_PREVIOUS),
    )

    /** How each gesture reads in the gesture guide. */
    val GESTURE_WORDS = mapOf(
        "click" to "Press the button",
        "double_click" to "Press it twice",
        "swipe_left" to "Wave left",
        "swipe_right" to "Wave right",
        "swipe_up" to "Wave up",
        "swipe_down" to "Wave down",
        "circle_cw" to "Circle clockwise",
        "circle_ccw" to "Circle the other way",
    )

    /** The standard views a circle gesture steps through, and how each is named on screen. */
    val VIEWS = listOf("iso" to "3D view", "front" to "Front view", "right" to "Right view", "top" to "Top view", "back" to "Back view", "left" to "Left view")

    fun match(keyCode: Int, shift: Boolean): Action? =
        ALL.firstOrNull { it.keyCode == keyCode && it.shift == shift }

    /** The view index after stepping [by] from [current], wrapping around. */
    fun stepView(current: Int, by: Int): Int = Math.floorMod(current + by, VIEWS.size)
}
