package org.example.calendar.assistant

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** This endpoint lives on the emulator loopback, in the local llama.cpp process. */
object OfficeModel {
    val operations=listOf("first_available","prepare_invitation")
    fun propose(request: String): Pair<String,List<String>> {
        val messages=JSONArray()
            .put(JSONObject().put("role","system").put("content",
                "Identify every action explicitly requested by the user. Answer true or false separately for finding a time and drafting an invitation. Omitted actions are false."))
            .put(JSONObject().put("role","user").put("content",request))
        val flag=JSONObject().put("type","boolean")
        val schema=JSONObject().put("type","object")
            .put("properties",JSONObject().put("find_time",flag).put("draft_invitation",flag))
            .put("required",JSONArray(listOf("find_time","draft_invitation"))).put("additionalProperties",false)
        val body=JSONObject().put("messages",messages).put("temperature",0).put("seed",7).put("max_tokens",32)
            .put("response_format",JSONObject().put("type","json_schema").put("json_schema",JSONObject().put("name","proposal").put("strict",true).put("schema",schema)))
        val conn=URL("http://127.0.0.1:28181/v1/chat/completions").openConnection() as HttpURLConnection
        try {
            conn.requestMethod="POST"; conn.connectTimeout=3000; conn.readTimeout=90000
            conn.doOutput=true; conn.setRequestProperty("Content-Type","application/json")
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            val raw=JSONObject(conn.inputStream.bufferedReader().use { it.readText() }).getJSONArray("choices")
                .getJSONObject(0).getJSONObject("message").getString("content")
            val plan=JSONObject(raw)
            val calls=buildList {
                if(plan.getBoolean("find_time")) add(operations[0])
                if(plan.getBoolean("draft_invitation")) add(operations[1])
            }
            return raw to calls
        } finally { conn.disconnect() }
    }
}
