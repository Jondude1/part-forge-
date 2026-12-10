package com.jondude.partforge

import com.jondude.partforge.coach.Guide
import com.jondude.partforge.coach.Protocol
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuideTest {
    private val rail = mapOf("sketch.rectangle.two_point" to "Rectangle", "solid.press_pull" to "Push/Pull", "sketch.finish" to "Finish")
    private fun args(s: String) = JSONObject(s)

    @Test fun railTargetsGlowOnTheRail() {
        val s = Guide.split(args("""{"targets":["rail:Rectangle","cmd:solid.extrude","field:Distance"],"label":"Tap Rectangle"}"""), rail, railShown = true)
        assertEquals(setOf("sketch.rectangle.two_point"), s.rail)
        assertEquals(listOf("cmd:solid.extrude", "field:Distance"), (0 until s.page.getJSONArray("targets").length()).map { s.page.getJSONArray("targets").getString(it) })
        assertEquals("Tap Rectangle", s.page.getString("label"))
    }

    @Test fun aCommandOnTheRailGlowsThereToo() {
        val s = Guide.split(args("""{"targets":["cmd:solid.press_pull","rail:push/pull"]}"""), rail, railShown = true)
        assertEquals(setOf("solid.press_pull"), s.rail)
        assertFalse(s.page.has("targets"))
    }

    @Test fun withTheRailHiddenTheModelersOwnButtonIsUsed() {
        val s = Guide.split(args("""{"targets":["rail:Finish"]}"""), rail, railShown = false)
        assertTrue(s.rail.isEmpty())
        assertEquals("cmd:sketch.finish", s.page.getJSONArray("targets").getString(0))
    }

    @Test fun unknownRailButtonsAreReportedNotDropped() {
        val s = Guide.split(args("""{"targets":["rail:Spline"]}"""), rail, railShown = true)
        assertTrue(s.notes.single().contains("rail:Spline"))
    }

    @Test fun ghostsAndPointsPassThrough() {
        val s = Guide.split(args("""{"ghost":{"shape":"box","from":[0,0,0],"size":[1,2,3]},"points":[[1,2,3]]}"""), rail, true)
        assertEquals("box", s.page.getJSONArray("ghosts").getJSONObject(0).getString("shape"))
        assertEquals(1, s.page.getJSONArray("points").length())
    }

    @Test fun clearing() {
        assertTrue(Guide.isClear(args("""{"clear":true}""")))
        assertTrue(Guide.isClear(JSONObject()))
        assertFalse(Guide.isClear(args("""{"targets":["rail:Rectangle"]}""")))
    }

    @Test fun describeTellsTheCoachWhatShowedAndWhatDidnt() {
        val state = JSONObject().put("ghosts", 2).put("targets", JSONArray()
            .put(JSONObject().put("target", "cmd:solid.extrude").put("found", true))
            .put(JSONObject().put("target", "field:Distance").put("found", false)))
        val d = Guide.describe(state, setOf("sketch.finish"), rail, emptyList())
        assertTrue(d, d.startsWith("showing rail button Finish, cmd:solid.extrude, 2 ghost shape(s)"))
        assertTrue(d, d.contains("not on screen right now: field:Distance"))
        assertEquals("nothing is showing", Guide.describe(null, emptySet(), rail, emptyList()))
    }

    @Test fun theCoachCanWriteGuideLines() {
        val p = Protocol.parse("Tap Rectangle.\nACTION guide {\"targets\":[\"rail:Rectangle\"]}\nACTION expect {\"step\":\"x\",\"spec\":{}}")
        assertEquals(listOf("guide", "expect"), p.actions.map { it.tool })
        assertTrue(p.bad.isEmpty())
    }
}
