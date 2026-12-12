package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.NodeIds
import com.fire17.parentcontrol.core.PairingCode
import com.fire17.parentcontrol.core.PairingCodeStore
import com.fire17.parentcontrol.core.ParentStore
import com.fire17.parentcontrol.core.PinnedParent
import com.fire17.parentcontrol.core.PolicyStorage
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Tiny durable key → text store: one file per key in [dir] (app-private storage on Android).
 * Writes go to a temp file, are fsynced, then renamed over the old file, so a crash leaves either
 * the old or the new value, never half of one. Pure JVM (unit-tested).
 */
class FileKv(private val dir: File) {
    private val lock = Any()

    init {
        dir.mkdirs()
    }

    fun read(key: String): String? = synchronized(lock) {
        val f = file(key)
        if (!f.exists()) null else f.readText(Charsets.UTF_8)
    }

    /** [value] null deletes the key. Throws [IOException] if the write did not become durable. */
    fun write(key: String, value: String?) {
        synchronized(lock) {
            val f = file(key)
            if (value == null) {
                if (f.exists() && !f.delete()) throw IOException("delete failed")
                return
            }
            val tmp = File(dir, "$key.tmp")
            FileOutputStream(tmp).use { out ->
                out.write(value.toByteArray(Charsets.UTF_8))
                out.flush()
                out.fd.sync()
            }
            if (!tmp.renameTo(f)) {
                tmp.delete()
                throw IOException("rename failed")
            }
        }
    }

    private fun file(key: String): File {
        require(KEY_RE.matches(key)) { "bad key" }
        return File(dir, key)
    }

    companion object {
        private val KEY_RE = Regex("^[a-z][a-z0-9_]{0,40}$")
    }
}

/** core's [PolicyStorage] over [FileKv] (two slots, as core's failure rule expects). */
class KvPolicyStorage(private val kv: FileKv) : PolicyStorage {
    override fun read(slot: PolicyStorage.Slot): String? = kv.read(key(slot))
    override fun write(slot: PolicyStorage.Slot, text: String) {
        kv.write(key(slot), text)
    }
    private fun key(slot: PolicyStorage.Slot) = when (slot) {
        PolicyStorage.Slot.PRIMARY -> "policy_primary"
        PolicyStorage.Slot.LAST_GOOD -> "policy_last_good"
    }
}

/** core's [PairingCodeStore] over [FileKv]. A stored value that is not a well-formed code reads as none. */
class KvPairingCodeStore(private val kv: FileKv) : PairingCodeStore {
    override fun load(): String? = kv.read(KEY)?.takeIf { PairingCode.isWellFormed(it) }
    override fun save(code: String?) {
        kv.write(KEY, code)
    }

    private companion object {
        const val KEY = "pairing_code"
    }
}

/**
 * core's [ParentStore] over [FileKv]: a JSON array of `{nodeId, name, pairedAt}`. Kept in memory
 * after the first read; [pin] writes through (durable before it returns). A corrupt file reads as
 * "no parents" for auth (fail closed: strangers stay out) but is never overwritten silently —
 * [pin] refuses (throws) so core's pairing burns the code and pins nothing.
 */
class KvParentStore(private val kv: FileKv) : ParentStore {
    private val lock = Any()
    private var cache: List<PinnedParent>? = null
    private var corrupt = false

    override fun isPinned(nodeId: String): Boolean = synchronized(lock) { load().any { it.nodeId == nodeId } }

    override fun pin(parent: PinnedParent) {
        synchronized(lock) {
            val cur = load()
            if (corrupt) throw IOException("parent store unreadable")
            val next = if (cur.any { it.nodeId == parent.nodeId }) {
                // Re-pairing the same phone: keep one entry, refresh the name.
                cur.map { if (it.nodeId == parent.nodeId) parent else it }
            } else {
                if (cur.size >= MAX_PARENTS) throw IOException("too many parents")
                cur + parent
            }
            write(next)
        }
    }

    override fun all(): List<PinnedParent> = synchronized(lock) { load() }

    /** True if stored data exists but could not be read (shown on the setup screen). */
    fun isCorrupt(): Boolean = synchronized(lock) { load(); corrupt }

    private fun write(list: List<PinnedParent>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("nodeId", it.nodeId).put("name", it.name).put("pairedAt", it.pairedAt)) }
        kv.write(KEY, a.toString())
        cache = list
    }

    private fun load(): List<PinnedParent> {
        cache?.let { return it }
        val raw = try { kv.read(KEY) } catch (e: Exception) { corrupt = true; return emptyList() }
        val list = if (raw == null) emptyList() else try {
            val a = JSONArray(raw)
            (0 until a.length()).map {
                val o = a.getJSONObject(it)
                val id = o.getString("nodeId")
                if (!NodeIds.isValid(id)) throw IOException("bad node id")
                PinnedParent(id, o.getString("name"), o.getLong("pairedAt"))
            }
        } catch (e: Exception) {
            corrupt = true
            return emptyList()
        }
        corrupt = false
        cache = list
        return list
    }

    companion object {
        const val KEY = "parents"
        const val MAX_PARENTS = 8
    }
}
