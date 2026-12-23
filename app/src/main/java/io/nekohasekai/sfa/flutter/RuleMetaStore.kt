package io.nekohasekai.sfa.flutter

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

private fun JSONObject.deepCopy(): JSONObject = JSONObject(toString())

internal object RuleMetaStore {
    /** [raw] is the stored sidecar entry verbatim (object with possible
     *  unknown fields, or a non-object element), preserved on rewrite. */
    data class DisabledRule(
        val rule: JSONObject, val remark: String, val index: Int,
        val raw: Any? = null,
    )

    private fun prefs(context: Context) =
        context.getSharedPreferences("sbr_rule_meta", Context.MODE_PRIVATE)

    /** Key-order-independent JSON text, so a remark survives the rule
     *  being re-serialised with its keys in a different order. */
    private fun canonical(value: Any?): String = when (value) {
        null, JSONObject.NULL -> "null"
        is JSONObject -> value.keys().asSequence().sorted()
            .joinToString(",", "{", "}") { key ->
                JSONObject.quote(key) + ":" + canonical(value.opt(key))
            }
        is JSONArray -> (0 until value.length())
            .joinToString(",", "[", "]") { canonical(value.opt(it)) }
        is String -> JSONObject.quote(value)
        else -> value.toString()
    }

    private fun hash(rule: JSONObject): String =
        MessageDigest.getInstance("SHA-256").digest(canonical(rule).toByteArray())
            .joinToString("") { "%02x".format(it) }

    private fun legacyHash(rule: JSONObject): String =
        MessageDigest.getInstance("SHA-256").digest(rule.toString().toByteArray())
            .joinToString("") { "%02x".format(it) }

    fun remark(context: Context, kind: String, rule: JSONObject): String {
        val prefs = prefs(context)
        return prefs.getString("remark:$kind:${hash(rule)}", null)
            ?: prefs.getString("remark:$kind:${legacyHash(rule)}", "") ?: ""
    }

    fun saveRemark(context: Context, kind: String, rule: JSONObject, remark: String) {
        val key = "remark:$kind:${hash(rule)}"
        val legacyKey = "remark:$kind:${legacyHash(rule)}"
        // commit(), not apply(): the sidecar must be durable before the
        // caller proceeds, or a crash between config save and the
        // async prefs flush loses/duplicates the rule state.
        prefs(context).edit().apply {
            if (remark.isBlank()) remove(key) else putString(key, remark)
            if (legacyKey != key) remove(legacyKey)
        }.commit()
    }

    fun disabled(context: Context, kind: String): List<DisabledRule> {
        val raw = prefs(context).getString("disabled:$kind", null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).map { i ->
                val entry = array.optJSONObject(i)
                if (entry != null) {
                    DisabledRule(entry.optJSONObject("rule") ?: JSONObject(),
                        entry.optString("remark"), entry.optInt("index"), entry)
                } else {
                    // Keep non-object elements so a rewrite does not
                    // silently drop them or shift the other indices.
                    DisabledRule(JSONObject(), "", i, array.opt(i))
                }
            }
        }.getOrDefault(emptyList())
    }

    fun saveDisabled(context: Context, kind: String, rules: List<DisabledRule>): Boolean {
        val array = JSONArray()
        rules.forEach { entry ->
            when (val raw = entry.raw) {
                is JSONObject -> array.put(raw.deepCopy()
                    .put("rule", entry.rule).put("remark", entry.remark)
                    .put("index", entry.index))
                null -> array.put(JSONObject().put("rule", entry.rule)
                    .put("remark", entry.remark).put("index", entry.index))
                else -> array.put(raw)
            }
        }
        return prefs(context).edit().putString("disabled:$kind", array.toString()).commit()
    }
}
