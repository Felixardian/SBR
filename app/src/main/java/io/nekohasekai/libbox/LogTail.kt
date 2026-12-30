package io.nekohasekai.libbox

import android.util.JsonReader
import org.json.JSONArray
import org.json.JSONObject
import java.io.StringReader

/** The current hub returns oldest-first JSON text. Stream it without constructing
 * a second full JSON tree. Only the last window can cross the process boundary. */
internal object LogTail {
    fun snapshot(version: Long, since: Long, level: Int, read: () -> String): JSONObject {
        val result = JSONObject().put("version", version).put("level", level)
        if (version == since) return result
        val tail = ArrayDeque<JSONObject>(LOG_WINDOW)
        JsonReader(StringReader(read())).use { reader ->
            reader.beginObject()
            while (reader.hasNext()) {
                if (reader.nextName() != "logs") {
                    reader.skipValue()
                    continue
                }
                reader.beginArray()
                while (reader.hasNext()) {
                    reader.beginObject()
                    var priority = 4
                    var message = ""
                    var at = 0L
                    while (reader.hasNext()) {
                        when (reader.nextName()) {
                            "level" -> priority = RustCore.logLevel(reader.nextString())
                            "message" -> message = reader.nextString()
                            "at" -> at = reader.nextLong()
                            else -> reader.skipValue()
                        }
                    }
                    reader.endObject()
                    if (tail.size == LOG_WINDOW) tail.removeFirst()
                    tail.addLast(JSONObject().put("level", priority).put("message", message)
                        .put("receivedAt", at * 1000L))
                }
                reader.endArray()
            }
            reader.endObject()
        }
        return result.put("logs", JSONArray(tail))
    }
}
