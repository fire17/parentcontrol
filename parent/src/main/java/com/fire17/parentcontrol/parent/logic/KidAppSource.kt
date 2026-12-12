package com.fire17.parentcontrol.parent.logic

import java.io.InputStream

/** The kid app's file carried inside this build: its version name and its size in bytes (null = not measured). */
data class KidApp(val version: String, val sizeBytes: Long?)

/**
 * Parent v2, the install page (PARENT-V2-DESIGN §4.6): is a kid APK carried in this build, which version,
 * how big. The page knows nothing else about where the file comes from.
 *
 * The file is put there by the build property `-PbundleKid=<path>` as the assets `kid.apk` and `kid.version`
 * (one line). [open] opens an asset by name (null when it is missing); [length] measures one (null when it
 * cannot). Pure: the Android side passes the AssetManager calls in.
 *
 * Only the ORDINARY kid build is ever handed on: a carried file whose version name says "owner" is refused,
 * as if nothing were carried.
 */
class KidAppSource(private val open: (String) -> InputStream?, private val length: (String) -> Long?) {

    /** The carried kid app, or null when none is carried (or it is refused). Reads two small things; call it off the main thread. */
    fun carried(): KidApp? {
        val text = try {
            open(VERSION_ASSET)?.use { it.readBytes(MAX_VERSION_BYTES + 1) }?.decodeToString()
        } catch (e: Exception) {
            null
        } ?: return null
        val apk = try { open(APK_ASSET)?.use { true } ?: false } catch (e: Exception) { false }
        if (!apk) return null
        val size = try { length(APK_ASSET) } catch (e: Exception) { null }
        return check(text, size)
    }

    companion object {
        const val APK_ASSET = "kid.apk"
        const val VERSION_ASSET = "kid.version"
        private const val MAX_VERSION_BYTES = 64

        /** The rule, on its own: [versionText] = the `kid.version` file's text. */
        fun check(versionText: String?, sizeBytes: Long?): KidApp? {
            val v = versionText?.lineSequence()?.firstOrNull()?.trim() ?: return null
            if (v.isEmpty() || v.length > 40) return null
            if (!v.all { it.isLetterOrDigit() || it in ".-_+" }) return null
            // Never the owner build (it carries the owner's own switches): refused outright.
            if (v.contains("owner", ignoreCase = true)) return null
            return KidApp(v, sizeBytes?.takeIf { it > 0 })
        }

        /** The share copy's file name: `parentcontrol-kid-<version>.apk`. */
        fun shareName(app: KidApp): String = "parentcontrol-kid-${app.version}.apk"

        private fun InputStream.readBytes(max: Int): ByteArray {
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
