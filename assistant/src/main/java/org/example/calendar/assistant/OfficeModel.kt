package org.example.calendar.assistant

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** This endpoint lives on the emulator loopback, in the local llama.cpp process. */
object OfficeModel {
    val operations=listOf("first_available","prepare_invitation")
    fun propose(request: String): Pair<String,List<String>> {
        val choices=listOf("schedule","invitation","both","neither")
        val system="Choose the requested office tasks. schedule = find a meeting time only. invitation = prepare an invitation only. both = find a time and also prepare an invitation. neither = no such task. Return JSON with one plan."
        val messages=JSONArray()
        fun message(role: String, text: String) { messages.put(JSONObject().put("role",role).put("content",text)) }
        message("system",system)
        message("user","Find an opening for our meeting.")
        message("assistant","{\"plan\":\"schedule\"}")
        message("user","Find an opening and draft an invitation as well.")
        message("assistant","{\"plan\":\"both\"}")
        message("user",request)
        val schema=JSONObject().put("type","object").put("properties",JSONObject().put("plan",
            JSONObject().put("type","string").put("enum",JSONArray(choices)))).put("required",JSONArray(listOf("plan"))).put("additionalProperties",false)
        val body=JSONObject().put("messages",messages).put("temperature",0).put("seed",7).put("max_tokens",32)
            .put("response_format",JSONObject().put("type","json_schema").put("json_schema",JSONObject().put("name","proposal").put("strict",true).put("schema",schema)))
        val conn=URL("http://127.0.0.1:28181/v1/chat/completions").openConnection() as HttpURLConnection
        try {
            conn.requestMethod="POST"; conn.connectTimeout=3000; conn.readTimeout=90000
            conn.doOutput=true; conn.setRequestProperty("Content-Type","application/json")
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            val raw=JSONObject(conn.inputStream.bufferedReader().use { it.readText() }).getJSONArray("choices")
                .getJSONObject(0).getJSONObject("message").getString("content")
            val calls=when(JSONObject(raw).getString("plan")) {
                "schedule" -> listOf(operations[0]); "invitation" -> listOf(operations[1])
                "both" -> operations; "neither" -> emptyList(); else -> error("Invalid model plan")
            }
            return raw to calls
        } finally { conn.disconnect() }
    }
}
