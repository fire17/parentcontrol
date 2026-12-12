# kid — the child's phone (P1b)

`com.fire17.parentcontrol.kid`. The phone's home screen (launcher), and the enforcer of the mode
the parent chose. Built on the frozen `core` module. Source of truth: the design notes (kept outside this repository).

**Status: written, NOT RUN.** It was written during a disk hold. No Gradle command has run for
this module, so it has never been compiled, unit-tested or assembled, and it has never run on any
device or emulator.

## Build (once the hold is lifted)

```sh
cd <this repository>
export JAVA_HOME=<a JDK 21>
./gradlew --no-daemon :kid:testDebugUnitTest :kid:assembleDebug   # runs kidPermissionsCheckDebug too
# APK: out/kid/outputs/apk/debug/kid-debug.apk
```

## Components

| file | what |
|---|---|
| `HomeActivity.kt` | Launcher (`MAIN` + `HOME` + `DEFAULT`, singleTask). It shows:<br>• a mode chip saying who set the mode and since when<br>• one big call button per parent<br>• a grid of the apps the policy allows<br>• the emergency button<br>• links to Setup, "מה ההורה רואה" and Parent PIN<br>It also shows the block card when the guard sends it here. |
| `Screens.kt` | **Setup**: pairing QR plus copyable text, and the permission checklist with live status.<br>**"מה ההורה רואה"**: generated from `core`'s `Privacy.REPLY_FIELD_PATHS`.<br>**Parent PIN**: the local override, and a new pairing code. |
| `GuardService.kt` | Foreground service, type `specialUse`.<br>• Hosts the iroh listener and the T1 guard.<br>• Keeps the persistent notification (mode plus who set it) up to date.<br>• The guard polls UsageStats every 0.7 s while the screen is on.<br>• On a blocked app it starts `HomeActivity` by explicit component with the block card.<br>• It never acts while a call rings or is active. |
| `CallRule.kt` | `CallRuleService`, a `CallRedirectionService` (D10).<br>• In LIMITED it cancels outgoing calls to numbers that are not parents.<br>• Emergency numbers, and any error, let the call through. |
| `IrohTransport.kt` | The `Transport` implementation: iroh `presetN0()`, ALPN `pcontrol/1`, a stable key.<br>`presetN0()` is the one line to change for the own-relay options. |
| `Dialer.kt` | Starts calls:<br>• Emergency: the system emergency dialer if it resolves, else `ACTION_DIAL`. Never `ACTION_CALL`.<br>• Parents: `ACTION_CALL` only if `CALL_PHONE` is granted, else `ACTION_DIAL`. |
| `Kid.kt` | The single object graph: stores, session, effective policy, PIN check, override, and pairing-code issuing. |
| `Platform.kt` | Thin Android facts: health, default dialer, emergency dialers, the Settings / installer / store packages on this phone, the app catalogue and icons, and device facts. |
| `BootReceiver.kt` | Restarts `GuardService` after a reboot or an app update. |
| `logic/*` | Pure logic, unit-tested on the JVM: guard decision, pass-through dialog table, call rule, override, PIN limiter, code-issue rule, storage, session loop, session cap, home grid, privacy view. |

Rules that matter:
- **Pairing codes from the kid UI** (`CodeIssuePolicy`):
  - Before the first pairing, the setup screen issues a code freely.
  - After it, the kid UI issues a code only after a correct parent PIN, and never if no PIN is set.
  - A paired parent can always get a code with `add_parent`.
  - The setup screen re-reads the active code every 2 s, so a code minted by `add_parent` or rotated after 5 wrong tries shows up live.
- **Strangers:**
  - A stranger gets no read at all unless a pairing code is active. With one active, it gets one frame of at most 1 KiB within 10 s.
  - At most 8 sessions at once, at most 2 of them unpaired. Over the cap, nothing is read.
- **Foreground app** (package and activity class): used in memory only. Never stored, logged, sent, or shown, including on the block card.
- **Clock:** the override and the PIN lock use time since boot plus `Settings.Global.BOOT_COUNT`.
  - A reboot ends an override and restarts a PIN lock at its full length.
  - Moving the clock does nothing.
- **Unreadable policy** (`CORRUPT_NO_GOOD`): the phone runs in FULL.
  - The kid's notification and the mode chip say so.
  - The parent sees `state` with rev 0 and `setBy` empty, below the rev it last applied.
  - No new reply field was added (core is frozen).

## Permissions (`permissions-baseline.txt`, checked by `kidPermissionsCheck`)

| permission | why |
|---|---|
| `INTERNET`, `ACCESS_NETWORK_STATE` | iroh listener (the parent phone dials in) |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE` | `GuardService` runs all the time. Type is `specialUse`, not `dataSync`: Android 15 caps `dataSync` and it cannot start from boot. |
| `POST_NOTIFICATIONS` | the persistent "mode + who set it" notification |
| `RECEIVE_BOOT_COMPLETED` | restart the guard after a reboot |
| `PACKAGE_USAGE_STATS` | the guard sees which app is in front. Package and class only, in memory only. |
| `SYSTEM_ALERT_WINDOW` | Android lets a background service start an activity only while this is granted. Without it the guard cannot bring Home up, so the phone reports tier 0. |
| `CALL_PHONE` | optional one-tap calling to a parent. Without it the dialer opens with the number filled in. |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | ask to be left out of battery limits, so the listener and guard keep running |
| `QUERY_ALL_PACKAGES` | the home grid, the `apps` reply, and detecting Settings, installers and stores |

`kidPermissionsCheck<Variant>` runs before `assemble<Variant>`. It fails the build if:
- the **merged** manifest's permissions differ from the baseline, or
- the merged manifest contains `BIND_ACCESSIBILITY_SERVICE`, any location permission, `READ_SMS`, `READ_CONTACTS`, `READ_CALL_LOG`, `RECORD_AUDIO` or `MEDIA_PROJECTION`.

Permissions the app defines for itself (`<applicationId>.*`, for example androidx's `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`) are listed, not counted.

`PermissionsBaselineTest` checks the same thing on the source manifest.

Roles, which need no manifest permission:
- `ROLE_HOME`: the default home screen.
- `ROLE_CALL_REDIRECTION`: what enforces LIMITED's parents-only calls.

## NOT verified / known limits

- **Nothing ran on any device.** No build, no unit test, no emulator, no phone. Everything below is design intent read from documentation and code, not observed behaviour.
- **Starting Home from the background.** The guard brings Home up from a service. Android 14/15 allow that only while "display over other apps" is granted. Some vendors restrict it further. Not tested on any version.
- **Pass-through table** (`logic/GuardLogic.kt`, `PassThrough.RULES`). These are the activity class names for the permission dialog and for "open with" / share. They differ per vendor and Android version, and none was checked on a real phone. A missing entry means the guard throws the child home from a permission dialog of an allowed app.
- **Battery.** The guard polls UsageStats every 0.7 s while the screen is on. The battery cost was not measured.
- **Reachability while dozing.** Whether iroh stays reachable while the phone dozes, after hours idle, or on mobile data with roaming is not known. See DESIGN's iroh facts.
- **The secret key** (the endpoint id is derived from it) sits in app-private SharedPreferences without Android Keystore wrapping. Root or a backup extraction could read it. `allowBackup` is false.
- **In FULL the child can clear the app's data from Settings.** That wipes the key, the policy and the paired parents, which unpairs the phone. The parent sees "not reachable". In PARTIAL and LIMITED, Settings is blocked by the guard, not prevented by the OS.
- **The emergency dialer action** `com.android.phone.EmergencyDialer.DIAL` is not public API. If it does not resolve, the normal dialer opens with the number filled in.
- **Which emergency numbers to offer** (100, 101, 102 for now) is an open owner decision.
- **The `specialUse` foreground-service property and type** were written from the API 34/35 documentation and never compiled here.
- **The DESIGN T0/T1 limits** still hold: safe mode disables this app; a blocked app can flash on screen briefly; in FULL the app can be force-stopped or uninstalled; a factory reset removes everything.
