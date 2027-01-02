package com.appsonar.thellmadventure.api

import org.json.JSONArray
import org.json.JSONObject

/** The system prompt of a request body: Anthropic sends blocks, OpenAI a string. */
internal fun JSONObject.systemText(): String = when (val system = opt("system")) {
    is String -> system
    is JSONArray -> (0 until system.length()).joinToString("\n\n") { system.getJSONObject(it).getString("text") }
    else -> ""
}
