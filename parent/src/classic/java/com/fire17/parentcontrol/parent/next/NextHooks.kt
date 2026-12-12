package com.fire17.parentcontrol.parent.next

import com.fire17.parentcontrol.parent.android.ParentApp

/**
 * The old arrangement (built WITHOUT -Pnext): nothing starts here. Twin of src/next/java's NextHooks, which the
 * -Pnext build compiles instead; this one exists only so the shared ParentApp compiles in both builds.
 */
object NextHooks {
    @Suppress("UNUSED_PARAMETER")
    fun start(app: ParentApp) {}
}
