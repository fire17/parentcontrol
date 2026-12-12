package com.fire17.parentcontrol.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingTest {
    private val relay = "https://euw1-1.relay.iroh.network./"
    private val v4 = "192.168.1.23:41234"
    private val v6 = "[2a02:6680:1:2::5]:41234"

    @Test fun codesAreSixUnambiguousChars() {
        val seen = HashSet<String>()
        repeat(2000) {
            val c = PairingCode.generate()
            assertTrue(c, PairingCode.isWellFormed(c))
            assertTrue(c.none { it in "01OIL" })
            seen += c
        }
        assertTrue("codes should be random", seen.size > 1990)
        assertEquals("ABCDEFGHJKMNPQRSTUVWXYZ23456789", PairingCode.ALPHABET)
    }

    @Test fun codeMatching() {
        assertTrue(PairingCode.matches("AB3K9Z", "ab3-k9z"))
        assertTrue(PairingCode.matches("AB3K9Z", " AB3 K9Z "))
        assertFalse(PairingCode.matches("AB3K9Z", "AB3K9Y"))
        assertFalse(PairingCode.matches("AB3K9Z", "AB3K9"))
        assertFalse(PairingCode.isWellFormed("AB3K9O"))
    }

    // ---- versioned pairing payload ----

    @Test fun minimalPayloadFormatAndParse() {
        val p = PairingPayload(KID, "AB3K9Z")
        assertEquals("pcontrol:1:$KID:AB3K9Z", p.format())
        assertEquals(p, PairingPayload.parse(p.format()))
        assertEquals(p, PairingPayload.parse("  pcontrol:1:$KID:ab3k9z\n"))
        assertTrue(p.addr.isEmpty)
    }

    @Test fun payloadWithRelayAndDirectRoundTrips() {
        val full = PairingPayload(KID, "AB3K9Z", KidAddr(relay, listOf(v4, v6)))
        val text = full.format()
        assertTrue(text, text.startsWith("pcontrol:1:$KID:AB3K9Z?relay="))
        assertTrue("ASCII, no spaces", text.all { it.code in 33..126 })
        assertEquals(full, PairingPayload.parse(text))
    }

    @Test fun relayAndDirectAreEachOptional() {
        val relayOnly = PairingPayload(KID, "AB3K9Z", KidAddr(relayUrl = relay))
        val directOnly = PairingPayload(KID, "AB3K9Z", KidAddr(directAddresses = listOf(v4)))
        assertEquals(relayOnly, PairingPayload.parse(relayOnly.format()))
        assertEquals(directOnly, PairingPayload.parse(directOnly.format()))
        assertEquals("pcontrol:1:$KID:AB3K9Z?direct=192.168.1.23%3A41234", directOnly.format())
        // query order does not matter
        val swapped = "pcontrol:1:$KID:AB3K9Z?direct=192.168.1.23%3A41234&relay=https%3A%2F%2Fr.example%2F"
        assertEquals(KidAddr("https://r.example/", listOf(v4)), PairingPayload.parse(swapped).addr)
    }

    @Test fun payloadRejectsOtherVersions() {
        for (t in listOf("pcontrol:2:$KID:AB3K9Z", "pcontrol:0:$KID:AB3K9Z", "pcontrol::$KID:AB3K9Z", "pcontrol:x:$KID:AB3K9Z",
                "pcontrol1:$KID:AB3K9Z", "pcontrol:99999:$KID:AB3K9Z")) {
            assertThrows(t, WireFormatException::class.java) { PairingPayload.parse(t) }
        }
        val e = assertThrows(WireFormatException::class.java) { PairingPayload.parse("pcontrol:2:$KID:AB3K9Z?future=1") }
        assertTrue(e.message!!.contains("unsupported version"))
    }

    @Test fun payloadRejectsGarbage() {
        val base = "pcontrol:1:$KID:AB3K9Z"
        for (t in listOf(
            "", "AB3K9Z", "pcontrol:", "pcontrol:1", "pcontrol:1:$KID", "$base:x",
            "pcontrol:1:short:AB3K9Z", "pcontrol:1:$KID:AB3K9", "pcontrol:1:$KID:AB0K9Z", "https://evil/$KID:AB3K9Z",
            "$base?", "$base?relay=", "$base?direct=", "$base?foo=1", "$base?relay=https%3A%2F%2Fa%2F&relay=https%3A%2F%2Fb%2F",
            "$base?relay=ftp%3A%2F%2Fa%2F", "$base?relay=https%3A%2F%2Fuser%40a%2F", "$base?direct=999.1.1.1%3A5",
            "$base?direct=1.2.3.4%3A0", "$base?direct=1.2.3.4%3A80,1.2.3.4%3A80", "$base?direct=localhost%3A80",
            "$base?relay=%ZZ", "$base?direct=" + List(Limits.MAX_DIRECT_ADDRS + 1) { "10.0.0.$it%3A1" }.joinToString(","),
            "$base?relay=https%3A%2F%2F" + "a".repeat(Limits.MAX_PAIRING_TEXT_LEN),
        )) {
            assertThrows(t, WireFormatException::class.java) { PairingPayload.parse(t) }
            assertNull(PairingPayload.parseOrNull(t))
        }
    }

    @Test fun kidAddrValidation() {
        assertTrue(DirectAddrs.isValid(v4)); assertTrue(DirectAddrs.isValid(v6)); assertTrue(DirectAddrs.isValid("[::1]:7"))
        assertFalse(DirectAddrs.isValid("1.2.3.4")); assertFalse(DirectAddrs.isValid("[::1]")); assertFalse(DirectAddrs.isValid("1.2.3.4:65536"))
        assertFalse(DirectAddrs.isValid("[1:::2]:5")); assertFalse(DirectAddrs.isValid("example.com:443"))
        assertTrue(RelayUrls.isValid(relay)); assertTrue(RelayUrls.isValid("http://10.0.2.2:3340"))
        assertFalse(RelayUrls.isValid("relay.iroh.network")); assertFalse(RelayUrls.isValid("https://"))
        assertFalse(RelayUrls.isValid("https://a b/")); assertFalse(RelayUrls.isValid("javascript:alert(1)"))
        assertThrows(WireFormatException::class.java) { KidAddr(relayUrl = "nope") }
        assertThrows(WireFormatException::class.java) { KidAddr(directAddresses = listOf("nope")) }
    }

    // ---- PIN hashing ----

    @Test fun pinHashVerify() {
        val h = PinHash.hash("1234", iterations = PinHash.MIN_ITERATIONS)
        assertTrue(h.startsWith("pbkdf2-sha256\$10000\$"))
        assertTrue(PinHash.verify("1234", h))
        assertFalse(PinHash.verify("1235", h))
        assertFalse(PinHash.verify("", h))
        assertTrue(PinHash.isWellFormed(h))
    }

    @Test fun pinHashIsSalted() {
        val a = PinHash.hash("1234", PinHash.MIN_ITERATIONS)
        val b = PinHash.hash("1234", PinHash.MIN_ITERATIONS)
        assertNotEquals(a, b)
        assertTrue(PinHash.verify("1234", a) && PinHash.verify("1234", b))
    }

    @Test fun defaultHashIsSlow() {
        val h = PinHash.hash("987654")
        assertTrue(h.startsWith("pbkdf2-sha256\$${PinHash.DEFAULT_ITERATIONS}\$"))
        assertTrue(PinHash.DEFAULT_ITERATIONS >= 100_000)
        assertTrue(PinHash.verify("987654", h))
    }

    @Test fun pinRules() {
        assertThrows(IllegalArgumentException::class.java) { PinHash.hash("123") }
        assertThrows(IllegalArgumentException::class.java) { PinHash.hash("12a4") }
        assertThrows(IllegalArgumentException::class.java) { PinHash.hash("123456789") }
    }

    @Test fun malformedHashesNeverVerifyNorThrow() {
        val good = PinHash.hash("1234", PinHash.MIN_ITERATIONS)
        val (alg, iters, salt, hash) = good.split('$')
        val d = "\$"
        val bad = listOf(
            "", "1234", "md5${d}1${d}a${d}b", good.replace("pbkdf2-sha256", "pbkdf2-sha1"),
            listOf(alg, "9999", salt, hash).joinToString(d),       // under min iterations
            listOf(alg, "99999999", salt, hash).joinToString(d),   // DoS iteration count
            listOf(alg, "010000", salt, hash).joinToString(d),     // non-canonical number
            listOf(alg, iters, "!!!", hash).joinToString(d),
            listOf(alg, iters, salt, "AAAA").joinToString(d),       // wrong hash length
            good + d + "extra",
        )
        for (b in bad) {
            assertFalse(b, PinHash.verify("1234", b))
            assertFalse(b, PinHash.isWellFormed(b))
        }
    }
}
