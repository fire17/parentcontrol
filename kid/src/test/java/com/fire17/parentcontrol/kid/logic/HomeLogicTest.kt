package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.AlwaysAllowed
import com.fire17.parentcontrol.core.Health
import com.fire17.parentcontrol.core.KidAddr
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.PinnedParent
import com.fire17.parentcontrol.core.Policy
import com.fire17.parentcontrol.core.Privacy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HomeLogicTest {
    private val always = AlwaysAllowed.of(OWN, DIALER)
    private val prot = ProtectedPackages.build(emptySet(), OWN, DIALER)
    private val installed = listOf(OWN, DIALER, "com.whatsapp", "com.android.chrome", "com.android.settings", "com.android.vending")

    private fun grid(p: Policy) = HomeGrid.visible(GuardDecider(), p, always, prot, OWN, installed) { it }

    @Test fun gridPerMode() {
        assertEquals(installed - OWN, grid(policy(Mode.FULL)))
        assertEquals(listOf(DIALER, "com.whatsapp"), grid(policy(Mode.PARTIAL, allow = listOf("com.whatsapp"))))
        assertEquals(listOf(DIALER), grid(policy(Mode.LIMITED, allow = listOf("com.whatsapp"))))
    }

    @Test fun gridNeverShowsSettingsOrStoreOutsideFullUnlessAllowlisted() {
        assertEquals(listOf(DIALER, "com.android.vending"), grid(policy(Mode.PARTIAL, allow = listOf("com.android.vending"))))
    }

    @Test fun setByNeverReturnsANodeId() {
        val parents = listOf(PinnedParent(PARENT_A, "אבא", 1))
        assertEquals(SetBy.Who.Unpaired, SetBy.of(Policy.UNPAIRED, parents))
        assertEquals(SetBy.Who.Parent("אבא"), SetBy.of(policy(Mode.FULL, setBy = PARENT_A), parents))
        assertEquals(SetBy.Who.UnknownParent, SetBy.of(policy(Mode.FULL, setBy = PARENT_B), parents))
    }

    @Test fun tiers() {
        assertEquals(0, Tiers.of(Health.NONE))
        assertEquals(0, Tiers.of(Health(true, true, false, true, true, true)))
        assertEquals(1, Tiers.of(Health(false, true, true, false, false, false)))
        assertEquals(2, Tiers.of(Health.NONE, deviceOwner = true))
    }

    @Test fun addrsDropInvalidPartsAndPairingCarriesRelayOnly() {
        assertNull(Addrs.safe(null, emptyList()))
        assertNull(Addrs.safe("not a url", listOf("x")))
        val a = Addrs.safe("https://relay.example.org/", listOf("192.168.1.5:4433", "bad", "192.168.1.5:4433"))!!
        assertEquals(listOf("192.168.1.5:4433"), a.directAddresses)
        assertEquals(KidAddr("https://relay.example.org/"), Addrs.forPairing(a))
        assertEquals(KidAddr.NONE, Addrs.forPairing(null))
    }

    @Test fun privacyViewIsExactlyTheContract() {
        val all = PrivacyView.groups().flatMap { it.paths }
        assertEquals(all.size, all.toSet().size)
        assertEquals(Privacy.REPLY_FIELD_PATHS, all.toSet())
        assertEquals("ok", PrivacyView.groups().first().top)
    }

    /** Every contract path has a label in BOTH languages (unit tests run with the module dir as cwd). */
    @Test fun everyPrivacyPathHasHebrewAndEnglishLabels() {
        for (f in listOf("src/main/res/values/strings.xml", "src/main/res/values-en/strings.xml")) {
            val xml = File(f).readText()
            for (p in Privacy.REPLY_FIELD_PATHS) {
                val name = PrivacyView.resName(p)
                assertTrue("$f lacks $name", xml.contains("name=\"$name\""))
            }
        }
    }

    @Test fun everyHebrewStringHasAnEnglishTwin() {
        val re = Regex("<string name=\"([a-z0-9_]+)\"")
        val he = re.findAll(File("src/main/res/values/strings.xml").readText()).map { it.groupValues[1] }.toSet()
        val en = re.findAll(File("src/main/res/values-en/strings.xml").readText()).map { it.groupValues[1] }.toSet()
        assertEquals(emptySet<String>(), he - en - setOf("app_name"))
        assertEquals(emptySet<String>(), en - he)
    }
}
