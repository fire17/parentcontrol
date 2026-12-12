package com.fire17.parentcontrol.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class PolicyTest {
    private val sample = Policy(12, Mode.PARTIAL, listOf("com.whatsapp"), listOf(Contact("אבא", "+972501234567")), PARENT_A, 1796200000000)

    @Test fun roundTripKeepsEveryFieldIncludingHebrew() {
        val text = sample.toJson().toString()
        assertEquals(sample, Policy.parse(text))
        assertEquals(Policy.FIELDS, sample.toJson().keySet())
    }

    @Test fun designExampleDecodes() {
        val p = Policy.parse("""{"rev": 12, "mode": "PARTIAL", "allowlist": ["com.whatsapp"],
            "contacts": [{"name": "אבא", "number": "+9725012345"}], "setBy": "$PARENT_A", "ts": 1796200000000}""")
        assertEquals(12, p.rev); assertEquals(Mode.PARTIAL, p.mode)
    }

    private fun bad(mutate: (JSONObject) -> Unit) {
        val o = sample.toJson(); mutate(o)
        assertThrows(WireFormatException::class.java) { Policy.parse(o.toString()) }
    }

    @Test fun rejectsUnknownMode() {
        bad { it.put("mode", "STRICT") }
        bad { it.put("mode", "full") }
        bad { it.put("mode", "") }
        bad { it.put("mode", 1) }
        assertNull(Mode.fromWire("Partial"))
    }

    @Test fun rejectsNegativeOrNonIntegerRevAndTs() {
        bad { it.put("rev", -1) }
        bad { it.put("rev", 1.5) }
        bad { it.put("rev", "12") }
        bad { it.put("ts", -5) }
        assertThrows(WireFormatException::class.java) { sample.copy(rev = -1) }
    }

    @Test fun rejectsMissingAndUnknownFields() {
        for (f in Policy.FIELDS) bad { it.remove(f) }
        bad { it.put("location", "here") }
        bad { it.put("mode", JSONObject.NULL) }
    }

    @Test fun rejectsMalformedJson() {
        for (t in listOf("", "{", "[]", "null", "42", "\"x\"", "{\"rev\":1}", "${sample.toJson()} trailing", "{} {}"))
            assertThrows(t, WireFormatException::class.java) { Policy.parse(t) }
    }

    @Test fun rejectsOversizedLists() {
        bad { o -> o.put("allowlist", JSONArray((0..Limits.MAX_ALLOWLIST).map { "com.app$it" })) }
        bad { o -> o.put("contacts", JSONArray((0..Limits.MAX_CONTACTS).map { JSONObject().put("name", "n$it").put("number", "+97250000000$it") })) }
        // exactly at the cap is fine
        val atCap = sample.toJson().put("allowlist", JSONArray((1..Limits.MAX_ALLOWLIST).map { "com.app$it" }))
        assertEquals(Limits.MAX_ALLOWLIST, Policy.parse(atCap.toString()).allowlist.size)
    }

    @Test fun rejectsOversizedOrBadStrings() {
        bad { it.put("allowlist", JSONArray(listOf("com." + "a".repeat(Limits.MAX_PKG_LEN)))) }
        bad { it.put("allowlist", JSONArray(listOf("not a package"))) }
        bad { it.put("allowlist", JSONArray(listOf("com.whatsapp", "com.whatsapp"))) }
        bad { it.put("allowlist", JSONArray(listOf(5))) }
        bad { it.put("contacts", JSONArray(listOf(JSONObject().put("name", "x".repeat(Limits.MAX_NAME_LEN + 1)).put("number", "+972501234567")))) }
        bad { it.put("contacts", JSONArray(listOf(JSONObject().put("name", "ok").put("number", "*123#")))) }
        bad { it.put("contacts", JSONArray(listOf(JSONObject().put("name", "a\u0000b").put("number", "+972501234567")))) }
        bad { it.put("contacts", JSONArray(listOf(JSONObject().put("name", "ok").put("number", "+972501234567").put("photo", "x")))) }
        bad { it.put("setBy", "short") }
        bad { it.put("setBy", "x".repeat(Limits.MAX_NODE_ID_LEN + 1)) }
    }

    @Test fun unpairedDefaultIsFullRevZero() {
        assertEquals(Mode.FULL, Policy.UNPAIRED.mode)
        assertEquals(0, Policy.UNPAIRED.rev)
        assertEquals(Policy.UNPAIRED, Policy.parse(Policy.UNPAIRED.toJson().toString()))
    }
}
