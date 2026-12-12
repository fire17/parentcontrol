package com.fire17.parentcontrol.parent.logic

import java.io.InputStream

/** The watch app's file carried inside this build: version name, version code, size in bytes (null = not measured). */
data class WatchApp(val versionName: String, val versionCode: Long, val sizeBytes: Long?)

/**
 * Parent v2, "Install on the watch": is a watch APK carried in this build, which version. The build property
 * `-PbundleWatch=<path>` puts it there as the assets `watch.apk` and `watch.version` (two lines: version name,
 * version code, both read from the APK itself; the build also refuses a file that is not this app's own watch app).
 * [open] opens an asset by name (null when missing); [length] measures one (null when it cannot). Pure: the Android
 * side passes the AssetManager calls in.
 */
class WatchAppSource(private val open: (String) -> InputStream?, private val length: (String) -> Long?) {

    /** The carried watch app, or null when none is carried (or its version file is unusable). Call it off the main thread. */
    fun carried(): WatchApp? {
        val text = try {
            open(VERSION_ASSET)?.use { it.readUpTo(MAX_VERSION_BYTES + 1) }?.decodeToString()
        } catch (e: Exception) {
            null
        } ?: return null
        val apk = try { open(APK_ASSET)?.use { true } ?: false } catch (e: Exception) { false }
        if (!apk) return null
        val size = try { length(APK_ASSET) } catch (e: Exception) { null }
        return check(text, size)
    }

    companion object {
        const val APK_ASSET = "watch.apk"
        const val VERSION_ASSET = "watch.version"
        private const val MAX_VERSION_BYTES = 80
        private const val MAX_CODE = 2_100_000_000L

        /** The rule on its own: [versionText] = the `watch.version` file's text (name line, code line). */
        fun check(versionText: String?, sizeBytes: Long?): WatchApp? {
            val lines = versionText?.lines()?.map { it.trim() } ?: return null
            val name = lines.getOrNull(0) ?: return null
            val code = lines.getOrNull(1)?.takeIf { c -> c.isNotEmpty() && c.length <= 10 && c.all { it in '0'..'9' } }?.toLongOrNull() ?: return null
            if (name.isEmpty() || name.length > 40) return null
            if (!name.all { it.isLetterOrDigit() || it in ".-_+" }) return null
            if (code < 1 || code > MAX_CODE) return null
            return WatchApp(name, code, sizeBytes?.takeIf { it > 0 })
        }

        /**
         * Does the watch need the carried file? [installedCode] = the version code the watch reported for our package,
         * null = not installed there. Only a strictly HIGHER carried code installs: never the same, never a downgrade.
         */
        fun needsInstall(carried: WatchApp, installedCode: Long?): Boolean = installedCode == null || carried.versionCode > installedCode

        private fun InputStream.readUpTo(max: Int): ByteArray {
            val buf = ByteArray(max)
            var n = 0
            while (n < max) {
                val r = read(buf, n, max - n)
                if (r < 0) break
                n += r
            }
            return buf.copyOf(n)
        }
    }
}
