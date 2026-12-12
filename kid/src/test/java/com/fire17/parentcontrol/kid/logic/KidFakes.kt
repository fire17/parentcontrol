package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.AppCatalogue
import com.fire17.parentcontrol.core.AppInfo
import com.fire17.parentcontrol.core.Clock
import com.fire17.parentcontrol.core.Contact
import com.fire17.parentcontrol.core.Health
import com.fire17.parentcontrol.core.KidDevice
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.Policy
import java.io.File
import java.nio.file.Files

const val OWN = "com.fire17.parentcontrol.kid"
const val DIALER = "com.google.android.dialer"
const val PARENT_A = "parentA000000000000000000000000a"
const val PARENT_B = "parentB000000000000000000000000b"
const val STRANGER = "stranger0000000000000000000000ff"
const val DAD = "+972501234567"

fun policy(
    mode: Mode,
    rev: Long = 1,
    allow: List<String> = emptyList(),
    contacts: List<Contact> = listOf(Contact("אבא", DAD)),
    setBy: String = PARENT_A,
) = Policy(rev, mode, allow, contacts, setBy, 1_796_200_000_000L)

fun tempDir(): File = Files.createTempDirectory("kidtest").toFile().also { it.deleteOnExit() }

class TestCatalogue : AppCatalogue {
    override fun launchableApps() = listOf(AppInfo("com.whatsapp", "WhatsApp"))
    override fun iconPng(pkg: String): ByteArray? = null
}

class TestDevice : KidDevice {
    var pinHash: String? = null
    override fun deviceName() = "הטלפון של נועה"
    override fun tier() = 1
    override fun health() = Health(true, true, true, true, true, true)
    override fun appVersion() = "0.1.0"
    override fun storePinHash(pinHash: String) { this.pinHash = pinHash }
}

class TestClock(var t: Long = 1_796_200_000_000L) : Clock {
    override fun now() = t
}
