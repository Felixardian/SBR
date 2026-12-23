package io.nekohasekai.sfa.flutter

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Owns the route/DNS rule metadata lifecycle for the Flutter host bridge.
 *
 * This includes stable rule remarks, disabled-rule sidecars, revision checks,
 * and rollback when the config write cannot be committed.
 */
internal class FlutterRuleMetadata(
    private val context: Context,
    private val profiles: BoxProfiles,
) {
    private fun ruleArray(root: JSONObject, kind: String): JSONArray {
        require(kind == "route" || kind == "dns") { "Unsupported rule kind" }
        val sectionKey = if (kind == "route") "route" else "dns"
        val section = root.optJSONObject(sectionKey) ?: JSONObject().also { root.put(sectionKey, it) }
        return section.optJSONArray("rules") ?: JSONArray().also { section.put("rules", it) }
    }

    suspend fun snapshot(id: Long, kind: String): Map<String, Any?> {
        require(kind == "route" || kind == "dns") { "Unsupported rule kind" }
        val root = JSONObject(profiles.read(id))
        val rules = ruleArray(root, kind)
        val active = (0 until rules.length()).mapNotNull { index ->
            val rule = rules.optJSONObject(index) ?: return@mapNotNull null
            mapOf("rawIndex" to index, "remark" to RuleMetaStore.remark(context, kind, rule))
        }
        return mapOf(
            "schemaVersion" to FlutterReadOnlyBridge.SCHEMA_VERSION,
            "kind" to kind,
            "active" to active,
            "disabled" to metadataForKind(kind)["disabled"],
        )
    }

    fun metadataForKind(kind: String): Map<String, Any?> {
        require(kind == "route" || kind == "dns") { "Unsupported rule kind" }
        val disabled = RuleMetaStore.disabled(context, kind).mapIndexedNotNull { index, entry ->
            if (entry.raw !is JSONObject) return@mapIndexedNotNull null
            mapOf(
                "disabledIndex" to index,
                "rawIndex" to entry.index,
                "remark" to entry.remark,
                "ruleJson" to entry.rule.toString(),
            )
        }
        return mapOf("kind" to kind, "disabled" to disabled)
    }

    suspend fun setEnabled(
        id: Long,
        revision: String,
        kind: String,
        enabled: Boolean,
        rawIndex: Int?,
        disabledIndex: Int?,
        expectedRule: JSONObject?,
        remark: String,
    ): Map<String, Any?> {
        require(kind == "route" || kind == "dns") { "Unsupported rule kind" }
        val oldDisabled = RuleMetaStore.disabled(context, kind)
        val nextDisabled = oldDisabled.toMutableList()
        val root = JSONObject(profiles.read(id))
        val rules = ruleArray(root, kind)
        val changedRule: JSONObject
        if (enabled) {
            val index = requireNotNull(disabledIndex)
            val entry = nextDisabled.getOrNull(index) ?: error("Disabled rule no longer exists")
            if (expectedRule != null) {
                require(entry.rule.toString() == expectedRule.toString()) {
                    "Disabled rule changed; refresh and retry"
                }
            }
            changedRule = entry.rule
            nextDisabled.removeAt(index)
            val insertAt = entry.index.coerceIn(0, rules.length())
            val rebuilt = JSONArray()
            for (i in 0 until rules.length()) {
                if (i == insertAt) rebuilt.put(changedRule)
                rebuilt.put(rules.opt(i))
            }
            if (insertAt >= rules.length()) rebuilt.put(changedRule)
            val section = root.optJSONObject(if (kind == "route") "route" else "dns")!!
            section.put("rules", rebuilt)
        } else {
            val index = requireNotNull(rawIndex)
            require(index in 0 until rules.length()) { "Rule no longer exists; refresh and retry" }
            changedRule = rules.optJSONObject(index) ?: error("Rule entry is not an object")
            if (expectedRule != null) {
                require(changedRule.toString() == expectedRule.toString()) {
                    "Rule changed; refresh and retry"
                }
            }
            rules.remove(index)
            nextDisabled.add(RuleMetaStore.DisabledRule(changedRule, remark, index))
        }
        check(RuleMetaStore.saveDisabled(context, kind, nextDisabled)) {
            "Unable to persist disabled rule metadata"
        }
        val content = root.toString()
        try {
            profiles.writeContent(id, content, revision)
        } catch (error: Throwable) {
            RuleMetaStore.saveDisabled(context, kind, oldDisabled)
            throw error
        }
        if (enabled) RuleMetaStore.saveRemark(context, kind, changedRule, remark)
        return mapOf(
            "schemaVersion" to FlutterReadOnlyBridge.SCHEMA_VERSION,
            "profiles" to profiles.snapshot().toWire(),
            "metadata" to snapshot(id, kind),
        )
    }

    fun saveRemark(kind: String, rule: JSONObject, remark: String): Boolean {
        require(kind == "route" || kind == "dns") { "Unsupported rule kind" }
        RuleMetaStore.saveRemark(context, kind, rule, remark)
        return true
    }

    fun deleteDisabled(
        kind: String,
        disabledIndex: Int,
        expectedRule: JSONObject,
    ): Map<String, Any?> {
        require(kind == "route" || kind == "dns") { "Unsupported rule kind" }
        val current = RuleMetaStore.disabled(context, kind).toMutableList()
        val entry = current.getOrNull(disabledIndex) ?: error("Disabled rule no longer exists")
        require(entry.rule.toString() == expectedRule.toString()) {
            "Disabled rule changed; refresh and retry"
        }
        current.removeAt(disabledIndex)
        check(RuleMetaStore.saveDisabled(context, kind, current)) {
            "Unable to persist disabled rule metadata"
        }
        return metadataForKind(kind)
    }
}
