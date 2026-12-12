package com.fire17.parentcontrol.parent.logic

import com.fire17.parentcontrol.parent.logic.WatchInstall.Reason
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The adb transport the watch installer speaks after TLS (b-watchinstall). Pure over streams, so the loop-back test
 * drives it against an in-test device. Format: AOSP adb protocol.txt (24-byte little-endian header + payload), as read in
 * libadb-android (reference only, no code copied). Streams are opened ONLY for a [WatchCommands.Cmd], through
 * [WatchCommands.service]: there is no way to open one for a string.
 */
object AdbTransport {
    const val A_CNXN = 0x4e584e43
    const val A_STLS = 0x534c5453
    const val A_AUTH = 0x48545541
    const val A_OPEN = 0x4e45504f
    const val A_OKAY = 0x59414b4f
    const val A_CLSE = 0x45534c43
    const val A_WRTE = 0x45545257
    const val A_VERSION = 0x01000001
    const val STLS_VERSION = 0x01000000
    const val OUR_MAX_DATA = 256 * 1024
    private const val MAX_REPLY = 64 * 1024
    val HOST_BANNER: ByteArray get() = "host::\u0000".toByteArray(Charsets.US_ASCII)

    class Packet(val cmd: Int, val arg0: Int, val arg1: Int, val data: ByteArray)

    fun send(out: OutputStream, cmd: Int, arg0: Int, arg1: Int, data: ByteArray = ByteArray(0)) {
        out.write(AdbWire.message(cmd, arg0, arg1, data))
        out.flush()
    }

    fun read(inp: InputStream): Packet {
        val h = readFully(inp, 24)
        val b = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN)
        val cmd = b.int; val a0 = b.int; val a1 = b.int; val len = b.int; b.int; val magic = b.int
        if (magic != cmd.inv() || len < 0 || len > 1024 * 1024) throw AdbFailure(Reason.CONNECTION_LOST, "bad packet")
        return Packet(cmd, a0, a1, if (len == 0) ByteArray(0) else readFully(inp, len))
    }

    private fun readFully(inp: InputStream, n: Int): ByteArray {
        val buf = ByteArray(n)
        var got = 0
        while (got < n) {
            val r = inp.read(buf, got, n - got)
            if (r < 0) throw EOFException()
            got += r
        }
        return buf
    }

    /** Before TLS: say hello, expect the watch to ask for TLS (wireless debugging always does), agree. */
    fun hello(inp: InputStream, out: OutputStream) {
        send(out, A_CNXN, A_VERSION, OUR_MAX_DATA, HOST_BANNER)
        val p = read(inp)
        if (p.cmd != A_STLS) throw AdbFailure(Reason.TLS_FAILED, "no TLS request")
        send(out, A_STLS, STLS_VERSION, 0)
    }

    /**
     * After TLS: wait for the watch's CNXN. An AUTH request means it does not accept our TLS key; the stream ending here
     * means it hung up on us after the handshake (adbd does that for an unknown key): both KEY_REFUSED.
     */
    fun afterTls(inp: InputStream, out: OutputStream): Session {
        while (true) {
            val p = try { read(inp) } catch (e: EOFException) { throw AdbFailure(Reason.KEY_REFUSED, "closed after TLS") }
            when (p.cmd) {
                A_CNXN -> return Session(inp, out, p.arg1.coerceIn(4096, OUR_MAX_DATA))
                A_AUTH -> throw AdbFailure(Reason.KEY_REFUSED, "asked for AUTH")
            }
        }
    }

    /** One connection after CNXN: [run] each command in turn. */
    class Session(private val inp: InputStream, private val out: OutputStream, private val maxData: Int) : WatchInstallFlow.Runner {
        private var nextLocalId = 1
        /** Called after each part of the file the watch has taken: (bytes sent, total). */
        var onSent: ((Long, Long) -> Unit)? = null

        /** Runs ONE [cmd] and returns its whole output. For an install, [apk] supplies exactly sizeBytes bytes. */
        override fun run(cmd: WatchCommands.Cmd, apk: InputStream?): String {
            val local = nextLocalId++
            send(out, A_OPEN, local, 0, (WatchCommands.service(cmd) + "\u0000").toByteArray(Charsets.UTF_8))
            var remote = 0
            while (remote == 0) {
                val p = read(inp)
                if (p.arg1 != local) continue
                when (p.cmd) {
                    A_OKAY -> remote = p.arg0
                    A_CLSE -> throw AdbFailure(Reason.COMMAND_REFUSED, WatchCommands.name(cmd))
                }
            }
            val reply = ByteArrayOutputStream()
            fun keep(p: Packet) {
                if (reply.size() < MAX_REPLY) reply.write(p.data, 0, minOf(p.data.size, MAX_REPLY - reply.size()))
                send(out, A_OKAY, local, remote)
            }
            if (cmd is WatchCommands.Cmd.Install) {
                val src = apk ?: throw AdbFailure(Reason.OTHER, "no file")
                var left = cmd.sizeBytes
                val buf = ByteArray(minOf(maxData, OUR_MAX_DATA))
                while (left > 0) {
                    val n = src.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (n < 0) throw AdbFailure(Reason.OTHER, "file shorter than its size")
                    send(out, A_WRTE, local, remote, buf.copyOf(n))
                    left -= n
                    // One write in flight: wait for its OKAY, keeping any output that arrives meanwhile.
                    while (true) {
                        val p = read(inp)
                        if (p.arg1 != local) continue
                        if (p.cmd == A_OKAY) { onSent?.invoke(cmd.sizeBytes - left, cmd.sizeBytes); break }
                        if (p.cmd == A_WRTE) keep(p)
                        if (p.cmd == A_CLSE) return reply.toString(Charsets.UTF_8.name())
                    }
                }
            }
            while (true) {
                val p = read(inp)
                if (p.arg1 != local) continue
                when (p.cmd) {
                    A_WRTE -> keep(p)
                    A_CLSE -> { send(out, A_CLSE, local, remote); return reply.toString(Charsets.UTF_8.name()) }
                }
            }
        }
    }
}

/**
 * What happens on the watch once connected, in this order and no other (b-watchinstall, lead's guard):
 *  1. ask what the device is (ro.build.characteristics): not a watch → stop, NOTHING is installed (never a phone/tablet);
 *  2. check the carried file is OUR package and a watch app (the phone read it with PackageManager): else stop;
 *  3. ask our package's installed version: same → done; newer on the watch → stop (never a downgrade);
 *  4. install the carried file; the watch's own refusal code is kept for the page.
 */
object WatchInstallFlow {
    fun interface Runner { fun run(cmd: WatchCommands.Cmd, apk: InputStream?): String }

    sealed interface Result {
        data class Installed(val versionName: String) : Result
        data class AlreadyCurrent(val versionName: String) : Result
        data class Failed(val reason: Reason, val detail: String? = null) : Result
    }

    fun run(
        r: Runner, carried: WatchApp, carriedPackage: String?, carriedFeatures: List<String>, apkSize: Long,
        openApk: () -> InputStream, onVersion: (Long?) -> Unit = {},
    ): Result {
        if (!WatchCommands.isWatch(r.run(WatchCommands.Cmd.AskKind, null))) return Result.Failed(Reason.NOT_A_WATCH)
        if (!WatchCommands.carriedIsOurs(carriedPackage, carriedFeatures)) return Result.Failed(Reason.NOTHING_CARRIED, "not our watch app")
        if (apkSize !in 1..WatchCommands.MAX_APK_BYTES) return Result.Failed(Reason.NOTHING_CARRIED, "size")
        val installed = WatchCommands.installedVersion(r.run(WatchCommands.Cmd.AskVersion, null))
        onVersion(installed)
        when {
            installed == carried.versionCode -> return Result.AlreadyCurrent(carried.versionName)
            !WatchAppSource.needsInstall(carried, installed) -> return Result.Failed(Reason.NEWER_ON_WATCH)
        }
        val out = openApk().use { r.run(WatchCommands.Cmd.Install(apkSize), it) }
        val failure = WatchCommands.installFailure(out) ?: return Result.Installed(carried.versionName)
        return Result.Failed(Reason.INSTALL_REFUSED, failure)
    }
}
