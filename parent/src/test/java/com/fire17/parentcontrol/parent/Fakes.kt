package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.core.AppCatalogue
import com.fire17.parentcontrol.core.AppInfo
import com.fire17.parentcontrol.core.Clock
import com.fire17.parentcontrol.core.Frames
import com.fire17.parentcontrol.core.Health
import com.fire17.parentcontrol.core.KidAddr
import com.fire17.parentcontrol.core.KidDevice
import com.fire17.parentcontrol.core.KidSession
import com.fire17.parentcontrol.core.PairingCodeStore
import com.fire17.parentcontrol.core.PairingPayload
import com.fire17.parentcontrol.core.ParentStore
import com.fire17.parentcontrol.core.PinnedParent
import com.fire17.parentcontrol.core.PolicyStorage
import com.fire17.parentcontrol.core.PolicyStore
import com.fire17.parentcontrol.core.RulesDevice
import com.fire17.parentcontrol.core.RulesStorage
import com.fire17.parentcontrol.core.RulesStore
import com.fire17.parentcontrol.parent.logic.Vault
import com.fire17.parentcontrol.parent.logic.VaultCodec
import com.fire17.parentcontrol.parent.logic.VaultStore
import com.fire17.parentcontrol.parent.net.ByteStream
import com.fire17.parentcontrol.parent.net.DialTarget
import com.fire17.parentcontrol.parent.net.FramedLink
import com.fire17.parentcontrol.parent.net.KidLink
import com.fire17.parentcontrol.parent.net.Transport
import com.fire17.parentcontrol.parent.net.TransportException
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException

const val KID_ID = "a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90"
const val KID2_ID = "ffeeddccbbaa99887766554433221100ffeeddccbbaa99887766554433221100"
const val PARENT_ME = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
const val PARENT_OTHER = "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210"
const val T0 = 1_796_200_000_000L

/** 1x1..96x96 PNG header: enough for core's Icons.requireValidPng. */
fun pngHeader(w: Int, h: Int): ByteArray {
    val b = java.nio.ByteBuffer.allocate(33)
    b.put(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
    b.putInt(13); b.put("IHDR".toByteArray()); b.putInt(w); b.putInt(h)
    b.put(byteArrayOf(8, 6, 0, 0, 0)); b.putInt(0)
    return b.array()
}

class MemPolicyStorage : PolicyStorage {
    val slots = mutableMapOf<PolicyStorage.Slot, String>()
    var failWrites = false
    override fun read(slot: PolicyStorage.Slot): String? = slots[slot]
    override fun write(slot: PolicyStorage.Slot, text: String) {
        if (failWrites) throw java.io.IOException("disk full")
        slots[slot] = text
    }
}

class MemParentStore : ParentStore {
    val list = mutableListOf<PinnedParent>()
    override fun isPinned(nodeId: String) = list.any { it.nodeId == nodeId }
    override fun pin(parent: PinnedParent) { list.removeAll { it.nodeId == parent.nodeId }; list.add(parent) }
    override fun all(): List<PinnedParent> = list.toList()
}

class MemCodeStore : PairingCodeStore {
    var code: String? = null
    override fun load() = code
    override fun save(code: String?) { this.code = code }
}

class MemRulesStorage : RulesStorage {
    val slots = mutableMapOf<PolicyStorage.Slot, String>()
    var failWrites = false
    override fun read(slot: PolicyStorage.Slot): String? = slots[slot]
    override fun write(slot: PolicyStorage.Slot, text: String) {
        if (failWrites) throw java.io.IOException("disk full")
        slots[slot] = text
    }
}

/**
 * A kid phone in-process: core's real KidSession over memory stores. [v2] = it speaks rules v2 (a real
 * [RulesStore]); false = a kid 0.2.0 that answers every v2 command with bad_request.
 */
class FakeKid(val nodeId: String = KID_ID, var now: Long = T0, val v2: Boolean = false, val opts: Boolean = false, rulesDevice: RulesDevice = object : RulesDevice {}, val prefs: Boolean = false) {
    val storage = MemPolicyStorage()
    val parents = MemParentStore()
    val codes = MemCodeStore()
    var apps = listOf(AppInfo("com.whatsapp", "WhatsApp"), AppInfo("com.android.chrome", "Chrome"))
    private val catalogue: AppCatalogue = object : AppCatalogue {
        override fun launchableApps() = apps
        override fun iconPng(pkg: String): ByteArray? = if (apps.any { it.pkg == pkg }) pngHeader(48, 48) else null
    }
    var health = Health(true, true, true, true, true, true)
    /** The kid app's version in `state` (null = the default below: 0.4.0 for v2, 0.1.0 for v1). */
    var version: String? = null
    var pinHash: String? = null
    var addr: KidAddr? = KidAddr("https://relay.example.org/")
    private val device: KidDevice = object : KidDevice {
        override fun deviceName() = "הטלפון של נועה"
        override fun tier() = 1
        override fun health() = this@FakeKid.health
        override fun appVersion() = version ?: if (v2) "0.4.0" else "0.1.0"
        override fun addr(): KidAddr? = this@FakeKid.addr
        override fun storePinHash(pinHash: String) { this@FakeKid.pinHash = pinHash }
    }
    val policies = PolicyStore(storage)
    val rulesStorage = MemRulesStorage()
    val rules: RulesStore? = if (v2) RulesStore(rulesStorage, policies) else null
    private var codeSeq = 0
    private val codeList = listOf("AB3K9Z", "QW7ERT", "ZX5CVB", "MN4BVC", "PL9KJH", "HG2FDS")
    /** [opts] = it answers opts_state / set_opts (KidOpts.kt); false = kid 0.7.0, which answers bad_request. */
    val kidOpts = MemKidOpts()
    /** [prefs] = it answers prefs_state / set_prefs (KidPrefs.kt); false = kid 0.8.1, which answers bad_request. Shares the switcher with [kidOpts] (blocked ⇔ true), like the real kid's one key. */
    val kidPrefs = MemKidPrefs(kidOpts)
    val session = KidSession(policies, parents, codes, catalogue, device, Clock { now }, newCode = { codeList[codeSeq++ % codeList.size] }, rules = rules,
        rulesDevice = rulesDevice, optsDevice = if (opts) kidOpts else null, prefsDevice = if (prefs) kidPrefs else null)

    var reachable = true
    /** Handle the next request but lose its reply (the stream breaks after the kid acted). */
    var dropNextReply = false
    /** Like [dropNextReply], but only for requests with this cmd (once). */
    var dropReplyTo: String? = null
    val requests = mutableListOf<String>()

    fun pairingText(): String = PairingPayload(nodeId, session.issueCode(), KidAddr("https://relay.example.org/")).format()
}

/** The kid phone's three switches in memory (like the kid's FileKv keys); [failWrites] = storage broken. */
class MemKidOpts(var now: com.fire17.parentcontrol.core.KidOpts = com.fire17.parentcontrol.core.KidOpts()) : com.fire17.parentcontrol.core.OptsDevice {
    var failWrites = false
    override fun opts() = now
    override fun setOpts(patch: com.fire17.parentcontrol.core.KidOptsPatch): com.fire17.parentcontrol.core.KidOpts {
        if (failWrites) throw java.io.IOException("disk full")
        now = patch.applyTo(now)
        return now
    }
}

/** The kid's switcher mode, stored in [opts]' world like the real kid's single key: blockSwitcher ⇔ BLOCKED. */
class MemKidPrefs(private val opts: MemKidOpts) : com.fire17.parentcontrol.core.PrefsDevice {
    var mode = com.fire17.parentcontrol.core.SwitcherMode.REGULAR
        get() = if (opts.now.blockSwitcher) com.fire17.parentcontrol.core.SwitcherMode.BLOCKED
            else if (field == com.fire17.parentcontrol.core.SwitcherMode.BLOCKED) com.fire17.parentcontrol.core.SwitcherMode.REGULAR else field
    override fun prefs() = com.fire17.parentcontrol.core.KidPrefs(mode)
    override fun setPrefs(patch: com.fire17.parentcontrol.core.KidPrefsPatch): com.fire17.parentcontrol.core.KidPrefs {
        patch.switcher?.let {
            mode = it
            opts.now = opts.now.copy(blockSwitcher = it == com.fire17.parentcontrol.core.SwitcherMode.BLOCKED)
        }
        return prefs()
    }
}

/** Pipes FramedLink frames into a FakeKid, exactly as bytes. */
class KidPipe(private val kid: FakeKid, private val remoteId: String) : ByteStream {
    private val out = ByteArrayOutputStream()
    private var readBuf = ByteArray(0)
    private var pos = 0
    private var closedByKid = false
    private var broken = false

    override suspend fun writeAll(bytes: ByteArray) {
        if (broken || closedByKid) throw EOFException("closed")
        val json = Frames.readJson(Frames.reader(ByteArrayInputStream(bytes)))
        val cmd = json.getString("cmd")
        kid.requests += cmd
        val outcome = kid.session.handleFrame(remoteId, json)
        if (kid.dropNextReply) { kid.dropNextReply = false; broken = true; return }
        if (kid.dropReplyTo == cmd) { kid.dropReplyTo = null; broken = true; return }
        out.write(Frames.encodeJson(outcome.reply.toJson()))
        readBuf = readBuf.copyOfRange(pos, readBuf.size) + out.toByteArray(); pos = 0; out.reset()
        if (outcome.close) closedByKid = true
    }

    override suspend fun readExact(n: Int): ByteArray {
        if (broken || readBuf.size - pos < n) throw EOFException("end of stream")
        val r = readBuf.copyOfRange(pos, pos + n); pos += n
        return r
    }

    override fun close() {}
}

class FakeTransport(var myId: String = PARENT_ME) : Transport {
    val kids = mutableMapOf<String, FakeKid>()
    var offline = false
    /** Node ids for which a DIFFERENT phone answers (the real transport detects it via remoteId()). */
    val impostorFor = mutableSetOf<String>()
    var opens = 0

    fun add(k: FakeKid): FakeKid { kids[k.nodeId] = k; return k }

    override suspend fun localId(): String {
        if (offline) throw TransportException(TransportException.Kind.OFFLINE)
        return myId
    }

    override suspend fun open(target: DialTarget): KidLink {
        opens++
        if (offline) throw TransportException(TransportException.Kind.OFFLINE)
        if (target.nodeId in impostorFor) throw TransportException(TransportException.Kind.WRONG_PEER)
        val k = kids[target.nodeId] ?: throw TransportException(TransportException.Kind.UNREACHABLE)
        if (!k.reachable) throw TransportException(TransportException.Kind.UNREACHABLE)
        return FramedLink(KidPipe(k, myId))
    }
}

/** VaultStore in memory that round-trips through the real codec (so persistence is exercised). */
class MemVaultStore(var text: String? = null) : VaultStore {
    var failSaves = false
    var saves = 0
    override fun load(): VaultStore.Loaded {
        val t = text ?: return VaultStore.Loaded(Vault.EMPTY, false)
        return try { VaultStore.Loaded(VaultCodec.decode(t), false) } catch (e: IllegalArgumentException) { VaultStore.Loaded(Vault.EMPTY, true) }
    }
    var quarantined: String? = null
    override fun quarantine(): Boolean { quarantined = text; text = null; return true }
    override fun save(vault: Vault): Boolean {
        if (failSaves) return false
        saves++
        text = VaultCodec.encode(vault)
        return true
    }
}
