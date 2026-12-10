package com.jondude.partforge.coach

import org.json.JSONObject

/**
 * The coach answers in plain words, with tool calls on lines of their own:
 *   ACTION run {"cmd":"solid.extrude","params":{"distance":10}}
 * This keeps one protocol for every brain (Nexus or Claude), none of which need tool-use support.
 */
object Protocol {
    data class Action(val tool: String, val args: JSONObject, val raw: String)
    data class Parsed(val text: String, val actions: List<Action>, val bad: List<String>)

    val TOOLS = setOf("inspect", "find", "run", "undo", "look", "check", "expect", "guide")

    private val LINE = Regex("^[ \\t]*[-*>`]*[ \\t]*ACTION[ \\t]*[:]?[ \\t]+([a-z_]+)[ \\t]*(.*?)[`]*[ \\t]*$")

    fun parse(reply: String): Parsed {
        val text = StringBuilder()
        val actions = mutableListOf<Action>()
        val bad = mutableListOf<String>()
        var inFence = false
        for (line in reply.lines()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("```")) {
                // A fence that holds only ACTION lines is dropped from the visible text.
                inFence = !inFence
                continue
            }
            val m = LINE.matchEntire(line)
            if (m == null) {
                text.append(line).append('\n')
                continue
            }
            val tool = m.groupValues[1]
            val body = m.groupValues[2].trim()
            if (tool !in TOOLS) { bad += "unknown tool `$tool`"; continue }
            val args = if (body.isEmpty()) JSONObject() else try { JSONObject(body) } catch (e: Exception) {
                bad += "ACTION $tool: the arguments were not one line of JSON"; null
            } ?: continue
            actions += Action(tool, args, trimmed)
        }
        return Parsed(text.toString().replace(Regex("\n{3,}"), "\n\n").trim(), actions, bad)
    }
}
