package com.fire17.parentcontrol.parent.next

import com.fire17.parentcontrol.parent.android.ParentApp
import com.fire17.parentcontrol.parent.wear.WearLink

/**
 * -Pnext only (src/next/java): what the v2 app starts with the process. Called ONCE from ParentApp.onCreate,
 * after the controller exists. The old build compiles src/classic/java's empty twin instead (same name), so
 * ParentApp is shared unchanged and the old app starts exactly as before. The Genie link's start goes here too.
 */
object NextHooks {
    fun start(app: ParentApp) {
        // The watch link: does ONLY what WearGate allows (switch off = no Play services call at all).
        WearLink.install(app)
        // Install on the watch: only makes the installer reachable from the watch page. Nothing runs, no file is
        // written, no key is made and no network search starts until the parent presses "Set up" (WatchInstallGate).
        com.fire17.parentcontrol.parent.watchinstall.WatchInstaller.start(app)
        // The Genie link: runs ONLY if its own switch is on and a Genie is bound or a pairing window is open
        // (GenieRules.shouldRun); otherwise this makes sure it is stopped.
        com.fire17.parentcontrol.parent.genie.GenieLinkService.sync(app)
    }
}
