package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.parent.logic.Morning
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** "Until the morning": the next occurrence of the morning hour in the phone's zone (lead's cases). */
class MorningTest {
    private val il = ZoneId.of("Asia/Jerusalem")
    private val ny = ZoneId.of("America/New_York")
    private fun at(zone: ZoneId, y: Int, mo: Int, d: Int, h: Int, mi: Int = 0) = ZonedDateTime.of(LocalDateTime.of(y, mo, d, h, mi), zone).toInstant().toEpochMilli()
    private fun local(t: Long, zone: ZoneId) = java.time.Instant.ofEpochMilli(t).atZone(zone).toLocalDateTime()

    @Test fun afterMidnightItIsTodaysMorning() {
        val t = Morning.next(at(il, 2026, 12, 14, 1, 0), 6 * 60, il)
        assertEquals(LocalDateTime.of(2026, 12, 14, 6, 0), local(t, il))
    }

    @Test fun afterTheHourItIsTomorrowsMorning() {
        assertEquals(LocalDateTime.of(2026, 12, 15, 6, 0), local(Morning.next(at(il, 2026, 12, 14, 7, 0), 360, il), il))
        assertEquals(LocalDateTime.of(2026, 12, 15, 6, 0), local(Morning.next(at(il, 2026, 12, 14, 23, 59), 360, il), il))
    }

    @Test fun justBeforeAndAroundMidnight() {
        assertEquals(LocalDateTime.of(2026, 12, 15, 6, 0), local(Morning.next(at(il, 2026, 12, 14, 23, 59), 360, il), il))
        assertEquals(LocalDateTime.of(2026, 12, 15, 6, 0), local(Morning.next(at(il, 2026, 12, 15, 0, 0), 360, il), il))
        assertEquals(LocalDateTime.of(2026, 12, 15, 6, 0), local(Morning.next(at(il, 2026, 12, 15, 5, 59), 360, il), il))
    }

    @Test fun pressedAtExactlyTheHourIsTomorrow() {
        val now = at(il, 2026, 12, 14, 6, 0)
        val t = Morning.next(now, 360, il)
        assertTrue("strictly after now: the lock never ends as it starts", t > now)
        assertEquals(LocalDateTime.of(2026, 12, 15, 6, 0), local(t, il))
    }

    @Test fun dstSpringForwardNightIsShorterButStillEndsAtSix() {
        // Israel: clocks jump 02:00 → 03:00 on Friday 2027-03-26. A lock pressed at 22:00 the evening before ends at 06:00.
        val now = at(il, 2027, 3, 25, 22, 0)
        val t = Morning.next(now, 360, il)
        assertEquals(LocalDateTime.of(2027, 3, 26, 6, 0), local(t, il))
        assertEquals("one hour shorter night", 7L * 3600_000, t - now)
    }

    @Test fun dstFallBackNightIsLongerButStillEndsAtSix() {
        // New York: 2026-11-01 02:00 → 01:00.
        val now = at(ny, 2026, 10, 31, 22, 0)
        val t = Morning.next(now, 360, ny)
        assertEquals(LocalDateTime.of(2026, 11, 1, 6, 0), local(t, ny))
        assertEquals("one hour longer night", 9L * 3600_000, t - now)
    }

    @Test fun aMorningHourInsideTheSpringGapIsTheFirstInstantAfterIt() {
        // New York 2027-03-14: 02:00–03:00 does not exist. "02:30" lands on 03:00 local.
        val now = at(ny, 2027, 3, 13, 23, 0)
        assertEquals(LocalDateTime.of(2027, 3, 14, 3, 0), local(Morning.next(now, 150, ny), ny))
    }

    @Test fun theStoredHourIsOneOfTheChoicesElseSix() {
        assertEquals(360, Morning.DEFAULT_MINUTE)
        assertEquals(360, Morning.minuteFrom(null))
        assertEquals(360, Morning.minuteFrom("abc"))
        assertEquals(360, Morning.minuteFrom("361"))
        assertEquals(360, Morning.minuteFrom("1440"))
        assertEquals(420, Morning.minuteFrom("420"))
        assertEquals(listOf(300, 330, 360, 390, 420, 450, 480, 510, 540), Morning.CHOICES)
        assertEquals("06:00", Morning.label(360)); assertEquals("07:30", Morning.label(450))
    }
}
