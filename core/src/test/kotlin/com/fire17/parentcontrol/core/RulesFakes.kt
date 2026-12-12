package com.fire17.parentcontrol.core

class MemRulesStorage : RulesStorage {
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

internal class FakeRulesDevice(var always: Set<String> = AlwaysAllowed.of(Fam.OWN, Fam.DIALER)) : RulesDevice {
    var trusted: TrustedTime? = null
    val waiting = mutableListOf<ChildRequest>()
    val answered = mutableListOf<Pair<String, Boolean>>()
    val anchors = mutableListOf<Long>()
    override fun alwaysAllowed() = always
    override fun anchor(parentNow: Long) { anchors += parentNow }
    override fun trustedTime() = trusted
    override fun waitingRequests() = waiting.toList()
    override fun onAnswered(id: String, yes: Boolean) { answered += id to yes; waiting.removeAll { it.id == id } }
}

internal object V2 {
    const val T = 1_800_000_000_000L
    const val REQ1 = "0123456789abcdef"
    const val REQ2 = "fedcba9876543210"
    val always = AlwaysAllowed.of(Fam.OWN, Fam.DIALER)

    fun passive(base: Base = Fam.base, weekly: List<Weekly> = listOf(Fam.sleep), msg: String? = null) =
        PassiveRules(contacts = listOf(Fam.dad), base = base, weekly = weekly, msg = msg)

    fun once(id: String, from: Long? = null, until: Long? = null, forMin: Int? = null, createdAt: Long = T,
             change: Change = Change(others = Access.LOCKED)) = Once(id, "ארוחת ערב", from, until, forMin, createdAt, "", change)

    fun appReq(id: String = REQ1, pkg: String = Fam.TIKTOK) = ChildRequest(id, RequestKind.APP, pkg = pkg, wantMin = 30, at = 1_799_999_940_000L)
}
