package com.jondude.partforge.scanui

import com.jondude.partforge.core.Prefs
import com.jondude.partforge.engine.Bridge
import com.jondude.partforge.engine.Diag
import com.jondude.partforge.engine.EngineServer
import com.jondude.partforge.scan.Mesh
import com.jondude.partforge.scan.Scan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.Locale

/** Builds the part from the scan's photos and puts it in the open model. */
object ScanBuild {
    sealed class Stage {
        object Idle : Stage()
        class Working(val what: String, val fraction: Float) : Stage()
        class Done(val measured: DoubleArray, val body: String, val warnings: List<String>) : Stage()
        class Failed(val message: String) : Stage()
    }

    val stage = MutableStateFlow<Stage>(Stage.Idle)

    fun mm(v: Double) = String.format(Locale.US, "%.1f", v)

    suspend fun run(bridge: Bridge?, cacheDir: File) {
        val views = Scan.ORDER.mapNotNull { r -> ScanSession.slots.value[r]?.takeIf { it.state == ScanSession.State.OK }?.view }
        if (!ScanSession.ready()) { stage.value = Stage.Failed("The top, bottom, left and right photos are all needed first."); return }
        if (bridge == null || !bridge.ready.value) { stage.value = Stage.Failed("The modeler isn't open yet. Wait for it to load, then try again."); return }
        try {
            stage.value = Stage.Working("Building the part from ${views.size} photos", 0f)
            val result = withContext(Dispatchers.Default) {
                Scan.build(views, progress = { f -> stage.value = Stage.Working("Building the part from ${views.size} photos", (f * 0.7).toFloat()) })
            }
            if (result.triangles.isEmpty()) { stage.value = Stage.Failed(result.warnings.firstOrNull() ?: "Nothing was left of the part. Check that each photo was taken at its step."); return }
            val n = Prefs.scanCount + 1
            Prefs.scanCount = n
            val name = "scan-$n.stl"
            withContext(Dispatchers.IO) {
                val dir = File(cacheDir, EngineServer.SCANS).apply { mkdirs() }
                // Older scans are already in their models; keep the folder small.
                dir.listFiles()?.filter { it.name != name }?.forEach { it.delete() }
                File(dir, name).writeBytes(Mesh.stl(result.triangles, "PartForge scan $n"))
            }
            stage.value = Stage.Working("Bringing it into the model", 0.75f)
            val bodies = bridge.importMesh("${EngineServer.ORIGIN}/pf-scan/$name", name)
            val mesh = bodies.firstOrNull() ?: throw Bridge.EngineError("the scanned part did not appear in the model")
            stage.value = Stage.Working("Turning it into a solid you can edit", 0.85f)
            val solid = try {
                bridge.execute("mesh.convert", JSONObject().put("body", mesh).put("method", "standard").put("repair", true).put("name", "Scanned part $n"), 240_000)
                mesh
            } catch (e: Bridge.EngineError) {
                // The mesh is still in the model and can be measured and printed; say what happened.
                Diag.line("scan: convert failed: ${e.message}")
                stage.value = Stage.Done(result.measured, mesh, result.warnings + "It came in as a mesh, not a solid, so cutting and joining won't work on it yet (${e.message}).")
                ScanSession.sendBuilt("The part is in the model on the tablet.")
                return
            }
            val m = result.measured
            Diag.line("scan: built $solid, measured ${mm(m[0])} x ${mm(m[1])} x ${mm(m[2])} mm")
            stage.value = Stage.Done(m, solid, result.warnings)
            ScanSession.sendBuilt("The part is in the model: ${mm(m[0])} × ${mm(m[1])} × ${mm(m[2])} mm.")
        } catch (e: OutOfMemoryError) {
            stage.value = Stage.Failed("The tablet ran out of memory building the part. Close other apps and try again.")
        } catch (e: Exception) {
            Diag.line("scan: build failed: ${e.message}")
            stage.value = Stage.Failed("Building the part didn't work: ${e.message}")
        }
    }
}
