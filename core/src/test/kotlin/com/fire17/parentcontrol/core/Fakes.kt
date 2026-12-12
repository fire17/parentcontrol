package com.fire17.parentcontrol.core

const val KID = "kidnode0000000000000000000000001"
const val PARENT_A = "parentA000000000000000000000000a"
const val PARENT_B = "parentB000000000000000000000000b"
const val STRANGER = "stranger0000000000000000000000ff"

class MemStorage : PolicyStorage {
    val slots = mutableMapOf<PolicyStorage.Slot, String>()
    val throwOnRead = mutableSetOf<PolicyStorage.Slot>()
    val throwOnWrite = mutableSetOf<PolicyStorage.Slot>()
    var writes = 0

    override fun read(slot: PolicyStorage.Slot): String? {
        if (slot in throwOnRead) throw java.io.IOException("read $slot")
        return slots[slot]
    }

    override fun write(slot: PolicyStorage.Slot, text: String) {
        if (slot in throwOnWrite) throw java.io.IOException("write $slot")
        writes++
        slots[slot] = text
    }
}

class MemParents : ParentStore {
    val list = mutableListOf<PinnedParent>()
    var failPin = false
    override fun isPinned(nodeId: String) = list.any { it.nodeId == nodeId }
    override fun pin(parent: PinnedParent) {
        if (failPin) throw java.io.IOException("pin")
        list.removeAll { it.nodeId == parent.nodeId }; list.add(parent)
    }
    override fun all(): List<PinnedParent> = list.toList()
}

class MemCodes(var code: String? = null) : PairingCodeStore {
    override fun load() = code
    override fun save(code: String?) { this.code = code }
}

/** A minimal valid 1x1 PNG header (signature + IHDR); enough for [Icons.requireValidPng]. */
fun pngHeader(w: Int, h: Int): ByteArray {
    val b = java.nio.ByteBuffer.allocate(33)
    b.put(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
    b.putInt(13); b.put("IHDR".toByteArray()); b.putInt(w); b.putInt(h)
    b.put(byteArrayOf(8, 6, 0, 0, 0)); b.putInt(0)
    return b.array()
}

class FakeCatalogue(
    val apps: List<AppInfo> = listOf(AppInfo("com.whatsapp", "WhatsApp"), AppInfo("com.android.chrome", "Chrome")),
) : AppCatalogue {
    override fun launchableApps() = apps
    override fun iconPng(pkg: String): ByteArray? = if (apps.any { it.pkg == pkg }) pngHeader(48, 48) else null
}

class FakeDevice : KidDevice {
    var pinHash: String? = null
    override fun deviceName() = "הטלפון של נועה"
    override fun tier() = 1
    override fun health() = Health(true, true, false, true, false, true)
    override fun appVersion() = "0.1.0"
    var addr: KidAddr? = null
    var addrThrows = false
    override fun addr(): KidAddr? = if (addrThrows) error("endpoint not up") else addr
    override fun storePinHash(pinHash: String) { this.pinHash = pinHash }
}

class FakeClock(var t: Long = 1_796_200_000_000L) : Clock {
    override fun now() = t
}

fun policy(
    mode: Mode,
    rev: Long = 1,
    allow: List<String> = emptyList(),
    contacts: List<Contact> = emptyList(),
) = Policy(rev, mode, allow, contacts, PARENT_A, 1_796_200_000_000L)
