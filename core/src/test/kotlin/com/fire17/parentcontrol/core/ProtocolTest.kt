package com.fire17.parentcontrol.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolTest {
    private val pol = policy(Mode.PARTIAL, rev = 3, allow = listOf("com.whatsapp"), contacts = listOf(Contact("אבא", "+972501234567")))
    private val hash = PinHash.hash("1234", iterations = PinHash.MIN_ITERATIONS)

    private val requests = listOf(
        Request.Pair("ABC234", "אמא"), Request.State, Request.Apps, Request.Icon("com.whatsapp"),
        Request.SetPolicy(pol), Request.SetPin(hash), Request.AddParent,
    )

    @Test fun everyCmdHasATypedRequest() {
        assertEquals(Cmd.entries.toSet(), requests.map { it.cmd }.toSet())
        assertEquals(listOf("pair", "state", "apps", "icon", "set_policy", "set_pin", "add_parent"), Cmd.entries.map { it.wire })
    }

    @Test fun requestsRoundTrip() {
        for (r in requests) assertEquals(r, Request.fromJson(JSONObject(r.toJson().toString())))
    }

    @Test fun requestsRejectUnknownCmdAndBadShapes() {
        val bad = listOf(
            """{}""", """{"cmd":"reboot"}""", """{"cmd":"STATE"}""", """{"cmd":5}""",
            """{"cmd":"state","x":1}""", """{"cmd":"pair","code":"ABC234"}""",
            """{"cmd":"pair","code":"ABC234","name":""}""", """{"cmd":"pair","code":"${"A".repeat(Limits.MAX_CODE_LEN + 1)}","name":"x"}""",
            """{"cmd":"icon","pkg":"../etc/passwd"}""", """{"cmd":"set_policy","policy":{}}""",
            """{"cmd":"set_pin","pinHash":"1234"}""", """{"cmd":"add_parent","code":"X"}""",
        )
        for (t in bad) assertThrows(t, WireFormatException::class.java) { Request.fromJson(JSONObject(t)) }
    }

    private val replies: List<Pair<Cmd, Reply>> = listOf(
        Cmd.PAIR to Reply.Paired("הטלפון של נועה"),
        Cmd.STATE to Reply.State(pol, 1, Health(true, false, true, false, true, false), "0.1.0"),
        Cmd.APPS to Reply.Apps(listOf(AppInfo("com.whatsapp", "WhatsApp"), AppInfo("com.x", ""))),
        Cmd.ICON to Reply.Icon(pngHeader(96, 96)),
        Cmd.SET_POLICY to Reply.PolicyResult(pol),
        Cmd.SET_PIN to Reply.Ok,
        Cmd.ADD_PARENT to Reply.NewCode("XYZ789"),
    )

    @Test fun repliesRoundTripAndAllHaveOk() {
        for ((cmd, r) in replies) {
            val o = r.toJson()
            assertEquals(true, o.getBoolean("ok"))
            assertEquals(cmd.wire, r, Reply.fromJson(cmd, JSONObject(o.toString())))
        }
        for (cmd in Cmd.entries) for (e in ErrorCode.entries) {
            val o = Reply.Error(e).toJson()
            assertEquals(false, o.getBoolean("ok"))
            assertEquals(Reply.Error(e), Reply.fromJson(cmd, o))
        }
        val auth = Reply.Error(ErrorCode.AUTH).toJson() // DESIGN: {"ok":false,"error":"auth"} (key order not guaranteed)
        assertEquals(setOf("ok", "error"), auth.keySet())
        assertEquals(false, auth.getBoolean("ok")); assertEquals("auth", auth.getString("error"))
    }

    @Test fun repliesRejectExtraFieldsAndBadValues() {
        assertThrows(WireFormatException::class.java) { Reply.fromJson(Cmd.SET_PIN, JSONObject("""{"ok":true,"usage":[]}""")) }
        assertThrows(WireFormatException::class.java) { Reply.fromJson(Cmd.STATE, Reply.State(pol, 0, Health.NONE, "1").toJson().put("tier", 3)) }
        assertThrows(WireFormatException::class.java) { Reply.fromJson(Cmd.ICON, JSONObject("""{"ok":true,"png":"%%%"}""")) }
        assertThrows(WireFormatException::class.java) { Reply.fromJson(Cmd.PAIR, JSONObject("""{"ok":false,"error":"nope"}""")) }
        assertThrows(WireFormatException::class.java) { Reply.fromJson(Cmd.ADD_PARENT, JSONObject("""{"ok":true,"code":"abc"}""")) }
        assertThrows(WireFormatException::class.java) { Reply.fromJson(Cmd.STATE, JSONObject("""{"ok":"yes"}""")) }
    }

    @Test fun stateAddrIsOptional() {
        val h = Health(false, false, false, false, false, true)
        val without = Reply.State(pol, 0, h, "0.1.0")
        assertEquals(false, without.toJson().has("addr"))
        assertEquals(false, Reply.State(pol, 0, h, "0.1.0", KidAddr.NONE).toJson().has("addr")) // empty never sent
        assertEquals(without, Reply.fromJson(Cmd.STATE, without.toJson()))

        val addr = KidAddr("https://relay.example/", listOf("10.0.0.5:4242", "[fe80::1]:4242"))
        val with = Reply.State(pol, 0, h, "0.1.0", addr)
        val o = with.toJson()
        assertEquals("https://relay.example/", o.getJSONObject("addr").getString("relay"))
        assertEquals(with, Reply.fromJson(Cmd.STATE, JSONObject(o.toString())))
        // relay-only and direct-only both decode
        assertEquals(KidAddr(relayUrl = "https://r.example/"), (Reply.fromJson(Cmd.STATE, without.toJson().put("addr", JSONObject().put("relay", "https://r.example/"))) as Reply.State).addr)
        // an empty addr object on the wire decodes to null
        assertEquals(null, (Reply.fromJson(Cmd.STATE, without.toJson().put("addr", JSONObject())) as Reply.State).addr)
        // strict: unknown addr field, bad relay, bad direct
        for (bad in listOf(JSONObject().put("relay", "x"), JSONObject().put("ip", "1.2.3.4"), JSONObject().put("direct", "1.2.3.4:5"),
                JSONObject().put("direct", org.json.JSONArray(listOf("nope")))))
            assertThrows(bad.toString(), WireFormatException::class.java) { Reply.fromJson(Cmd.STATE, without.toJson().put("addr", bad)) }
    }

    @Test fun healthHasCallRedirection() {
        assertEquals(setOf("defaultHome", "usageAccess", "overlay", "notifications", "batteryExempt", "callRedirection"), Health.FIELDS)
        val h = Health(false, false, false, false, false, true)
        assertEquals(true, h.toJson().getBoolean("callRedirection"))
        assertEquals(h, Health.fromJson(h.toJson()))
        assertEquals(false, Health.NONE.callRedirection)
        assertEquals(Health.FIELDS, Health.NONE.toJson().keySet())
        // missing callRedirection (a five-field health from an older kid) is rejected, not defaulted
        assertThrows(WireFormatException::class.java) { Health.fromJson(h.toJson().apply { remove("callRedirection") }) }
        assertThrows(WireFormatException::class.java) { Health.fromJson(h.toJson().put("callRedirection", "yes")) }
    }

    @Test fun iconLimits() {
        assertThrows(WireFormatException::class.java) { Reply.Icon(pngHeader(97, 10)) }
        assertThrows(WireFormatException::class.java) { Reply.Icon(pngHeader(10, 0)) }
        assertThrows(WireFormatException::class.java) { Reply.Icon("not a png at all, really not".toByteArray()) }
        assertThrows(WireFormatException::class.java) { Reply.Icon(pngHeader(8, 8) + ByteArray(Limits.MAX_ICON_PNG_BYTES)) }
        Reply.Icon(pngHeader(1, 96))
    }

    @Test fun appsReplyCapped() {
        assertThrows(WireFormatException::class.java) { Reply.Apps(List(Limits.MAX_APPS + 1) { AppInfo("com.a$it", "a") }) }
    }

    @Test fun fullAppsReplyFitsInOneFrame() {
        val apps = Reply.Apps(List(Limits.MAX_APPS) { AppInfo("com." + "p".repeat(100) + it, "L".repeat(Limits.MAX_LABEL_LEN)) })
        assertTrue(Frames.encodeJson(apps.toJson()).size <= Frames.MAX_FRAME_BYTES + 4)
    }
}
