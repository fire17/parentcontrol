package com.fire17.parentcontrol.parent.logic

/**
 * THE ONLY THINGS this app ever asks the watch's ADB to run (b-watchinstall). The ADB link (AdbTransport) opens a
 * stream ONLY for a [Cmd] and only through [service]: there is no way to pass it a string. Three commands, nothing else:
 *  - [Cmd.AskKind]: read-only, the device's ro.build.characteristics, to refuse anything that is not a watch;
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
        data object AskKind : Cmd
        data object AskVersion : Cmd
        class Install(val sizeBytes: Long) : Cmd {
            init { require(sizeBytes in 1..MAX_APK_BYTES) { "size" } }
        }
    }

    /** The ADB service string for [cmd]. The ONLY place a command string is built. */
    fun service(cmd: Cmd): String = when (cmd) {
        Cmd.AskKind -> "exec:getprop ro.build.characteristics"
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

    /** A short word for a command, shown as the detail when the watch refuses it. */
    fun name(cmd: Cmd): String = when (cmd) { Cmd.AskKind -> "kind"; Cmd.AskVersion -> "version"; is Cmd.Install -> "install" }

    /** Is the device a watch? ro.build.characteristics is a comma list; Wear OS has the item "watch" (e.g. "nosdcard,watch"). */
    fun isWatch(kindOutput: String): Boolean = kindOutput.trim().split(',').any { it.trim() == "watch" }

    /** The carried file may go on the watch only if it is OUR package and a watch app (re-checked on the phone at install). */
    fun carriedIsOurs(packageName: String?, features: List<String>): Boolean = packageName == PACKAGE && "android.hardware.type.watch" in features

    /** null = installed ("Success"); else the watch's own code (INSTALL_FAILED_..., or its first line), cleaned for display. */
    fun installFailure(output: String): String? {
        val t = output.trim()
        if (t.lines().any { it.trim() == "Success" }) return null
        Regex("\\b(INSTALL_[A-Z_]{3,60})\\b").find(t)?.let { return it.groupValues[1] }
        val first = t.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        return first.filter { it.isLetterOrDigit() || it in " _:.-[]" }.take(80).ifEmpty { "no answer" }
    }
}
