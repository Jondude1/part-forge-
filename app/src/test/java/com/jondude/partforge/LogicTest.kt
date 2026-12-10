package com.jondude.partforge

import com.jondude.partforge.coach.Checks
import com.jondude.partforge.coach.Lessons
import com.jondude.partforge.coach.Mode
import com.jondude.partforge.coach.Policy
import com.jondude.partforge.coach.Protocol
import com.jondude.partforge.core.Versions
import com.jondude.partforge.engine.EngineFiles
import com.jondude.partforge.engine.TabletSetup
import com.jondude.partforge.engine.PenActions
import com.jondude.partforge.measure.Homography
import com.jondude.partforge.measure.Reference
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class LogicTest {

    @Test fun versions() {
        assertEquals(42, Versions.tagNumber("v1.0.42"))
        assertTrue(Versions.isNewer("v1.0.43", 42))
        assertFalse(Versions.isNewer("v1.0.42", 42))
        assertEquals(-1, Versions.tagNumber("latest"))
    }

    private fun zip(vararg entries: Pair<String, String>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            for ((name, body) in entries) {
                z.putNextEntry(ZipEntry(name))
                z.write(body.toByteArray())
                z.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    @Test fun unzipStripsTopFolderAndRefusesEscapes() {
        val dir = Files.createTempDirectory("pf").toFile()
        val dest = File(dir, "engine")
        val n = EngineFiles.unzip(ByteArrayInputStream(zip(
            "top/index.html" to "<html>",
            "top/fonts/a.ttf" to "font",
            "top/../evil.txt" to "x",
            "other/readme.txt" to "skip",
            "top//abs" to "x"
        )), dest, "top/")
        assertEquals(2, n)
        assertTrue(File(dest, "index.html").isFile)
        assertTrue(File(dest, "fonts/a.ttf").isFile)
        assertFalse(File(dir, "evil.txt").exists())
        assertNull(EngineFiles.resolve(dest, "../engine/index.html"))
        assertNotNull(EngineFiles.resolve(dest, "/index.html?webgl"))
        assertNotNull(EngineFiles.resolve(dest, ""))
        assertNull(EngineFiles.resolve(dest, "fonts"))
        assertEquals("application/wasm", EngineFiles.mimeOf("x_bg.wasm"))
        assertEquals("text/javascript", EngineFiles.mimeOf("a.js"))
        dir.deleteRecursively()
    }

    @Test fun sha256OfKnownBytes() {
        val f = File.createTempFile("pftest", ".txt")
        f.writeText("abc")
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", EngineFiles.sha256(f))
        f.delete()
    }

    @Test fun protocolParsesActionsAndKeepsText() {
        val p = Protocol.parse("""
            Let's make the base first.
            ACTION run {"cmd":"solid.box","params":{"length":40,"width":25,"height":10}}
            - ACTION inspect {}
            ```
            ACTION look
            ```
            ACTION run {broken
            ACTION fly {}
            That's it.
        """.trimIndent())
        assertEquals("Let's make the base first.\nThat's it.", p.text)
        assertEquals(listOf("run", "inspect", "look"), p.actions.map { it.tool })
        assertEquals("solid.box", p.actions[0].args.getString("cmd"))
        assertEquals(2, p.bad.size)
    }

    @Test fun policyKeepsTeachModeHandsOff() {
        val box = JSONObject().put("length", 10)
        assertTrue(Policy.check("solid.box", box, Mode.TEACH) is Policy.Verdict.Deny)
        assertTrue(Policy.check("view.fit", JSONObject(), Mode.TEACH) is Policy.Verdict.Allow)
        assertTrue(Policy.check("select.set", JSONObject(), Mode.TEACH) is Policy.Verdict.Allow)
        val ok = Policy.check("solid.box", box, Mode.BUILD) as Policy.Verdict.Allow
        assertTrue(ok.modeling)
        assertTrue(Policy.check("file.open_in_easyprint", JSONObject(), Mode.BUILD) is Policy.Verdict.Deny)
        assertTrue(Policy.check("plugin.install", JSONObject(), Mode.BUILD) is Policy.Verdict.Deny)
        assertTrue(Policy.check("file.trash", JSONObject(), Mode.BUILD) is Policy.Verdict.Deny)
        assertTrue(Policy.check("document.close", JSONObject(), Mode.BUILD) is Policy.Verdict.Deny)
        assertTrue(Policy.check("not a command", JSONObject(), Mode.BUILD) is Policy.Verdict.Deny)
    }

    @Test fun policyKeepsExportsInsideTheApp() {
        val v = Policy.check("file.export_3mf", JSONObject().put("path", "/home/x/../../etc/Bracket v2.3mf"), Mode.SHOW) as Policy.Verdict.Allow
        assertEquals("/downloads/Bracket v2.3mf", v.params.getString("path"))
        assertFalse(v.modeling)
        assertEquals("part.stl", Policy.exportName("", "file.export_stl"))
        assertEquals("knob.3mf", Policy.exportName("knob", "file.export", "3mf-tagged"))
        assertEquals("abc.step", Policy.exportName("a<b>c.stl", "file.export_step"))
    }

    private val inspect = JSONObject("""
        {"name":"Untitled","units":"mm","undo":6,
         "bodies":[{"name":"Body1","closed":true,"faces":11,"volume_mm3":3952,
            "bbox":{"min":[0,0,0],"max":[40,25,10]}}],
         "sketches":[{"id":1,"name":"Sketch1","curves":4,"profiles":1,"dof":0,"status":"solved"}],
         "params":[{"name":"Width","expression":"40 mm","value":40}],
         "timeline":[{"id":1,"name":"Sketch1","type":"Sketch","error":null},
                     {"id":2,"name":"Extrude1","type":"ExtrudeFeature","error":null},
                     {"id":3,"name":"Shell1","type":"ShellFeature","error":null}],
         "selection":[]}
    """.trimIndent())

    @Test fun checksPassAndExplainMisses() {
        val ok = Checks.run(JSONObject("""{"bodies":1,"size":[10,40,25],"sketch_defined":true,"params":["width"],"features":{"ShellFeature":1}}"""), inspect)
        assertTrue(ok.summary(), ok.passed)
        val bad = Checks.run(JSONObject("""{"size":[40,25,12],"features":{"FilletFeature":1}}"""), inspect)
        assertFalse(bad.passed)
        assertTrue(bad.summary().contains("yours is 40 × 25 × 10"))
        assertTrue(bad.summary().contains("fillet"))
        assertTrue(Checks.describe(inspect).contains("Shell1"))
    }

    @Test fun checksSeeHistoryErrors() {
        val broken = JSONObject(inspect.toString())
        broken.getJSONArray("timeline").getJSONObject(2).put("error", "no face")
        assertFalse(Checks.run(JSONObject("{}"), broken).passed)
    }

    @Test fun everyLessonCheckIsValid() {
        val ids = Lessons.all.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        for (l in Lessons.all) for (s in l.steps) s.spec()
    }

    @Test fun homographyMeasuresThroughPerspective() {
        // A card photographed at an angle: its corners land on a trapezoid in the image.
        val img = listOf(100.0 to 100.0, 500.0 to 120.0, 480.0 to 400.0, 120.0 to 380.0)
        val card = Reference.CARD.corners(landscape = true)
        val h = Homography.fromPoints(img, card)!!
        for (i in 0 until 4) {
            val (x, y) = h.map(img[i].first, img[i].second)
            assertEquals(card[i].first, x, 1e-6)
            assertEquals(card[i].second, y, 1e-6)
        }
        assertEquals(85.60, h.distance(img[0], img[1]), 1e-6)
        assertNull(Homography.fromPoints(listOf(0.0 to 0.0, 1.0 to 1.0, 2.0 to 2.0, 3.0 to 3.0), card))
        val c = Homography.circle(1.0 to 0.0, 0.0 to 1.0, -1.0 to 0.0)!!
        assertEquals(1.0, c.third, 1e-9)
        assertNull(Homography.circle(0.0 to 0.0, 1.0 to 1.0, 2.0 to 2.0))
    }

    @Test fun preloadIsDroppedButModuleScriptStays() {
        val html = """<head><link rel="preload" href="./solidcraft-web-689e8a48ff676e83_bg.wasm" crossorigin="anonymous" integrity="sha384-abc+7I" as="fetch" type="application/wasm">
<link rel="stylesheet" href="./app.css">
<script type="module">import init from './solidcraft-web-689e8a48ff676e83.js'; init({module_or_path: './solidcraft-web-689e8a48ff676e83_bg.wasm'});</script></head>"""
        val out = EngineFiles.dropWasmPreload(html)
        assertFalse(out.contains("rel=\"preload\""))
        assertTrue(out.contains("rel=\"stylesheet\""))
        assertTrue(out.contains("module_or_path: './solidcraft-web-689e8a48ff676e83_bg.wasm'"))
        assertEquals(out, EngineFiles.dropWasmPreload(out))
        val page = EngineFiles.prepareIndex(html + """<script>if ("serviceWorker" in navigator) { register(); }</script>""")
        assertTrue(page.contains("if (false) { register(); }"))
        assertFalse(page.contains("rel=\"preload\""))
    }

    @Test fun ownPagesResolveToRealAssets() {
        assertEquals("pf/boot.html", EngineFiles.pfAsset("boot.html"))
        assertEquals("pf/boot.html", EngineFiles.pfAsset("boot.html?r=auto"))
        assertNull(EngineFiles.pfAsset("../x"))
        assertNull(EngineFiles.pfAsset(""))
        // The boot page and the bridge script must exist where the server looks for them.
        val assets = listOf(File("src/main/assets"), File("app/src/main/assets")).firstOrNull { it.isDirectory }
            ?: File(System.getProperty("pf.assets") ?: "src/main/assets")
        for (page in listOf("boot.html", "host.js")) {
            assertTrue("missing asset for /pf/$page", File(assets, EngineFiles.pfAsset(page)!!).isFile)
        }
    }

    @Test fun tabletPrefsTurnOnTouchAndPen() {
        val p = TabletSetup.prefs(TabletSetup.Options())
        assertTrue(p.getBoolean("touchscreen_navigation"))
        assertTrue(p.getBoolean("touchscreen_navigation_set_by_user"))
        assertTrue(p.getBoolean("pencil_mode"))
        assertFalse(p.getBoolean("touch_twist_turns"))
        assertEquals(1.15, p.getDouble("ui_scale"), 1e-9)
        assertEquals("right_click", p.getJSONObject("pen_buttons").getString("barrel"))
        val undo = TabletSetup.prefs(TabletSetup.Options(pencilMode = false, uiScale = 1.27, penButton = TabletSetup.PenButton.UNDO))
        assertFalse(undo.getBoolean("pencil_mode"))
        assertEquals(1.3, undo.getDouble("ui_scale"), 1e-9)
        assertEquals("edit.undo", undo.getJSONObject("pen_buttons").getJSONObject("barrel").getJSONObject("run").getString("command"))
        assertEquals("orbit", TabletSetup.prefs(TabletSetup.Options(penButton = TabletSetup.PenButton.ORBIT)).getJSONObject("pen_buttons").getString("barrel"))
        assertEquals(TabletSetup.PenButton.MENU, TabletSetup.penButton("nonsense"))
        assertEquals(1.0, TabletSetup.size(0.5), 1e-9)
        // The pen layer's settings script is guarded, so it is harmless before pen.js has loaded.
        val script = TabletSetup.penScript(false, 1.27)
        assertTrue(script.startsWith("window.__pfPen && window.__pfPen.set({"))
        val args = org.json.JSONObject(script.substringAfter("set(").substringBeforeLast(");"))
        assertFalse(args.getBoolean("enabled"))
        assertEquals(1.3, args.getDouble("scale"), 1e-9)
        // Every rail tool has a distinct SolidCraft command.
        assertEquals(TabletSetup.TOOLS.size, TabletSetup.TOOLS.map { it.id }.toSet().size)
    }

    @Test fun penActionsMatchSamsungsSettingsFile() {
        val res = listOf(File("src/main/res"), File("app/src/main/res")).firstOrNull { it.isDirectory }
            ?: File(File(System.getProperty("pf.assets") ?: "src/main/assets").parentFile, "res")
        val xml = File(res, "xml/remote_actions.xml").readText()
        val strings = File(res, "values/strings.xml").readText()
        assertTrue(xml.contains("<remote-actions version=\"1.2\""))
        val actions = Regex("""<action id="([a-z_]+)" label="@string/([a-z_]+)" priority="(\d+)" trigger_key="([A-Z0-9_+]+)">\s*<preference name="gesture" value="([a-z_]+)" />""")
            .findAll(xml).map { it.groupValues.drop(1) }.toList()
        assertEquals(PenActions.ALL.size, actions.size)
        PenActions.ALL.forEachIndexed { i, a ->
            val (id, label, priority, key, gesture) = actions[i]
            assertEquals(a.id, id)
            assertEquals("${i + 1}", priority)
            assertEquals(a.triggerKey, key)
            assertEquals(a.gesture, gesture)
            assertTrue("missing string $label", strings.contains("<string name=\"$label\">${a.label}</string>"))
            // F1 is key code 131, so Fn is 130 + n.
            val f = key.substringAfterLast("F").toInt()
            assertEquals(130 + f, a.keyCode)
            assertEquals(key.startsWith("SHIFT_LEFT+"), a.shift)
            assertTrue(a.gesture in PenActions.GESTURE_WORDS)
            if (a.kind == PenActions.Kind.TOOL) assertTrue(a.command.isNotBlank())
        }
        assertEquals(PenActions.ALL.size, PenActions.ALL.map { it.gesture }.toSet().size)
        assertEquals(PenActions.ALL.size, PenActions.ALL.map { it.keyCode to it.shift }.toSet().size)
        assertEquals("undo", PenActions.match(136, false)?.id)
        assertEquals("previous_view", PenActions.match(142, true)?.id)
        assertNull(PenActions.match(29, false))
        assertEquals(1, PenActions.stepView(0, 1))
        assertEquals(PenActions.VIEWS.size - 1, PenActions.stepView(0, -1))
        assertTrue(TabletSetup.TOOLS.all { it.hint.length > 20 })
    }
}
