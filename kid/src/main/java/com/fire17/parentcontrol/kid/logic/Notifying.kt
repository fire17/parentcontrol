package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.PairingCodeStore
import com.fire17.parentcontrol.core.ParentStore
import com.fire17.parentcontrol.core.PinnedParent
import com.fire17.parentcontrol.core.PolicyStorage

/**
 * Decorators that call [onChange] after every successful write, so the home screen, the
 * notification and the guard see a parent's change at once (core's stores have no listeners).
 */
class NotifyingPolicyStorage(private val inner: PolicyStorage, private val onChange: () -> Unit) : PolicyStorage {
    override fun read(slot: PolicyStorage.Slot): String? = inner.read(slot)
    override fun write(slot: PolicyStorage.Slot, text: String) {
        inner.write(slot, text)
        runCatching(onChange)
    }
}

class NotifyingParentStore(private val inner: ParentStore, private val onChange: () -> Unit) : ParentStore {
    override fun isPinned(nodeId: String): Boolean = inner.isPinned(nodeId)
    override fun all(): List<PinnedParent> = inner.all()
    override fun pin(parent: PinnedParent) {
        inner.pin(parent)
        runCatching(onChange)
    }
}

class NotifyingCodeStore(private val inner: PairingCodeStore, private val onChange: () -> Unit) : PairingCodeStore {
    override fun load(): String? = inner.load()
    override fun save(code: String?) {
        inner.save(code)
        runCatching(onChange)
    }
}
