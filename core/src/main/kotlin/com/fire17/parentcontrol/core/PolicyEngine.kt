package com.fire17.parentcontrol.core

/**
 * The always-allowed set (DESIGN §Modes): never blockable, in every mode and tier — own package,
 * the default dialer, the telecom in-call UI, system UI, the emergency dialer.
 */
public object AlwaysAllowed {
    /**
     * AOSP system packages that are always allowed: system UI, the telecom in-call service,
     * the phone process (hosts the AOSP emergency dialer) and the emergency-info app.
     * OEM builds may use other names; the kid app adds what it detects via [of]'s `extra`.
     */
    public val SYSTEM_PACKAGES: Set<String> = setOf(
        "com.android.systemui",
        "com.android.server.telecom",
        "com.android.phone",
        "com.android.emergency",
    )

    /**
     * Builds the always-allowed set.
     * @param ownPackage the kid app's package.
     * @param defaultDialer the current default dialer (RoleManager / TelecomManager), if known.
     * @param extra any further packages the platform says are the in-call UI / emergency dialer.
     */
    public fun of(ownPackage: String, defaultDialer: String?, extra: Set<String> = emptySet()): Set<String> =
        buildSet {
            add(ownPackage)
            defaultDialer?.takeIf { it.isNotBlank() }?.let { add(it) }
            addAll(SYSTEM_PACKAGES)
            addAll(extra)
        }
}

/** Phone-number normalization used for every LIMITED-mode comparison. */
public object PhoneNumbers {
    /**
     * Israel. DESIGN D8 is Hebrew-first; numbers typed in national format (`050-1234567`) are
     * compared as `+972501234567`. Pass another code to [normalize] / [PolicyEngine] if needed.
     */
    public const val DEFAULT_COUNTRY_CODE: String = "972"

    /** All-digit strings up to this length are short codes (emergency / service numbers). */
    public const val SHORT_CODE_MAX: Int = 4

    /**
     * Canonical form for comparison, or null if [raw] is not a dialable plain number.
     *
     * Rules: spaces, `-`, `.`, `(`, `)` and `/` are dropped; a leading `+` means international
     * (`+<digits>`); an all-digit string of at most [SHORT_CODE_MAX] digits is a short code
     * (`101`, `000`) and is kept as-is; otherwise a leading `00` is the international prefix
     * (→ `+`), a single leading `0` is the national trunk prefix (→ `+<countryCode>`), and any
     * other digit string is kept as-is. Letters, `*`, `#`, `,`, `;` (USSD / pause / wait) → null.
     * Result digit count must be 2..15 (E.164 max).
     */
    public fun normalize(raw: String, countryCode: String = DEFAULT_COUNTRY_CODE): String? {
        if (raw.length > Limits.MAX_NUMBER_LEN) return null
        val s = raw.filterNot { it == ' ' || it == '-' || it == '.' || it == '(' || it == ')' || it == '/' || it == ' ' }
        if (s.isEmpty()) return null
        val plus = s.startsWith("+")
        val body = if (plus) s.substring(1) else s
        if (body.isEmpty() || !body.all { it in '0'..'9' }) return null
        val out = when {
            plus -> "+$body"
            body.length <= SHORT_CODE_MAX -> body
            body.startsWith("00") -> "+" + body.substring(2)
            body.startsWith("0") -> "+$countryCode" + body.substring(1)
            else -> body
        }
        val digits = out.count { it in '0'..'9' }
        return if (digits in 2..15) out else null
    }
}

/**
 * Pure policy decisions. No I/O, no Android. Every function is total: it never throws for any
 * valid [Policy] (Policy is valid by construction).
 *
 * Semantics (DESIGN §Modes):
 * - **Always-allowed** packages are allowed in every mode, including LIMITED. The caller builds the
 *   set with [AlwaysAllowed.of].
 * - **FULL**: every package allowed; the launcher shows every installed launchable; any number may
 *   be called.
 * - **PARTIAL**: a package is allowed iff it is in [Policy.allowlist] or always-allowed; the
 *   launcher shows exactly those; any number may be called (the dialer is always-allowed).
 * - **LIMITED**: only always-allowed packages; the launcher shows only those that are installed;
 *   a number may be called iff it is an emergency number or equals (after
 *   [PhoneNumbers.normalize]) one of [Policy.contacts].
 * - Emergency numbers ([EMERGENCY_NUMBERS] ∪ the caller's `extraEmergency`, e.g. from
 *   `TelephonyManager.isEmergencyNumber`) are callable in every mode, always.
 */
public class PolicyEngine(private val countryCode: String = PhoneNumbers.DEFAULT_COUNTRY_CODE) {

    /** May [pkg] run in the foreground under [policy]? */
    public fun isAllowed(policy: Policy, alwaysAllowed: Set<String>, pkg: String): Boolean {
        if (pkg in alwaysAllowed) return true
        return when (policy.mode) {
            Mode.FULL -> true
            Mode.PARTIAL -> pkg in policy.allowlist
            Mode.LIMITED -> false
        }
    }

    /**
     * The launcher grid: the subset of [installed] launchables allowed under [policy], in the
     * original order. Installed packages that are not in the list are never invented.
     */
    public fun <T> launcherApps(policy: Policy, alwaysAllowed: Set<String>, installed: List<T>, pkgOf: (T) -> String): List<T> =
        installed.filter { isAllowed(policy, alwaysAllowed, pkgOf(it)) }

    /** [launcherApps] over plain package names. */
    public fun launcherPackages(policy: Policy, alwaysAllowed: Set<String>, installed: List<String>): List<String> =
        launcherApps(policy, alwaysAllowed, installed) { it }

    /**
     * May the child call [number] under [policy]? Emergency numbers: always. FULL / PARTIAL: always.
     * LIMITED: only a number whose normalized form equals a normalized [Policy.contacts] number.
     * A number that does not normalize (USSD codes, letters) is refused in LIMITED.
     */
    public fun mayCall(policy: Policy, number: String, extraEmergency: Set<String> = emptySet()): Boolean {
        if (isEmergency(number, extraEmergency)) return true
        if (policy.mode != Mode.LIMITED) return true
        val n = PhoneNumbers.normalize(number, countryCode) ?: return false
        return policy.contacts.any { PhoneNumbers.normalize(it.number, countryCode) == n }
    }

    /** Is [number] an emergency number (after normalization)? */
    public fun isEmergency(number: String, extraEmergency: Set<String> = emptySet()): Boolean {
        val n = PhoneNumbers.normalize(number, countryCode) ?: return false
        return n in EMERGENCY_NUMBERS || extraEmergency.any { PhoneNumbers.normalize(it, countryCode) == n }
    }

    public companion object {
        /**
         * Emergency numbers callable in every mode. International (112, 911, 999, 000, 110, 119,
         * 118) + Israel (100 police, 101 MDA, 102 fire, 104 Home Front Command, 105 child online
         * protection). The kid app should also pass the platform's own list as `extraEmergency`.
         */
        public val EMERGENCY_NUMBERS: Set<String> =
            setOf("112", "911", "999", "000", "110", "118", "119", "100", "101", "102", "104", "105")
    }
}
