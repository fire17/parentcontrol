package com.fire17.parentcontrol.core

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** The family of RULES-V2.md §5 "Worked examples" (tz Asia/Jerusalem), plus time helpers. */
internal object Fam {
    val zone: ZoneId = ZoneId.of("Asia/Jerusalem")
    const val OWN = "com.fire17.parentcontrol.kid"
    const val DIALER = "com.google.android.dialer"
    const val WA = "com.whatsapp"
    const val CALC = "com.google.android.calculator"
    const val YT = "com.google.android.youtube"
    const val TIKTOK = "com.zhiliaoapp.musically"
    const val GAMEX = "com.example.gamex"
    const val SETTINGS = "com.android.settings"
    const val STORE = "com.android.vending"
    const val PARENT_ID = "abcdefghijklmnop0123456789"

    val mom = Contact("אמא", "052-765-4321")
    val dad = Contact("אבא", "+972501234567")

    val device = Device(AlwaysAllowed.of(OWN, DIALER), setOf(SETTINGS, STORE, "com.android.packageinstaller"))

    /** Wall ms of local [date] at "HH:mm" in Asia/Jerusalem. */
    fun at(date: String, hhmm: String): Long {
        val (h, m) = hhmm.split(':').map { it.toInt() }
        return LocalDateTime.of(LocalDate.parse(date), java.time.LocalTime.of(h, m)).atZone(zone).toInstant().toEpochMilli()
    }

    fun min(n: Int): Long = n * 60_000L

    // 2027-01-04 is a Monday.
    const val MON = "2027-01-04"
    const val TUE = "2027-01-05"
    const val THU = "2027-01-07"
    const val FRI = "2027-01-08"

    val SUN_THU = setOf(7, 1, 2, 3, 4)

    val sleep = Weekly("sleep", "שינה", (1..7).toSet(), 21 * 60, 7 * 60, Change(others = Access.LOCKED, calls = Calls.PARENTS))
    val freeFri = Weekly("freefri", "שישי חופשי", setOf(5), 14 * 60, 18 * 60, Change(others = Access.OPEN))
    val school = Weekly("school", "בית ספר", SUN_THU, 8 * 60, 13 * 60, Change(others = Access.LOCKED, apps = listOf(AppAccess(CALC, Access.OPEN))))
    val homework = Weekly("homework", "שיעורים", SUN_THU, 12 * 60, 16 * 60, Change(apps = listOf(AppAccess(GAMEX, Access.LOCKED))))

    val base = Base(
        others = Access.LOCKED,
        calls = Calls.ANYONE,
        apps = listOf(
            AppCard(WA, Access.OPEN),
            AppCard(CALC, Access.OPEN),
            AppCard(YT, Access.OPEN, tap = Tap.ASK, minutes = 45, resetAt = 6 * 60),
            AppCard(TIKTOK, Access.LOCKED, tap = Tap.ASK),
        ),
    )

    fun rules(once: List<Once> = emptyList(), resets: List<TimerReset> = emptyList(), weekly: List<Weekly> = listOf(sleep, freeFri, school, homework)): Rules =
        Rules(rev = 7, baseRev = 7, setBy = PARENT_ID, ts = 1L, contacts = listOf(mom, dad), base = base, weekly = weekly, once = once, resets = resets)

    fun once(id: String, name: String, change: Change, from: Long? = null, until: Long? = null, forMin: Int? = null, createdAt: Long): Once =
        Once(id, name, from, until, forMin, createdAt, PARENT_ID, change)
}
