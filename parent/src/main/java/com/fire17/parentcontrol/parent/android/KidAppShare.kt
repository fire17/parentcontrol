package com.fire17.parentcontrol.parent.android

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.fire17.parentcontrol.parent.logic.KidApp
import com.fire17.parentcontrol.parent.logic.KidAppSource
import java.io.File

/**
 * Parent v2: hands the carried kid app to Android's share sheet (PARENT-V2-DESIGN §4.6, I5). No permission:
 * the file is copied to `cacheDir/share/` and offered through this app's FileProvider (authority
 * `<applicationId>.share`, declared only in the -Pnext manifest, exposing only `cache/share/`), with a
 * one-time read grant for whoever the parent picks. Nothing about a child is in the file or the share;
 * the pairing code is never part of it.
 */
object KidAppShare {
    const val MIME = "application/vnd.android.package-archive"
    private const val DIR = "share"

    /** What this build carries ([KidAppSource] over the app's assets). Reads the assets: call it off the main thread. */
    fun source(ctx: Context): KidAppSource = KidAppSource(
        open = { name -> try { ctx.assets.open(name) } catch (e: java.io.IOException) { null } },
        length = { name ->
            // The APK is stored uncompressed (-PbundleKid sets noCompress), so its length is known without reading it.
            try { ctx.assets.openFd(name).use { it.length.takeIf { l -> l > 0 } } } catch (e: Exception) { null }
        },
    )

    /**
     * Copies the carried file to the share folder and returns the share sheet's intent, or null when nothing
     * could be copied. Slow (tens of MB): call it off the main thread, start the intent on it.
     */
    fun prepare(ctx: Context, app: KidApp, chooserTitle: CharSequence?): Intent? {
        val dir = File(ctx.cacheDir, DIR)
        return try {
            cleanup(ctx)
            dir.mkdirs()
            val out = File(dir, KidAppSource.shareName(app))
            ctx.assets.open(KidAppSource.APK_ASSET).use { input -> out.outputStream().use { input.copyTo(it) } }
            val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".share", out)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = MIME
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri(out.name, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            Intent.createChooser(send, chooserTitle).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: Exception) {
            cleanup(ctx)
            null
        }
    }

    /** Deletes the share copy: when the install page is left, and at every app start. */
    fun cleanup(ctx: Context) {
        try { File(ctx.cacheDir, DIR).deleteRecursively() } catch (e: Exception) { }
    }
}
