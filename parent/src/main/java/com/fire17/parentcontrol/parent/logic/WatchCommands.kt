package com.fire17.parentcontrol.parent.logic

/**
 * THE ONLY THINGS this app ever asks the watch's ADB to run (b-watchinstall). The ADB link (src/next) opens a stream
 * ONLY for a [Cmd] and only through [service]: there is no way to pass it a string. Two commands, nothing else:
 *  - [Cmd.AskVersion]: read-only, the installed version code of OUR OWN package (or nothing when not installed);
 *  - [Cmd.Install]: install the APK streamed in right after (the carried watch.apk), [Cmd.Install.sizeBytes] long.
 * No general shell, no other package, no uninstall, no file push or pull. WatchCommandsTest fails if any other
 * command string appears anywhere in the app's sources.
 */
object WatchCommands {
    /** Our own package on the watch: the v2 phone app's id (the watch app has the same id on purpose, Data Layer). */
    const val PACKAGE = "com.fire17.parentcontrol.parent.next"

    /** The carried file's size must be sane: a watch APK is a few MB; 200 MB is far above any real one. */
    const val MAX_APK_BYTES = 200L * 1024 * 1024

    sealed interface Cmd {
        data object AskVersion : Cmd
        class Install(val sizeBytes: Long) : Cmd {
            init { require(sizeBytes in 1..MAX_APK_BYTES) { "size" } }
        }
    }

    /** The ADB service string for [cmd]. The ONLY place a command string is built. */
    fun service(cmd: Cmd): String = when (cmd) {
        Cmd.AskVersion -> "exec:cmd package list packages --show-versioncode $PACKAGE"
        is Cmd.Install -> "exec:cmd package install -S ${cmd.sizeBytes}"
    }

    /**
     * The installed version code of [PACKAGE] from [Cmd.AskVersion]'s output, or null when it is not installed.
     * `list packages <filter>` matches by substring, so ONLY a line naming exactly our package counts.
     */
    fun installedVersion(output: String): Long? = output.lineSequence().map { it.trim() }.firstNotNullOfOrNull { line ->
        Regex("package:(\\S+) versionCode:(\\d{1,10})").matchEntire(line)?.takeIf { it.groupValues[1] == PACKAGE }?.groupValues?.get(2)?.toLongOrNull()
    }

    /** What [Cmd.Install]'s output means, in the app's own terms (never the raw text: it is not shown as is). */
    fun installOutcome(output: String): InstallOutcome {
        val t = output.trim()
        if (t.lines().any { it.trim() == "Success" }) return InstallOutcome.OK
        return when {
            "INSTALL_FAILED_VERSION_DOWNGRADE" in t -> InstallOutcome.NEWER_ON_WATCH
            "INSTALL_FAILED_UPDATE_INCOMPATIBLE" in t || "INSTALL_FAILED_SHARED_USER_INCOMPATIBLE" in t -> InstallOutcome.SIGNED_DIFFERENTLY
            "INSTALL_FAILED_INSUFFICIENT_STORAGE" in t -> InstallOutcome.NO_SPACE
            "INSTALL_FAILED_OLDER_SDK" in t -> InstallOutcome.WATCH_TOO_OLD
            "INSTALL_FAILED_USER_RESTRICTED" in t || "INSTALL_FAILED_VERIFICATION_FAILURE" in t || "INSTALL_FAILED_ABORTED" in t -> InstallOutcome.REFUSED_ON_WATCH
            else -> InstallOutcome.OTHER
        }
    }

    enum class InstallOutcome { OK, NEWER_ON_WATCH, SIGNED_DIFFERENTLY, NO_SPACE, WATCH_TOO_OLD, REFUSED_ON_WATCH, OTHER }
}
