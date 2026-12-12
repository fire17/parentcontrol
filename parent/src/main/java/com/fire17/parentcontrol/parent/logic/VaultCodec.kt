package com.fire17.parentcontrol.parent.logic

import com.fire17.parentcontrol.core.ActOp
import com.fire17.parentcontrol.core.Contact
import com.fire17.parentcontrol.core.Health
import com.fire17.parentcontrol.core.KidAddr
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.PassiveRules
import com.fire17.parentcontrol.core.Policy
import com.fire17.parentcontrol.core.Rules
import org.json.JSONArray
import org.json.JSONObject

/** Where the [Vault] lives. The Android implementation encrypts it with an Android Keystore key. */
interface VaultStore {
    data class Loaded(val vault: Vault, val corrupt: Boolean)

    fun load(): Loaded

    /** False if the write failed (the caller keeps the vault in memory and tells the parent). */
    fun save(vault: Vault): Boolean

    /** Moves an unreadable file aside (kept, never deleted) so a fresh vault can be written. */
    fun quarantine(): Boolean
}

/**
 * Plain JSON form of the [Vault] (the Android store encrypts these bytes). Versioned. Decoding a
 * damaged child drops only that child; a damaged top level is reported as corrupt.
 *
 * Rules v2 lives in ONE optional object per child, `"v2"`. VERSION stays 1: a vault written by 0.4.0
 * has no `"v2"` (→ [ChildV2] default, probed on the next contact), and 0.4.0 reading this vault ignores
 * the extra key. A damaged `"v2"` object is dropped on its own (the child and its v1 state are kept);
 * a damaged pending item is dropped on its own too.
 */
object VaultCodec {
    const val VERSION: Int = 1

    fun encode(v: Vault): String {
        val o = JSONObject().put("v", VERSION)
        v.parentName?.let { o.put("parentName", it) }
        v.myNodeId?.let { o.put("myNodeId", it) }
        v.secretKeyB64?.let { o.put("key", it) }
        o.put("children", JSONArray().also { a -> v.children.forEach { a.put(child(it)) } })
        return o.toString()
    }

    /** Throws [IllegalArgumentException] if the top level is unreadable. */
    fun decode(text: String): Vault {
        val o = try { JSONObject(text) } catch (e: Exception) { throw IllegalArgumentException("vault unreadable") }
        if (o.optInt("v", -1) != VERSION) throw IllegalArgumentException("vault version")
        val arr = o.optJSONArray("children") ?: JSONArray()
        val children = (0 until arr.length()).mapNotNull { i ->
            try { childOf(arr.getJSONObject(i)) } catch (e: Exception) { null }
        }
        return Vault(
            parentName = o.optStringOrNull("parentName"),
            myNodeId = o.optStringOrNull("myNodeId"),
            secretKeyB64 = o.optStringOrNull("key"),
            children = children,
        )
    }

    private fun child(c: Child): JSONObject = JSONObject()
        .put("id", c.id).put("name", c.name).put("nodeId", c.nodeId)
        .put("addr", c.addr.toJson())
        .also { o -> c.known?.let { o.put("known", known(it)) } }
        .also { o -> c.pending?.let { o.put("pending", pending(it)) } }
        .also { o -> c.notice?.let { o.put("notice", it.name) } }
        .also { o -> c.discarded?.let { o.put("discarded", draft(it)) } }
        .also { o -> c.lostPolicy?.let { o.put("lost", draft(it)) } }
        .also { o -> if (c.v2 != ChildV2()) o.put("v2", v2(c.v2)) }
        .also { o -> if (c.opts != ChildOpts()) o.put("opts", KidOptsLogic.toVault(c.opts)) }
        .also { o -> if (c.prefs != ChildPrefs()) o.put("prefs", KidPrefsLogic.toVault(c.prefs)) }

    private fun childOf(o: JSONObject): Child = Child(
        id = o.getString("id"),
        name = o.getString("name"),
        nodeId = o.getString("nodeId"),
        addr = o.optJSONObject("addr")?.let { KidAddr.fromJson(it) } ?: KidAddr.NONE,
        known = o.optJSONObject("known")?.let { knownOf(it) },
        pending = o.optJSONObject("pending")?.let { pendingOf(it) },
        notice = o.optStringOrNull("notice")?.let { n -> Notice.entries.firstOrNull { it.name == n } },
        discarded = o.optJSONObject("discarded")?.let { runCatching { draftOf(it) }.getOrNull() },
        lostPolicy = o.optJSONObject("lost")?.let { runCatching { draftOf(it) }.getOrNull() },
        v2 = o.optJSONObject("v2")?.let { runCatching { v2Of(it) }.getOrNull() } ?: ChildV2(),
        opts = o.optJSONObject("opts")?.let { runCatching { KidOptsLogic.fromVault(it) }.getOrNull() } ?: ChildOpts(),
        prefs = o.optJSONObject("prefs")?.let { runCatching { KidPrefsLogic.fromVault(it) }.getOrNull() } ?: ChildPrefs(),
    )

    private fun v2(v: ChildV2): JSONObject = JSONObject()
        .put("support", v.support.name)
        .also { o -> v.v1OnlyVersion?.let { o.put("v1Ver", it) } }
        .also { o -> v.known?.let { o.put("rules", it.rules.toJson()).put("timeOk", it.timeOk) } }
        .also { o -> v.pending?.let { o.put("pending", pendingRules(it)) } }
        .put("acts", JSONArray().also { a -> v.acts.forEach { a.put(act(it)) } })
        .also { o -> v.notice?.let { o.put("notice", it.name) } }
        .also { o -> v.discarded?.let { o.put("discarded", it.toJson()) } }
        .also { o -> v.discardedFrom?.let { o.put("discardedFrom", it.toJson()) } }
        .also { o -> v.expired?.let { o.put("expired", act(it)) } }

    private fun v2Of(o: JSONObject): ChildV2 {
        val acts = o.optJSONArray("acts") ?: JSONArray()
        return ChildV2(
            support = RulesSupport.entries.firstOrNull { it.name == o.optString("support") } ?: RulesSupport.UNKNOWN,
            v1OnlyVersion = o.optStringOrNull("v1Ver"),
            known = o.optJSONObject("rules")?.let { r -> runCatching { RulesKnown(Rules.fromJson(r), o.optBoolean("timeOk", false)) }.getOrNull() },
            pending = o.optJSONObject("pending")?.let { runCatching { pendingRulesOf(it) }.getOrNull() },
            acts = (0 until acts.length()).mapNotNull { i -> runCatching { actOf(acts.getJSONObject(i)) }.getOrNull() },
            notice = o.optStringOrNull("notice")?.let { n -> RulesNotice.entries.firstOrNull { it.name == n } },
            discarded = o.optJSONObject("discarded")?.let { runCatching { PassiveRules.fromJson(it) }.getOrNull() },
            discardedFrom = o.optJSONObject("discardedFrom")?.let { runCatching { PassiveRules.fromJson(it) }.getOrNull() },
            expired = o.optJSONObject("expired")?.let { runCatching { actOf(it) }.getOrNull() },
        ).let { if (it.support == RulesSupport.V2 && it.known == null) it.copy(support = RulesSupport.UNKNOWN) else it }
    }

    private fun pendingRules(p: PendingRules): JSONObject = JSONObject()
        .put("rules", p.draft.toJson()).put("baseRev", p.baseRev).put("createdAt", p.createdAt)
        .put("attempts", p.attempts).put("nextAttemptAt", p.nextAttemptAt).put("blocked", p.blocked)
        .also { o -> p.base?.let { o.put("base", it.toJson()) } }

    private fun pendingRulesOf(o: JSONObject) = PendingRules(
        draft = PassiveRules.fromJson(o.getJSONObject("rules")),
        base = o.optJSONObject("base")?.let { runCatching { PassiveRules.fromJson(it) }.getOrNull() },
        baseRev = o.getLong("baseRev"),
        createdAt = o.getLong("createdAt"),
        attempts = o.optInt("attempts", 0),
        nextAttemptAt = o.optLong("nextAttemptAt", 0),
        blocked = o.optBoolean("blocked", false),
    )

    /** The op is stored exactly as it goes on the wire, op id included: a retry after restart reuses it. */
    private fun act(a: PendingAct): JSONObject = JSONObject()
        .put("op", a.op.toJson()).put("createdAt", a.createdAt)
        .also { o -> a.forMin?.let { o.put("forMin", it) } }
        .put("attempts", a.attempts).put("nextAttemptAt", a.nextAttemptAt).put("blocked", a.blocked)

    private fun actOf(o: JSONObject) = PendingAct(
        op = ActOp.fromJson(o.getJSONObject("op")),
        createdAt = o.getLong("createdAt"),
        forMin = if (o.has("forMin")) o.getInt("forMin") else null,
        attempts = o.optInt("attempts", 0),
        nextAttemptAt = o.optLong("nextAttemptAt", 0),
        blocked = o.optBoolean("blocked", false),
    )

    private fun draft(d: PolicyDraft): JSONObject = JSONObject()
        .put("mode", d.mode.name)
        .put("allowlist", JSONArray().also { a -> d.allowlist.forEach { a.put(it) } })
        .put("contacts", JSONArray().also { a -> d.contacts.forEach { a.put(it.toJson()) } })

    private fun draftOf(o: JSONObject): PolicyDraft {
        val allow = o.getJSONArray("allowlist")
        val cs = o.getJSONArray("contacts")
        val d = PolicyDraft(
            mode = Mode.fromWire(o.getString("mode")) ?: throw IllegalArgumentException("mode"),
            allowlist = (0 until allow.length()).map { allow.getString(it) },
            contacts = (0 until cs.length()).map { Contact.fromJson(cs.getJSONObject(it)) },
        )
        d.toPolicy(0) // validates every field (throws on a damaged entry)
        return d
    }

    private fun known(k: KnownState): JSONObject = JSONObject()
        .put("policy", k.policy.toJson()).put("tier", k.tier).put("health", k.health.toJson()).put("appVersion", k.appVersion)

    private fun knownOf(o: JSONObject): KnownState = KnownState(
        policy = Policy.fromJson(o.getJSONObject("policy")),
        tier = o.getInt("tier"),
        health = Health.fromJson(o.getJSONObject("health")),
        appVersion = o.getString("appVersion"),
    )

    private fun pending(p: PendingChange): JSONObject = draft(p.draft)
        .put("baseRev", p.baseRev).put("createdAt", p.createdAt).put("attempts", p.attempts)
        .put("nextAttemptAt", p.nextAttemptAt).put("blocked", p.blocked)

    private fun pendingOf(o: JSONObject): PendingChange {
        return PendingChange(
            draft = draftOf(o),
            baseRev = o.getLong("baseRev"),
            createdAt = o.getLong("createdAt"),
            attempts = o.optInt("attempts", 0),
            nextAttemptAt = o.optLong("nextAttemptAt", 0),
            blocked = o.optBoolean("blocked", false),
        )
    }

    private fun JSONObject.optStringOrNull(k: String): String? =
        if (has(k) && !isNull(k)) getString(k) else null
}
