package com.jondude.partforge.coach

/**
 * Turns a failed call to one of the coach's AIs into a sentence Jon can act on, and keeps the raw
 * reply for "Show details". Pure Kotlin, so it is unit tested on the JVM.
 */
object BrainErrors {
    /** How long the coach waits for one answer. Hermes on Nexus can take minutes on a hard question. */
    const val WAIT_MS = 5 * 60_000

    data class Problem(val route: String, val plain: String, val raw: String)

    /** Thrown when no AI answered. [message] is the plain text; [details] is the raw text behind it. */
    class NoAnswer(plain: String, val details: String) : Exception(plain)

    /**
     * [route] is "Nexus" or "Claude". [code] and [body] come from an HTTP error reply, when there was
     * one; [exception] is the exception's simple class name and [message] its message.
     */
    fun explain(route: String, code: Int?, body: String, exception: String, message: String): Problem {
        val raw = buildString {
            append(route).append(": ")
            if (code != null) append("HTTP ").append(code).append(' ').append(body.trim().take(800))
            else append(exception).append(if (message.isBlank()) "" else ": $message")
        }
        val plain = if (route == "Nexus") nexus(code, body, exception, message) else claude(code, body, exception, message)
        return Problem(route, plain, raw)
    }

    private fun nexus(code: Int?, body: String, exception: String, message: String): String {
        val b = body.lowercase()
        if (code != null) return when {
            "hermes" in b && ("timeout" in b || "in time" in b) ->
                "Nexus is up, but Hermes on it ran out of time before it answered."
            "hermes" in b -> "Nexus is up, but Hermes on it isn't answering."
            code == 401 || code == 403 -> "Nexus turned down the access token. Check the Nexus token in Settings."
            code == 404 -> "Nexus is up, but ATLAS on it doesn't have the coach's route. ATLAS on Nexus may need updating."
            code >= 500 -> "Nexus had a problem answering (error $code)."
            else -> "Nexus answered with error $code."
        }
        return when {
            isConnectFailure(exception, message) -> "The tablet can't reach Nexus. Check that Tailscale is on and Nexus is awake."
            exception == "SocketTimeoutException" -> "Nexus didn't answer within ${WAIT_MS / 60_000} minutes."
            else -> "Nexus couldn't be reached ($exception)."
        }
    }

    private fun claude(code: Int?, body: String, exception: String, message: String): String {
        val b = body.lowercase()
        if (code != null) return when {
            "credit balance is too low" in b -> "Your Claude API account is out of credit. Add credit in the Claude Console under Billing."
            code == 401 || "authentication_error" in b -> "Claude didn't accept the API key in Settings."
            code == 403 || "permission_error" in b -> "This Claude API key isn't allowed to use the model chosen in Settings."
            code == 404 || "not_found_error" in b -> "Claude doesn't recognize the model chosen in Settings."
            code == 413 -> "That was too big for Claude to take. Try a smaller photo."
            code == 429 -> "Claude is limiting how often this key can ask. Wait a minute and try again."
            code == 529 || "overloaded" in b -> "Claude is overloaded right now. Try again in a minute."
            code >= 500 -> "Claude had a problem on its side (error $code). Try again in a minute."
            else -> "Claude couldn't take that request (error $code)."
        }
        return when {
            exception == "IllegalStateException" && message.isNotBlank() -> message
            isConnectFailure(exception, message) -> "The tablet can't reach the internet, so Claude is out of reach."
            exception == "SocketTimeoutException" -> "Claude didn't answer within ${WAIT_MS / 60_000} minutes."
            else -> "Claude couldn't be reached ($exception)."
        }
    }

    private fun isConnectFailure(exception: String, message: String): Boolean =
        exception in setOf("ConnectException", "NoRouteToHostException", "UnknownHostException", "PortUnreachableException") ||
            (exception == "SocketTimeoutException" && ("connect" in message.lowercase()))

    /** The plain text Jon sees and the raw text behind "Show details". */
    fun summary(problems: List<Problem>, claudeSetUp: Boolean, nexusSetUp: Boolean): NoAnswer {
        val lines = problems.map { if (problems.size > 1) "• ${it.plain}" else it.plain }.toMutableList()
        if (!claudeSetUp && problems.any { it.route == "Nexus" }) lines += "There's no Claude API key in Settings to fall back on."
        if (!nexusSetUp && problems.any { it.route == "Claude" }) lines += "There's no Nexus address in Settings to fall back on."
        val head = "The coach couldn't get an answer."
        return NoAnswer(head + "\n" + lines.joinToString("\n"), problems.joinToString("\n") { it.raw })
    }

    /** What the coach shows while it waits, so a long wait doesn't look frozen. */
    fun waitLabel(base: String, seconds: Int, route: String): String {
        if (seconds < 15) return base
        val clock = "%d:%02d".format(seconds / 60, seconds % 60)
        val who = if (route.isBlank()) "the AI" else route
        return "$base, $clock. Waiting on $who, which can take up to ${WAIT_MS / 60_000} minutes"
    }
}
